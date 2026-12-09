package io.github.eltancex.ftsfilemanager.editor

import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

enum class LineEnding(val label: String, val sequence: String) {
    LF("LF", "\n"),
    CRLF("CRLF", "\r\n"),
}

data class TextMetrics(
    val lineCount: Int,
    val maxLineLength: Int,
)

data class LoadedTextDocument(
    val path: String,
    val text: String,
    val hasUtf8Bom: Boolean,
    val lineEnding: LineEnding,
    val byteSize: Long,
    val lineCount: Int = 1,
    val maxLineLength: Int = 0,
)

sealed interface TextLoadOutcome {
    data class Success(val document: LoadedTextDocument) : TextLoadOutcome
    data class TooLarge(val actualBytes: Long, val maxBytes: Long) : TextLoadOutcome
    data class BinaryDetected(val sampleSize: Int) : TextLoadOutcome
    data class Error(val message: String) : TextLoadOutcome
}

/**
 * OOM-safe text document loader & Root/SELinux-safe in-place FD writer.
 *
 * Security / integrity guarantees:
 * 1. Enforces hard byte cap while streaming so virtual files or huge logs never trigger OOM.
 * 2. Detects binary NUL bytes (and UTF-16 BOM) so binary files are never silently corrupted.
 * 3. Preserves original UTF-8 BOM and LF/CRLF line endings unless explicitly changed by the user.
 * 4. Saves via in-place FD overwrite (O_WRONLY | O_TRUNC through PosixOpsAdapter.openOutputStream),
 *    preserving existing inode, POSIX mode, UID:GID, and SELinux context on Root/Shizuku/Ordinary paths.
 */
object TextDocumentStore {
    private const val BINARY_PROBE_BYTES = 8 * 1024
    private const val STREAM_BUFFER_BYTES = 32 * 1024

    fun load(
        path: String,
        maxBytes: Long,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
    ): TextLoadOutcome {
        val safeCap = maxBytes.coerceAtLeast(1024L)
        val statSize = ops.fileSizeNoFollow(path)
        if (statSize != null && statSize > safeCap) {
            return TextLoadOutcome.TooLarge(actualBytes = statSize, maxBytes = safeCap)
        }

        val rawBytes = try {
            readCappedBytes(path, safeCap, ops)
                ?: return TextLoadOutcome.TooLarge(actualBytes = safeCap + 1L, maxBytes = safeCap)
        } catch (err: Exception) {
            return TextLoadOutcome.Error(err.message ?: "无法读取文件内容")
        }

        val probeLen = minOf(rawBytes.size, BINARY_PROBE_BYTES)
        if (looksBinary(rawBytes, probeLen)) {
            return TextLoadOutcome.BinaryDetected(sampleSize = probeLen)
        }

        val hasBom = rawBytes.size >= 3 &&
            rawBytes[0] == 0xEF.toByte() &&
            rawBytes[1] == 0xBB.toByte() &&
            rawBytes[2] == 0xBF.toByte()

        val payload = if (hasBom) {
            String(rawBytes, 3, rawBytes.size - 3, StandardCharsets.UTF_8)
        } else {
            String(rawBytes, StandardCharsets.UTF_8)
        }

        val detectedEnding = detectLineEnding(payload)
        val normalized = if (payload.indexOf("\r\n") >= 0) payload.replace("\r\n", "\n") else payload
        val metrics = computeMetrics(normalized)

        return TextLoadOutcome.Success(
            LoadedTextDocument(
                path = path,
                text = normalized,
                hasUtf8Bom = hasBom,
                lineEnding = detectedEnding,
                byteSize = rawBytes.size.toLong(),
                lineCount = metrics.lineCount,
                maxLineLength = metrics.maxLineLength,
            ),
        )
    }

    fun computeMetrics(text: String): TextMetrics {
        if (text.isEmpty()) return TextMetrics(lineCount = 1, maxLineLength = 0)
        var lines = 1
        var maxLen = 0
        var curLen = 0
        for (i in 0 until text.length) {
            if (text[i] == '\n') {
                if (curLen > maxLen) maxLen = curLen
                curLen = 0
                lines++
            } else {
                curLen++
            }
        }
        if (curLen > maxLen) maxLen = curLen
        return TextMetrics(lineCount = lines, maxLineLength = maxLen)
    }

