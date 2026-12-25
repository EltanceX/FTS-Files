package io.github.eltancex.ftsfilemanager.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * In-app video playback controller backed strictly by `androidx.media3:media3-exoplayer` pure core
 * (zero third-party UI controls, custom Fluent 2 overlay).
 *
 * - Supports Ordinary local files, Root / Shizuku zero-copy FDs, and SMB / SFTP direct random-access
 *   streaming via [VfsMediaDataSourceFactory] (0 bytes copied locally for multi-GB LAN videos).
 * - Coordinates AudioFocus mutually exclusively with [BuiltInAudioController] and external apps.
 * - Handles `ACTION_AUDIO_BECOMING_NOISY` headset unplug pause.
 * - Stops and releases ExoPlayer completely on close (no bottom video mini-bar).
 */
@OptIn(UnstableApi::class)
class BuiltInVideoController(
    context: Context,
    private val privilegedManager: PrivilegedBackendManager?,
    private val remoteManager: RemoteConnectionManager?,
    private val resolveOps: (AccessBackend) -> PosixOpsAdapter,
    private val onBeforeStartPlayback: () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(VideoPlayerUiState())
    val state: StateFlow<VideoPlayerUiState> = _state.asStateFlow()

    private var exoPlayer: ExoPlayer? = null
    private var activeDataSourceFactory: VfsMediaDataSourceFactory? = null
    private var attachedTextureView: TextureView? = null
    private var tickerJob: Job? = null
    private var durationFallbackJob: Job? = null
    private var loadGeneration = 0
    private var disposed = false

    private var hasAudioFocus = false
    private var pausedByTransientFocus = false
    private var noisyReceiverRegistered = false

    private val systemAudioAttributes: AndroidAudioAttributes = AndroidAudioAttributes.Builder()
        .setUsage(AndroidAudioAttributes.USAGE_MEDIA)
        .setContentType(AndroidAudioAttributes.CONTENT_TYPE_MOVIE)
        .build()

    private val media3AudioAttributes: Media3AudioAttributes = Media3AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        scope.launch {
            if (disposed) return@launch
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pausedByTransientFocus = false
                    hasAudioFocus = false
                    if (_state.value.isPlaying) {
                        pauseInternal(statusNote = "音频焦点已被其他应用占用，已暂停")
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (_state.value.isPlaying) {
                        pausedByTransientFocus = true
                        pauseInternal(statusNote = "音频焦点暂时中断，已暂停")
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    val cur = _state.value
                    if (!cur.isMuted) {
                        runCatching { exoPlayer?.volume = (cur.volume * DUCK_FACTOR).coerceIn(0f, 1f) }
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasAudioFocus = true
                    applyEffectiveVolume()
                    if (pausedByTransientFocus && _state.value.isActive && !_state.value.isPlaying) {
                        pausedByTransientFocus = false
                        startPlaybackInternal(clearNote = true)
                    }
                }
            }
        }
    }

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(systemAudioAttributes)
        .setOnAudioFocusChangeListener(audioFocusListener)
        .setAcceptsDelayedFocusGain(false)
        .build()

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                scope.launch {
                    if (!disposed && _state.value.isPlaying) {
                        pausedByTransientFocus = false
                        pauseInternal(statusNote = "耳机或音频设备已断开，已自动暂停")
                    }
                }
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (disposed) return
            val player = exoPlayer ?: return
            val dur = player.duration.takeIf { it != C.TIME_UNSET && it >= 0L } ?: _state.value.durationMs
            val pos = player.currentPosition.coerceAtLeast(0L)
            val buf = player.bufferedPosition.coerceAtLeast(pos)
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    _state.update {
                        it.copy(
                            isBuffering = true,
                            isEnded = false,
                            durationMs = dur,
                            positionMs = pos,
                            bufferedPositionMs = buf,
                            bytesStreamed = activeDataSourceFactory?.totalBytesRead ?: it.bytesStreamed,
                        )
                    }
                }
                Player.STATE_READY -> {
                    syncVideoDimensions(player)
                    val resolvedDur = dur
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isBuffering = false,
                            isPrepared = true,
                            isEnded = false,
                            durationMs = resolvedDur,
                            positionMs = pos,
                            bufferedPositionMs = buf,
                            bytesStreamed = activeDataSourceFactory?.totalBytesRead ?: it.bytesStreamed,
                            errorMessage = null,
                        )
                    }
                    if (resolvedDur <= 0L) {
                        scheduleTsDurationFallback(loadGeneration)
                    }
                }
                Player.STATE_ENDED -> {
                    stopTicker()
                    unregisterNoisyReceiver()
                    if (_state.value.isSpeedBoostActive) {
                        exoPlayer?.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
                    }
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isBuffering = false,
                            isPlaying = false,
                            isEnded = true,
                            isSpeedBoostActive = false,
                            durationMs = dur,
                            positionMs = dur,
                            bufferedPositionMs = dur,
                            bytesStreamed = activeDataSourceFactory?.totalBytesRead ?: it.bytesStreamed,
                        )
                    }
                }
                Player.STATE_IDLE -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (disposed) return
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startTicker()
            } else {
                stopTicker()
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (disposed) return
            exoPlayer?.let { syncVideoDimensions(it, tracks) }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (disposed) return
            if (videoSize.width > 0 && videoSize.height > 0) {
                _state.update {
                    it.copy(
                        videoWidth = videoSize.width,
                        videoHeight = videoSize.height,
                    )
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (disposed) return
            stopTicker()
            unregisterNoisyReceiver()
            val causeMsg = error.cause?.message?.takeIf { it.isNotBlank() }
                ?: error.message?.takeIf { it.isNotBlank() }
                ?: error.errorCodeName
            _state.update {
                it.copy(
                    isLoading = false,
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = "视频播放失败 (${error.errorCodeName}): $causeMsg",
                )
            }
        }
    }

    fun playVideo(
        entry: FsEntry,
        siblingEntries: List<FsEntry>,
        backend: AccessBackend,
        directoryPath: String,
    ) {
        if (disposed) return
        val (queue, initialIndex) = VideoQueueLogic.buildSiblingVideoQueue(entry, siblingEntries)
        if (queue.isEmpty() || initialIndex < 0) return

        // Pause in-app music player before acquiring audio focus for video
        runCatching { onBeforeStartPlayback() }

        _state.update {
            it.copy(
                isActive = true,
                queue = queue,
                currentIndex = initialIndex,
                backend = backend,
                sourceDirectoryPath = directoryPath,
                isFullscreen = false,
                errorMessage = null,
                statusNote = null,
            )
        }
        loadAndPlayIndex(initialIndex)
    }

    fun playQueueIndex(index: Int) {
        if (disposed) return
        val cur = _state.value
        if (!cur.isActive || index !in cur.queue.indices) return
        loadAndPlayIndex(index)
    }

    fun attachTextureView(textureView: TextureView) {
        if (disposed) return
        attachedTextureView = textureView
        exoPlayer?.let { player ->
            player.setVideoTextureView(textureView)
            syncVideoDimensions(player)
        }
    }

    fun detachTextureView(textureView: TextureView) {
        if (attachedTextureView === textureView) {
            attachedTextureView = null
        }
        exoPlayer?.clearVideoTextureView(textureView)
    }

    fun togglePlayPause() {
        if (disposed) return
        val cur = _state.value
        if (!cur.isActive) return
        val player = exoPlayer
        if (player == null || cur.errorMessage != null) {
            if (cur.currentIndex in cur.queue.indices) {
                loadAndPlayIndex(cur.currentIndex)
            }
            return
        }
        if (cur.isEnded || player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
            _state.update { it.copy(positionMs = 0L, isEnded = false) }
            startPlaybackInternal(clearNote = true)
            return
        }
        if (player.isPlaying || player.playWhenReady) {
            pausedByTransientFocus = false
            pauseInternal(statusNote = null)
        } else {
            startPlaybackInternal(clearNote = true)
        }
    }

    fun seekTo(targetMs: Long) {
        if (disposed) return
        val player = exoPlayer ?: return
        val dur = _state.value.durationMs
        val clamped = if (dur > 0L) targetMs.coerceIn(0L, dur) else targetMs.coerceAtLeast(0L)
        player.seekTo(clamped)
        _state.update {
            it.copy(
                positionMs = clamped,
                isEnded = false,
                bytesStreamed = activeDataSourceFactory?.totalBytesRead ?: it.bytesStreamed,
            )
        }
    }

    fun seekRelative(deltaMs: Long) {
        val cur = _state.value
        if (!cur.isActive) return
        val basePos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: cur.positionMs
        seekTo(basePos + deltaMs)
    }

    fun nextVideo() {
        if (disposed) return
        val cur = _state.value
        val nextIdx = VideoQueueLogic.resolveNextIndex(cur.currentIndex, cur.queue.size) ?: return
        loadAndPlayIndex(nextIdx)
    }

    fun previousVideo() {
        if (disposed) return
        val cur = _state.value
        val prevIdx = VideoQueueLogic.resolvePreviousIndex(cur.currentIndex, cur.queue.size) ?: return
        loadAndPlayIndex(prevIdx)
    }

    fun cyclePlaybackSpeed() {
        val next = VideoPlaybackSpeed.nextSpeed(_state.value.playbackSpeed)
        setPlaybackSpeed(next)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        _state.update { it.copy(playbackSpeed = clamped, isSpeedBoostActive = false) }
        exoPlayer?.playbackParameters = PlaybackParameters(clamped)
    }

    fun setTemporarySpeedBoost(active: Boolean, boostSpeed: Float = VideoGestureMath.LONG_PRESS_BOOST_SPEED) {
        if (disposed) return
        val cur = _state.value
        if (!cur.isActive) return
        if (active) {
            if (cur.isSpeedBoostActive) return
            val targetBoost = maxOf(boostSpeed, cur.playbackSpeed).coerceIn(0.25f, 3.0f)
            _state.update { it.copy(isSpeedBoostActive = true) }
            exoPlayer?.playbackParameters = PlaybackParameters(targetBoost)
        } else {
            if (!cur.isSpeedBoostActive) return
            _state.update { it.copy(isSpeedBoostActive = false) }
            exoPlayer?.playbackParameters = PlaybackParameters(cur.playbackSpeed)
        }
    }

    fun cycleScaleMode() {
        _state.update { it.copy(scaleMode = it.scaleMode.next()) }
    }

    fun toggleMute() {
        _state.update { it.copy(isMuted = !it.isMuted) }
        applyEffectiveVolume()
    }

    fun adjustVolume(delta: Float) {
        _state.update { st ->
            val base = if (st.isMuted && delta > 0f) 0f else st.volume
            val nextVol = (base + delta).coerceIn(0f, 1f)
            st.copy(
                volume = nextVol,
                isMuted = nextVol <= 0.001f,
                statusNote = if (nextVol <= 0.001f) "已静音" else "音量 ${(nextVol * 100f).toInt()}%",
            )
        }
        applyEffectiveVolume()
    }

    fun setFullscreen(fullscreen: Boolean) {
        _state.update { it.copy(isFullscreen = fullscreen) }
    }

    fun toggleFullscreen() {
        _state.update { it.copy(isFullscreen = !it.isFullscreen) }
    }

    fun clearStatusNote() {
        _state.update { it.copy(statusNote = null) }
    }

    fun stopAndRelease() {
        loadGeneration++
        stopTicker()
        durationFallbackJob?.cancel()
        durationFallbackJob = null
        unregisterNoisyReceiver()
        abandonAudioFocus()
        pausedByTransientFocus = false
        releasePlayerResources()
        VfsMediaDataSourceFactory.cleanAllFtpVideoCache(appContext)
        val preservedSpeed = _state.value.playbackSpeed
        val preservedScale = _state.value.scaleMode
        val preservedVolume = _state.value.volume
        val preservedMuted = _state.value.isMuted
        _state.value = VideoPlayerUiState(
            scaleMode = preservedScale,
            playbackSpeed = preservedSpeed,
            volume = preservedVolume,
            isMuted = preservedMuted,
        )
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        attachedTextureView = null
        stopAndRelease()
        scope.cancel()
    }

    private fun ensurePlayer(): ExoPlayer {
        exoPlayer?.let { return it }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 5_000,
                /* maxBufferMs = */ 30_000,
                /* bufferForPlaybackMs = */ 1_200,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500,
            )
            .build()
        val created = ExoPlayer.Builder(appContext)
            .setLoadControl(loadControl)
            .build()
        created.setAudioAttributes(media3AudioAttributes, /* handleAudioFocus = */ false)
        created.setHandleAudioBecomingNoisy(false)
        created.addListener(playerListener)
        attachedTextureView?.let { created.setVideoTextureView(it) }
        exoPlayer = created
        return created
    }

    private fun loadAndPlayIndex(index: Int) {
        val cur = _state.value
        val entry = cur.queue.getOrNull(index) ?: return
        val backend = cur.backend
        val gen = ++loadGeneration
        stopTicker()
        durationFallbackJob?.cancel()
        durationFallbackJob = null
        pausedByTransientFocus = false

        // Close previous DataSourceFactory (releases previous SMB/SFTP reader or FTP cache)
        val prevFactory = activeDataSourceFactory
        activeDataSourceFactory = null
        runCatching { prevFactory?.close() }

        val factory = VfsMediaDataSourceFactory(
            context = appContext,
            path = entry.path,
            backend = backend,
            displayName = entry.name,
            sizeHintBytes = entry.sizeBytes,
            privilegedManager = privilegedManager,
            remoteManager = remoteManager,
            resolveOps = resolveOps,
        )
        activeDataSourceFactory = factory

        _state.update {
            it.copy(
                isActive = true,
                currentIndex = index,
                isLoading = true,
                isBuffering = true,
                isPrepared = false,
                isPlaying = false,
                isEnded = false,
                isSpeedBoostActive = false,
                positionMs = 0L,
                bufferedPositionMs = 0L,
                durationMs = 0L,
                videoWidth = 0,
                videoHeight = 0,
                isStreamingRemote = factory.isRemoteRandomAccess,
                bytesStreamed = 0L,
                errorMessage = null,
                statusNote = null,
            )
        }

        if (disposed || gen != loadGeneration) {
            factory.close()
            return
        }

        val player = ensurePlayer()
        val uri = VfsMediaDataSourceFactory.buildVirtualUri(entry.path, backend, entry.name)
        val mediaItem = MediaItem.Builder()
            .setUri(uri)
            .setMediaId(entry.path)
            .build()
        val mediaSource = ProgressiveMediaSource.Factory(
            factory,
            FtsMediaExtractors.createExtractorsFactory(),
        ).createMediaSource(mediaItem)

        player.stop()
        player.setMediaSource(mediaSource)
        player.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
        applyEffectiveVolume()

        val focusOk = requestAudioFocus()
        if (focusOk) {
            registerNoisyReceiver()
            player.playWhenReady = true
        } else {
            player.playWhenReady = false
            _state.update { it.copy(statusNote = "无法获取系统音频焦点（可能正在通话），已保持暂停") }
        }
        player.prepare()
        startTicker()
    }

    private fun startPlaybackInternal(clearNote: Boolean) {
        val player = exoPlayer ?: return
        runCatching { onBeforeStartPlayback() }
        val focusOk = requestAudioFocus()
        if (!focusOk) {
            _state.update {
                it.copy(
                    isPlaying = false,
                    statusNote = "无法获取系统音频焦点（可能正在通话），已保持暂停",
                )
            }
            return
        }
        registerNoisyReceiver()
        applyEffectiveVolume()
        player.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
        player.playWhenReady = true
        if (clearNote) {
            _state.update { it.copy(statusNote = null, errorMessage = null, isEnded = false) }
        }
        startTicker()
    }

    private fun pauseInternal(statusNote: String?) {
        exoPlayer?.playWhenReady = false
        if (_state.value.isSpeedBoostActive) {
            exoPlayer?.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
        }
        stopTicker()
        unregisterNoisyReceiver()
        _state.update {
            it.copy(
                isPlaying = false,
                isSpeedBoostActive = false,
                positionMs = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: it.positionMs,
                statusNote = statusNote ?: it.statusNote,
            )
        }
    }

    private fun scheduleTsDurationFallback(expectedGen: Int) {
        val cur = _state.value
        val entry = cur.currentEntry ?: return
        val backend = cur.backend
        durationFallbackJob?.cancel()
        durationFallbackJob = scope.launch {
            val probed = withContext(Dispatchers.IO) {
                VideoMetadataProbe.probeMpegTsDuration(
                    context = appContext,
                    path = entry.path,
                    backend = backend,
                    privilegedManager = privilegedManager,
                    remoteManager = remoteManager,
                )
            }
            if (disposed || expectedGen != loadGeneration || probed == null || probed.durationMs <= 0L) {
                return@launch
            }
            _state.update { st ->
                if (st.durationMs <= 0L) st.copy(durationMs = probed.durationMs) else st
            }
        }
    }

    private fun applyEffectiveVolume() {
        val st = _state.value
        val effective = if (st.isMuted) 0f else st.volume.coerceIn(0f, 1f)
        runCatching { exoPlayer?.volume = effective }
    }

    private fun syncVideoDimensions(player: ExoPlayer, tracksOverride: Tracks? = null) {
        val vs = player.videoSize
        if (vs.width > 0 && vs.height > 0) {
            _state.update { it.copy(videoWidth = vs.width, videoHeight = vs.height) }
            return
        }
        val vf = player.videoFormat
        if (vf != null && vf.width > 0 && vf.height > 0) {
            val rot = vf.rotationDegrees
            val (w, h) = if (rot == 90 || rot == 270) vf.height to vf.width else vf.width to vf.height
            _state.update { it.copy(videoWidth = w, videoHeight = h) }
            return
        }
        val tracks = tracksOverride ?: player.currentTracks
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_VIDEO && group.length > 0) {
                val fmt = group.getTrackFormat(0)
                if (fmt.width > 0 && fmt.height > 0) {
                    val rot = fmt.rotationDegrees
                    val (w, h) = if (rot == 90 || rot == 270) fmt.height to fmt.width else fmt.width to fmt.height
                    _state.update { it.copy(videoWidth = w, videoHeight = h) }
                    return
                }
            }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive && !disposed) {
                val player = exoPlayer
                if (player != null && _state.value.isActive) {
                    val dur = player.duration.takeIf { it != C.TIME_UNSET && it >= 0L } ?: _state.value.durationMs
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val buf = player.bufferedPosition.coerceAtLeast(pos)
                    val streamed = activeDataSourceFactory?.totalBytesRead ?: _state.value.bytesStreamed
                    _state.update { st ->
                        st.copy(
                            positionMs = if (dur > 0L) pos.coerceAtMost(dur) else pos,
                            bufferedPositionMs = if (dur > 0L) buf.coerceAtMost(dur) else buf,
                            durationMs = dur,
                            bytesStreamed = streamed,
                        )
                    }
                }
                delay(TICK_INTERVAL_MS)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        if (hasAudioFocus) return true
        val res = am.requestAudioFocus(focusRequest)
        hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        return hasAudioFocus
    }

    private fun abandonAudioFocus() {
        if (!hasAudioFocus) return
        hasAudioFocus = false
        runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                becomingNoisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        noisyReceiverRegistered = false
        runCatching { appContext.unregisterReceiver(becomingNoisyReceiver) }
    }

    private fun releasePlayerResources() {
        val player = exoPlayer
        exoPlayer = null
        if (player != null) {
            runCatching { player.removeListener(playerListener) }
            runCatching { player.clearVideoSurface() }
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        val factory = activeDataSourceFactory
        activeDataSourceFactory = null
        runCatching { factory?.close() }
    }

    companion object {
        private const val TICK_INTERVAL_MS = 250L
        private const val DUCK_FACTOR = 0.25f
    }
}
