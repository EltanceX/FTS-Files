package io.github.eltancex.ftsfilemanager.open

import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.zip.GZIPInputStream

enum class DetectedContentKind(
    val label: String,
    val defaultMime: String,
) {
    PDF("PDF 文档", "application/pdf"),
    IMAGE("图像文件", "image/*"),
    FONT("字体文件", "font/*"),
    ARCHIVE("归档压缩包", "application/octet-stream"),
    MIDI("MIDI 音频", "audio/midi"),
    AUDIO("音频文件", "audio/*"),
    VIDEO("视频文件", "video/*"),
    TEXT("纯文本 / 代码", "text/plain"),
    EMPTY("空文件 (0 字节)", "text/plain"),
    BINARY("二进制文件", "application/octet-stream"),
}

data class ContentInspectionResult(
    val kind: DetectedContentKind,
    val formatDetail: String,
    val mimeType: String,
    val detectedArchiveFormat: ArchiveFormat? = null,
    val recommendedTargets: List<BuiltInOpenTarget>,
    val isReliableMagic: Boolean,
    val bytesSampled: Int = 0,
)

sealed interface BuiltInTargetCompatibility {
    data object Supported : BuiltInTargetCompatibility
    data class Unsupported(
        val reason: String,
        val suggestedTarget: BuiltInOpenTarget?,
    ) : BuiltInTargetCompatibility
}

/**
 * Extension-agnostic magic-byte and structure inspector supporting all VFS backends
 * (Ordinary, Root, Shizuku, SMB, SFTP, FTP) by peeking at most 8 KiB of file header bytes.
 */
object FileContentInspector {
    const val DEFAULT_PROBE_BYTES = 8 * 1024

    fun inspectFile(
        path: String,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        fileNameHint: String = PathFormat.fileName(path),
        maxProbeBytes: Int = DEFAULT_PROBE_BYTES,
    ): ContentInspectionResult {
        val sample = readHeaderBytes(path, ops, maxProbeBytes)
        return inspectBytes(sample, fileNameHint)
    }

    fun readHeaderBytes(
        path: String,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        maxProbeBytes: Int = DEFAULT_PROBE_BYTES,
    ): ByteArray {
        val cap = maxProbeBytes.coerceIn(64, 64 * 1024)
        return ops.openInputStream(path).use { input ->
            val buf = ByteArray(cap)
            var offset = 0
            while (offset < cap) {
                val n = input.read(buf, offset, cap - offset)
                if (n <= 0) break
                offset += n
            }
            if (offset == buf.size) buf else buf.copyOf(offset)
        }
    }

    fun isMidiMagic(bytes: ByteArray): Boolean {
        if (bytes.size >= 4 && matchesAscii(bytes, 0, "MThd")) return true
        if (bytes.size >= 12 && matchesAscii(bytes, 0, "RIFF") && matchesAscii(bytes, 8, "RMID")) return true
        return false
    }

