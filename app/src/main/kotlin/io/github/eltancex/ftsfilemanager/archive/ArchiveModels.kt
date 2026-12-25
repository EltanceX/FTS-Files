package io.github.eltancex.ftsfilemanager.archive

import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

enum class ArchiveFormat(
    val label: String,
    val defaultExtension: String,
    val supportsCreate: Boolean = false,
    val supportsCreatePassword: Boolean = false,
    val supportsReadPassword: Boolean = false,
    val supportsSplit: Boolean = false,
    val supportsCompressionLevel: Boolean = false,
) {
    ZIP(
        label = "ZIP / APK",
        defaultExtension = ".zip",
        supportsCreate = true,
        supportsCreatePassword = true,
        supportsReadPassword = true,
        supportsSplit = true,
        supportsCompressionLevel = true,
    ),
    SEVEN_Z(
        label = "7Z 压缩包",
        defaultExtension = ".7z",
        supportsCreate = true,
        supportsCreatePassword = false,
        supportsReadPassword = true,
        supportsSplit = false,
        supportsCompressionLevel = true,
    ),
    TAR(
        label = "TAR 归档",
        defaultExtension = ".tar",
        supportsCreate = true,
    ),
    TAR_GZ(
        label = "TAR.GZ 压缩包",
        defaultExtension = ".tar.gz",
        supportsCreate = true,
        supportsCompressionLevel = true,
    ),
    TAR_BZ2(
        label = "TAR.BZ2 压缩包",
        defaultExtension = ".tar.bz2",
        supportsCreate = true,
        supportsCompressionLevel = true,
    ),
    TAR_XZ(
        label = "TAR.XZ 压缩包",
        defaultExtension = ".tar.xz",
        supportsCreate = true,
        supportsCompressionLevel = true,
    ),
    GZIP_SINGLE(
        label = "GZIP 单文件",
        defaultExtension = ".gz",
    ),
    BZIP2_SINGLE(
        label = "BZIP2 单文件",
        defaultExtension = ".bz2",
    ),
    XZ_SINGLE(
        label = "XZ 单文件",
        defaultExtension = ".xz",
    );

    companion object {
        private val ZIP_EXTS = setOf("zip", "apk", "jar", "apks", "xapk", "aab", "war", "ear", "epub")

        val creatableFormats: List<ArchiveFormat> = listOf(
            ZIP,
            SEVEN_Z,
            TAR_GZ,
            TAR_BZ2,
            TAR_XZ,
            TAR,
        )

        fun detect(fileName: String): ArchiveFormat? {
            val lower = fileName.lowercase(Locale.ROOT)
            return when {
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> TAR_GZ
                lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".tbz") -> TAR_BZ2
                lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> TAR_XZ
                lower.endsWith(".7z") -> SEVEN_Z
                lower.endsWith(".tar") -> TAR
                lower.endsWith(".gz") -> GZIP_SINGLE
                lower.endsWith(".bz2") -> BZIP2_SINGLE
                lower.endsWith(".xz") -> XZ_SINGLE
                else -> {
                    val ext = lower.substringAfterLast('.', "")
                    if (ext in ZIP_EXTS) ZIP else null
                }
            }
        }

        fun stripArchiveExtension(fileName: String): String {
            val lower = fileName.lowercase(Locale.ROOT)
            val compoundSuffixes = listOf(".tar.gz", ".tar.bz2", ".tar.xz", ".tgz", ".tbz2", ".tbz", ".txz")
            for (suffix in compoundSuffixes) {
                if (lower.endsWith(suffix) && fileName.length > suffix.length) {
                    return fileName.substring(0, fileName.length - suffix.length)
                }
            }
            return fileName.substringBeforeLast('.').ifBlank { "${fileName}_extracted" }
        }

        fun isSupportedArchive(fileName: String): Boolean = detect(fileName) != null
    }
}

