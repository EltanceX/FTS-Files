package io.github.eltancex.ftsfilemanager.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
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
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Zero-dependency in-app audio playback controller powered by Android native [MediaPlayer],
 * [MediaMetadataRetriever], and [AudioManager].
 *
 * - Supports Ordinary paths directly, Root/Shizuku paths via zero-copy [ParcelFileDescriptor]
 *   (never leaking privileged URIs to external apps), and SMB/SFTP/FTP/FTPS via a bounded
 *   app-private temporary cache (`cacheDir/fts_audio_cache`, capped at 100 MiB and cleaned on switch/stop).
 * - Survives directory & tab navigation when minimized to the bottom mini-bar.
 * - Handles AudioFocus loss/ducking/gain and `ACTION_AUDIO_BECOMING_NOISY` headset unplug.
 */
class BuiltInAudioController(
    context: Context,
    private val privilegedManager: PrivilegedBackendManager?,
    private val resolveOps: (AccessBackend) -> PosixOpsAdapter,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(AudioPlayerUiState())
    val state: StateFlow<AudioPlayerUiState> = _state.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var activePfd: ParcelFileDescriptor? = null
    private var activeRemoteTempFile: File? = null
    private var loadJob: Job? = null
    private var tickerJob: Job? = null
    private var loadGeneration = 0
    private var disposed = false

    private var hasAudioFocus = false
    private var pausedByTransientFocus = false
    private var noisyReceiverRegistered = false

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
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
                    runCatching { mediaPlayer?.setVolume(DUCK_VOLUME, DUCK_VOLUME) }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasAudioFocus = true
                    runCatching { mediaPlayer?.setVolume(1.0f, 1.0f) }
                    if (pausedByTransientFocus && _state.value.isPrepared && !_state.value.isPlaying) {
                        pausedByTransientFocus = false
                        startPlaybackInternal(clearNote = true)
                    }
                }
            }
        }
    }

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(audioAttributes)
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

    fun playTrack(
        entry: FsEntry,
        siblingEntries: List<FsEntry>,
        backend: AccessBackend,
        directoryPath: String,
        expandDialog: Boolean = true,
    ) {
        if (disposed) return
        val (queue, initialIndex) = AudioQueueLogic.buildSiblingAudioQueue(entry, siblingEntries)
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
        if (!cur.isPrepared) {
            if (cur.currentIndex in cur.queue.indices) {
                loadAndPlayIndex(cur.currentIndex, autoPlay = true)
            }
            return
        }
        if (cur.isPlaying) {
            pausedByTransientFocus = false
            pauseInternal(statusNote = null)
        } else {
            startPlaybackInternal(clearNote = true)
        }
    }

    fun seekTo(targetMs: Long) {
        if (disposed) return
        val cur = _state.value
        val mp = mediaPlayer ?: return
        if (!cur.isPrepared) return
        val clamped = targetMs.coerceIn(0L, cur.durationMs.coerceAtLeast(0L))
        runCatching { mp.seekTo(clamped.toInt()) }
        _state.update { it.copy(positionMs = clamped) }
    }

    fun seekRelative(deltaMs: Long) {
        val cur = _state.value
        if (!cur.isPrepared) return
        seekTo(cur.positionMs + deltaMs)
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
        _state.update { it.copy(playbackSpeed = clamped) }
        val mp = mediaPlayer
        if (mp != null && _state.value.isPrepared && _state.value.isPlaying) {
            applySpeedSafely(mp, clamped)
        }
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
     * takes over audio focus, while keeping the music queue & mini-bar position intact.
     */
    fun pauseForInAppMedia(reason: String = "已为内置视频播放暂停音乐") {
        if (disposed) return
        pausedByTransientFocus = false
        if (_state.value.isPlaying) {
            pauseInternal(statusNote = reason)
        }
        abandonAudioFocus()
    }

    fun stopAndRelease() {
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
        stopTicker()
        unregisterNoisyReceiver()
        abandonAudioFocus()
        pausedByTransientFocus = false
        releaseMediaPlayerResources()
        cleanAllRemoteAudioCache()
        _state.value = AudioPlayerUiState(
            repeatMode = _state.value.repeatMode,
            playbackSpeed = _state.value.playbackSpeed,
        )
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        stopAndRelease()
        scope.cancel()
    }

    private fun loadAndPlayIndex(index: Int, autoPlay: Boolean) {
        val cur = _state.value
        val entry = cur.queue.getOrNull(index) ?: return
        val backend = cur.backend
        val gen = ++loadGeneration
        loadJob?.cancel()
        stopTicker()
        pausedByTransientFocus = false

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
                errorMessage = null,
                statusNote = null,
            )
        }

        releaseMediaPlayerResources()

        loadJob = scope.launch {
            val preparedSource = withContext(Dispatchers.IO) {
                runCatching { resolvePlaybackSource(entry, backend, gen) }
            }
            if (!isActive || disposed || gen != loadGeneration) {
                preparedSource.getOrNull()?.closeTemporaryIfUnused()
                return@launch
            }

            val source = preparedSource.getOrElse { err ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        isPrepared = false,
                        isPlaying = false,
                        errorMessage = err.message ?: "无法读取音频文件",
                    )
                }
                return@launch
            }

            // Launch metadata + downsampled cover art extraction concurrently on Dispatchers.IO
            launch {
                val (meta, art) = withContext(Dispatchers.IO) {
                    extractMetadataAndArt(entry, source, backend)
                }
                if (isActive && !disposed && gen == loadGeneration) {
                    _state.update { st ->
                        st.copy(
                            metadata = meta,
                            albumArt = art,
                            durationMs = if (st.durationMs > 0L) st.durationMs else meta.durationMs,
                        )
                    }
                }
            }

            val mp = MediaPlayer()
            mediaPlayer = mp
            activePfd = source.pfd
            activeRemoteTempFile = source.remoteTempFile

            try {
                mp.setAudioAttributes(audioAttributes)
                when {
                    source.localPath != null -> mp.setDataSource(source.localPath)
                    source.pfd != null -> mp.setDataSource(source.pfd.fileDescriptor)
                    else -> throw IOException("未能获取有效的音频数据源")
                }

                mp.setOnPreparedListener { readyPlayer ->
                    if (disposed || gen != loadGeneration || mediaPlayer !== readyPlayer) return@setOnPreparedListener
                    val dur = readyPlayer.duration.toLong().coerceAtLeast(0L)
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isPrepared = true,
                            durationMs = if (dur > 0L) dur else it.durationMs,
                            positionMs = 0L,
                            errorMessage = null,
                        )
                    }
                    if (autoPlay) {
                        startPlaybackInternal(clearNote = false)
                    }
                }

                mp.setOnCompletionListener { finishedPlayer ->
                    if (disposed || gen != loadGeneration || mediaPlayer !== finishedPlayer) return@setOnCompletionListener
                    val dur = _state.value.durationMs
                    _state.update { it.copy(isPlaying = false, positionMs = dur) }
                    stopTicker()
                    nextTrack(fromCompletion = true)
                }

                mp.setOnErrorListener { failedPlayer, what, extra ->
                    if (disposed || gen != loadGeneration || mediaPlayer !== failedPlayer) return@setOnErrorListener true
                    stopTicker()
                    unregisterNoisyReceiver()
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isPrepared = false,
                            isPlaying = false,
                            errorMessage = "解码播放失败 (what=$what, extra=$extra)，该文件可能损坏或编码不受系统支持",
                        )
                    }
                    true
                }

                mp.prepareAsync()
            } catch (err: Throwable) {
                releaseMediaPlayerResources()
                _state.update {
                    it.copy(
                        isLoading = false,
                        isPrepared = false,
                        isPlaying = false,
                        errorMessage = "加载音频失败: ${err.message ?: err.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    private fun startPlaybackInternal(clearNote: Boolean) {
        val mp = mediaPlayer ?: return
        if (!_state.value.isPrepared) return

        val granted = requestAudioFocus()
        if (!granted) {
            _state.update {
                it.copy(
                    isPlaying = false,
                    statusNote = "无法获取系统音频焦点（可能正在通话），已保持暂停",
                )
            }
            return
        }

        registerNoisyReceiver()
        runCatching { mp.setVolume(1.0f, 1.0f) }
        val speed = _state.value.playbackSpeed
        val started = runCatching {
            mp.start()
            if (kotlin.math.abs(speed - 1.0f) > 0.01f) {
                applySpeedSafely(mp, speed)
            }
            true
        }.getOrDefault(false)

        if (started) {
            _state.update {
                it.copy(
                    isPlaying = true,
                    statusNote = if (clearNote) null else it.statusNote,
                    errorMessage = null,
                )
            }
            startTicker()
        }
    }

    private fun pauseInternal(statusNote: String?) {
        val mp = mediaPlayer
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) {
                    mp.pause()
                }
            }
        }
        stopTicker()
        unregisterNoisyReceiver()
        _state.update {
            it.copy(
                isPlaying = false,
                positionMs = runCatching { mp?.currentPosition?.toLong()?.coerceAtLeast(0L) }.getOrNull() ?: it.positionMs,
                statusNote = statusNote ?: it.statusNote,
            )
        }
    }

    private fun applySpeedSafely(mp: MediaPlayer, speed: Float) {
        runCatching {
            val params = mp.playbackParams
            params.speed = speed
            mp.playbackParams = params
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive && !disposed) {
                val mp = mediaPlayer
                if (mp != null && _state.value.isPrepared && _state.value.isPlaying) {
                    val pos = runCatching { mp.currentPosition.toLong().coerceAtLeast(0L) }.getOrNull()
                    if (pos != null) {
                        _state.update { st ->
                            val dur = if (st.durationMs > 0L) st.durationMs else runCatching { mp.duration.toLong() }.getOrDefault(0L)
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

    private fun releaseMediaPlayerResources() {
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            runCatching { mp.setOnPreparedListener(null) }
            runCatching { mp.setOnCompletionListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching {
                if (mp.isPlaying) mp.stop()
            }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        val pfd = activePfd
        activePfd = null
        runCatching { pfd?.close() }

        val tmp = activeRemoteTempFile
        activeRemoteTempFile = null
        if (tmp != null && tmp.exists()) {
            runCatching { tmp.delete() }
        }
    }

    private data class ResolvedAudioSource(
        val localPath: String? = null,
        val pfd: ParcelFileDescriptor? = null,
        val remoteTempFile: File? = null,
    ) {
        fun closeTemporaryIfUnused() {
            runCatching { pfd?.close() }
            val tmp = remoteTempFile
            if (tmp != null && tmp.exists()) {
                runCatching { tmp.delete() }
            }
        }
    }

    private fun resolvePlaybackSource(
        entry: FsEntry,
        backend: AccessBackend,
        gen: Int,
    ): ResolvedAudioSource {
        return when {
            backend == AccessBackend.ORDINARY -> {
                val f = File(entry.path)
                if (!f.isFile || !f.canRead()) {
                    throw IOException("无法读取音频文件: ${entry.path}")
                }
                ResolvedAudioSource(localPath = entry.path)
            }
            backend.isPrivileged -> {
                val service = privilegedManager?.serviceFor(backend)
                    ?: throw IOException("${backend.displayLabel} 尚未连接，请先授权连接后再播放")
                val pfd = service.openFileRead(entry.path)
                    ?: throw IOException("无法经 ${backend.badgeLabel} 通道打开音频文件")
                ResolvedAudioSource(pfd = pfd)
            }
            else -> {
                // Remote (SMB / SFTP / FTP / FTPS): stream into bounded app-private temp cache
                val knownSize = entry.sizeBytes ?: -1L
                if (knownSize > MAX_REMOTE_AUDIO_CACHE_BYTES) {
                    throw IOException("远程音频体积超过私有缓存上限 (100 MiB)，请先下载到本地播放")
                }
                val cacheDir = File(appContext.cacheDir, REMOTE_AUDIO_CACHE_DIR).apply { mkdirs() }
                // Clean stale cached tracks before pulling a new remote track
                cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
                val safeExt = entry.extensionLower.filter { it.isLetterOrDigit() }.ifEmpty { "audio" }
                val tempFile = File(cacheDir, "track_${gen}_${System.nanoTime()}.$safeExt")
                val ops = resolveOps(backend)
                var copied = 0L
                try {
                    ops.openInputStream(entry.path).use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                copied += read.toLong()
                                if (copied > MAX_REMOTE_AUDIO_CACHE_BYTES) {
                                    throw IOException("远程音频流超过 100 MiB 缓存上限，已中止下载")
                                }
                                output.write(buf, 0, read)
                            }
                            output.flush()
                        }
                    }
                } catch (err: Throwable) {
                    runCatching { tempFile.delete() }
                    throw err
                }
                ResolvedAudioSource(localPath = tempFile.absolutePath, remoteTempFile = tempFile)
            }
        }
    }

    private fun extractMetadataAndArt(
        entry: FsEntry,
        source: ResolvedAudioSource,
        backend: AccessBackend,
    ): Pair<AudioTrackMetadata, ImageBitmap?> {
        val fallbackTitle = AudioQueueLogic.displayTitleFallback(entry.name)
        val retriever = MediaMetadataRetriever()
        var metaPfd: ParcelFileDescriptor? = null
        return try {
            when {
                source.localPath != null -> retriever.setDataSource(source.localPath)
                backend.isPrivileged -> {
                    val openedPfd = privilegedManager?.serviceFor(backend)?.openFileRead(entry.path)
                    metaPfd = openedPfd
                    if (openedPfd != null) {
                        retriever.setDataSource(openedPfd.fileDescriptor)
                    } else {
                        return AudioTrackMetadata(title = fallbackTitle) to null
                    }
                }
                else -> return AudioTrackMetadata(title = fallbackTitle) to null
            }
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

            val art = retriever.embeddedPicture?.let { bytes ->
                decodeDownsampledCoverArt(bytes, MAX_COVER_ART_PX)
            }

            AudioTrackMetadata(
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                bitrateBps = bitrateBps,
                sampleRateHz = sampleRateHz,
                mimeType = mimeType,
            ) to art
        } catch (_: Throwable) {
            AudioTrackMetadata(title = fallbackTitle) to null
        } finally {
            runCatching { retriever.release() }
            runCatching { metaPfd?.close() }
        }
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

    private fun cleanAllRemoteAudioCache() {
        val cacheDir = File(appContext.cacheDir, REMOTE_AUDIO_CACHE_DIR)
        if (cacheDir.isDirectory) {
            cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    companion object {
        private const val TICK_INTERVAL_MS = 250L
        private const val DUCK_VOLUME = 0.25f
        private const val MAX_COVER_ART_PX = 320
        private const val MAX_REMOTE_AUDIO_CACHE_BYTES = 100L * 1024L * 1024L // 100 MiB
        private const val REMOTE_AUDIO_CACHE_DIR = "fts_audio_cache"
    }
}
