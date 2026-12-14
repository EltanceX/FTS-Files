package io.github.eltancex.ftsfilemanager.archive

import java.io.IOException
import java.util.Locale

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