    fun inspectBytes(
        bytes: ByteArray,
        fileNameHint: String = "",
    ): ContentInspectionResult {
        val n = bytes.size
        if (n == 0) {
            return ContentInspectionResult(
                kind = DetectedContentKind.EMPTY,
                formatDetail = "空文件 (0 字节)",
                mimeType = "text/plain",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.TEXT_EDITOR,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
                bytesSampled = 0,
            )
        }

        // 1. PDF (%PDF- anywhere within first 1024 bytes per PDF spec)
        if (findAsciiInPrefix(bytes, "%PDF-", minOf(n, 1024)) >= 0) {
            return ContentInspectionResult(
                kind = DetectedContentKind.PDF,
                formatDetail = "PDF 文档",
                mimeType = "application/pdf",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.PDF_VIEWER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
                bytesSampled = n,
            )
        }

        // 2. Images
        detectImage(bytes)?.let { (detail, mime) ->
            return ContentInspectionResult(
                kind = DetectedContentKind.IMAGE,
                formatDetail = detail,
                mimeType = mime,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.IMAGE_VIEWER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
                bytesSampled = n,
            )
        }

        // 3. Fonts (TTF / OTF / TTC / WOFF / WOFF2)
        detectFont(bytes)?.let { (detail, mime) ->
            return ContentInspectionResult(
                kind = DetectedContentKind.FONT,
                formatDetail = detail,
                mimeType = mime,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.FONT_VIEWER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
                bytesSampled = n,
            )
        }

        // 4. Archives (ZIP / 7Z / GZIP / BZIP2 / XZ / TAR / RAR / ZSTD)
        detectArchive(bytes, fileNameHint)?.let { detected ->
            return detected.copy(bytesSampled = n)
        }

        // 5. MIDI (SMF / RMID)
        if (isMidiMagic(bytes)) {
            return ContentInspectionResult(
                kind = DetectedContentKind.MIDI,
                formatDetail = if (matchesAscii(bytes, 0, "RIFF")) "RIFF MIDI (RMID)" else "标准 MIDI (SMF)",
                mimeType = "audio/midi",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.AUDIO_PLAYER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
                bytesSampled = n,
            )
        }

        // 6. Video & ISO BMFF containers (MP4 / MOV / MKV / WebM / AVI / FLV / MPEG-TS / MPEG-PS / ASF)
        detectVideoOrContainer(bytes)?.let { detected ->
            return detected.copy(bytesSampled = n)
        }

        // 7. Audio (FLAC / OGG / WAV / AIFF / AMR / MP3)
        detectAudio(bytes)?.let { (detail, mime) ->
            return ContentInspectionResult(
                kind = DetectedContentKind.AUDIO,
                formatDetail = detail,
                mimeType = mime,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.AUDIO_PLAYER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
                bytesSampled = n,
            )
        }

        // 8. Known non-media developer binaries (ELF / DEX / SQLite / PE / Mach-O / Java Class / WebAssembly)
        detectKnownBinary(bytes)?.let { detail ->
            return ContentInspectionResult(
                kind = DetectedContentKind.BINARY,
                formatDetail = detail,
                mimeType = "application/octet-stream",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
                bytesSampled = n,
            )
        }

        // 9. Text vs generic binary heuristic
        if (looksLikeText(bytes)) {
            val detail = detectTextSubType(bytes, fileNameHint)
            return ContentInspectionResult(
                kind = DetectedContentKind.TEXT,
                formatDetail = detail,
                mimeType = "text/plain",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.TEXT_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                    BuiltInOpenTarget.HEX_EDITOR,
                ),
                isReliableMagic = false,
                bytesSampled = n,
            )
        }

