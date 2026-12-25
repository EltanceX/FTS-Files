package io.github.eltancex.ftsfilemanager.settings

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
import io.github.eltancex.ftsfilemanager.vfs.RightPaneMode
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode

enum class ThemePreference(val key: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色模式"),
    DARK("dark", "深色模式");

    companion object {
        fun fromKey(raw: String?): ThemePreference =
            entries.firstOrNull { it.key == raw } ?: SYSTEM
    }
}

enum class StartupTabPolicy(
    val key: String,
    val label: String,
    val description: String,
) {
    RESTORE_HISTORY(
        key = "restore_history",
        label = "保存并恢复历史标签页",
        description = "每次启动自动恢复上次关闭时的标签页路径、分栏状态与视图模式（特权路径不静默提权）",
    ),
    RESET_DEFAULT(
        key = "reset_default",
        label = "每次启动重置标签页",
        description = "每次冷启动都重置为默认初始标签页（内部存储 / Download / 应用目录）",
    );

    companion object {
        fun fromKey(raw: String?): StartupTabPolicy =
            entries.firstOrNull { it.key == raw } ?: RESTORE_HISTORY
    }
}

data class PinnedQuickAccessItem(
    val path: String,
    val label: String,
    val backend: AccessBackend = AccessBackend.ORDINARY,
)

enum class BuiltInOpenTarget(
    val key: String,
    val label: String,
) {
    TEXT_EDITOR("text_editor", "内置文本编辑器"),
    IMAGE_VIEWER("image_viewer", "内置图片查看器"),
    PDF_VIEWER("pdf_viewer", "内置 PDF 查看器"),
    FONT_VIEWER("font_viewer", "内置字体查看器"),
    AUDIO_PLAYER("audio_player", "内置音乐播放器"),
    VIDEO_PLAYER("video_player", "内置视频播放器"),
    READ_ONLY_VIEWER("read_only_viewer", "内置只读 / Hex 查看器"),
    HEX_EDITOR("hex_editor", "内置 Hex 编辑器"),
    ARCHIVE_BROWSER("archive_browser", "内置归档浏览器");

    companion object {
        fun fromKey(raw: String?): BuiltInOpenTarget? =
            entries.firstOrNull { it.key == raw }
    }
}

sealed interface DefaultOpenTarget {
    val displayLabel: String

    data class BuiltIn(
        val target: BuiltInOpenTarget,
    ) : DefaultOpenTarget {
        override val displayLabel: String get() = target.label
    }

    data class ExternalApp(
        val packageName: String,
        val activityName: String,
        val appLabel: String,
        val mimeOverride: String? = null,
    ) : DefaultOpenTarget {
        override val displayLabel: String get() = appLabel.ifBlank { packageName }
    }
}

/**
 * Pure, JVM-testable sidebar width clamping & responsive workspace layout bounds.
 * Guarantees the center file viewport always retains a usable minimum width even in narrow
 * multi-window / freeform layouts while honoring user-dragged sidebar widths on tablets.
 */
object PaneLayoutBounds {
    const val MIN_LEFT_SIDEBAR_DP = 160f
    const val MAX_LEFT_SIDEBAR_DP = 380f
    const val DEFAULT_LEFT_SIDEBAR_DP = 216f
    const val DEFAULT_COMPACT_LEFT_SIDEBAR_DP = 188f

    const val MIN_DETAILS_PANE_DP = 240f
    const val MAX_DETAILS_PANE_DP = 520f
    const val DEFAULT_DETAILS_PANE_DP = 292f

    const val MIN_PREVIEW_PANE_DP = 260f
    const val MAX_PREVIEW_PANE_DP = 680f
    const val DEFAULT_PREVIEW_PANE_DP = 420f
    const val MAX_PREVIEW_WIDTH_FRACTION = 0.58f

    const val MIN_CENTER_VIEWPORT_DP = 320f
    const val SPLITTER_HANDLE_DP = 8f

    fun clampLeftSidebarWidth(widthDp: Float): Float =
        widthDp.coerceIn(MIN_LEFT_SIDEBAR_DP, MAX_LEFT_SIDEBAR_DP)

    fun clampDetailsPaneWidth(widthDp: Float): Float =
        widthDp.coerceIn(MIN_DETAILS_PANE_DP, MAX_DETAILS_PANE_DP)

    fun clampPreviewPaneWidth(widthDp: Float, workspaceWidthDp: Float = 1280f): Float {
        val dynamicMax = (workspaceWidthDp * MAX_PREVIEW_WIDTH_FRACTION)
            .coerceIn(MIN_PREVIEW_PANE_DP, MAX_PREVIEW_PANE_DP)
        return widthDp.coerceIn(MIN_PREVIEW_PANE_DP, dynamicMax)
    }

