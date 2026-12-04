package io.github.eltancex.ftsfilemanager.devtools

import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

data class FileWindowSlice(
    val path: String,
    val totalBytes: Long,
    val offsetBytes: Long,
    val bytes: ByteArray,
) {
    val endOffsetBytes: Long get() = offsetBytes + bytes.size
    val hasPrev: Boolean get() = offsetBytes > 0L
    val hasNext: Boolean get() = endOffsetBytes < totalBytes
}

data class JsonFormatResult(
    val formatted: String,
    val valid: Boolean,
    val errorDetail: String? = null,
)

/**
 * OOM-safe random-access / paged file reader for large logs (50MB+), JSON inspection, and Hex dump.
 * Uses FileChannel.position() (kernel lseek) on both Ordinary FileInputStream and Root/Shizuku
 * ParcelFileDescriptor.AutoCloseInputStream so seeking to any offset is O(1).
 */
object PagedFileReader {
    const val DEFAULT_TEXT_PAGE_BYTES = 64 * 1024
    const val DEFAULT_HEX_PAGE_BYTES = 4 * 1024

    fun readWindow(
        path: String,
        offsetBytes: Long,
        windowSizeBytes: Int,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
    ): FileWindowSlice {
        val total = (ops.fileSizeNoFollow(path) ?: 0L).coerceAtLeast(0L)
        val safeOffset = if (total == 0L) 0L else offsetBytes.coerceIn(0L, (total - 1L).coerceAtLeast(0L))
        val targetRead = windowSizeBytes.coerceIn(256, 256 * 1024)

        val chunk = ByteArray(targetRead)
        var filled = 0
        ops.openInputStream(path).use { stream ->
            if (safeOffset > 0L) {
                if (stream is FileInputStream) {
                    stream.channel.position(safeOffset)
                } else {
                    var rem = safeOffset
                    while (rem > 0L) {
                        val skipped = stream.skip(rem)
                        if (skipped <= 0L) break
                        rem -= skipped
                    }
                }
            }
            while (filled < targetRead) {
                val n = stream.read(chunk, filled, targetRead - filled)
                if (n <= 0) break
                filled += n
            }
        }
        val actualBytes = if (filled == chunk.size) chunk else chunk.copyOf(filled)
        val effectiveTotal = maxOf(total, safeOffset + actualBytes.size)
        return FileWindowSlice(
            path = path,
            totalBytes = effectiveTotal,
            offsetBytes = safeOffset,
            bytes = actualBytes,
        )
    }

    fun decodeTextWithLineNumbers(bytes: ByteArray, startLineNumber: Int = 1): Pair<String, Int> {
        val text = String(bytes, StandardCharsets.UTF_8).removePrefix("\uFEFF")
        val lines = text.split('\n')
        val maxLineNum = startLineNumber + lines.size - 1
        val width = maxLineNum.toString().length.coerceAtLeast(4)
        val sb = StringBuilder(text.length + lines.size * (width + 4))
        for (i in lines.indices) {
            if (i > 0) sb.append('\n')
            val num = (startLineNumber + i).toString().padStart(width, ' ')
            sb.append(num).append(" │ ").append(lines[i].trimEnd('\r'))
        }
        return sb.toString() to lines.size
    }

    fun formatHexDump(bytes: ByteArray, baseOffset: Long, bytesPerRow: Int = 16): String {
        if (bytes.isEmpty()) return "(空文件或偏移超出末尾)"
        val sb = StringBuilder(bytes.size * 5)
        var rowOffset = 0
        while (rowOffset < bytes.size) {
            if (rowOffset > 0) sb.append('\n')
            val addr = baseOffset + rowOffset
            sb.append(String.format(Locale.US, "%08x  ", addr))
            for (i in 0 until bytesPerRow) {
                if (i == 8) sb.append(' ')
                if (rowOffset + i < bytes.size) {
                    val v = bytes[rowOffset + i].toInt() and 0xFF
                    sb.append(String.format(Locale.US, "%02x ", v))
                } else {
                    sb.append("   ")
                }
            }
            sb.append(" |")
            for (i in 0 until bytesPerRow) {
                if (rowOffset + i < bytes.size) {
                    val v = bytes[rowOffset + i].toInt() and 0xFF
                    sb.append(if (v in 0x20..0x7E) v.toChar() else '.')
                } else {
                    sb.append(' ')
                }
            }
            sb.append('|')
            rowOffset += bytesPerRow
        }
        return sb.toString()
    }