    /**
     * Overwrites the target file in-place through its open FD so inode, POSIX mode,
     * ownership (UID:GID), and SELinux security context remain intact.
     */
    fun saveInPlace(
        path: String,
        text: String,
        hasUtf8Bom: Boolean,
        lineEnding: LineEnding,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
    ): Result<Long> = runCatching {
        val encoded = encodeText(text, hasUtf8Bom, lineEnding)
        val backup: ByteArray? = if (ops.existsNoFollow(path)) {
            runCatching {
                val existingSize = ops.fileSizeNoFollow(path) ?: 0L
                if (existingSize in 0L..(16L * 1024L * 1024L)) {
                    readCappedBytes(path, 16L * 1024L * 1024L, ops)
                } else {
                    null
                }
            }.getOrNull()
        } else {
            null
        }

        try {
            ops.openOutputStream(path).use { out ->
                out.write(encoded)
                out.flush()
                runCatching { (out as? FileOutputStream)?.fd?.sync() }
            }
            encoded.size.toLong()
        } catch (writeErr: IOException) {
            if (backup != null) {
                runCatching {
                    ops.openOutputStream(path).use { out ->
                        out.write(backup)
                        out.flush()
                        runCatching { (out as? FileOutputStream)?.fd?.sync() }
                    }
                }
            }
            throw writeErr
        }
    }

    fun encodeText(
        normalizedText: String,
        hasUtf8Bom: Boolean,
        lineEnding: LineEnding,
    ): ByteArray {
        val canonical = if (normalizedText.indexOf("\r\n") >= 0) {
            normalizedText.replace("\r\n", "\n")
        } else {
            normalizedText
        }
        val withEnding = if (lineEnding == LineEnding.CRLF) {
            canonical.replace("\n", "\r\n")
        } else {
            canonical
        }
        val bodyBytes = withEnding.toByteArray(StandardCharsets.UTF_8)
        if (!hasUtf8Bom) return bodyBytes
        val result = ByteArray(3 + bodyBytes.size)
        result[0] = 0xEF.toByte()
        result[1] = 0xBB.toByte()
        result[2] = 0xBF.toByte()
        System.arraycopy(bodyBytes, 0, result, 3, bodyBytes.size)
        return result
    }

    fun detectLineEnding(rawText: String): LineEnding {
        var crlfCount = 0
        var lfOnlyCount = 0
        var i = 0
        val limit = minOf(rawText.length, 64 * 1024)
        while (i < limit) {
            if (rawText[i] == '\n') {
                if (i > 0 && rawText[i - 1] == '\r') crlfCount++ else lfOnlyCount++
            }
            i++
        }
        return if (crlfCount > 0 && crlfCount >= lfOnlyCount) LineEnding.CRLF else LineEnding.LF
    }

    fun looksBinary(bytes: ByteArray, sampleLength: Int = minOf(bytes.size, BINARY_PROBE_BYTES)): Boolean {
        if (sampleLength <= 0) return false
        if (sampleLength >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if ((b0 == 0xFF && b1 == 0xFE) || (b0 == 0xFE && b1 == 0xFF)) {
                return true
            }
        }
        for (i in 0 until sampleLength) {
            if (bytes[i] == 0.toByte()) return true
        }
        return false
    }