    fun resolveEffectiveWidths(
        workspaceWidthDp: Float,
        showLeft: Boolean,
        showRight: Boolean,
        isPreviewMode: Boolean,
        preferredLeftDp: Float,
        preferredRightDp: Float,
    ): Pair<Float, Float> {
        val splittersCount = (if (showLeft) 1 else 0) + (if (showRight) 1 else 0)
        val splitterOverhead = splittersCount * SPLITTER_HANDLE_DP
        val maxSidebarsBudget = (workspaceWidthDp - MIN_CENTER_VIEWPORT_DP - splitterOverhead)
            .coerceAtLeast(0f)

        var left = if (showLeft) clampLeftSidebarWidth(preferredLeftDp) else 0f
        var right = if (showRight) {
            if (isPreviewMode) {
                clampPreviewPaneWidth(preferredRightDp, workspaceWidthDp)
            } else {
                clampDetailsPaneWidth(preferredRightDp)
            }
        } else {
            0f
        }

        if (left + right > maxSidebarsBudget) {
            var overflow = (left + right) - maxSidebarsBudget
            if (showRight && overflow > 0f) {
                val minRight = if (isPreviewMode) MIN_PREVIEW_PANE_DP else MIN_DETAILS_PANE_DP
                val shrinkRight = (right - minRight).coerceAtLeast(0f).coerceAtMost(overflow)
                right -= shrinkRight
                overflow -= shrinkRight
            }
            if (showLeft && overflow > 0f) {
                val shrinkLeft = (left - MIN_LEFT_SIDEBAR_DP).coerceAtLeast(0f).coerceAtMost(overflow)
                left -= shrinkLeft
                overflow -= shrinkLeft
            }
            if (overflow > 0f && (left + right) > 0f) {
                val scale = (maxSidebarsBudget / (left + right)).coerceIn(0f, 1f)
                left *= scale
                right *= scale
            }
        }
        return left to right
    }
}

data class AppSettings(
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val immersiveStatusBar: Boolean = false,
    val inputInteractionMode: InputInteractionMode = InputInteractionMode.AUTO,
    val startupTabPolicy: StartupTabPolicy = StartupTabPolicy.RESTORE_HISTORY,
    val openTextWithBuiltInEditor: Boolean = true,
    val maxInlineTextEditBytes: Long = DEFAULT_MAX_INLINE_TEXT_BYTES,
    val openImagesWithBuiltInViewer: Boolean = true,
    val maxInlineImageBytes: Long = DEFAULT_MAX_INLINE_IMAGE_BYTES,
    val openPdfWithBuiltInViewer: Boolean = true,
    val openFontsWithBuiltInViewer: Boolean = true,
    val openAudioWithBuiltInPlayer: Boolean = true,
    val openVideoWithBuiltInPlayer: Boolean = true,
    val allowConcurrentAudioPlayback: Boolean = false,
    val audioRelativeVolume: Float = 1.0f,
    val midiSoundFontPath: String? = null,
    val leftSidebarWidthDp: Float = PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP,
    val detailsPaneWidthDp: Float = PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP,
    val previewPaneWidthDp: Float = PaneLayoutBounds.DEFAULT_PREVIEW_PANE_DP,
    val detailsColumns: DetailsColumnConfig = DetailsColumnConfig.DEFAULT,
    val pinnedQuickAccess: List<PinnedQuickAccessItem>? = null,
    val defaultOpenRules: Map<String, DefaultOpenTarget> = emptyMap(),
) {
    companion object {
        const val DEFAULT_MAX_INLINE_TEXT_BYTES = 2L * 1024L * 1024L // 2 MiB
        const val DEFAULT_MAX_INLINE_IMAGE_BYTES = 20L * 1024L * 1024L // 20 MiB
    }
}

data class SavedTabSnapshot(
    val path: String,
    val title: String,
    val backend: AccessBackend = AccessBackend.ORDINARY,
    val showHidden: Boolean = false,
    val sortField: SortField = SortField.NAME,
    val sortDirection: SortDirection = SortDirection.ASC,
)

data class ExplorerSessionSnapshot(
    val primaryTabs: List<SavedTabSnapshot>,
    val activePrimaryIndex: Int = 0,
    val secondaryTab: SavedTabSnapshot? = null,
    val isSplitView: Boolean = false,
    val viewMode: ViewLayoutMode = ViewLayoutMode.DETAILS,
    val rightPaneMode: RightPaneMode = RightPaneMode.DETAILS,
)