    /**
     * Parses decimal ("4096"), hex ("0x1000"), or size suffix ("64k", "2m") into a byte offset.
     */
    fun parseOffsetInput(raw: String): Long? {
        val s = raw.trim().lowercase(Locale.ROOT)
        if (s.isEmpty()) return null
        if (s.startsWith("0x")) {
            return s.substring(2).toLongOrNull(16)?.takeIf { it >= 0L }
        }
        val mult = when {
            s.endsWith("mb") || s.endsWith("m") -> 1024L * 1024L
            s.endsWith("kb") || s.endsWith("k") -> 1024L
            s.endsWith("gb") || s.endsWith("g") -> 1024L * 1024L * 1024L
            else -> 1L
        }
        val num = s.trimEnd('b', 'k', 'm', 'g').toLongOrNull() ?: return null
        return if (num >= 0L) num * mult else null
    }

    /**
     * Zero-dependency JSON validator & pretty-printer working cleanly on both JVM host and Android.
     */
    fun prettyPrintJson(raw: String, indentSpaces: Int = 2): JsonFormatResult {
        val trimmed = raw.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) {
            return JsonFormatResult("", valid = false, errorDetail = "内容为空")
        }
        val first = trimmed[0]
        if (first != '{' && first != '[') {
            return JsonFormatResult(raw, valid = false, errorDetail = "JSON 必须以 { 或 [ 开头")
        }

        val out = StringBuilder(trimmed.length + trimmed.length / 4)
        var indent = 0
        var inString = false
        var escaped = false
        val stack = ArrayDeque<Char>()
        val indentUnit = " ".repeat(indentSpaces)

        var i = 0
        while (i < trimmed.length) {
            val c = trimmed[i]
            if (inString) {
                out.append(c)
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> {
                        inString = true
                        out.append(c)
                    }
                    '{', '[' -> {
                        stack.addLast(c)
                        out.append(c)
                        // Check if empty object/array
                        var nextIdx = i + 1
                        while (nextIdx < trimmed.length && trimmed[nextIdx].isWhitespace()) nextIdx++
                        val closing = if (c == '{') '}' else ']'
                        if (nextIdx < trimmed.length && trimmed[nextIdx] == closing) {
                            stack.removeLast()
                            out.append(closing)
                            i = nextIdx
                        } else {
                            indent++
                            out.append('\n')
                            repeat(indent) { out.append(indentUnit) }
                        }
                    }
                    '}', ']' -> {
                        val expectedOpen = if (c == '}') '{' else '['
                        if (stack.isEmpty() || stack.removeLast() != expectedOpen) {
                            return JsonFormatResult(
                                formatted = raw,
                                valid = false,
                                errorDetail = "括号不匹配：位置 $i 处遇到 '$c'",
                            )
                        }
                        indent = (indent - 1).coerceAtLeast(0)
                        out.append('\n')
                        repeat(indent) { out.append(indentUnit) }
                        out.append(c)
                    }
                    ',' -> {
                        out.append(",\n")
                        repeat(indent) { out.append(indentUnit) }
                    }
                    ':' -> out.append(": ")
                    ' ', '\t', '\r', '\n' -> Unit
                    else -> out.append(c)
                }
            }
            i++
        }

        if (inString) {
            return JsonFormatResult(raw, valid = false, errorDetail = "字符串引号未闭合")
        }
        if (stack.isNotEmpty()) {
            return JsonFormatResult(raw, valid = false, errorDetail = "存在未闭合的 '${stack.last()}'")
        }
        return JsonFormatResult(out.toString(), valid = true)
    }
}
