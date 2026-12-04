package io.github.eltancex.ftsfilemanager.archive

import java.util.Locale

enum class ArchiveFormat(val label: String, val defaultExtension: String) {
    ZIP("ZIP / APK", ".zip"),
    TAR("TAR 归档", ".tar"),
    TAR_GZ("TAR.GZ 压缩包", ".tar.gz"),
    GZIP_SINGLE("GZIP 单文件", ".gz");

    companion object {
        private val ZIP_EXTS = setOf("zip", "apk", "jar", "apks", "xapk", "aab", "war", "ear", "epub")

        fun detect(fileName: String): ArchiveFormat? {
            val lower = fileName.lowercase(Locale.ROOT)
            return when {
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> TAR_GZ
                lower.endsWith(".tar") -> TAR
                lower.endsWith(".gz") -> GZIP_SINGLE
                else -> {
                    val ext = lower.substringAfterLast('.', "")
                    if (ext in ZIP_EXTS) ZIP else null
                }
            }
        }

        fun isSupportedArchive(fileName: String): Boolean = detect(fileName) != null
    }
}

data class ArchiveEntryInfo(
    val normalizedPath: String, // e.g. "META-INF/MANIFEST.MF" or "assets/config"
    val isDirectory: Boolean,
    val uncompressedSize: Long,
    val compressedSize: Long = -1L,
    val modifiedEpochMs: Long = 0L,
    val isSymlink: Boolean = false,
    val symlinkTarget: String? = null,
) {
    val name: String
        get() = normalizedPath.trimEnd('/').substringAfterLast('/')
}

data class ArchiveListing(
    val archivePath: String,
    val format: ArchiveFormat,
    val entries: List<ArchiveEntryInfo>,
    val totalUncompressedBytes: Long,
    val totalCompressedBytes: Long,
)

data class ArchiveVirtualNode(
    val name: String,
    val virtualPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val compressedBytes: Long,
    val modifiedEpochMs: Long,
    val childCount: Int = 0,
)

data class ArchiveProgress(
    val currentEntry: String,
    val processedEntries: Int,
    val totalEntries: Int,
    val processedBytes: Long,
)

data class ArchiveOperationResult(
    val outputPath: String,
    val entryCount: Int,
    val totalBytes: Long,
    val cancelled: Boolean = false,
)