        return ContentInspectionResult(
            kind = DetectedContentKind.BINARY,
            formatDetail = "未知二进制数据",
            mimeType = "application/octet-stream",
            recommendedTargets = listOf(
                BuiltInOpenTarget.HEX_EDITOR,
                BuiltInOpenTarget.READ_ONLY_VIEWER,
                BuiltInOpenTarget.TEXT_EDITOR,
            ),
            isReliableMagic = false,
            bytesSampled = n,
        )
    }

    /**
     * Checks whether [target] can reasonably open a file whose inspected content is [result].
     * Always allows universal developer tools (TextEditor, HexEditor, ReadOnlyViewer).
     * For media players, allows unrecognized binary streams to fall through to ExoPlayer sniffing
     * while cleanly rejecting files whose magic clearly identifies a non-media format (e.g. PDF/PNG/ZIP/Text).
     */
    fun checkTargetCompatibility(
        target: BuiltInOpenTarget,
        result: ContentInspectionResult,
    ): BuiltInTargetCompatibility {
        val suggested = result.recommendedTargets.firstOrNull { it != target }
        return when (target) {
            BuiltInOpenTarget.TEXT_EDITOR,
            BuiltInOpenTarget.HEX_EDITOR,
            BuiltInOpenTarget.READ_ONLY_VIEWER,
            -> BuiltInTargetCompatibility.Supported

            BuiltInOpenTarget.IMAGE_VIEWER -> {
                if (result.kind == DetectedContentKind.IMAGE) {
                    BuiltInTargetCompatibility.Supported
                } else {
                    BuiltInTargetCompatibility.Unsupported(
                        reason = "内置图片查看器不支持此文件：检测到实际内容为「${result.formatDetail}」",
                        suggestedTarget = suggested,
                    )
                }
            }

            BuiltInOpenTarget.PDF_VIEWER -> {
                if (result.kind == DetectedContentKind.PDF) {
                    BuiltInTargetCompatibility.Supported
                } else {
                    BuiltInTargetCompatibility.Unsupported(
                        reason = "内置 PDF 查看器不支持此文件：检测到实际内容为「${result.formatDetail}」",
                        suggestedTarget = suggested,
                    )
                }
            }

            BuiltInOpenTarget.FONT_VIEWER -> {
                if (result.kind == DetectedContentKind.FONT) {
                    BuiltInTargetCompatibility.Supported
                } else {
                    BuiltInTargetCompatibility.Unsupported(
                        reason = "内置字体查看器不支持此文件：检测到实际内容为「${result.formatDetail}」（当前支持 TTF / OTF / TTC / OTC / WOFF / WOFF2）",
                        suggestedTarget = suggested,
                    )
                }
            }

            BuiltInOpenTarget.ARCHIVE_BROWSER -> {
                if (result.detectedArchiveFormat != null) {
                    BuiltInTargetCompatibility.Supported
                } else {
                    BuiltInTargetCompatibility.Unsupported(
                        reason = "内置归档浏览器不支持此文件：检测到实际内容为「${result.formatDetail}」（当前支持 ZIP / 7Z / TAR / GZ / BZ2 / XZ）",
                        suggestedTarget = suggested,
                    )
                }
            }

            BuiltInOpenTarget.AUDIO_PLAYER -> {
                val allowed = result.kind == DetectedContentKind.MIDI ||
                    result.kind == DetectedContentKind.AUDIO ||
                    result.kind == DetectedContentKind.VIDEO ||
                    (result.kind == DetectedContentKind.BINARY && !result.isReliableMagic)
                if (allowed) {
                    BuiltInTargetCompatibility.Supported
                } else {
                    BuiltInTargetCompatibility.Unsupported(
                        reason = "内置音乐播放器不支持此文件：检测到实际内容为「${result.formatDetail}」",
                        suggestedTarget = suggested,
                    )
                }
            }

            BuiltInOpenTarget.VIDEO_PLAYER -> {
                val allowed = result.kind == DetectedContentKind.VIDEO ||
                    result.kind == DetectedContentKind.AUDIO ||
                    (result.kind == DetectedContentKind.BINARY && !result.isReliableMagic)
                if (allowed) {
                    BuiltInTargetCompatibility.Supported
                } else {
                    BuiltInTargetCompatibility.Unsupported(
                        reason = "内置视频播放器不支持此文件：检测到实际内容为「${result.formatDetail}」",
                        suggestedTarget = suggested,
                    )
                }
            }
        }
    }

    private fun detectImage(bytes: ByteArray): Pair<String, String>? {
        val n = bytes.size
        // PNG
        if (n >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()
        ) {
            return "PNG 图像" to "image/png"
        }
        // JPEG
        if (n >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return "JPEG 图像" to "image/jpeg"
        }
        // GIF
        if (n >= 6 && (matchesAscii(bytes, 0, "GIF87a") || matchesAscii(bytes, 0, "GIF89a"))) {
            return "GIF 动图 / 图像" to "image/gif"
        }
        // WebP
        if (n >= 12 && matchesAscii(bytes, 0, "RIFF") && matchesAscii(bytes, 8, "WEBP")) {
            return "WebP 图像" to "image/webp"
        }
        // BMP (verify reasonable DIB header size at offset 14 to avoid false positives on text starting with "BM")
        if (n >= 18 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) {
            val dibSize = readLe32(bytes, 14)
            if (dibSize in setOf(12, 40, 52, 56, 108, 124)) {
                return "BMP 位图" to "image/bmp"
            }
        }
        // ICO / CUR
        if (n >= 6 &&
            bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
            (bytes[2] == 0x01.toByte() || bytes[2] == 0x02.toByte()) &&
            bytes[3] == 0x00.toByte()
        ) {
            val imgCount = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8)
            if (imgCount in 1..64 && n >= 22) {
                return "ICO 图标" to "image/x-icon"
            }
        }
        // HEIF / HEIC / AVIF (ISO BMFF ftyp)
        if (n >= 12 && matchesAscii(bytes, 4, "ftyp")) {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII)
            when (brand) {
                "heic", "heix", "hevc", "hevx", "mif1", "msf1" -> return "HEIF / HEIC 图像" to "image/heic"
                "avif", "avis" -> return "AVIF 图像" to "image/avif"
            }
        }
        return null
    }

    private fun detectFont(bytes: ByteArray): Pair<String, String>? {
        val n = bytes.size
        if (n < 12) return null
        if (matchesAscii(bytes, 0, "wOF2")) return "WOFF2 字体" to "font/woff2"
        if (matchesAscii(bytes, 0, "wOFF")) return "WOFF 字体" to "font/woff"
        if (matchesAscii(bytes, 0, "OTTO")) return "OpenType (OTF) 字体" to "font/otf"
        if (matchesAscii(bytes, 0, "ttcf")) {
            val major = readBe16(bytes, 4)
            if (major == 1 || major == 2) return "TrueType 字体合集 (TTC)" to "font/collection"
        }
        // TrueType sfnt: 0x00010000 or "true", validate sfnt numTables/searchRange consistency
        val isTtfTag = (bytes[0] == 0x00.toByte() && bytes[1] == 0x01.toByte() &&
            bytes[2] == 0x00.toByte() && bytes[3] == 0x00.toByte()) ||
            matchesAscii(bytes, 0, "true")
        if (isTtfTag) {
            val numTables = readBe16(bytes, 4)
            val searchRange = readBe16(bytes, 6)
            val entrySelector = readBe16(bytes, 8)
            val rangeShift = readBe16(bytes, 10)
            if (numTables in 4..256 &&
                searchRange > 0 && (searchRange % 16 == 0) &&
                entrySelector in 1..10 &&
                rangeShift == numTables * 16 - searchRange
            ) {
                return "TrueType (TTF) 字体" to "font/ttf"
            }
        }
        return null
    }

    private fun detectArchive(bytes: ByteArray, fileNameHint: String): ContentInspectionResult? {
        val n = bytes.size
        val lowerName = fileNameHint.lowercase(Locale.ROOT)
        // ZIP (local file header PK\x03\x04, empty archive PK\x05\x06, spanned PK\x07\x08)
        if (n >= 4 &&
            bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()) ||
                (bytes[2] == 0x07.toByte() && bytes[3] == 0x08.toByte()))
        ) {
            val label = if (lowerName.endsWith(".apk")) "APK / ZIP 归档" else "ZIP 压缩包"
            return ContentInspectionResult(
                kind = DetectedContentKind.ARCHIVE,
                formatDetail = label,
                mimeType = "application/zip",
                detectedArchiveFormat = ArchiveFormat.ZIP,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.ARCHIVE_BROWSER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
            )
        }
        // 7-Zip
        if (n >= 6 &&
            bytes[0] == 0x37.toByte() && bytes[1] == 0x7A.toByte() &&
            bytes[2] == 0xBC.toByte() && bytes[3] == 0xAF.toByte() &&
            bytes[4] == 0x27.toByte() && bytes[5] == 0x1C.toByte()
        ) {
            return ContentInspectionResult(
                kind = DetectedContentKind.ARCHIVE,
                formatDetail = "7Z 压缩包",
                mimeType = "application/x-7z-compressed",
                detectedArchiveFormat = ArchiveFormat.SEVEN_Z,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.ARCHIVE_BROWSER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
            )
        }
        // GZIP (distinguish TAR.GZ vs single GZ by peeking decompressed header for ustar!)
        if (n >= 3 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte() && bytes[2] == 0x08.toByte()) {
            val isTarGz = lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz") || isGzipContainingTar(bytes)
            val fmt = if (isTarGz) ArchiveFormat.TAR_GZ else ArchiveFormat.GZIP_SINGLE
            return ContentInspectionResult(
                kind = DetectedContentKind.ARCHIVE,
                formatDetail = if (isTarGz) "TAR.GZ 归档压缩包" else "GZIP 压缩文件",
                mimeType = "application/gzip",
                detectedArchiveFormat = fmt,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.ARCHIVE_BROWSER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
            )
        }
        // BZIP2
        if (n >= 4 && matchesAscii(bytes, 0, "BZh") && bytes[3] in '1'.code.toByte()..'9'.code.toByte()) {
            val isTarBz2 = lowerName.endsWith(".tar.bz2") || lowerName.endsWith(".tbz2") || lowerName.endsWith(".tbz")
            val fmt = if (isTarBz2) ArchiveFormat.TAR_BZ2 else ArchiveFormat.BZIP2_SINGLE
            return ContentInspectionResult(
                kind = DetectedContentKind.ARCHIVE,
                formatDetail = if (isTarBz2) "TAR.BZ2 压缩包" else "BZIP2 压缩文件",
                mimeType = "application/x-bzip2",
                detectedArchiveFormat = fmt,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.ARCHIVE_BROWSER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
            )
        }
        // XZ
        if (n >= 6 &&
            bytes[0] == 0xFD.toByte() && bytes[1] == 0x37.toByte() &&
            bytes[2] == 0x7A.toByte() && bytes[3] == 0x58.toByte() &&
            bytes[4] == 0x5A.toByte() && bytes[5] == 0x00.toByte()
        ) {
            val isTarXz = lowerName.endsWith(".tar.xz") || lowerName.endsWith(".txz")
            val fmt = if (isTarXz) ArchiveFormat.TAR_XZ else ArchiveFormat.XZ_SINGLE
            return ContentInspectionResult(
                kind = DetectedContentKind.ARCHIVE,
                formatDetail = if (isTarXz) "TAR.XZ 压缩包" else "XZ 压缩文件",
                mimeType = "application/x-xz",
                detectedArchiveFormat = fmt,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.ARCHIVE_BROWSER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
            )
        }
        // POSIX / GNU TAR ("ustar" at offset 257)
        if (n >= 265 && matchesAscii(bytes, 257, "ustar")) {
            return ContentInspectionResult(
                kind = DetectedContentKind.ARCHIVE,
                formatDetail = "TAR 归档",
                mimeType = "application/x-tar",
                detectedArchiveFormat = ArchiveFormat.TAR,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.ARCHIVE_BROWSER,
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
            )
        }
        // RAR (recognized so we give a clear message instead of misclassifying as binary)
        if (n >= 7 && matchesAscii(bytes, 0, "Rar!") && bytes[4] == 0x1A.toByte() && bytes[5] == 0x07.toByte()) {
            return ContentInspectionResult(
                kind = DetectedContentKind.ARCHIVE,
                formatDetail = "RAR 压缩包（暂未内置解压）",
                mimeType = "application/vnd.rar",
                detectedArchiveFormat = null,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
            )
        }
        // ZSTD
        if (n >= 4 &&
            bytes[0] == 0x28.toByte() && bytes[1] == 0xB5.toByte() &&
            bytes[2] == 0x2F.toByte() && bytes[3] == 0xFD.toByte()
        ) {
            return ContentInspectionResult(
                kind = DetectedContentKind.ARCHIVE,
                formatDetail = "Zstandard (ZST) 压缩包",
                mimeType = "application/zstd",
                detectedArchiveFormat = null,
                recommendedTargets = listOf(
                    BuiltInOpenTarget.HEX_EDITOR,
                    BuiltInOpenTarget.READ_ONLY_VIEWER,
                ),
                isReliableMagic = true,
            )
        }
        return null
    }

    private fun isGzipContainingTar(bytes: ByteArray): Boolean {
        return runCatching {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { gis ->
                val header = ByteArray(512)
                var read = 0
                while (read < header.size) {
                    val c = gis.read(header, read, header.size - read)
                    if (c <= 0) break
                    read += c
                }
                read >= 265 && matchesAscii(header, 257, "ustar")
            }
        }.getOrDefault(false)
    }

    private fun detectVideoOrContainer(bytes: ByteArray): ContentInspectionResult? {
        val n = bytes.size
        // ISO BMFF (MP4 / M4A / MOV / 3GP / M4V)
        if (n >= 12 && matchesAscii(bytes, 4, "ftyp")) {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII)
            if (brand == "M4A " || brand == "M4B " || brand == "M4P ") {
                return ContentInspectionResult(
                    kind = DetectedContentKind.AUDIO,
                    formatDetail = "M4A / AAC 音频",
                    mimeType = "audio/mp4",
                    recommendedTargets = listOf(
                        BuiltInOpenTarget.AUDIO_PLAYER,
                        BuiltInOpenTarget.VIDEO_PLAYER,
                        BuiltInOpenTarget.HEX_EDITOR,
                    ),
                    isReliableMagic = true,
                )
            }
            val videoDetail = when {
                brand.startsWith("qt") -> "QuickTime (MOV) 视频"
                brand.startsWith("3gp") || brand.startsWith("3g2") -> "3GP 视频"
                else -> "MP4 / ISO 媒体视频"
            }
            return ContentInspectionResult(
                kind = DetectedContentKind.VIDEO,
                formatDetail = videoDetail,
                mimeType = "video/mp4",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.VIDEO_PLAYER,
                    BuiltInOpenTarget.AUDIO_PLAYER,
                    BuiltInOpenTarget.HEX_EDITOR,
                ),
                isReliableMagic = true,
            )
        }
        // Matroska / WebM (EBML 0x1A45DFA3)
        if (n >= 4 &&
            bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()
        ) {
            val isWebm = findAsciiInPrefix(bytes, "webm", minOf(n, 64)) >= 0
            return ContentInspectionResult(
                kind = DetectedContentKind.VIDEO,
                formatDetail = if (isWebm) "WebM 媒体" else "Matroska (MKV) 媒体",
                mimeType = if (isWebm) "video/webm" else "video/x-matroska",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.VIDEO_PLAYER,
                    BuiltInOpenTarget.AUDIO_PLAYER,
                    BuiltInOpenTarget.HEX_EDITOR,
                ),
                isReliableMagic = true,
            )
        }
        // AVI
        if (n >= 12 && matchesAscii(bytes, 0, "RIFF") && matchesAscii(bytes, 8, "AVI ")) {
            return ContentInspectionResult(
                kind = DetectedContentKind.VIDEO,
                formatDetail = "AVI 视频",
                mimeType = "video/x-msvideo",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.VIDEO_PLAYER,
                    BuiltInOpenTarget.AUDIO_PLAYER,
                    BuiltInOpenTarget.HEX_EDITOR,
                ),
                isReliableMagic = true,
            )
        }
        // FLV
        if (n >= 4 && matchesAscii(bytes, 0, "FLV") && bytes[3] == 0x01.toByte()) {
            return ContentInspectionResult(
                kind = DetectedContentKind.VIDEO,
                formatDetail = "FLV 视频",
                mimeType = "video/x-flv",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.VIDEO_PLAYER,
                    BuiltInOpenTarget.AUDIO_PLAYER,
                    BuiltInOpenTarget.HEX_EDITOR,
                ),
                isReliableMagic = true,
            )
        }
        // ASF / WMV
        if (n >= 16 &&
            bytes[0] == 0x30.toByte() && bytes[1] == 0x26.toByte() &&
            bytes[2] == 0xB2.toByte() && bytes[3] == 0x75.toByte() &&
            bytes[4] == 0x8E.toByte() && bytes[5] == 0x66.toByte() &&
            bytes[6] == 0xCF.toByte() && bytes[7] == 0x11.toByte()
        ) {
            return ContentInspectionResult(
                kind = DetectedContentKind.VIDEO,
                formatDetail = "ASF / WMV 媒体",
                mimeType = "video/x-ms-wmv",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.VIDEO_PLAYER,
                    BuiltInOpenTarget.AUDIO_PLAYER,
                    BuiltInOpenTarget.HEX_EDITOR,
                ),
                isReliableMagic = true,
            )
        }
        // MPEG-TS (188-byte or 192-byte M2TS sync word 0x47 repeated 3 times)
        if (hasMpegTsSync(bytes, 188) || hasMpegTsSync(bytes, 192)) {
            return ContentInspectionResult(
                kind = DetectedContentKind.VIDEO,
                formatDetail = "MPEG-TS 传输流视频",
                mimeType = "video/mp2t",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.VIDEO_PLAYER,
                    BuiltInOpenTarget.AUDIO_PLAYER,
                    BuiltInOpenTarget.HEX_EDITOR,
                ),
                isReliableMagic = true,
            )
        }
        // MPEG-PS
        if (n >= 4 &&
            bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
            bytes[2] == 0x01.toByte() && bytes[3] == 0xBA.toByte()
        ) {
            return ContentInspectionResult(
                kind = DetectedContentKind.VIDEO,
                formatDetail = "MPEG-PS 视频",
                mimeType = "video/mpeg",
                recommendedTargets = listOf(
                    BuiltInOpenTarget.VIDEO_PLAYER,
                    BuiltInOpenTarget.AUDIO_PLAYER,
                    BuiltInOpenTarget.HEX_EDITOR,
                ),
                isReliableMagic = true,
            )
        }
        return null
    }

    private fun hasMpegTsSync(bytes: ByteArray, stride: Int): Boolean {
        val required = stride * 2 + 1
        if (bytes.size < required) return false
        val scanLimit = minOf(bytes.size - stride * 2, 2048)
        for (i in 0 until scanLimit) {
            if (bytes[i] == 0x47.toByte() &&
                bytes[i + stride] == 0x47.toByte() &&
                bytes[i + stride * 2] == 0x47.toByte()
            ) {
                return true
            }
        }
        return false
    }

    private fun detectAudio(bytes: ByteArray): Pair<String, String>? {
        val n = bytes.size
        if (n >= 4 && matchesAscii(bytes, 0, "fLaC")) return "FLAC 无损音频" to "audio/flac"
        if (n >= 4 && matchesAscii(bytes, 0, "OggS")) return "OGG / Opus 音频" to "audio/ogg"
        if (n >= 12 && matchesAscii(bytes, 0, "RIFF") && matchesAscii(bytes, 8, "WAVE")) {
            return "WAV 音频" to "audio/wav"
        }
        if (n >= 12 && matchesAscii(bytes, 0, "FORM") &&
            (matchesAscii(bytes, 8, "AIFF") || matchesAscii(bytes, 8, "AIFC"))
        ) {
            return "AIFF 音频" to "audio/aiff"
        }
        if (n >= 6 && matchesAscii(bytes, 0, "#!AMR")) return "AMR 音频" to "audio/amr"
        if (n >= 3 && matchesAscii(bytes, 0, "ID3")) return "MP3 音频 (ID3)" to "audio/mpeg"
        // Raw MP3 frame sync (MPEG-1/2 Layer III)
        if (n >= 4 &&
            bytes[0] == 0xFF.toByte() &&
            ((bytes[1].toInt() and 0xE0) == 0xE0)
        ) {
            val versionBits = (bytes[1].toInt() shr 3) and 0x3
            val layerBits = (bytes[1].toInt() shr 1) and 0x3
            val bitrateIdx = (bytes[2].toInt() shr 4) and 0xF
            val sampleRateIdx = (bytes[2].toInt() shr 2) and 0x3
            if (versionBits != 1 && layerBits != 0 && bitrateIdx in 1..14 && sampleRateIdx != 3) {
                return "MP3 / MPEG 音频" to "audio/mpeg"
            }
        }
        return null
    }

    private fun detectKnownBinary(bytes: ByteArray): String? {
        val n = bytes.size
        if (n >= 4 &&
            bytes[0] == 0x7F.toByte() && bytes[1] == 'E'.code.toByte() &&
            bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()
        ) {
            return "ELF 可执行 / 动态库文件"
        }
        if (n >= 8 && matchesAscii(bytes, 0, "dex\n")) return "Android DEX 字节码"
        if (n >= 16 && matchesAscii(bytes, 0, "SQLite format 3\u0000")) return "SQLite 3 数据库"
        if (n >= 4 &&
            bytes[0] == 0xCA.toByte() && bytes[1] == 0xFE.toByte() &&
            bytes[2] == 0xBA.toByte() && bytes[3] == 0xBE.toByte()
        ) {
            return "Java Class / Mach-O 字节码"
        }
        if (n >= 4 &&
            bytes[0] == 0x00.toByte() && bytes[1] == 'a'.code.toByte() &&
            bytes[2] == 's'.code.toByte() && bytes[3] == 'm'.code.toByte()
        ) {
            return "WebAssembly (WASM) 二进制"
        }
        if (n >= 64 && bytes[0] == 'M'.code.toByte() && bytes[1] == 'Z'.code.toByte()) {
            val peOffset = readLe32(bytes, 60)
            if (peOffset in 64..(n - 4) && matchesAscii(bytes, peOffset, "PE\u0000\u0000")) {
                return "Windows PE 可执行文件"
            }
        }
        return null
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        val n = bytes.size
        // UTF-8 BOM
        if (n >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return true
        }
        // UTF-16 LE / BE BOM
        if (n >= 2 &&
            ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
                (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
        ) {
            return true
        }
        var controlCount = 0
        for (i in 0 until n) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return false
            if (b < 0x09 || (b in 0x0E..0x1F && b != 0x1B)) {
                controlCount++
            }
        }
        return (controlCount.toFloat() / n.toFloat()) <= 0.02f
    }

    private fun detectTextSubType(bytes: ByteArray, fileNameHint: String): String {
        val textPrefix = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return when {
            textPrefix.startsWith("#!") -> "脚本文件 (Shebang)"
            textPrefix.startsWith("<?xml") -> "XML 文档"
            textPrefix.startsWith("<!DOCTYPE html", ignoreCase = true) ||
                textPrefix.startsWith("<html", ignoreCase = true) -> "HTML 文档"
            textPrefix.startsWith("<svg", ignoreCase = true) -> "SVG 矢量图"
            (textPrefix.startsWith("{") || textPrefix.startsWith("[")) &&
                (textPrefix.contains("\":") || textPrefix.contains("\": ")) -> "JSON 文本"
            BuiltInFileRouter.isTextEditableFileName(fileNameHint) -> "纯文本 / 代码"
            else -> "纯文本文件"
        }
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, ascii: String): Boolean {
        if (offset < 0 || offset + ascii.length > bytes.size) return false
        for (i in ascii.indices) {
            if (bytes[offset + i] != ascii[i].code.toByte()) return false
        }
        return true
    }

    private fun findAsciiInPrefix(bytes: ByteArray, needle: String, limit: Int): Int {
        val end = minOf(limit, bytes.size) - needle.length
        if (end < 0) return -1
        for (i in 0..end) {
            if (matchesAscii(bytes, i, needle)) return i
        }
        return -1
    }

    private fun readBe16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun readLe32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