    /**
     * Zero-dependency lightweight XML pretty-printer for single-line / minified XML dumps
     * (such as Android uiautomator hierarchy XML). Splits tags cleanly onto indented lines.
     */
    fun prettyPrintXml(raw: String, indentSpaces: Int = 2): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.contains('<')) return raw
        val out = StringBuilder(trimmed.length + trimmed.length / 4)
        val unit = " ".repeat(indentSpaces)
        var indent = 0
        var i = 0
        val n = trimmed.length

        fun appendIndent(level: Int) {
            repeat(level.coerceAtLeast(0)) { out.append(unit) }
        }

        while (i < n) {
            if (trimmed[i] == '<') {
                val close = findXmlTagEnd(trimmed, i)
                val token = trimmed.substring(i, close)
                val isDecl = token.startsWith("<?") || token.startsWith("<!")
                val isClosing = token.startsWith("</")
                val isSelfClosing = token.endsWith("/>")

                if (isClosing) {
                    indent = (indent - 1).coerceAtLeast(0)
                }
                if (out.isNotEmpty() && out[out.length - 1] != '\n') {
                    out.append('\n')
                }
                appendIndent(indent)
                out.append(token)
                if (!isDecl && !isClosing && !isSelfClosing) {
                    // Check if immediately followed by inline text + matching closing tag
                    val nextLt = trimmed.indexOf('<', close)
                    if (nextLt > close) {
                        val between = trimmed.substring(close, nextLt)
                        if (between.isNotBlank() && trimmed.startsWith("</", nextLt)) {
                            val endClose = findXmlTagEnd(trimmed, nextLt)
                            out.append(between.trim())
                            out.append(trimmed.substring(nextLt, endClose))
                            out.append('\n')
                            i = endClose
                            continue
                        }
                    }
                    indent++
                }
                out.append('\n')
                i = close
            } else {
                val nextLt = trimmed.indexOf('<', i).let { if (it < 0) n else it }
                val textChunk = trimmed.substring(i, nextLt).trim()
                if (textChunk.isNotEmpty()) {
                    if (out.isNotEmpty() && out[out.length - 1] != '\n') {
                        out.append('\n')
                    }
                    appendIndent(indent)
                    out.append(textChunk).append('\n')
                }
                i = nextLt
            }
        }
        return out.toString().trimEnd('\n')
    }

    private fun findXmlTagEnd(text: String, start: Int): Int {
        val n = text.length
        if (text.startsWith("<!--", start)) {
            val end = text.indexOf("-->", start + 4)
            return if (end < 0) n else end + 3
        }
        if (text.startsWith("<![CDATA[", start)) {
            val end = text.indexOf("]]>", start + 9)
            return if (end < 0) n else end + 3
        }
        var quote = '\u0000'
        var j = start + 1
        while (j < n) {
            val c = text[j]
            if (quote != '\u0000') {
                if (c == quote) quote = '\u0000'
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '>') {
                return j + 1
            }
            j++
        }
        return n
    }

    fun findAllMatches(
        text: String,
        query: String,
        ignoreCase: Boolean = true,
        maxMatches: Int = 5_000,
    ): List<IntRange> {
        if (query.isEmpty() || text.isEmpty()) return emptyList()
        val matches = ArrayList<IntRange>()
        var idx = 0
        while (idx <= text.length - query.length && matches.size < maxMatches) {
            val found = text.indexOf(query, startIndex = idx, ignoreCase = ignoreCase)
            if (found < 0) break
            matches += found until (found + query.length)
            idx = found + query.length
        }
        return matches
    }

    fun replaceAll(
        text: String,
        query: String,
        replacement: String,
        ignoreCase: Boolean = true,
    ): Pair<String, Int> {
        if (query.isEmpty()) return text to 0
        val matches = findAllMatches(text, query, ignoreCase, maxMatches = Int.MAX_VALUE)
        if (matches.isEmpty()) return text to 0
        val sb = StringBuilder(text.length + matches.size * (replacement.length - query.length).coerceAtLeast(0))
        var cursor = 0
        for (range in matches) {
            sb.append(text, cursor, range.first)
            sb.append(replacement)
            cursor = range.last + 1
        }
        if (cursor < text.length) {
            sb.append(text, cursor, text.length)
        }
        return sb.toString() to matches.size
    }

    fun cursorLineAndColumn(text: String, cursorIndex: Int): Pair<Int, Int> {
        val clamped = cursorIndex.coerceIn(0, text.length)
        var line = 1
        var lastLineStart = 0
        for (i in 0 until clamped) {
            if (text[i] == '\n') {
                line++
                lastLineStart = i + 1
            }
        }
        val col = clamped - lastLineStart + 1
        return line to col
    }

    private fun readCappedBytes(path: String, maxBytes: Long, ops: PosixOpsAdapter): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(STREAM_BUFFER_BYTES)
        var total = 0L
        ops.openInputStream(path).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }
}

/**
 * Memory-bounded & coalescing snapshot undo/redo stack for large text files.
 * Coalesces rapid typing bursts within [coalesceWindowMs] and enforces a hard character budget
 * so editing 1–2 MiB files never triggers GC pauses from dozens of full-text copies.
 */
class TextUndoStack(
    initialText: String,
    private val maxHistory: Int = 60,
    private val maxTotalChars: Int = 6 * 1024 * 1024,
    private val coalesceWindowMs: Long = 0L,
) {
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var totalBufferedChars: Int = 0
    private var lastRecordAtMs: Long = 0L

    var current: String = initialText
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun record(nextText: String, nowMs: Long = System.currentTimeMillis(), forceSnapshot: Boolean = false) {
        if (nextText == current) return
        val delta = kotlin.math.abs(nextText.length - current.length)
        val shouldCoalesce = !forceSnapshot &&
            coalesceWindowMs > 0L &&
            undoStack.isNotEmpty() &&
            delta <= 4 &&
            (nowMs - lastRecordAtMs) in 0L..coalesceWindowMs

        if (!shouldCoalesce) {
            undoStack.addLast(current)
            totalBufferedChars += current.length
            trimToBudget()
        }
        redoStack.clear()
        current = nextText
        lastRecordAtMs = nowMs
    }

    fun undo(): String? {
        if (undoStack.isEmpty()) return null
        val prev = undoStack.removeLast()
        totalBufferedChars = (totalBufferedChars - prev.length).coerceAtLeast(0)
        redoStack.addLast(current)
        current = prev
        lastRecordAtMs = 0L
        return current
    }

    fun redo(): String? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current)
        totalBufferedChars += current.length
        trimToBudget()
        current = redoStack.removeLast()
        lastRecordAtMs = 0L
        return current
    }

    fun reset(newBase: String) {
        undoStack.clear()
        redoStack.clear()
        totalBufferedChars = 0
        lastRecordAtMs = 0L
        current = newBase
    }

    private fun trimToBudget() {
        while (undoStack.size > maxHistory || (undoStack.size > 1 && totalBufferedChars > maxTotalChars)) {
            val dropped = undoStack.removeFirst()
            totalBufferedChars = (totalBufferedChars - dropped.length).coerceAtLeast(0)
        }
    }
}
