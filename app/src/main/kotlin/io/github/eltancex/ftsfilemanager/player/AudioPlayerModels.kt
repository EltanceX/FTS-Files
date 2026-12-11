package io.github.eltancex.ftsfilemanager.player

import androidx.compose.ui.graphics.ImageBitmap
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import java.util.Locale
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

object AudioQueueLogic {
    const val RESTART_THRESHOLD_MS = 3_000L

    /**
     * Builds the playable sibling audio queue from [siblingEntries] while preserving their
     * current directory sort order and guaranteeing [target] is included.
     */
    fun buildSiblingAudioQueue(
        target: FsEntry,
        siblingEntries: List<FsEntry>,
    ): Pair<List<FsEntry>, Int> {
        val audioFiles = siblingEntries.filter { !it.isDirectory && BuiltInFileRouter.isAudioFileName(it.name) }
        val existingIdx = audioFiles.indexOfFirst { it.path == target.path }
        return if (existingIdx >= 0) {
            audioFiles to existingIdx
        } else {
            val combined = listOf(target) + audioFiles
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
    val errorMessage: String? = null,
    val statusNote: String? = null,
) {
    val currentEntry: FsEntry?
        get() = queue.getOrNull(currentIndex)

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
