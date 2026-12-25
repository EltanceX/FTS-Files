package io.github.eltancex.ftsfilemanager.vfs

import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import java.util.Locale

enum class AccessBackend(val badgeLabel: String, val displayLabel: String) {
    ORDINARY("Ordinary", "普通存储"),
    SHIZUKU("SHIZUKU", "Shizuku (UID 2000)"),
    ROOT("ROOT", "Root (uid=0)"),
    SMB("SMB", "SMB 网络共享"),
    SFTP("SFTP", "SFTP (SSH)"),
    FTP("FTP", "FTP 文件传输"),
    FTPS("FTPS", "FTPS (TLS)"),
    ;

    val isRemote: Boolean get() = this == SMB || this == SFTP || this == FTP || this == FTPS
    val isPrivileged: Boolean get() = this == ROOT || this == SHIZUKU
}

enum class FsEntryKind {
    DIRECTORY,
    FILE,
    SYMLINK,
    OTHER,
}

data class FsEntry(
    val path: String,
    val name: String,
    val kind: FsEntryKind,
    val sizeBytes: Long?,
    val modifiedLabel: String,
    val modifiedEpochMs: Long,
    val typeLabel: String,
    val posixMode: String,
    val owner: String,
    val selinuxContext: String,
    val symlinkTarget: String? = null,
    val isReadOnlyMount: Boolean = false,
    val previewSnippet: String? = null,
) {
    val isDirectory: Boolean get() = kind == FsEntryKind.DIRECTORY
    val isHidden: Boolean get() = name.startsWith('.')

    val extensionLower: String
        get() = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    val supportsThumbnail: Boolean
        get() = kind == FsEntryKind.FILE && extensionLower in THUMBNAIL_EXTENSIONS

    val iconCategory: FileIconCategory
        get() = when (kind) {
            FsEntryKind.DIRECTORY -> FileIconCategory.FOLDER
            FsEntryKind.SYMLINK -> FileIconCategory.SYMLINK
            FsEntryKind.OTHER -> FileIconCategory.BINARY
            FsEntryKind.FILE -> when (extensionLower) {
                "kt", "kts", "java", "cpp", "cc", "h", "hpp", "c", "py", "rs", "sh", "ps1", "xml", "json", "toml", "yaml", "yml" ->
                    FileIconCategory.CODE
                "md", "txt", "log", "csv", "conf", "prop" -> FileIconCategory.DOCUMENT
                "pdf" -> FileIconCategory.PDF
                "zip", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "lzma", "zst", "7z", "rar", "jar" ->
                    FileIconCategory.ARCHIVE
                "png", "jpg", "jpeg", "jfif", "webp", "svg", "gif", "bmp", "heic", "heif", "avif", "ico" ->
                    FileIconCategory.IMAGE
                "mp3", "flac", "ogg", "oga", "wav", "m4a", "aac", "opus", "amr",
                "mid", "midi", "rmi", "smf", "mka", "weba", "wma", "alac", "ape", "aiff", "aif" ->
                    FileIconCategory.AUDIO
                "mp4", "mkv", "mov", "webm", "avi", "flv", "wmv", "m4v", "ts", "m2ts", "3gp", "3gpp", "mpg", "mpeg", "rmvb", "vob" ->
                    FileIconCategory.VIDEO
                "apk", "apks", "xapk", "apkm", "aab" -> FileIconCategory.APK
                "ttf", "otf", "ttc", "otc", "woff", "woff2" -> FileIconCategory.FONT
                else -> if (isSplitZipPartExtension(extensionLower)) {
                    FileIconCategory.ARCHIVE
                } else {
                    FileIconCategory.BINARY
                }
            }
        }

    companion object {
        private fun isSplitZipPartExtension(ext: String): Boolean =
            ext.length == 3 && ext[0] == 'z' && ext[1].isDigit() && ext[2].isDigit()

        private val THUMBNAIL_EXTENSIONS = setOf(
            "png", "jpg", "jpeg", "webp", "gif", "bmp",
            "mp4", "mkv", "mov", "webm", "m4v", "avi", "3gp", "3gpp", "ts", "m2ts", "flv", "wmv",
            "apk",
            "pdf",
        )
    }
}

enum class SortField(val label: String) {
    NAME("名称"),
    MODIFIED("修改日期"),
    TYPE("类型"),
    SIZE("大小"),
    MODE("权限"),
    OWNER("所有者"),
    EXTENSION("扩展名"),
}

enum class SortDirection {
    ASC,
    DESC,
}

enum class ViewLayoutMode(val label: String) {
    DETAILS("详细信息"),
    COMPACT("紧凑列表"),
    GRID("大图标"),
}

enum class RightPaneMode(val label: String) {
    NONE("无"),
    DETAILS("详细信息"),
    PREVIEW("预览"),
}

enum class InputInteractionMode(val label: String) {
    AUTO("自动感知"),
    DESKTOP("键鼠模式"),
    TOUCH("触控模式"),
}

enum class ClipboardMode(val label: String) {
    COPY("复制"),
    CUT("剪切"),
}

data class ArchiveClipboardSource(
    val archivePath: String,
    val archiveName: String,
    val archiveBackend: AccessBackend,
    val selectedVirtualPaths: List<String>,
    val stripBaseVirtualDir: String? = null,
    val password: String? = null,
)

data class ClipboardState(
    val mode: ClipboardMode,
    val sourceBackend: AccessBackend,
    val sourcePaths: List<String>,
    val archiveSource: ArchiveClipboardSource? = null,
) {
    val isArchiveSource: Boolean get() = archiveSource != null

    val itemCount: Int
        get() = archiveSource?.selectedVirtualPaths?.size ?: sourcePaths.size
}

data class NavTreeLocation(
    val id: String,
    val title: String,
    val path: String,
    val backend: AccessBackend,
    val isReadOnly: Boolean = false,
)

data class NavTreeSection(
    val id: String,
    val title: String,
    val items: List<NavTreeLocation>,
)

data class InitialTabSpec(
    val title: String,
    val path: String,
    val backend: AccessBackend,
)

data class VfsListResult(
    val entries: List<FsEntry>,
    val isReadOnlyMount: Boolean = false,
    val totalSpaceBytes: Long = -1L,
    val availableSpaceBytes: Long = -1L,
    val errorMessage: String? = null,
    val requiresAllFilesPermission: Boolean = false,
    val requiresPrivilegedBackend: AccessBackend? = null,
    val allowsRootFallback: Boolean = false,
    val effectiveBackend: AccessBackend? = null,
)

data class EntryPreviewDetails(
    val selinuxContext: String? = null,
    val textSnippet: String? = null,
    val apkInfoSummary: String? = null,
    val pdfInfoSummary: String? = null,
    val pdfCompactBadge: String? = null,
    val videoInfoSummary: String? = null,
    val videoCompactBadge: String? = null,
    val rawUid: Int? = null,
    val rawGid: Int? = null,
    val rawModeBits: Int? = null,
)
