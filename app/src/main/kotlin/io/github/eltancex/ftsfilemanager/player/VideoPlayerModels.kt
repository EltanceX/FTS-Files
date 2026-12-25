package io.github.eltancex.ftsfilemanager.player

import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import java.util.Locale

enum class VideoScaleMode(val label: String) {
    FIT("适应"),
    FILL("填充"),
    ORIGINAL("原始"),
    ;

    fun next(): VideoScaleMode = when (this) {
        FIT -> FILL
        FILL -> ORIGINAL
        ORIGINAL -> FIT
    }
}

object VideoPlaybackSpeed {
    val PRESETS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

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

object VideoTimeFormat {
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

object VideoMetadataFormatter {
    fun formatResolution(width: Int, height: Int): String? {
        if (width <= 0 || height <= 0) return null
        return "${width}×${height}"
    }

    fun formatCompactBadge(durationMs: Long, width: Int, height: Int): String? {
        val parts = ArrayList<String>(2)
        if (durationMs > 0L) {
            parts += VideoTimeFormat.formatDuration(durationMs)
        }
        formatResolution(width, height)?.let { parts += it }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun formatFullSummary(
        durationMs: Long,
        width: Int,
        height: Int,
        bitrateBps: Int?,
        mimeType: String?,
    ): String? {
        val parts = ArrayList<String>(4)
        if (durationMs > 0L) {
            parts += "时长 ${VideoTimeFormat.formatDuration(durationMs)}"
        }
        formatResolution(width, height)?.let { parts += "分辨率 $it" }
        if (bitrateBps != null && bitrateBps > 0) {
            parts += if (bitrateBps >= 1_000_000) {
                String.format(Locale.US, "码率 %.1f Mbps", bitrateBps / 1_000_000.0)
            } else {
                "码率 ${bitrateBps / 1000} kbps"
            }
        }
        if (!mimeType.isNullOrBlank()) {
            parts += mimeType
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}

object VideoQueueLogic {
    /**
     * Builds the sibling video queue from [siblingEntries], strictly excluding directories and
     * non-video files (such as `.m4a` / `.mp3` audio files in the same folder), while preserving
     * the directory's current sort order and guaranteeing [target] is included.
     */
    fun buildSiblingVideoQueue(
        target: FsEntry,
        siblingEntries: List<FsEntry>,
    ): Pair<List<FsEntry>, Int> {
        val videos = siblingEntries.filter { !it.isDirectory && BuiltInFileRouter.isVideoFileName(it.name) }
        val existingIdx = videos.indexOfFirst { it.path == target.path }
        return if (existingIdx >= 0) {
            videos to existingIdx
        } else {
            val combined = listOf(target) + videos
            combined to 0
        }
    }

    fun resolveNextIndex(currentIndex: Int, queueSize: Int): Int? {
        if (queueSize <= 1) return null
        val safeCur = currentIndex.coerceIn(0, queueSize - 1)
        return (safeCur + 1) % queueSize
    }

    fun resolvePreviousIndex(currentIndex: Int, queueSize: Int): Int? {
        if (queueSize <= 1) return null
        val safeCur = currentIndex.coerceIn(0, queueSize - 1)
        return (safeCur - 1 + queueSize) % queueSize
    }

    fun displayTitle(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0) fileName.substring(0, dot) else fileName
    }
}

data class VideoPlayerUiState(
    val isActive: Boolean = false,
    val queue: List<FsEntry> = emptyList(),
    val currentIndex: Int = -1,
    val backend: AccessBackend = AccessBackend.ORDINARY,
    val sourceDirectoryPath: String = "",
    val isFullscreen: Boolean = false,
    val scaleMode: VideoScaleMode = VideoScaleMode.FIT,
    val playbackSpeed: Float = 1.0f,
    val isSpeedBoostActive: Boolean = false,
    val volume: Float = 1.0f,
    val isMuted: Boolean = false,
    val isLoading: Boolean = false,
    val isBuffering: Boolean = false,
    val isPrepared: Boolean = false,
    val isPlaying: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isStreamingRemote: Boolean = false,
    val bytesStreamed: Long = 0L,
    val errorMessage: String? = null,
    val statusNote: String? = null,
) {
    val currentEntry: FsEntry?
        get() = queue.getOrNull(currentIndex)

    val displayTitle: String
        get() = currentEntry?.let { VideoQueueLogic.displayTitle(it.name) } ?: "内置视频播放器"

    val resolutionLabel: String?
        get() = VideoMetadataFormatter.formatResolution(videoWidth, videoHeight)

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val bufferedFraction: Float
        get() = if (durationMs > 0L) (bufferedPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}
