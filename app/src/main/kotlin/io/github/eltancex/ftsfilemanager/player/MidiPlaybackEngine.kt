package io.github.eltancex.ftsfilemanager.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Process
import io.github.eltancex.ftsfilemanager.nativebridge.NativeMidiSynth
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

enum class MidiSynthEngineKind(val label: String) {
    SYSTEM_SONIVOX("系统 Sonivox GM"),
    TINY_SOUNDFONT("TinySoundFont (.sf2)"),
}

interface MidiPlaybackSession {
    val engineKind: MidiSynthEngineKind
    val engineBadgeLabel: String
    val engineDetailLabel: String
    val durationMs: Long
    val currentPositionMs: Long
    val isPlaying: Boolean
    val isEnded: Boolean
    val supportsPlaybackSpeed: Boolean

    fun play()
    fun pause()
    fun seekTo(targetMs: Long)
    fun setVolume(effectiveVolume: Float)
    fun setPlaybackSpeed(speed: Float): Boolean
    fun release()
}

/**
 * Default zero-bloat MIDI engine backed by Android's built-in Sonivox EAS GM 128 wavetable
 * through [MediaPlayer].
 */
class SystemSonivoxMidiSession private constructor(
    private val mediaPlayer: MediaPlayer,
    private val tempFile: File?,
    override val durationMs: Long,
) : MidiPlaybackSession {

    override val engineKind: MidiSynthEngineKind = MidiSynthEngineKind.SYSTEM_SONIVOX
    override val engineBadgeLabel: String = "MIDI · 系统音色"
    override val engineDetailLabel: String = "内置 Sonivox GM 波表"
    override val supportsPlaybackSpeed: Boolean = false

    private val released = AtomicBoolean(false)

    @Volatile
    private var endedFlag: Boolean = false

    override val isEnded: Boolean
        get() = endedFlag

    override val isPlaying: Boolean
        get() = !released.get() && runCatching { mediaPlayer.isPlaying }.getOrDefault(false)

    override val currentPositionMs: Long
        get() {
            if (released.get()) return 0L
            return runCatching { mediaPlayer.currentPosition.toLong().coerceAtLeast(0L) }.getOrDefault(0L)
        }

    override fun play() {
        if (released.get()) return
        endedFlag = false
        runCatching {
            if (!mediaPlayer.isPlaying) {
                mediaPlayer.start()
            }
        }
    }

    override fun pause() {
        if (released.get()) return
        runCatching {
            if (mediaPlayer.isPlaying) {
                mediaPlayer.pause()
            }
        }
    }

    override fun seekTo(targetMs: Long) {
        if (released.get()) return
        endedFlag = false
        val clamped = if (durationMs > 0L) {
            targetMs.coerceIn(0L, durationMs)
        } else {
            targetMs.coerceAtLeast(0L)
        }
        runCatching { mediaPlayer.seekTo(clamped.toInt()) }
    }

    override fun setVolume(effectiveVolume: Float) {
        if (released.get()) return
        val v = effectiveVolume.coerceIn(0f, 1f)
        runCatching { mediaPlayer.setVolume(v, v) }
    }

    override fun setPlaybackSpeed(speed: Float): Boolean {
        // Android's built-in Sonivox EAS MIDI engine does not support reliable PlaybackParams speed changes.
        return kotlin.math.abs(speed - 1.0f) < 0.01f
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        runCatching {
            mediaPlayer.setOnCompletionListener(null)
            mediaPlayer.setOnErrorListener(null)
            if (mediaPlayer.isPlaying) {
                mediaPlayer.stop()
            }
            mediaPlayer.release()
        }
        tempFile?.let { file ->
            if (file.exists()) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        private const val MIDI_TEMP_DIR = "fts_midi_cache"

        @Throws(IOException::class)
        fun create(
            context: Context,
            smfBytes: ByteArray,
            localDirectFile: File?,
            parsedDurationMs: Long,
            audioAttributes: AudioAttributes,
            initialVolume: Float,
            onCompletion: () -> Unit,
            onError: (String) -> Unit,
        ): SystemSonivoxMidiSession {
            var stagedTemp: File? = null
            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(audioAttributes)
                val sourceFile = if (localDirectFile != null && localDirectFile.isFile && localDirectFile.canRead()) {
                    localDirectFile
                } else {
                    val dir = File(context.applicationContext.cacheDir, MIDI_TEMP_DIR).apply { mkdirs() }
                    dir.listFiles()?.forEach { runCatching { it.delete() } }
                    val tmp = File(dir, "midi_${System.nanoTime()}.mid")
                    FileOutputStream(tmp).use { out ->
                        out.write(smfBytes)
                        out.flush()
                    }
                    stagedTemp = tmp
                    tmp
                }

                FileInputStream(sourceFile).use { fis ->
                    mp.setDataSource(fis.fd)
                }
                mp.prepare()

                val mpDur = runCatching { mp.duration.toLong() }.getOrDefault(0L)
                val resolvedDuration = when {
                    mpDur > 0L -> mpDur
                    parsedDurationMs > 0L -> parsedDurationMs
                    else -> 0L
                }
                val session = SystemSonivoxMidiSession(
                    mediaPlayer = mp,
                    tempFile = stagedTemp,
                    durationMs = resolvedDuration,
                )
                mp.setVolume(initialVolume.coerceIn(0f, 1f), initialVolume.coerceIn(0f, 1f))
                mp.setOnCompletionListener {
                    if (!session.released.get()) {
                        session.endedFlag = true
                        onCompletion()
                    }
                }
                mp.setOnErrorListener { _, what, extra ->
                    if (!session.released.get()) {
                        onError("系统 MIDI 引擎播放异常 (what=$what, extra=$extra)")
                    }
                    true
                }
                return session
            } catch (err: Throwable) {
                runCatching { mp.release() }
                stagedTemp?.let { runCatching { it.delete() } }
                if (err is IOException) throw err
                throw IOException("初始化系统 MIDI 引擎失败: ${err.message ?: err.javaClass.simpleName}", err)
            }
        }

        fun cleanTempCache(context: Context) {
            val dir = File(context.applicationContext.cacheDir, MIDI_TEMP_DIR)
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { runCatching { it.delete() } }
            }
        }
    }
}

