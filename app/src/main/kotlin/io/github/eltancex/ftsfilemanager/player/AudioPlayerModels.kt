package io.github.eltancex.ftsfilemanager.player

import androidx.compose.ui.graphics.ImageBitmap
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.random.Random

enum class AudioRepeatMode(val label: String) {
    LIST_LOOP("列表循环"),
    SINGLE_LOOP("单曲循环"),
    SHUFFLE("随机播放"),
    ;

    fun next(): AudioRepeatMode = when (this) {
        LIST_LOOP -> SINGLE_LOOP
        SINGLE_LOOP -> SHUFFLE
        SHUFFLE -> LIST_LOOP
    }
}

object AudioPlaybackSpeed {
    val PRESETS: List<Float> = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    fun nextSpeed(current: Float): Float {
        val idx = PRESETS.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
        return if (idx < 0) 1.0f else PRESETS[(idx + 1) % PRESETS.size]
    }

    fun formatLabel(speed: Float): String {
        val rounded = (speed * 100f).toInt()
        return if (rounded % 10 == 0) {
            String.format(Locale.US, "%.1fx", speed)
        } else {
            String.format(Locale.US, "%.2fx", speed)
        }
    }
}

object AudioTimeFormat {
    fun formatDuration(ms: Long): String {
        val clampedSec = (ms.coerceAtLeast(0L)) / 1000L
        val hours = clampedSec / 3600L
        val minutes = (clampedSec % 3600L) / 60L
        val seconds = clampedSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}

sealed interface PreviousTrackAction {
    data object RestartCurrent : PreviousTrackAction
    data class SwitchTo(val index: Int) : PreviousTrackAction
}

/**
 * Pure, JVM-testable relative volume & concurrent playback focus math for [BuiltInAudioController].
 */
object AudioVolumeAndFocusMath {
    const val DEFAULT_RELATIVE_VOLUME = 1.0f
    const val DUCK_MULTIPLIER = 0.25f
    const val VOLUME_STEP = 0.05f

    fun clampRelativeVolume(volume: Float): Float =
        if (volume.isFinite()) volume.coerceIn(0f, 1f) else DEFAULT_RELATIVE_VOLUME

    fun computeEffectiveVolume(
        relativeVolume: Float,
        isMuted: Boolean,
        isDucked: Boolean,
    ): Float {
        if (isMuted) return 0f
        val base = clampRelativeVolume(relativeVolume)
        return (base * if (isDucked) DUCK_MULTIPLIER else 1f).coerceIn(0f, 1f)
    }

    fun formatVolumePercent(relativeVolume: Float, isMuted: Boolean): String {
        val displayed = if (isMuted) 0f else clampRelativeVolume(relativeVolume)
        return "${(displayed * 100f).roundToInt()}%"
    }

    fun shouldRequestSystemAudioFocus(allowConcurrentPlayback: Boolean): Boolean =
        !allowConcurrentPlayback

    fun shouldReactToSystemAudioFocusChange(allowConcurrentPlayback: Boolean): Boolean =
        !allowConcurrentPlayback
}

object AudioQueueLogic {
    const val RESTART_THRESHOLD_MS = 3_000L

    /**
     * Builds the playable sibling queue from [siblingEntries] while preserving their current
     * directory sort order and guaranteeing [target] is included.
     *
     * When [includeVideos] is true (automatically enabled when [target] is a video opened in
     * audio-only mode), both audio and video files in the same directory join the queue so mixed
     * music/MV folders play seamlessly in sequence.
     */
    fun buildSiblingAudioQueue(
        target: FsEntry,
        siblingEntries: List<FsEntry>,
        includeVideos: Boolean = BuiltInFileRouter.isVideoFileName(target.name),
    ): Pair<List<FsEntry>, Int> {
        val mediaFiles = siblingEntries.filter { entry ->
            !entry.isDirectory && (
                BuiltInFileRouter.isAudioFileName(entry.name) ||
                    (includeVideos && BuiltInFileRouter.isVideoFileName(entry.name))
                )
        }
        val existingIdx = mediaFiles.indexOfFirst { it.path == target.path }
        return if (existingIdx >= 0) {
            mediaFiles to existingIdx
        } else {
            val combined = listOf(target) + mediaFiles
            combined to 0
        }
    }

    fun resolveNextIndex(
        currentIndex: Int,
        queueSize: Int,
        repeatMode: AudioRepeatMode,
        fromCompletion: Boolean,
        randomInt: (bound: Int) -> Int = { bound -> Random.nextInt(bound) },
    ): Int {
        if (queueSize <= 0) return -1
        if (queueSize == 1) return 0
        val safeCur = currentIndex.coerceIn(0, queueSize - 1)
        if (fromCompletion && repeatMode == AudioRepeatMode.SINGLE_LOOP) {
            return safeCur
        }
        if (repeatMode == AudioRepeatMode.SHUFFLE) {
            val picked = randomInt(queueSize - 1).coerceIn(0, queueSize - 2)
            return if (picked >= safeCur) picked + 1 else picked
        }
        return (safeCur + 1) % queueSize
    }