enum class ArchiveCompressionLevel(
    val label: String,
    val deflateLevel: Int,
    val lzma2SafePreset: Int,
    val bzip2BlockSize: Int,
) {
    STORE("仅存储", deflateLevel = 0, lzma2SafePreset = 0, bzip2BlockSize = 1),
    FASTEST("最快", deflateLevel = 1, lzma2SafePreset = 1, bzip2BlockSize = 1),
    FAST("快速", deflateLevel = 3, lzma2SafePreset = 2, bzip2BlockSize = 3),
    NORMAL("标准", deflateLevel = 5, lzma2SafePreset = 4, bzip2BlockSize = 5),
    MAXIMUM("最大", deflateLevel = 7, lzma2SafePreset = 5, bzip2BlockSize = 7),
    ULTRA("极限", deflateLevel = 9, lzma2SafePreset = 6, bzip2BlockSize = 9),
}

enum class ZipEncryptionType(val label: String) {
    NONE("不加密"),
    AES_256("AES-256（推荐）"),
    AES_128("AES-128"),
    ZIP_STANDARD("ZipCrypto（传统）"),
}

data class ArchiveCreateOptions(
    val compressionLevel: ArchiveCompressionLevel = ArchiveCompressionLevel.NORMAL,
    val password: String? = null,
    val zipEncryption: ZipEncryptionType = ZipEncryptionType.NONE,
    val splitSizeBytes: Long? = null,
) {
    val effectiveZipEncryption: ZipEncryptionType
        get() = if (password.isNullOrEmpty()) ZipEncryptionType.NONE else zipEncryption

    companion object {
        const val MIN_ZIP_SPLIT_BYTES: Long = 65_536L // ZIP specification minimum split size (64 KiB)

        val SPLIT_SIZE_PRESETS: List<Pair<String, Long>> = listOf(
            "10 MiB" to 10L * 1024L * 1024L,
            "50 MiB" to 50L * 1024L * 1024L,
            "100 MiB" to 100L * 1024L * 1024L,
            "500 MiB" to 500L * 1024L * 1024L,
            "1 GiB" to 1024L * 1024L * 1024L,
        )
    }
}

class ArchivePasswordRequiredException(
    message: String,
    val wrongPassword: Boolean = false,
) : IOException(message)

data class ArchiveEntryInfo(
    val normalizedPath: String, // e.g. "META-INF/MANIFEST.MF" or "assets/config"
    val isDirectory: Boolean,
    val uncompressedSize: Long,
    val compressedSize: Long = -1L,
    val modifiedEpochMs: Long = 0L,
    val isSymlink: Boolean = false,
    val symlinkTarget: String? = null,
    val isEncrypted: Boolean = false,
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
    val isEncrypted: Boolean = false,
    val isSplitArchive: Boolean = false,
    val splitVolumeCount: Int = 1,
)

data class ArchiveVirtualNode(
    val name: String,
    val virtualPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val compressedBytes: Long,
    val modifiedEpochMs: Long,
    val childCount: Int = 0,
    val isEncrypted: Boolean = false,
) {
    val iconCategory: FileIconCategory
        get() = ArchiveMetadataFormatter.inferIconCategory(name, isDirectory)

    val typeLabel: String
        get() = ArchiveMetadataFormatter.inferTypeLabel(name, isDirectory)

    val modifiedLabel: String
        get() = ArchiveMetadataFormatter.formatModifiedTime(modifiedEpochMs)

    val compressionRatioPercent: Int?
        get() = ArchiveMetadataFormatter.computeCompressionRatioPercent(sizeBytes, compressedBytes)

    val compressionRatioLabel: String
        get() = ArchiveMetadataFormatter.formatCompressionRatio(sizeBytes, compressedBytes)
}

enum class ArchiveSortField(val label: String) {
    NAME("名称"),
    COMPRESSED_SIZE("压缩后大小"),
    UNCOMPRESSED_SIZE("原始大小"),
    TYPE("类型"),
    MODIFIED("修改日期"),
    RATIO("压缩率"),
}

data class ArchiveIntegrityReport(
    val ok: Boolean,
    val testedEntries: Int,
    val totalBytesVerified: Long,
    val failedEntries: List<String> = emptyList(),
    val summary: String,
    val cancelled: Boolean = false,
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
    val createdVolumePaths: List<String> = emptyList(),
)

object ArchiveMetadataFormatter {
    private val modifiedFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