/**
 * Optional custom SoundFont2 (`.sf2`) synthesizer engine powered by MIT-licensed TinySoundFont
 * (`tsf.h` + `tml.h`) in `libfts_native_core.so`, streaming stereo PCM16 into [AudioTrack].
 *
 * Supports real-time pitch-preserving tempo speed (`0.5x–2.5x`), accurate CC-preserving seek,
 * and independent relative volume × ducking.
 */
class TinySoundFontMidiSession private constructor(
    private val sf2FileName: String,
    private val presetCount: Int,
    private val nativeHandle: Long,
    private val audioTrack: AudioTrack,
    override val durationMs: Long,
    initialSpeed: Float,
    private val onCompletion: () -> Unit,
) : MidiPlaybackSession {

    override val engineKind: MidiSynthEngineKind = MidiSynthEngineKind.TINY_SOUNDFONT
    override val engineBadgeLabel: String = "MIDI · SF2"
    override val engineDetailLabel: String = "$sf2FileName ($presetCount 音色)"
    override val supportsPlaybackSpeed: Boolean = true

    private val stateLock = ReentrantLock()
    private val stateCondition = stateLock.newCondition()
    private val released = AtomicBoolean(false)
    private val playingFlag = AtomicBoolean(false)
    private val endedFlag = AtomicBoolean(false)

    @Volatile
    private var playbackSpeed: Float = initialSpeed.coerceIn(0.5f, 2.5f)

    @Volatile
    private var cachedPositionMs: Long = 0L

    private val renderThread: Thread = Thread(
        { runRenderLoop() },
        "fts-midi-sf2-render",
    ).apply {
        isDaemon = true
        start()
    }

    override val isPlaying: Boolean
        get() = !released.get() && playingFlag.get()

    override val isEnded: Boolean
        get() = endedFlag.get()

    override val currentPositionMs: Long
        get() {
            if (released.get()) return cachedPositionMs
            val live = NativeMidiSynth.getPositionMs(nativeHandle)
            cachedPositionMs = live
            return live
        }

    override fun play() {
        if (released.get()) return
        stateLock.withLock {
            if (released.get()) return
            if (endedFlag.get()) {
                NativeMidiSynth.seekMs(nativeHandle, 0L)
                cachedPositionMs = 0L
                endedFlag.set(false)
            }
            playingFlag.set(true)
            runCatching { audioTrack.play() }
            stateCondition.signalAll()
        }
    }

    override fun pause() {
        if (released.get()) return
        stateLock.withLock {
            playingFlag.set(false)
            runCatching {
                audioTrack.pause()
                audioTrack.flush()
            }
            stateCondition.signalAll()
        }
    }

    override fun seekTo(targetMs: Long) {
        if (released.get()) return
        val clamped = if (durationMs > 0L) targetMs.coerceIn(0L, durationMs) else targetMs.coerceAtLeast(0L)
        stateLock.withLock {
            if (released.get()) return
            endedFlag.set(false)
            NativeMidiSynth.seekMs(nativeHandle, clamped)
            cachedPositionMs = clamped
            if (!playingFlag.get()) {
                runCatching { audioTrack.flush() }
            }
            stateCondition.signalAll()
        }
    }

    override fun setVolume(effectiveVolume: Float) {
        if (released.get()) return
        val v = effectiveVolume.coerceIn(0f, 1f)
        runCatching { audioTrack.setVolume(v) }
    }

    override fun setPlaybackSpeed(speed: Float): Boolean {
        playbackSpeed = speed.coerceIn(0.5f, 2.5f)
        return true
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        stateLock.withLock {
            playingFlag.set(false)
            runCatching {
                audioTrack.pause()
                audioTrack.flush()
                audioTrack.stop()
            }
            stateCondition.signalAll()
        }
        if (Thread.currentThread() !== renderThread) {
            runCatching { renderThread.join(600L) }
        }
        runCatching { audioTrack.release() }
        NativeMidiSynth.destroySession(nativeHandle)
    }

    private fun runRenderLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
        val pcmBuffer = ShortArray(RENDER_BLOCK_FRAMES * 2)
        while (!released.get()) {
            if (!playingFlag.get()) {
                stateLock.withLock {
                    while (!released.get() && !playingFlag.get()) {
                        try {
                            stateCondition.await(250L, TimeUnit.MILLISECONDS)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                }
                continue
            }

            val frames = NativeMidiSynth.renderPcm16(
                handle = nativeHandle,
                outBuffer = pcmBuffer,
                frameCount = RENDER_BLOCK_FRAMES,
                speed = playbackSpeed,
                gain = 1.0f,
            )
            if (released.get()) break

            if (frames <= 0) {
                playingFlag.set(false)
                endedFlag.set(true)
                cachedPositionMs = durationMs
                runCatching { audioTrack.pause() }
                onCompletion()
                continue
            }

            cachedPositionMs = NativeMidiSynth.getPositionMs(nativeHandle)
            val shortsToWrite = frames * 2
            var offset = 0
            while (offset < shortsToWrite && playingFlag.get() && !released.get()) {
                val written = runCatching {
                    audioTrack.write(
                        pcmBuffer,
                        offset,
                        shortsToWrite - offset,
                        AudioTrack.WRITE_BLOCKING,
                    )
                }.getOrDefault(-1)
                if (written <= 0) break
                offset += written
            }
        }
    }

    companion object {
        const val SAMPLE_RATE_HZ: Int = 44_100
        private const val RENDER_BLOCK_FRAMES: Int = 512

        @Throws(IOException::class)
        fun create(
            sf2Path: String,
            smfBytes: ByteArray,
            parsedDurationMs: Long,
            audioAttributes: AudioAttributes,
            initialVolume: Float,
            initialSpeed: Float,
            onCompletion: () -> Unit,
        ): TinySoundFontMidiSession {
            if (!NativeMidiSynth.isNativeLoaded) {
                throw IOException("原生 MIDI 合成库 (libfts_native_core.so) 未加载")
            }
            val sf2File = File(sf2Path)
            if (!sf2File.isFile || !sf2File.canRead()) {
                throw IOException("找不到或无法读取 .sf2 音色库: $sf2Path")
            }

            val handle = NativeMidiSynth.createSession(sf2Path, smfBytes, SAMPLE_RATE_HZ)
            if (handle == 0L) {
                throw IOException("无法使用音色库 ${sf2File.name} 解析当前 MIDI 或 SF2 文件无效")
            }

            val presets = NativeMidiSynth.getPresetCount(handle)
            val tmlDur = NativeMidiSynth.getDurationMs(handle)
            val resolvedDuration = when {
                tmlDur > 0L -> tmlDur
                parsedDurationMs > 0L -> parsedDurationMs
                else -> 0L
            }

            val minBufBytes = AudioTrack.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(4096)
            val bufferBytes = maxOf(minBufBytes * 2, RENDER_BLOCK_FRAMES * 4 * 4)

            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE_HZ)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(bufferBytes)
                    .build()
            } catch (err: Throwable) {
                NativeMidiSynth.destroySession(handle)
                throw IOException("创建 AudioTrack 失败: ${err.message ?: err.javaClass.simpleName}", err)
            }

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                runCatching { track.release() }
                NativeMidiSynth.destroySession(handle)
                throw IOException("AudioTrack 初始化失败 (state=${track.state})")
            }

            track.setVolume(initialVolume.coerceIn(0f, 1f))
            return TinySoundFontMidiSession(
                sf2FileName = sf2File.name,
                presetCount = presets,
                nativeHandle = handle,
                audioTrack = track,
                durationMs = resolvedDuration,
                initialSpeed = initialSpeed,
                onCompletion = onCompletion,
            )
        }
    }
}