    fun resolvePreviousAction(
        currentIndex: Int,
        queueSize: Int,
        currentPositionMs: Long,
        repeatMode: AudioRepeatMode,
        randomInt: (bound: Int) -> Int = { bound -> Random.nextInt(bound) },
    ): PreviousTrackAction {
        if (queueSize <= 0) return PreviousTrackAction.RestartCurrent
        if (queueSize == 1 || currentPositionMs > RESTART_THRESHOLD_MS) {
            return PreviousTrackAction.RestartCurrent
        }
        val safeCur = currentIndex.coerceIn(0, queueSize - 1)
        val targetIndex = if (repeatMode == AudioRepeatMode.SHUFFLE) {
            val picked = randomInt(queueSize - 1).coerceIn(0, queueSize - 2)
            if (picked >= safeCur) picked + 1 else picked
        } else {
            (safeCur - 1 + queueSize) % queueSize
        }
        return PreviousTrackAction.SwitchTo(targetIndex)
    }

    fun displayTitleFallback(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0) fileName.substring(0, dot) else fileName
    }

    fun formatTechSummary(
        extension: String,
        mimeType: String?,
        bitrateBps: Int?,
        sampleRateHz: Int?,
    ): String {
        val parts = ArrayList<String>(3)
        val codecLabel = when {
            extension.isNotBlank() -> extension.uppercase(Locale.US)
            !mimeType.isNullOrBlank() -> mimeType.substringAfter('/').uppercase(Locale.US)
            else -> "AUDIO"
        }
        parts += codecLabel
        if (bitrateBps != null && bitrateBps > 0) {
            parts += "${bitrateBps / 1000} kbps"
        }
        if (sampleRateHz != null && sampleRateHz > 0) {
            val khz = sampleRateHz / 1000.0
            val formatted = if (sampleRateHz % 1000 == 0) {
                "${sampleRateHz / 1000} kHz"
            } else {
                String.format(Locale.US, "%.1f kHz", khz)
            }
            parts += formatted
        }
        return parts.joinToString(" · ")
    }
}

data class AudioTrackMetadata(
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long = 0L,
    val bitrateBps: Int? = null,
    val sampleRateHz: Int? = null,
    val mimeType: String? = null,
    val midiFormat: Int? = null,
    val midiTrackCount: Int? = null,
    val midiBpm: Int? = null,
    val midiNoteCount: Int? = null,
    val midiTechSummary: String? = null,
)

data class AudioPlayerUiState(
    val isActive: Boolean = false,
    val isDialogExpanded: Boolean = false,
    val queue: List<FsEntry> = emptyList(),
    val currentIndex: Int = -1,
    val backend: AccessBackend = AccessBackend.ORDINARY,
    val sourceDirectoryPath: String = "",
    val metadata: AudioTrackMetadata? = null,
    val albumArt: ImageBitmap? = null,
    val isLoading: Boolean = false,
    val isPrepared: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: AudioRepeatMode = AudioRepeatMode.LIST_LOOP,
    val playbackSpeed: Float = 1.0f,
    val relativeVolume: Float = AudioVolumeAndFocusMath.DEFAULT_RELATIVE_VOLUME,
    val isMuted: Boolean = false,
    val allowConcurrentPlayback: Boolean = false,
    val isStreamingRemote: Boolean = false,
    val midiSoundFontPath: String? = null,
    val activeMidiEngineBadge: String? = null,
    val activeMidiEngineDetail: String? = null,
    val activeMidiSupportsSpeed: Boolean = true,
    val errorMessage: String? = null,
    val statusNote: String? = null,
) {
    val currentEntry: FsEntry?
        get() = queue.getOrNull(currentIndex)

    val isCurrentTrackVideoAudioOnly: Boolean
        get() = currentEntry?.let { BuiltInFileRouter.isVideoFileName(it.name) } == true

    val isCurrentTrackMidi: Boolean
        get() = currentEntry?.let { BuiltInFileRouter.isMidiFileName(it.name) } == true

    val displayedVolumeFraction: Float
        get() = if (isMuted) 0f else AudioVolumeAndFocusMath.clampRelativeVolume(relativeVolume)

    val displayedVolumePercent: Int
        get() = (displayedVolumeFraction * 100f).roundToInt()

    val displayTitle: String
        get() = metadata?.title?.takeIf { it.isNotBlank() }
            ?: currentEntry?.let { AudioQueueLogic.displayTitleFallback(it.name) }
            ?: "未选择音频"

    val displaySubtitle: String
        get() {
            val artist = metadata?.artist?.takeIf { it.isNotBlank() }
            val album = metadata?.album?.takeIf { it.isNotBlank() }
            return when {
                artist != null && album != null -> "$artist · $album"
                artist != null -> artist
                album != null -> album
                currentEntry != null -> currentEntry!!.name
                else -> ""
            }
        }

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}
