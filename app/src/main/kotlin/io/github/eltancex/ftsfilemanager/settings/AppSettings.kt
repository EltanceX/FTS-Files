package io.github.eltancex.ftsfilemanager.settings

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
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
    val openAudioWithBuiltInPlayer: Boolean = true,
    val openVideoWithBuiltInPlayer: Boolean = true,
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
)