/**
 * Discovers local `.sf2` SoundFont files in common tablet storage locations so the user can
 * pick an installed SoundFont in one tap without wrestling with SAF content URIs.
 */
object LocalSoundFontScanner {
    data class DiscoveredSoundFont(
        val path: String,
        val name: String,
        val sizeBytes: Long,
    )

    fun scan(
        extraDirectories: List<String> = emptyList(),
        maxResults: Int = 24,
    ): List<DiscoveredSoundFont> {
        val roots = LinkedHashSet<String>()
        extraDirectories.filter { it.isNotBlank() && !it.contains("://") }.forEach { roots += it }
        roots += "/storage/emulated/0/SoundFonts"
        roots += "/storage/emulated/0/Music"
        roots += "/storage/emulated/0/Download"
        roots += "/storage/emulated/0/MainFiles"
        roots += "/storage/emulated/0/Documents"

        val found = LinkedHashMap<String, DiscoveredSoundFont>()
        for (rootPath in roots) {
            if (found.size >= maxResults) break
            val root = File(rootPath)
            if (!root.isDirectory || !root.canRead()) continue
            scanDir(root, depth = 0, maxDepth = 3, out = found, maxResults = maxResults)
        }
        return found.values.sortedBy { it.name.lowercase() }
    }

    private fun scanDir(
        dir: File,
        depth: Int,
        maxDepth: Int,
        out: MutableMap<String, DiscoveredSoundFont>,
        maxResults: Int,
    ) {
        if (depth > maxDepth || out.size >= maxResults) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (out.size >= maxResults) return
            val name = child.name
            if (name.startsWith(".")) continue
            if (child.isFile && name.endsWith(".sf2", ignoreCase = true) && child.canRead()) {
                val abs = child.absolutePath
                if (abs !in out) {
                    out[abs] = DiscoveredSoundFont(
                        path = abs,
                        name = name,
                        sizeBytes = child.length(),
                    )
                }
            } else if (child.isDirectory && depth < maxDepth) {
                scanDir(child, depth + 1, maxDepth, out, maxResults)
            }
        }
    }
}
