package io.github.eltancex.ftsfilemanager.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.nativebridge.NativeMidiSynth
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.FileContentInspector
import io.github.eltancex.ftsfilemanager.open.RemoteStreamProvider
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import kotlin.math.roundToInt

/**
 * In-app audio playback controller powered by `androidx.media3:media3-exoplayer` pure core
 * (zero third-party UI controls, custom Fluent 2 dialog + bottom mini-bar).
 *
 * - Explicitly disables `C.TRACK_TYPE_VIDEO` and `C.TRACK_TYPE_TEXT` so both audio files and
 *   video files opened in **audio-only mode** decode strictly the audio stream with minimal CPU/battery.
 * - Uses [VfsMediaDataSourceFactory] across all backends: Ordinary local random access, Root/Shizuku
 *   zero-copy AIDL FDs (never leaking privileged URIs externally), and SMB/SFTP zero-copy random-access
 *   streaming (supports 2 GB+ remote videos/FLAC with 0 bytes copied to local disk).
 * - Supports user-toggled concurrent playback ("允许与其他应用同时播放") and independent `0%–100%`
 *   relative volume control multiplied seamlessly with system ducking.
 */
@OptIn(UnstableApi::class)
class BuiltInAudioController(
    context: Context,
    private val privilegedManager: PrivilegedBackendManager?,
    private val resolveOps: (AccessBackend) -> PosixOpsAdapter,
    private val remoteManager: RemoteConnectionManager? = null,
    initialAllowConcurrentPlayback: Boolean = false,
    initialRelativeVolume: Float = AudioVolumeAndFocusMath.DEFAULT_RELATIVE_VOLUME,
    initialMidiSoundFontPath: String? = null,
    private val onPersistAudioSettings: ((allowConcurrentPlayback: Boolean, relativeVolume: Float) -> Unit)? = null,
    private val onPersistMidiSoundFontPath: ((String?) -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val initialClampedVolume = AudioVolumeAndFocusMath.clampRelativeVolume(initialRelativeVolume)
    private var lastNonZeroVolume: Float = if (initialClampedVolume > 0.01f) initialClampedVolume else 1.0f

    private val _state = MutableStateFlow(
        AudioPlayerUiState(
            relativeVolume = initialClampedVolume,
            allowConcurrentPlayback = initialAllowConcurrentPlayback,
            midiSoundFontPath = initialMidiSoundFontPath?.trim()?.takeIf { it.isNotEmpty() },
        ),
    )
    val state: StateFlow<AudioPlayerUiState> = _state.asStateFlow()

    private var exoPlayer: ExoPlayer? = null
    private var activeDataSourceFactory: VfsMediaDataSourceFactory? = null
    private var activeMidiSession: MidiPlaybackSession? = null
    private var midiLoadJob: Job? = null
    private var soundFontUpdateJob: Job? = null
    private var metadataJob: Job? = null
    private var tickerJob: Job? = null
    private var loadGeneration = 0
    private var disposed = false

    private var hasAudioFocus = false
    private var isDucked = false
    private var pausedByTransientFocus = false
    private var noisyReceiverRegistered = false

    private val systemAudioAttributes: AndroidAudioAttributes = AndroidAudioAttributes.Builder()
        .setUsage(AndroidAudioAttributes.USAGE_MEDIA)
        .setContentType(AndroidAudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val media3AudioAttributes: Media3AudioAttributes = Media3AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        scope.launch {
            if (disposed) return@launch
            if (!AudioVolumeAndFocusMath.shouldReactToSystemAudioFocusChange(_state.value.allowConcurrentPlayback)) {
                return@launch
            }
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pausedByTransientFocus = false
                    hasAudioFocus = false
                    isDucked = false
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
                    isDucked = true
                    applyEffectiveVolume()
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasAudioFocus = true
                    isDucked = false
                    applyEffectiveVolume()
                    if (pausedByTransientFocus && _state.value.isPrepared && !_state.value.isPlaying) {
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
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    _state.update {
                        it.copy(
                            isLoading = !it.isPrepared,
                            durationMs = dur,
                            positionMs = pos,
                        )
                    }
                }
                Player.STATE_READY -> {
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isPrepared = true,
                            durationMs = if (dur > 0L) dur else it.durationMs,
                            positionMs = pos,
                            errorMessage = null,
                        )
                    }
                    if (player.isPlaying) {
                        startTicker()
                    }
                }
                Player.STATE_ENDED -> {
                    stopTicker()
                    val finalDur = if (dur > 0L) dur else _state.value.durationMs
                    _state.update { it.copy(isPlaying = false, positionMs = finalDur, durationMs = finalDur) }
                    nextTrack(fromCompletion = true)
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
            for (group in tracks.groups) {
                if (group.type == C.TRACK_TYPE_AUDIO && group.length > 0) {
                    val fmt = group.getTrackFormat(0)
                    val sampleRate = fmt.sampleRate.takeIf { it > 0 }
                    val bitrate = fmt.bitrate.takeIf { it > 0 }
                    val mime = fmt.sampleMimeType?.takeIf { it.isNotBlank() }
                    _state.update { st ->
                        val base = st.metadata ?: AudioTrackMetadata(title = st.displayTitle)
                        st.copy(
                            metadata = base.copy(
                                sampleRateHz = base.sampleRateHz ?: sampleRate,
                                bitrateBps = base.bitrateBps ?: bitrate,
                                mimeType = base.mimeType ?: mime,
                            ),
                        )
                    }
                    break
                }
            }
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            if (disposed) return
            val exoTitle = mediaMetadata.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val exoArtist = mediaMetadata.artist?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val exoAlbum = mediaMetadata.albumTitle?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (exoTitle == null && exoArtist == null && exoAlbum == null) return
            _state.update { st ->
                val curEntry = st.currentEntry
                val fallback = curEntry?.let { AudioQueueLogic.displayTitleFallback(it.name) } ?: st.displayTitle
                val base = st.metadata ?: AudioTrackMetadata(title = fallback)
                st.copy(
                    metadata = base.copy(
                        title = if (base.title == fallback && exoTitle != null) exoTitle else base.title,
                        artist = base.artist ?: exoArtist,
                        album = base.album ?: exoAlbum,
                    ),
                )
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
                    isPrepared = false,
                    isPlaying = false,
                    errorMessage = "解码播放失败 (${error.errorCodeName}): $causeMsg",
                )
            }
        }
    }

    fun playTrack(
        entry: FsEntry,
        siblingEntries: List<FsEntry>,
        backend: AccessBackend,
        directoryPath: String,
        expandDialog: Boolean = true,
    ) {
        if (disposed) return
        val includeVideos = BuiltInFileRouter.isVideoFileName(entry.name)
        val (queue, initialIndex) = AudioQueueLogic.buildSiblingAudioQueue(
            target = entry,
            siblingEntries = siblingEntries,
            includeVideos = includeVideos,
        )
        if (queue.isEmpty() || initialIndex < 0) return

        // If user clicked the exact track already loaded, just expand & ensure playing
        val cur = _state.value
        if (cur.isActive &&
            cur.backend == backend &&
            cur.currentEntry?.path == entry.path &&
            cur.isPrepared &&
            cur.errorMessage == null
        ) {
            _state.update {
                it.copy(
                    queue = queue,
                    currentIndex = initialIndex,
                    sourceDirectoryPath = directoryPath,
                    isDialogExpanded = if (expandDialog) true else it.isDialogExpanded,
                )
            }
            if (!cur.isPlaying) {
                togglePlayPause()
            }
            return
        }

        _state.update {
            it.copy(
                isActive = true,
                isDialogExpanded = expandDialog,
                queue = queue,
                currentIndex = initialIndex,
                backend = backend,
                sourceDirectoryPath = directoryPath,
                errorMessage = null,
                statusNote = null,
            )
        }
        loadAndPlayIndex(initialIndex, autoPlay = true)
    }

    fun playQueueIndex(index: Int) {
        if (disposed) return
        val cur = _state.value
        if (index !in cur.queue.indices) return
        loadAndPlayIndex(index, autoPlay = true)
    }

    fun togglePlayPause() {
        if (disposed) return
        val cur = _state.value
        if (!cur.isActive) return
        if (cur.isLoading) return

        val midi = activeMidiSession
        if (midi != null) {
            if (!cur.isPrepared || cur.errorMessage != null) {
                if (cur.currentIndex in cur.queue.indices) {
                    loadAndPlayIndex(cur.currentIndex, autoPlay = true)
                }
                return
            }
            if (midi.isEnded) {
                midi.seekTo(0L)
                _state.update { it.copy(positionMs = 0L) }
                startPlaybackInternal(clearNote = true)
                return
            }
            if (cur.isPlaying || midi.isPlaying) {
                pausedByTransientFocus = false
                pauseInternal(statusNote = null)
            } else {
                startPlaybackInternal(clearNote = true)
            }
            return
        }

        val player = exoPlayer
        if (player == null || !cur.isPrepared || cur.errorMessage != null) {
            if (cur.currentIndex in cur.queue.indices) {
                loadAndPlayIndex(cur.currentIndex, autoPlay = true)
            }
            return
        }
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
            _state.update { it.copy(positionMs = 0L) }
            startPlaybackInternal(clearNote = true)
            return
        }
        if (cur.isPlaying || player.playWhenReady) {
            pausedByTransientFocus = false
            pauseInternal(statusNote = null)
        } else {
            startPlaybackInternal(clearNote = true)
        }
    }

    fun seekTo(targetMs: Long) {
        if (disposed) return
        val cur = _state.value
        if (!cur.isPrepared) return
        val clamped = if (cur.durationMs > 0L) targetMs.coerceIn(0L, cur.durationMs) else targetMs.coerceAtLeast(0L)
        val midi = activeMidiSession
        if (midi != null) {
            runCatching { midi.seekTo(clamped) }
            _state.update { it.copy(positionMs = clamped) }
            return
        }
        val player = exoPlayer ?: return
        runCatching { player.seekTo(clamped) }
        _state.update { it.copy(positionMs = clamped) }
    }

    fun seekRelative(deltaMs: Long) {
        val cur = _state.value
        if (!cur.isPrepared) return
        val basePos = activeMidiSession?.currentPositionMs
            ?: exoPlayer?.currentPosition?.coerceAtLeast(0L)
            ?: cur.positionMs
        seekTo(basePos + deltaMs)
    }

    fun nextTrack(fromCompletion: Boolean = false) {
        if (disposed) return
        val cur = _state.value
        if (cur.queue.isEmpty()) return
        val nextIdx = AudioQueueLogic.resolveNextIndex(
            currentIndex = cur.currentIndex,
            queueSize = cur.queue.size,
            repeatMode = cur.repeatMode,
            fromCompletion = fromCompletion,
        )
        if (nextIdx !in cur.queue.indices) return
        if (fromCompletion && cur.repeatMode == AudioRepeatMode.SINGLE_LOOP && cur.isPrepared) {
            seekTo(0L)
            startPlaybackInternal(clearNote = true)
        } else {
            loadAndPlayIndex(nextIdx, autoPlay = true)
        }
    }

    fun previousTrack() {
        if (disposed) return
        val cur = _state.value
        if (cur.queue.isEmpty()) return
        val action = AudioQueueLogic.resolvePreviousAction(
            currentIndex = cur.currentIndex,
            queueSize = cur.queue.size,
            currentPositionMs = cur.positionMs,
            repeatMode = cur.repeatMode,
        )
        when (action) {
            PreviousTrackAction.RestartCurrent -> {
                if (cur.isPrepared) {
                    seekTo(0L)
                    if (!cur.isPlaying) startPlaybackInternal(clearNote = true)
                }
            }
            is PreviousTrackAction.SwitchTo -> {
                loadAndPlayIndex(action.index, autoPlay = true)
            }
        }
    }

    fun cycleRepeatMode() {
        _state.update { it.copy(repeatMode = it.repeatMode.next()) }
    }

    fun cyclePlaybackSpeed() {
        val nextSpeed = AudioPlaybackSpeed.nextSpeed(_state.value.playbackSpeed)
        setPlaybackSpeed(nextSpeed)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.5f)
        val midi = activeMidiSession
        if (midi != null) {
            val applied = midi.setPlaybackSpeed(clamped)
            if (!applied && kotlin.math.abs(clamped - 1.0f) > 0.01f) {
                _state.update {
                    it.copy(
                        playbackSpeed = 1.0f,
                        statusNote = "系统 Sonivox MIDI 引擎不支持倍速，配置 .sf2 音色库后支持无变调倍速",
                    )
                }
                return
            }
            _state.update { it.copy(playbackSpeed = clamped) }
            return
        }
        _state.update { it.copy(playbackSpeed = clamped) }
        exoPlayer?.playbackParameters = PlaybackParameters(clamped)
    }

    /**
     * Validates and applies a custom local `.sf2` SoundFont (or `null` to restore built-in
     * Android Sonivox GM wavetable). If a MIDI track is currently loaded, reloads seamlessly
     * at the current playback position.
     */
    fun setMidiSoundFontPath(
        path: String?,
        persist: Boolean = true,
        onResult: ((ok: Boolean, message: String) -> Unit)? = null,
    ) {
        if (disposed) return
        val normalized = path?.trim()?.takeIf { it.isNotEmpty() }
        soundFontUpdateJob?.cancel()

        if (normalized == null) {
            NativeMidiSynth.clearSoundFontCache()
            val cur = _state.value
            val wasMidiActive = cur.isActive && cur.isCurrentTrackMidi && cur.currentIndex in cur.queue.indices
            val resumePos = activeMidiSession?.currentPositionMs ?: cur.positionMs
            val wasPlaying = cur.isPlaying
            _state.update {
                it.copy(
                    midiSoundFontPath = null,
                    statusNote = "已切换为系统默认 Sonivox GM 音色",
                )
            }
            if (persist) {
                onPersistMidiSoundFontPath?.invoke(null)
            }
            if (wasMidiActive) {
                loadAndPlayIndex(cur.currentIndex, autoPlay = wasPlaying, resumePositionMs = resumePos)
            }
            onResult?.invoke(true, "已恢复系统默认 Sonivox GM 音色")
            return
        }

        soundFontUpdateJob = scope.launch {
            val (presets, errMsg) = withContext(Dispatchers.IO) {
                val f = File(normalized)
                if (!f.isFile || !f.canRead()) {
                    0 to "找不到或无法读取音色库文件: $normalized"
                } else if (!BuiltInFileRouter.isSoundFontFileName(f.name)) {
                    0 to "请选择 .sf2 格式的 SoundFont 2 音色库文件"
                } else if (!NativeMidiSynth.isNativeLoaded) {
                    0 to "原生 MIDI 合成库未加载，无法使用自定义 .sf2"
                } else {
                    val count = NativeMidiSynth.validateSoundFont(normalized)
                    if (count > 0) {
                        count to null
                    } else {
                        0 to "无效或损坏的 .sf2 音色库文件: ${f.name}"
                    }
                }
            }
            if (disposed) return@launch
            if (presets <= 0 || errMsg != null) {
                val msg = errMsg ?: "无法加载 .sf2 音色库"
                _state.update { it.copy(statusNote = msg) }
                onResult?.invoke(false, msg)
                return@launch
            }

            val sf2Name = File(normalized).name
            val successMsg = "已启用音色库 $sf2Name（$presets 个音色）"
            val cur = _state.value
            val wasMidiActive = cur.isActive && cur.isCurrentTrackMidi && cur.currentIndex in cur.queue.indices
            val resumePos = activeMidiSession?.currentPositionMs ?: cur.positionMs
            val wasPlaying = cur.isPlaying

            _state.update {
                it.copy(
                    midiSoundFontPath = normalized,
                    statusNote = successMsg,
                )
            }
            if (persist) {
                onPersistMidiSoundFontPath?.invoke(normalized)
            }
            if (wasMidiActive) {
                loadAndPlayIndex(cur.currentIndex, autoPlay = wasPlaying, resumePositionMs = resumePos)
            }
            onResult?.invoke(true, successMsg)
        }
    }

    /**
     * Synchronizes an external settings update (e.g., from Settings dialog) without re-persisting.
     */
    fun syncExternalMidiSoundFontPath(path: String?) {
        if (disposed) return
        val normalized = path?.trim()?.takeIf { it.isNotEmpty() }
        if (_state.value.midiSoundFontPath == normalized) return
        setMidiSoundFontPath(normalized, persist = false)
    }

    /**
     * Adjusts independent relative playback volume (`0.0f..1.0f`, default `1.0f = 100%`)
     * without touching system media volume. Pass [persist] = true on drag-end / discrete clicks.
     */
    fun setRelativeVolume(volume: Float, persist: Boolean = false) {
        val clamped = AudioVolumeAndFocusMath.clampRelativeVolume(volume)
        if (clamped > 0.005f) {
            lastNonZeroVolume = clamped
        }
        _state.update {
            it.copy(
                relativeVolume = clamped,
                isMuted = if (clamped > 0.005f) false else it.isMuted,
            )
        }
        applyEffectiveVolume()
        if (persist) {
            persistCurrentSettings()
        }
    }

    fun commitRelativeVolume() {
        persistCurrentSettings()
    }

    fun toggleMute() {
        _state.update { st ->
            val currentlySilent = st.isMuted || st.relativeVolume <= 0.001f
            if (currentlySilent) {
                val restored = if (st.relativeVolume <= 0.001f) lastNonZeroVolume else st.relativeVolume
                st.copy(relativeVolume = restored, isMuted = false)
            } else {
                st.copy(isMuted = true)
            }
        }
        applyEffectiveVolume()
        persistCurrentSettings()
    }

    fun adjustRelativeVolume(delta: Float) {
        val cur = _state.value
        val base = if (cur.isMuted && delta > 0f) 0f else cur.relativeVolume
        val nextVol = AudioVolumeAndFocusMath.clampRelativeVolume(base + delta)
        if (nextVol > 0.005f) {
            lastNonZeroVolume = nextVol
        }
        _state.update {
            it.copy(
                relativeVolume = nextVol,
                isMuted = nextVol <= 0.001f,
                statusNote = if (nextVol <= 0.001f) "已静音 (0%)" else "相对音量 ${(nextVol * 100f).roundToInt()}%",
            )
        }
        applyEffectiveVolume()
        persistCurrentSettings()
    }

    /**
     * Toggles concurrent audio playback ("允许与其他应用同时播放").
     * When enabled, abandons system AudioFocus and ignores external focus losses so playback
     * mixes seamlessly alongside other apps.
     */
    fun setAllowConcurrentPlayback(allow: Boolean) {
        if (disposed) return
        val prev = _state.value.allowConcurrentPlayback
        if (prev == allow) return

        if (allow) {
            isDucked = false
            pausedByTransientFocus = false
            abandonAudioFocus()
            _state.update {
                it.copy(
                    allowConcurrentPlayback = true,
                    statusNote = "已开启混音：可与其他应用同时播放",
                )
            }
            applyEffectiveVolume()
        } else {
            _state.update {
                it.copy(
                    allowConcurrentPlayback = false,
                    statusNote = "已恢复独占音频焦点",
                )
            }
            if (_state.value.isPlaying) {
                val granted = requestAudioFocus()
                if (!granted) {
                    pauseInternal(statusNote = "无法获取系统音频焦点，已暂停")
                }
            }
        }
        persistCurrentSettings()
    }

    fun minimize() {
        if (_state.value.isActive) {
            _state.update { it.copy(isDialogExpanded = false) }
        }
    }

    fun expand() {
        if (_state.value.isActive) {
            _state.update { it.copy(isDialogExpanded = true) }
        }
    }

    fun clearStatusNote() {
        _state.update { it.copy(statusNote = null) }
    }

    /**
     * Pauses in-app music playback when another in-app media player (e.g., BuiltInVideoController)
     * starts playing, unless the user explicitly enabled concurrent audio mixing.
     */
    fun pauseForInAppMedia(reason: String = "已为内置视频播放暂停音乐") {
        if (disposed) return
        if (_state.value.allowConcurrentPlayback) return
        pausedByTransientFocus = false
        if (_state.value.isPlaying) {
            pauseInternal(statusNote = reason)
        }
        abandonAudioFocus()
    }

    fun stopAndRelease() {
        loadGeneration++
        midiLoadJob?.cancel()
        midiLoadJob = null
        soundFontUpdateJob?.cancel()
        soundFontUpdateJob = null
        metadataJob?.cancel()
        metadataJob = null
        stopTicker()
        unregisterNoisyReceiver()
        abandonAudioFocus()
        pausedByTransientFocus = false
        isDucked = false
        releasePlayerResources()
        cleanLegacyAudioCache()
        SystemSonivoxMidiSession.cleanTempCache(appContext)
        NativeMidiSynth.clearSoundFontCache()
        val cur = _state.value
        _state.value = AudioPlayerUiState(
            repeatMode = cur.repeatMode,
            playbackSpeed = cur.playbackSpeed,
            relativeVolume = cur.relativeVolume,
            isMuted = cur.isMuted,
            allowConcurrentPlayback = cur.allowConcurrentPlayback,
            midiSoundFontPath = cur.midiSoundFontPath,
        )
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        stopAndRelease()
        scope.cancel()
    }

    private fun persistCurrentSettings() {
        val st = _state.value
        onPersistAudioSettings?.invoke(st.allowConcurrentPlayback, st.relativeVolume)
    }

    private fun ensurePlayer(): ExoPlayer {
        exoPlayer?.let { return it }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 4_000,
                /* maxBufferMs = */ 24_000,
                /* bufferForPlaybackMs = */ 800,
                /* bufferForPlaybackAfterRebufferMs = */ 1_600,
            )
            .build()
        val created = ExoPlayer.Builder(appContext)
            .setLoadControl(loadControl)
            .build()
        // Audio-only decoding: explicitly disable video & subtitle tracks so even 4K videos play with minimal overhead
        created.trackSelectionParameters = created.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        created.setAudioAttributes(media3AudioAttributes, /* handleAudioFocus = */ false)
        created.setHandleAudioBecomingNoisy(false)
        created.addListener(playerListener)
        exoPlayer = created
        return created
    }

    private fun loadAndPlayIndex(index: Int, autoPlay: Boolean, resumePositionMs: Long = 0L) {
        val cur = _state.value
        val entry = cur.queue.getOrNull(index) ?: return
        val backend = cur.backend
        val gen = ++loadGeneration
        midiLoadJob?.cancel()
        midiLoadJob = null
        metadataJob?.cancel()
        metadataJob = null
        stopTicker()
        pausedByTransientFocus = false
        isDucked = false

        releaseActiveMidiSession()

        if (BuiltInFileRouter.isMidiFileName(entry.name)) {
            runCatching { exoPlayer?.stop() }
            val prevFactory = activeDataSourceFactory
            activeDataSourceFactory = null
            runCatching { prevFactory?.close() }
            loadMidiTrack(
                index = index,
                entry = entry,
                backend = backend,
                gen = gen,
                autoPlay = autoPlay,
                resumePositionMs = resumePositionMs,
            )
            return
        }

        // Support extensionless or renamed MIDI files by sniffing header magic bytes
        if (!BuiltInFileRouter.isAudioFileName(entry.name) && !BuiltInFileRouter.isVideoFileName(entry.name)) {
            runCatching { exoPlayer?.stop() }
            val prevFactory = activeDataSourceFactory
            activeDataSourceFactory = null
            runCatching { prevFactory?.close() }
            _state.update {
                it.copy(
                    isActive = true,
                    currentIndex = index,
                    metadata = AudioTrackMetadata(title = AudioQueueLogic.displayTitleFallback(entry.name)),
                    isLoading = true,
                    isPrepared = false,
                    isPlaying = false,
                    errorMessage = null,
                )
            }
            midiLoadJob = scope.launch {
                val isMidiByContent = withContext(Dispatchers.IO) {
                    runCatching {
                        val header = FileContentInspector.readHeaderBytes(entry.path, resolveOps(backend), 64)
                        FileContentInspector.isMidiMagic(header)
                    }.getOrDefault(false)
                }
                if (disposed || gen != loadGeneration) return@launch
                if (isMidiByContent) {
                    loadMidiTrack(
                        index = index,
                        entry = entry,
                        backend = backend,
                        gen = gen,
                        autoPlay = autoPlay,
                        resumePositionMs = resumePositionMs,
                    )
                } else {
                    loadExoTrack(
                        index = index,
                        entry = entry,
                        backend = backend,
                        gen = gen,
                        autoPlay = autoPlay,
                        resumePositionMs = resumePositionMs,
                    )
                }
            }
            return
        }

        loadExoTrack(
            index = index,
            entry = entry,
            backend = backend,
            gen = gen,
            autoPlay = autoPlay,
            resumePositionMs = resumePositionMs,
        )
    }

    private fun loadExoTrack(
        index: Int,
        entry: FsEntry,
        backend: AccessBackend,
        gen: Int,
        autoPlay: Boolean,
        resumePositionMs: Long,
    ) {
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
                metadata = AudioTrackMetadata(title = AudioQueueLogic.displayTitleFallback(entry.name)),
                albumArt = null,
                isLoading = true,
                isPrepared = false,
                isPlaying = false,
                positionMs = 0L,
                durationMs = 0L,
                isStreamingRemote = factory.isRemoteRandomAccess,
                activeMidiEngineBadge = null,
                activeMidiEngineDetail = null,
                activeMidiSupportsSpeed = true,
                errorMessage = null,
                statusNote = null,
            )
        }

        if (disposed || gen != loadGeneration) {
            factory.close()
            return
        }

        // Launch metadata + cover art / video frame extraction concurrently on Dispatchers.IO
        metadataJob = scope.launch {
            val (meta, art) = withContext(Dispatchers.IO) {
                extractMetadataAndArt(entry, backend)
            }
            if (isActive && !disposed && gen == loadGeneration) {
                _state.update { st ->
                    val existing = st.metadata
                    val merged = meta.copy(
                        bitrateBps = meta.bitrateBps ?: existing?.bitrateBps,
                        sampleRateHz = meta.sampleRateHz ?: existing?.sampleRateHz,
                        mimeType = meta.mimeType ?: existing?.mimeType,
                    )
                    st.copy(
                        metadata = merged,
                        albumArt = art,
                        durationMs = if (st.durationMs > 0L) st.durationMs else meta.durationMs,
                    )
                }
            }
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

        if (autoPlay) {
            val needFocus = AudioVolumeAndFocusMath.shouldRequestSystemAudioFocus(_state.value.allowConcurrentPlayback)
            val focusOk = if (needFocus) requestAudioFocus() else true
            if (focusOk) {
                registerNoisyReceiver()
                player.playWhenReady = true
            } else {
                player.playWhenReady = false
                _state.update { it.copy(statusNote = "无法获取系统音频焦点（可能正在通话），已保持暂停") }
            }
        } else {
            player.playWhenReady = false
        }
        player.prepare()
    }

    private fun loadMidiTrack(
        index: Int,
        entry: FsEntry,
        backend: AccessBackend,
        gen: Int,
        autoPlay: Boolean,
        resumePositionMs: Long,
    ) {
        val fallbackTitle = AudioQueueLogic.displayTitleFallback(entry.name)
        val sf2Path = _state.value.midiSoundFontPath
        val desiredSpeed = _state.value.playbackSpeed
        val effectiveVolume = computeCurrentEffectiveVolume()

        _state.update {
            it.copy(
                isActive = true,
                currentIndex = index,
                metadata = AudioTrackMetadata(title = fallbackTitle, mimeType = "audio/midi"),
                albumArt = null,
                isLoading = true,
                isPrepared = false,
                isPlaying = false,
                positionMs = resumePositionMs.coerceAtLeast(0L),
                durationMs = 0L,
                isStreamingRemote = backend.isRemote,
                activeMidiEngineBadge = if (sf2Path != null) "MIDI · SF2" else "MIDI · 系统音色",
                activeMidiEngineDetail = if (sf2Path != null) File(sf2Path).name else "内置 Sonivox GM 波表",
                activeMidiSupportsSpeed = sf2Path != null,
                errorMessage = null,
            )
        }

        midiLoadJob = scope.launch {
            data class MidiPrepareResult(
                val session: MidiPlaybackSession?,
                val smfMeta: SmfMetadata?,
                val fallbackNote: String?,
                val error: String?,
            )

            val result = withContext(Dispatchers.IO) {
                try {
                    val rawBytes = readMidiBytes(entry, backend)
                    val smfMeta = SmfMetadataParser.parse(rawBytes)
                    val smfBytes = SmfMetadataParser.extractSmfBytes(rawBytes) ?: rawBytes

                    val onMidiCompleted: () -> Unit = {
                        scope.launch {
                            if (disposed || gen != loadGeneration) return@launch
                            stopTicker()
                            val finalDur = activeMidiSession?.durationMs?.takeIf { it > 0L } ?: _state.value.durationMs
                            _state.update {
                                it.copy(
                                    isPlaying = false,
                                    positionMs = finalDur,
                                    durationMs = finalDur,
                                )
                            }
                            nextTrack(fromCompletion = true)
                        }
                    }
                    val onMidiError: (String) -> Unit = { msg ->
                        scope.launch {
                            if (disposed || gen != loadGeneration) return@launch
                            stopTicker()
                            unregisterNoisyReceiver()
                            _state.update {
                                it.copy(
                                    isLoading = false,
                                    isPrepared = false,
                                    isPlaying = false,
                                    errorMessage = msg,
                                )
                            }
                        }
                    }

                    var fallbackNote: String? = null
                    var createdSession: MidiPlaybackSession? = null

                    if (!sf2Path.isNullOrBlank()) {
                        try {
                            createdSession = TinySoundFontMidiSession.create(
                                sf2Path = sf2Path,
                                smfBytes = smfBytes,
                                parsedDurationMs = smfMeta.durationMs,
                                audioAttributes = systemAudioAttributes,
                                initialVolume = effectiveVolume,
                                initialSpeed = desiredSpeed,
                                onCompletion = onMidiCompleted,
                            )
                        } catch (sf2Err: Throwable) {
                            fallbackNote = "自定义 .sf2 不可用，已回退至系统 Sonivox 音色: ${sf2Err.message ?: sf2Err.javaClass.simpleName}"
                        }
                    }

                    if (createdSession == null) {
                        val localDirect = if (
                            backend == AccessBackend.ORDINARY &&
                            !PathFormat.isRemotePath(entry.path) &&
                            !smfMeta.isRiffWrapped
                        ) {
                            File(entry.path)
                        } else {
                            null
                        }
                        createdSession = SystemSonivoxMidiSession.create(
                            context = appContext,
                            smfBytes = smfBytes,
                            localDirectFile = localDirect,
                            parsedDurationMs = smfMeta.durationMs,
                            audioAttributes = systemAudioAttributes,
                            initialVolume = effectiveVolume,
                            onCompletion = onMidiCompleted,
                            onError = onMidiError,
                        )
                    }

                    if (resumePositionMs > 0L) {
                        createdSession.seekTo(resumePositionMs)
                    }
                    MidiPrepareResult(
                        session = createdSession,
                        smfMeta = smfMeta,
                        fallbackNote = fallbackNote,
                        error = null,
                    )
                } catch (err: Throwable) {
                    MidiPrepareResult(
                        session = null,
                        smfMeta = null,
                        fallbackNote = null,
                        error = "MIDI 播放失败: ${err.message ?: err.javaClass.simpleName}",
                    )
                }
            }

            if (disposed || gen != loadGeneration) {
                result.session?.release()
                return@launch
            }

            val session = result.session
            if (session == null || result.error != null) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        isPrepared = false,
                        isPlaying = false,
                        errorMessage = result.error ?: "无法加载 MIDI 音轨",
                    )
                }
                return@launch
            }

            activeMidiSession = session
            val smfMeta = result.smfMeta
            val durationMs = session.durationMs.coerceAtLeast(smfMeta?.durationMs ?: 0L)
            val clampedResume = if (durationMs > 0L) {
                resumePositionMs.coerceIn(0L, durationMs)
            } else {
                resumePositionMs.coerceAtLeast(0L)
            }
            val effectiveSpeed = if (session.supportsPlaybackSpeed) desiredSpeed else 1.0f
            val subtitleArtist = smfMeta?.copyright?.takeIf { it.isNotBlank() }
                ?: smfMeta?.instrumentNames?.take(3)?.joinToString(" / ")?.takeIf { it.isNotBlank() }

            val metadata = AudioTrackMetadata(
                title = smfMeta?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
                artist = subtitleArtist,
                album = null,
                durationMs = durationMs,
                sampleRateHz = if (session.engineKind == MidiSynthEngineKind.TINY_SOUNDFONT) {
                    TinySoundFontMidiSession.SAMPLE_RATE_HZ
                } else {
                    null
                },
                mimeType = "audio/midi",
                midiFormat = smfMeta?.format?.takeIf { smfMeta.isValidSmf },
                midiTrackCount = smfMeta?.trackCount?.takeIf { it > 0 },
                midiBpm = smfMeta?.initialBpm,
                midiNoteCount = smfMeta?.noteCount?.takeIf { it > 0 },
                midiTechSummary = smfMeta?.formatTechSummary() ?: "MIDI",
            )

            _state.update {
                it.copy(
                    metadata = metadata,
                    isLoading = false,
                    isPrepared = true,
                    isPlaying = false,
                    durationMs = durationMs,
                    positionMs = clampedResume,
                    playbackSpeed = effectiveSpeed,
                    activeMidiEngineBadge = session.engineBadgeLabel,
                    activeMidiEngineDetail = session.engineDetailLabel,
                    activeMidiSupportsSpeed = session.supportsPlaybackSpeed,
                    errorMessage = null,
                    statusNote = result.fallbackNote ?: it.statusNote,
                )
            }

            if (autoPlay) {
                startPlaybackInternal(clearNote = result.fallbackNote == null)
            }
        }
    }

    @Throws(IOException::class)
    private fun readMidiBytes(entry: FsEntry, backend: AccessBackend): ByteArray {
        val stream = when {
            backend == AccessBackend.ORDINARY && !PathFormat.isRemotePath(entry.path) -> {
                val file = File(entry.path)
                if (!file.isFile || !file.canRead()) {
                    throw IOException("无法读取本地 MIDI 文件: ${entry.path}")
                }
                if (file.length() > MAX_MIDI_FILE_BYTES) {
                    throw IOException("MIDI 文件超过 16 MiB 安全读取上限")
                }
                FileInputStream(file)
            }
            backend.isPrivileged -> {
                val pfd = privilegedManager?.serviceFor(backend)?.openFileRead(entry.path)
                    ?: throw IOException("${backend.displayLabel} 未连接或无法打开 MIDI 文件")
                ParcelFileDescriptor.AutoCloseInputStream(pfd)
            }
            else -> {
                resolveOps(backend).openInputStream(entry.path)
            }
        }

        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n.toLong()
                if (total > MAX_MIDI_FILE_BYTES) {
                    throw IOException("MIDI 文件超过 16 MiB 安全读取上限")
                }
                out.write(buf, 0, n)
            }
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) {
                throw IOException("MIDI 文件为空")
            }
            return bytes
        }
    }

    private fun startPlaybackInternal(clearNote: Boolean) {
        val midi = activeMidiSession
        if (midi != null) {
            if (!_state.value.isPrepared) return
            val needFocus = AudioVolumeAndFocusMath.shouldRequestSystemAudioFocus(_state.value.allowConcurrentPlayback)
            if (needFocus && !requestAudioFocus()) {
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
            midi.setPlaybackSpeed(_state.value.playbackSpeed)
            midi.play()
            _state.update {
                it.copy(
                    isPlaying = true,
                    statusNote = if (clearNote) null else it.statusNote,
                    errorMessage = null,
                )
            }
            startTicker()
            return
        }

        val player = exoPlayer ?: return
        if (!_state.value.isPrepared && player.playbackState != Player.STATE_READY) return

        val needFocus = AudioVolumeAndFocusMath.shouldRequestSystemAudioFocus(_state.value.allowConcurrentPlayback)
        if (needFocus && !requestAudioFocus()) {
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
        _state.update {
            it.copy(
                isPlaying = true,
                statusNote = if (clearNote) null else it.statusNote,
                errorMessage = null,
            )
        }
        startTicker()
    }

    private fun pauseInternal(statusNote: String?) {
        val midi = activeMidiSession
        if (midi != null) {
            midi.pause()
            stopTicker()
            unregisterNoisyReceiver()
            _state.update {
                it.copy(
                    isPlaying = false,
                    positionMs = midi.currentPositionMs.coerceAtLeast(0L),
                    statusNote = statusNote ?: it.statusNote,
                )
            }
            return
        }

        exoPlayer?.playWhenReady = false
        stopTicker()
        unregisterNoisyReceiver()
        _state.update {
            it.copy(
                isPlaying = false,
                positionMs = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: it.positionMs,
                statusNote = statusNote ?: it.statusNote,
            )
        }
    }

    private fun computeCurrentEffectiveVolume(): Float {
        val st = _state.value
        return AudioVolumeAndFocusMath.computeEffectiveVolume(
            relativeVolume = st.relativeVolume,
            isMuted = st.isMuted,
            isDucked = isDucked && !st.allowConcurrentPlayback,
        )
    }

    private fun applyEffectiveVolume() {
        val effective = computeCurrentEffectiveVolume()
        runCatching { activeMidiSession?.setVolume(effective) }
        runCatching { exoPlayer?.volume = effective }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive && !disposed) {
                val midi = activeMidiSession
                if (midi != null && _state.value.isPrepared && _state.value.isPlaying) {
                    val pos = runCatching { midi.currentPositionMs.coerceAtLeast(0L) }.getOrNull()
                    if (pos != null) {
                        val dur = midi.durationMs.takeIf { it > 0L } ?: _state.value.durationMs
                        _state.update { st ->
                            st.copy(
                                positionMs = if (dur > 0L) pos.coerceAtMost(dur) else pos,
                                durationMs = dur.coerceAtLeast(0L),
                            )
                        }
                    }
                    delay(TICK_INTERVAL_MS)
                    continue
                }

                val player = exoPlayer
                if (player != null && _state.value.isPrepared && _state.value.isPlaying) {
                    val pos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrNull()
                    if (pos != null) {
                        val playerDur = runCatching {
                            player.duration.takeIf { it != C.TIME_UNSET && it >= 0L }
                        }.getOrNull()
                        _state.update { st ->
                            val dur = playerDur ?: st.durationMs
                            st.copy(
                                positionMs = if (dur > 0L) pos.coerceAtMost(dur) else pos,
                                durationMs = dur.coerceAtLeast(0L),
                            )
                        }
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

    private fun releaseActiveMidiSession() {
        val midi = activeMidiSession
        activeMidiSession = null
        runCatching { midi?.release() }
    }

    private fun releasePlayerResources() {
        releaseActiveMidiSession()
        val player = exoPlayer
        exoPlayer = null
        if (player != null) {
            runCatching { player.removeListener(playerListener) }
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        val factory = activeDataSourceFactory
        activeDataSourceFactory = null
        runCatching { factory?.close() }
    }

    private fun extractMetadataAndArt(
        entry: FsEntry,
        backend: AccessBackend,
    ): Pair<AudioTrackMetadata, ImageBitmap?> {
        val fallbackTitle = AudioQueueLogic.displayTitleFallback(entry.name)
        val isVideoFile = BuiltInFileRouter.isVideoFileName(entry.name)
        val retriever = MediaMetadataRetriever()
        var metaPfd: ParcelFileDescriptor? = null
        var extractedMeta = AudioTrackMetadata(title = fallbackTitle)
        var art: ImageBitmap? = null
        try {
            val attached = when {
                backend == AccessBackend.ORDINARY && !PathFormat.isRemotePath(entry.path) -> {
                    val f = File(entry.path)
                    if (f.isFile && f.canRead()) {
                        retriever.setDataSource(entry.path)
                        true
                    } else {
                        false
                    }
                }
                backend.isPrivileged -> {
                    val openedPfd = privilegedManager?.serviceFor(backend)?.openFileRead(entry.path)
                    metaPfd = openedPfd
                    if (openedPfd != null) {
                        retriever.setDataSource(openedPfd.fileDescriptor)
                        true
                    } else {
                        false
                    }
                }
                backend == AccessBackend.SMB ||
                    backend == AccessBackend.SFTP ||
                    entry.path.startsWith("smb://", ignoreCase = true) ||
                    entry.path.startsWith("sftp://", ignoreCase = true) -> {
                    val rm = remoteManager ?: RemoteConnectionManager.getShared(appContext)
                    val openedPfd = RemoteStreamProvider.openProxyDescriptor(appContext, entry.path, rm)
                    metaPfd = openedPfd
                    retriever.setDataSource(openedPfd.fileDescriptor)
                    true
                }
                else -> false
            }
            if (attached) {
                val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackTitle
                val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.trim()?.takeIf { it.isNotEmpty() }
                val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.trim()?.takeIf { it.isNotEmpty() }
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    ?.toIntOrNull()?.takeIf { it > 0 }
                val sampleRateHz = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                    ?.toIntOrNull()?.takeIf { it > 0 }
                val mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                    ?.trim()?.takeIf { it.isNotEmpty() }

                art = retriever.embeddedPicture?.let { bytes ->
                    decodeDownsampledCoverArt(bytes, MAX_COVER_ART_PX)
                }

                extractedMeta = AudioTrackMetadata(
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    bitrateBps = bitrateBps,
                    sampleRateHz = sampleRateHz,
                    mimeType = mimeType,
                )
            }
        } catch (_: Throwable) {
            // Keep graceful fallback metadata; ExoPlayer tracks/metadata listener will still enrich details
        } finally {
            runCatching { retriever.release() }
            runCatching { metaPfd?.close() }
        }

        // For video files opened in audio-only mode without embedded artwork, extract a crisp cover frame
        if (art == null && isVideoFile) {
            val frame = runCatching {
                VideoMetadataProbe.extractCoverFrame(
                    context = appContext,
                    path = entry.path,
                    backend = backend,
                    targetMaxWidthPx = MAX_COVER_ART_PX,
                    targetMaxHeightPx = MAX_COVER_ART_PX,
                    privilegedManager = privilegedManager,
                    remoteManager = remoteManager,
                )
            }.getOrNull()
            if (frame != null) {
                art = frame.asImageBitmap()
            }
        }

        return extractedMeta to art
    }

    private fun decodeDownsampledCoverArt(bytes: ByteArray, maxDimPx: Int): ImageBitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return null
            var sample = 1
            while ((srcW / sample) > maxDimPx * 2 || (srcH / sample) > maxDimPx * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
        }.getOrNull()
    }

    private fun cleanLegacyAudioCache() {
        val cacheDir = File(appContext.cacheDir, LEGACY_REMOTE_AUDIO_CACHE_DIR)
        if (cacheDir.isDirectory) {
            cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    companion object {
        private const val TICK_INTERVAL_MS = 250L
        private const val MAX_COVER_ART_PX = 320
        private const val MAX_MIDI_FILE_BYTES = 16L * 1024L * 1024L
        private const val LEGACY_REMOTE_AUDIO_CACHE_DIR = "fts_audio_cache"
    }
}
