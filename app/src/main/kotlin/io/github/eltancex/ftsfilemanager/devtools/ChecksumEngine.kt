package io.github.eltancex.ftsfilemanager.devtools

import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32

data class ChecksumResult(
    val path: String,
    val sizeBytes: Long,
    val crc32: String,
    val md5: String,
    val sha1: String,
    val sha256: String,
    val sha512: String,
    val elapsedMs: Long,
    val cancelled: Boolean = false,
)

enum class ChecksumMatchStatus {
    EMPTY,
    MATCHED,
    MISMATCH,
    INVALID_HEX,
}

data class ChecksumComparison(
    val status: ChecksumMatchStatus,
    val detectedAlgorithm: String? = null,
    val detail: String = "",
)

/**
 * Single-pass streaming multi-hash calculator (CRC32 + MD5 + SHA-1 + SHA-256 + SHA-512)
 * supporting Ordinary, Shizuku, and Root files via PosixOpsAdapter.
 */
object ChecksumEngine {
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    fun computeAll(
        path: String,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): ChecksumResult {
        val startMs = System.currentTimeMillis()
        val expectedTotal = ops.fileSizeNoFollow(path) ?: -1L

        val crc = CRC32()
        val md5 = MessageDigest.getInstance("MD5")
        val sha1 = MessageDigest.getInstance("SHA-1")
        val sha256 = MessageDigest.getInstance("SHA-256")
        val sha512 = MessageDigest.getInstance("SHA-512")

        var readTotal = 0L
        var lastReportMs = 0L
        val buffer = ByteArray(256 * 1024)

        ops.openInputStream(path).use { input ->
            while (true) {
                if (cancelled.get()) {
                    return ChecksumResult(
                        path = path,
                        sizeBytes = readTotal,
                        crc32 = "",
                        md5 = "",
                        sha1 = "",
                        sha256 = "",
                        sha512 = "",
                        elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
                        cancelled = true,
                    )
                }
                val n = input.read(buffer)
                if (n <= 0) break
                crc.update(buffer, 0, n)
                md5.update(buffer, 0, n)
                sha1.update(buffer, 0, n)
                sha256.update(buffer, 0, n)
                sha512.update(buffer, 0, n)
                readTotal += n

                val now = System.currentTimeMillis()
                if (now - lastReportMs >= 60L) {
                    lastReportMs = now
                    onProgress(readTotal, expectedTotal)
                }
            }
        }
        onProgress(readTotal, if (expectedTotal > 0L) expectedTotal else readTotal)

        return ChecksumResult(
            path = path,
            sizeBytes = readTotal,
            crc32 = String.format(Locale.US, "%08x", crc.value),
            md5 = toHex(md5.digest()),
            sha1 = toHex(sha1.digest()),
            sha256 = toHex(sha256.digest()),
            sha512 = toHex(sha512.digest()),
            elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
            cancelled = false,
        )
    }

    fun compareExpected(rawExpected: String, actual: ChecksumResult): ChecksumComparison {
        val stripped = rawExpected.trim()
            .replace(Regex("^(crc32|md5|sha-?1|sha-?256|sha-?512)\\s*[:=]\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[\\s:-]"), "")
            .lowercase(Locale.ROOT)
        if (stripped.isEmpty()) return ChecksumComparison(ChecksumMatchStatus.EMPTY)
        if (stripped.any { it !in '0'..'9' && it !in 'a'..'f' }) {
            return ChecksumComparison(ChecksumMatchStatus.INVALID_HEX, detail = "包含非十六进制字符")
        }
        val (algo, expectedActual) = when (stripped.length) {
            8 -> "CRC32" to actual.crc32
            32 -> "MD5" to actual.md5
            40 -> "SHA-1" to actual.sha1
            64 -> "SHA-256" to actual.sha256
            128 -> "SHA-512" to actual.sha512
            else -> return ChecksumComparison(
                ChecksumMatchStatus.INVALID_HEX,
                detail = "长度 ${stripped.length} 位不匹配常见哈希 (8/32/40/64/128)",
            )
        }
        return if (stripped == expectedActual) {
            ChecksumComparison(ChecksumMatchStatus.MATCHED, algo, "$algo 校验完全一致")
        } else {
            ChecksumComparison(ChecksumMatchStatus.MISMATCH, algo, "$algo 校验不匹配")
        }
    }

    private fun toHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(chars)
    }
}