    fun isMutableZipArchive(
        archivePath: String,
        format: ArchiveFormat,
        isSplitArchive: Boolean,
        isReadOnlyMount: Boolean,
    ): Boolean {
        if (format != ArchiveFormat.ZIP || isSplitArchive || isReadOnlyMount) return false
        return archivePath.trim().lowercase(Locale.ROOT).endsWith(".zip")
    }

    fun inferIconCategory(name: String, isDirectory: Boolean): FileIconCategory {
        if (isDirectory) return FileIconCategory.FOLDER
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "kt", "kts", "java", "cpp", "cc", "h", "hpp", "c", "py", "rs", "sh", "ps1", "xml", "json", "toml", "yaml", "yml", "js", "ts", "html", "css" ->
                FileIconCategory.CODE
            "md", "txt", "log", "csv", "conf", "prop", "ini", "rtf" -> FileIconCategory.DOCUMENT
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
            else -> if (ext.length == 3 && ext[0] == 'z' && ext[1].isDigit() && ext[2].isDigit()) {
                FileIconCategory.ARCHIVE
            } else {
                FileIconCategory.BINARY
            }
        }
    }

    fun inferTypeLabel(name: String, isDirectory: Boolean): String {
        if (isDirectory) return "文件夹"
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty() || ext == name.lowercase(Locale.ROOT)) return "文件"
        return when (ext) {
            "png" -> "PNG 文件"
            "jpg", "jpeg", "jfif" -> "JPEG 图像"
            "webp" -> "WEBP 图像"
            "gif" -> "GIF 动图"
            "bmp" -> "BMP 图像"
            "svg" -> "SVG 矢量图"
            "pdf" -> "PDF 文档"
            "txt" -> "文本文档"
            "md" -> "Markdown 文档"
            "json" -> "JSON 文件"
            "xml" -> "XML 文件"
            "yaml", "yml" -> "YAML 文件"
            "toml" -> "TOML 文件"
            "csv" -> "CSV 表格"
            "log" -> "日志文件"
            "kt", "kts" -> "Kotlin 源码"
            "java" -> "Java 源码"
            "c", "cpp", "cc", "h", "hpp" -> "C/C++ 源码"
            "py" -> "Python 脚本"
            "sh" -> "Shell 脚本"
            "ps1" -> "PowerShell 脚本"
            "zip" -> "ZIP 压缩包"
            "7z" -> "7Z 压缩包"
            "tar" -> "TAR 归档"
            "gz", "tgz" -> "GZIP 归档"
            "bz2", "tbz2" -> "BZIP2 归档"
            "xz", "txz" -> "XZ 归档"
            "apk", "apks", "xapk" -> "Android 安装包"
            "mp3" -> "MP3 音频"
            "flac" -> "FLAC 无损音频"
            "wav" -> "WAV 音频"
            "ogg", "opus" -> "OGG 音频"
            "m4a", "aac" -> "AAC 音频"
            "mid", "midi", "rmi", "smf" -> "MIDI 音频"
            "sf2" -> "SoundFont 音色库"
            "mp4", "m4v" -> "MP4 视频"
            "mkv" -> "MKV 视频"
            "mov" -> "MOV 视频"
            "webm" -> "WebM 视频"
            "avi" -> "AVI 视频"
            "so", "dll", "bin", "elf" -> "二进制文件"
            else -> "${ext.uppercase(Locale.ROOT)} 文件"
        }
    }

    fun formatModifiedTime(epochMs: Long): String {
        if (epochMs <= 0L) return "—"
        return runCatching {
            Instant.ofEpochMilli(epochMs)
                .atZone(ZoneId.systemDefault())
                .format(modifiedFormatter)
        }.getOrDefault("—")
    }

    fun computeCompressionRatioPercent(uncompressedBytes: Long, compressedBytes: Long): Int? {
        if (uncompressedBytes <= 0L || compressedBytes < 0L) return null
        val saved = (1.0 - (compressedBytes.toDouble() / uncompressedBytes.toDouble())) * 100.0
        return saved.roundToInt().coerceIn(-999, 100)
    }

    fun formatCompressionRatio(uncompressedBytes: Long, compressedBytes: Long): String {
        val pct = computeCompressionRatioPercent(uncompressedBytes, compressedBytes) ?: return "—"
        return "$pct%"
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 0L) return "—"
        return PathFormat.formatBytes(bytes)
    }
}
