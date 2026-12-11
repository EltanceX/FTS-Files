package io.github.eltancex.ftsfilemanager.devtools

import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import java.io.FileInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.NavigableMap
import java.util.TreeMap

enum class HexEndianness(val label: String) {
    LITTLE_ENDIAN("LE (小端)"),
    BIG_ENDIAN("BE (大端)"),
}

enum class HexSearchMode(val label: String) {
    HEX_BYTES("Hex 字节"),
    UTF8_TEXT("UTF-8 文本"),
}

data class HexPatchRun(
    val offset: Long,
    val bytes: ByteArray,
) {
    val endOffsetExclusive: Long get() = offset + bytes.size.toLong()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HexPatchRun) return false
        return offset == other.offset && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int = 31 * offset.hashCode() + bytes.contentHashCode()
}

private data class HexEditOp(
    val offset: Long,
    val previousByte: Byte,
    val nextByte: Byte,
)

/**
 * Sparse in-place hex editing session for arbitrarily large binary files (100 MiB+).
 *
 * Keeps only modified offsets in memory (`TreeMap<Long, Byte>`), remembers original disk bytes
 * for every touched offset so reverting or undoing back to disk value clears dirty state cleanly,
 * and supports bounded undo/redo without mutating file length.
 */
class HexEditSession(
    val path: String,
    val totalBytes: Long,
    private val maxHistory: Int = 512,
) {
    private val originalDiskBytes = HashMap<Long, Byte>()
    private val dirtyPatches = TreeMap<Long, Byte>()
    private val undoStack = ArrayDeque<HexEditOp>()
    private val redoStack = ArrayDeque<HexEditOp>()

    val dirtyCount: Int get() = dirtyPatches.size
    val isDirty: Boolean get() = dirtyPatches.isNotEmpty()
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun isOffsetDirty(offset: Long): Boolean = dirtyPatches.containsKey(offset)

    fun dirtyOffsets(): List<Long> = dirtyPatches.keys.toList()

    fun dirtyPatchesSnapshot(): NavigableMap<Long, Byte> = TreeMap(dirtyPatches)

    fun effectiveByte(offset: Long, originalDiskByte: Byte): Byte =
        dirtyPatches[offset] ?: originalDiskByte

    fun originalByteIfTouched(offset: Long): Byte? = originalDiskBytes[offset]

    /**
     * Returns a copy of [rawWindowBytes] with any unpersisted dirty patches overlaid.
     */
    fun applyOverlay(windowOffset: Long, rawWindowBytes: ByteArray): ByteArray {
        if (rawWindowBytes.isEmpty() || dirtyPatches.isEmpty()) return rawWindowBytes.copyOf()
        val copy = rawWindowBytes.copyOf()
        val windowEnd = windowOffset + rawWindowBytes.size.toLong()
        val sub = dirtyPatches.subMap(windowOffset, true, windowEnd, false)
        for ((offset, patchedByte) in sub) {
            val idx = (offset - windowOffset).toInt()
            if (idx in copy.indices) {
                copy[idx] = patchedByte
            }
        }
        return copy
    }

    /**
     * Overwrites a single byte in-place at [offset]. Returns `true` if the effective value changed.
     */
    fun writeByte(offset: Long, newByte: Byte, originalDiskByte: Byte): Boolean {
        if (offset !in 0L until totalBytes) return false
        val current = dirtyPatches[offset] ?: originalDiskByte
        if (current == newByte) return false

        val diskByte = originalDiskBytes.getOrPut(offset) { originalDiskByte }
        applyPatchValue(offset, newByte, diskByte)

        undoStack.addLast(HexEditOp(offset = offset, previousByte = current, nextByte = newByte))
        if (undoStack.size > maxHistory) {
            undoStack.removeFirst()
        }
        redoStack.clear()
        return true
    }

    /**
     * Overwrites either the high (bits 7..4) or low (bits 3..0) nibble at [offset].
     * Returns the resulting byte value at [offset].
     */
    fun writeNibble(
        offset: Long,
        isHighNibble: Boolean,
        nibble: Int,
        originalDiskByte: Byte,
    ): Byte {
        val clampedNibble = nibble and 0x0F
        val currentInt = (dirtyPatches[offset] ?: originalDiskByte).toInt() and 0xFF
        val updatedInt = if (isHighNibble) {
            (clampedNibble shl 4) or (currentInt and 0x0F)
        } else {
            (currentInt and 0xF0) or clampedNibble
        }
        val updatedByte = updatedInt.toByte()
        writeByte(offset = offset, newByte = updatedByte, originalDiskByte = originalDiskByte)
        return updatedByte
    }

    /**
     * Reverts a single dirty offset back to its original disk byte (recorded as an undoable edit).
     */
    fun revertOffset(offset: Long): Boolean {
        val orig = originalDiskBytes[offset] ?: return false
        val current = dirtyPatches[offset] ?: return false
        if (current == orig) return false
        return writeByte(offset = offset, newByte = orig, originalDiskByte = orig)
    }

    /**
     * Undoes the most recent byte mutation and returns the affected offset, or `null` if empty.
     */
    fun undo(): Long? {
        if (undoStack.isEmpty()) return null
        val op = undoStack.removeLast()
        val diskByte = originalDiskBytes[op.offset] ?: op.previousByte
        applyPatchValue(op.offset, op.previousByte, diskByte)
        redoStack.addLast(op)
        return op.offset
    }

    /**
     * Redoes the most recently undone byte mutation and returns the affected offset, or `null`.
     */
    fun redo(): Long? {
        if (redoStack.isEmpty()) return null
        val op = redoStack.removeLast()
        val diskByte = originalDiskBytes[op.offset] ?: op.previousByte
        applyPatchValue(op.offset, op.nextByte, diskByte)
        undoStack.addLast(op)
        return op.offset
    }

    fun nextDirtyOffset(afterOffset: Long): Long? {
        if (dirtyPatches.isEmpty()) return null
        return dirtyPatches.higherKey(afterOffset) ?: dirtyPatches.firstKey()
    }

    fun previousDirtyOffset(beforeOffset: Long): Long? {
        if (dirtyPatches.isEmpty()) return null
        return dirtyPatches.lowerKey(beforeOffset) ?: dirtyPatches.lastKey()
    }

    fun discardAllChanges() {
        dirtyPatches.clear()
        originalDiskBytes.clear()
        undoStack.clear()
        redoStack.clear()
    }

    /**
     * Marks all pending patches as committed to disk, resetting undo/redo history to the saved baseline.
     */
    fun commitSaved() {
        dirtyPatches.clear()
        originalDiskBytes.clear()
        undoStack.clear()
        redoStack.clear()
    }

    fun buildPatchRuns(): List<HexPatchRun> = coalescePatches(dirtyPatches)

    private fun applyPatchValue(offset: Long, value: Byte, diskByte: Byte) {
        if (value == diskByte) {
            dirtyPatches.remove(offset)
        } else {
            dirtyPatches[offset] = value
        }
    }

    companion object {
        /**
         * Coalesces sorted sparse byte patches into contiguous [HexPatchRun] segments
         * so in-place FD writes minimize syscalls.
         */
        fun coalescePatches(patches: Map<Long, Byte>): List<HexPatchRun> {
            if (patches.isEmpty()) return emptyList()
            val sorted = if (patches is TreeMap<Long, Byte>) patches else TreeMap(patches)
            val runs = ArrayList<HexPatchRun>()
            var runStart = -1L
            val buffer = ArrayList<Byte>()

            for ((offset, byteVal) in sorted) {
                if (runStart < 0L) {
                    runStart = offset
                    buffer.add(byteVal)
                } else if (offset == runStart + buffer.size.toLong()) {
                    buffer.add(byteVal)
                } else {
                    runs.add(HexPatchRun(runStart, buffer.toByteArray()))
                    buffer.clear()
                    runStart = offset
                    buffer.add(byteVal)
                }
            }
            if (runStart >= 0L && buffer.isNotEmpty()) {
                runs.add(HexPatchRun(runStart, buffer.toByteArray()))
            }
            return runs
        }
    }
}

data class HexInspectedValues(
    val offset: Long,
    val binaryBits: String,
    val hexByte: String,
    val int8: String,
    val uint8: String,
    val int16: String?,
    val uint16: String?,
    val int32: String?,
    val uint32: String?,
    val int64: String?,
    val uint64: String?,
    val float32: String?,
    val utf8Char: String,
    val utf8Snippet: String,
)

/**
 * Pure-Kotlin binary Data Inspector decoding multi-width signed/unsigned integers, IEEE-754 float32,
 * binary bit representation, and UTF-8 preview at the cursor byte in Little-Endian or Big-Endian order.
 */
object HexDataInspector {
    fun inspect(
        bytes: ByteArray,
        offsetInSlice: Int,
        absoluteOffset: Long,
        endianness: HexEndianness,
    ): HexInspectedValues? {
        if (offsetInSlice !in bytes.indices) return null
        val rem = bytes.size - offsetInSlice
        val b0 = bytes[offsetInSlice].toInt() and 0xFF

        val binary = Integer.toBinaryString(b0).padStart(8, '0')
        val hexStr = String.format(Locale.US, "0x%02X", b0)
        val int8 = bytes[offsetInSlice].toInt().toString()
        val uint8 = b0.toString()

        var int16: String? = null
        var uint16: String? = null
        if (rem >= 2) {
            val u16 = readU16(bytes, offsetInSlice, endianness)
            int16 = u16.toShort().toString()
            uint16 = u16.toString()
        }

        var int32: String? = null
        var uint32: String? = null
        var float32: String? = null
        if (rem >= 4) {
            val raw32 = readI32(bytes, offsetInSlice, endianness)
            int32 = raw32.toString()
            uint32 = (raw32.toLong() and 0xFFFF_FFFFL).toString()
            val f = java.lang.Float.intBitsToFloat(raw32)
            float32 = when {
                f.isNaN() -> "NaN"
                f.isInfinite() -> if (f > 0f) "+Inf" else "-Inf"
                else -> String.format(Locale.US, "%.6g", f)
            }
        }

        var int64: String? = null
        var uint64: String? = null
        if (rem >= 8) {
            val raw64 = readI64(bytes, offsetInSlice, endianness)
            int64 = raw64.toString()
            uint64 = raw64.toULong().toString()
        }

        val utf8Char = decodeSingleUtf8Char(bytes, offsetInSlice)
        val snippetLen = minOf(rem, 16)
        val utf8Snippet = buildReadableSnippet(bytes, offsetInSlice, snippetLen)

        return HexInspectedValues(
            offset = absoluteOffset,
            binaryBits = binary,
            hexByte = hexStr,
            int8 = int8,
            uint8 = uint8,
            int16 = int16,
            uint16 = uint16,
            int32 = int32,
            uint32 = uint32,
            int64 = int64,
            uint64 = uint64,
            float32 = float32,
            utf8Char = utf8Char,
            utf8Snippet = utf8Snippet,
        )
    }

    private fun readU16(bytes: ByteArray, pos: Int, endian: HexEndianness): Int {
        val b0 = bytes[pos].toInt() and 0xFF
        val b1 = bytes[pos + 1].toInt() and 0xFF
        return if (endian == HexEndianness.LITTLE_ENDIAN) {
            b0 or (b1 shl 8)
        } else {
            (b0 shl 8) or b1
        }
    }

    private fun readI32(bytes: ByteArray, pos: Int, endian: HexEndianness): Int {
        val b0 = bytes[pos].toInt() and 0xFF
        val b1 = bytes[pos + 1].toInt() and 0xFF
        val b2 = bytes[pos + 2].toInt() and 0xFF
        val b3 = bytes[pos + 3].toInt() and 0xFF
        return if (endian == HexEndianness.LITTLE_ENDIAN) {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    private fun readI64(bytes: ByteArray, pos: Int, endian: HexEndianness): Long {
        var result = 0L
        if (endian == HexEndianness.LITTLE_ENDIAN) {
            for (i in 0 until 8) {
                result = result or ((bytes[pos + i].toLong() and 0xFFL) shl (i * 8))
            }
        } else {
            for (i in 0 until 8) {
                result = (result shl 8) or (bytes[pos + i].toLong() and 0xFFL)
            }
        }
        return result
    }

    private fun decodeSingleUtf8Char(bytes: ByteArray, pos: Int): String {
        val b0 = bytes[pos].toInt() and 0xFF
        if (b0 < 0x80) {
            return when (b0) {
                0x00 -> "NUL (\\0)"
                0x09 -> "TAB (\\t)"
                0x0A -> "LF (\\n)"
                0x0D -> "CR (\\r)"
                0x20 -> "SPACE (' ')"
                in 0x21..0x7E -> "'${b0.toChar()}'"
                0x7F -> "DEL"
                else -> String.format(Locale.US, "CTRL (0x%02X)", b0)
            }
        }
        val expectedLen = when {
            (b0 and 0xE0) == 0xC0 -> 2
            (b0 and 0xF0) == 0xE0 -> 3
            (b0 and 0xF8) == 0xF0 -> 4
            else -> return "非首字节 (0x${String.format(Locale.US, "%02X", b0)})"
        }
        if (pos + expectedLen > bytes.size) {
            return "不完整 UTF-8"
        }
        for (i in 1 until expectedLen) {
            val cont = bytes[pos + i].toInt() and 0xFF
            if ((cont and 0xC0) != 0x80) {
                return "无效 UTF-8"
            }
        }
        val decoded = String(bytes, pos, expectedLen, StandardCharsets.UTF_8)
        return if (decoded.isNotEmpty() && decoded[0] != '\uFFFD') {
            "'$decoded' (${expectedLen}B)"
        } else {
            "无效 UTF-8"
        }
    }

    private fun buildReadableSnippet(bytes: ByteArray, pos: Int, len: Int): String {
        val sb = StringBuilder(len)
        for (i in 0 until len) {
            val v = bytes[pos + i].toInt() and 0xFF
            sb.append(if (v in 0x20..0x7E) v.toChar() else '·')
        }
        return sb.toString()
    }
}

data class HexSearchMatch(
    val offset: Long,
    val length: Int,
)

/**
 * OOM-safe streaming hex & UTF-8 pattern searcher that respects unpersisted dirty patches
 * in the active [HexEditSession].
 */
object HexPatternSearcher {
    private const val CHUNK_SIZE_BYTES = 256 * 1024

    /**
     * Parses hex byte strings such as `"7F 45 4C 46"`, `"7f:45:4c:46"`, `"0x7F, 0x45"`, or `"7F454C46"`.
     * Returns `null` if empty, contains invalid characters, or has an odd number of hex digits.
     */
    fun parseHexPattern(raw: String): ByteArray? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val cleaned = StringBuilder(trimmed.length)
        var i = 0
        while (i < trimmed.length) {
            val c = trimmed[i]
            when {
                c.isWhitespace() || c == ':' || c == ',' || c == '-' || c == '_' -> i++
                c == '0' && i + 1 < trimmed.length && (trimmed[i + 1] == 'x' || trimmed[i + 1] == 'X') -> {
                    // Only treat as 0x prefix when at a byte boundary
                    if (cleaned.length % 2 == 0) {
                        i += 2
                    } else {
                        return null
                    }
                }
                hexNibbleValue(c) >= 0 -> {
                    cleaned.append(c)
                    i++
                }
                else -> return null
            }
        }
        if (cleaned.isEmpty() || cleaned.length % 2 != 0) return null
        val out = ByteArray(cleaned.length / 2)
        for (byteIdx in out.indices) {
            val hi = hexNibbleValue(cleaned[byteIdx * 2])
            val lo = hexNibbleValue(cleaned[byteIdx * 2 + 1])
            if (hi < 0 || lo < 0) return null
            out[byteIdx] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun hexNibbleValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    fun parseSearchQuery(query: String, mode: HexSearchMode): ByteArray? = when (mode) {
        HexSearchMode.HEX_BYTES -> parseHexPattern(query)
        HexSearchMode.UTF8_TEXT -> query.takeIf { it.isNotEmpty() }?.toByteArray(StandardCharsets.UTF_8)
    }

    fun searchNext(
        path: String,
        totalBytes: Long,
        fromOffset: Long,
        pattern: ByteArray,
        dirtyPatches: NavigableMap<Long, Byte> = TreeMap(),
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelCheck: () -> Boolean = { false },
        onProgress: (scannedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): HexSearchMatch? {
        if (pattern.isEmpty() || totalBytes < pattern.size.toLong()) return null
        val start = fromOffset.coerceAtLeast(0L)
        if (start > totalBytes - pattern.size.toLong()) return null

        val chunkSize = maxOf(CHUNK_SIZE_BYTES, pattern.size * 4)
        val overlap = pattern.size - 1
        val buffer = ByteArray(overlap + chunkSize)

        ops.openInputStream(path).use { stream ->
            seekOrSkip(stream, start)
            var currentFilePos = start
            var carryLen = 0
            while (currentFilePos < totalBytes) {
                if (cancelCheck()) return null
                val maxToRead = minOf(chunkSize.toLong(), totalBytes - currentFilePos).toInt()
                val readCount = readFully(stream, buffer, carryLen, maxToRead)
                if (readCount <= 0) break

                val windowStart = currentFilePos - carryLen.toLong()
                val validLen = carryLen + readCount
                overlayPatchesInPlace(buffer, carryLen, currentFilePos, readCount, dirtyPatches)

                val foundIdx = indexOfBytes(buffer, validLen, pattern)
                if (foundIdx >= 0) {
                    return HexSearchMatch(offset = windowStart + foundIdx.toLong(), length = pattern.size)
                }

                currentFilePos += readCount.toLong()
                onProgress(currentFilePos, totalBytes)

                if (overlap > 0) {
                    val nextCarry = minOf(overlap, validLen)
                    System.arraycopy(buffer, validLen - nextCarry, buffer, 0, nextCarry)
                    carryLen = nextCarry
                } else {
                    carryLen = 0
                }
            }
        }
        return null
    }

    fun searchPrevious(
        path: String,
        totalBytes: Long,
        beforeOffset: Long,
        pattern: ByteArray,
        dirtyPatches: NavigableMap<Long, Byte> = TreeMap(),
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelCheck: () -> Boolean = { false },
        onProgress: (scannedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): HexSearchMatch? {
        if (pattern.isEmpty() || totalBytes < pattern.size.toLong()) return null
        val maxStartOffset = minOf(beforeOffset - 1L, totalBytes - pattern.size.toLong())
        if (maxStartOffset < 0L) return null

        val chunkSize = maxOf(CHUNK_SIZE_BYTES, pattern.size * 4)
        val overlap = pattern.size - 1

        ops.openInputStream(path).use { stream ->
            if (stream is FileInputStream) {
                // O(1) reverse block scanning using kernel lseek on FileChannel
                val channel = stream.channel
                val buffer = ByteArray(chunkSize + overlap)
                var blockEndExclusive = maxStartOffset + pattern.size.toLong()
                var scanned = 0L
                val totalToScan = blockEndExclusive

                while (blockEndExclusive > 0L) {
                    if (cancelCheck()) return null
                    val blockStart = (blockEndExclusive - chunkSize.toLong()).coerceAtLeast(0L)
                    val readLen = (blockEndExclusive - blockStart).toInt()
                    channel.position(blockStart)
                    val actualRead = readFully(stream, buffer, 0, readLen)
                    if (actualRead <= 0) break

                    overlayPatchesInPlace(buffer, 0, blockStart, actualRead, dirtyPatches)
                    val maxSearchStartInBlock = minOf(
                        actualRead - pattern.size,
                        (maxStartOffset - blockStart).toInt(),
                    )
                    if (maxSearchStartInBlock >= 0) {
                        val foundIdx = lastIndexOfBytes(buffer, maxSearchStartInBlock, pattern)
                        if (foundIdx >= 0) {
                            return HexSearchMatch(offset = blockStart + foundIdx.toLong(), length = pattern.size)
                        }
                    }

                    scanned += actualRead.toLong()
                    onProgress(scanned.coerceAtMost(totalToScan), totalToScan)
                    if (blockStart == 0L) break
                    blockEndExclusive = (blockStart + overlap.toLong()).coerceAtMost(totalBytes)
                }
                return null
            } else {
                // Non-seekable stream (e.g. remote SMB/SFTP/FTP): single streaming forward pass keeping last hit
                val buffer = ByteArray(overlap + chunkSize)
                val limitEnd = maxStartOffset + pattern.size.toLong()
                var currentFilePos = 0L
                var carryLen = 0
                var lastMatchOffset = -1L

                while (currentFilePos < limitEnd) {
                    if (cancelCheck()) return null
                    val maxToRead = minOf(chunkSize.toLong(), limitEnd - currentFilePos).toInt()
                    val readCount = readFully(stream, buffer, carryLen, maxToRead)
                    if (readCount <= 0) break

                    val windowStart = currentFilePos - carryLen.toLong()
                    val validLen = carryLen + readCount
                    overlayPatchesInPlace(buffer, carryLen, currentFilePos, readCount, dirtyPatches)

                    val maxIdx = minOf(validLen - pattern.size, (maxStartOffset - windowStart).toInt())
                    if (maxIdx >= 0) {
                        val foundIdx = lastIndexOfBytes(buffer, maxIdx, pattern)
                        if (foundIdx >= 0) {
                            lastMatchOffset = windowStart + foundIdx.toLong()
                        }
                    }

                    currentFilePos += readCount.toLong()
                    onProgress(currentFilePos, limitEnd)
                    if (overlap > 0) {
                        val nextCarry = minOf(overlap, validLen)
                        System.arraycopy(buffer, validLen - nextCarry, buffer, 0, nextCarry)
                        carryLen = nextCarry
                    } else {
                        carryLen = 0
                    }
                }
                return if (lastMatchOffset >= 0L) {
                    HexSearchMatch(offset = lastMatchOffset, length = pattern.size)
                } else {
                    null
                }
            }
        }
    }

    private fun overlayPatchesInPlace(
        buffer: ByteArray,
        bufferStartIndex: Int,
        fileOffset: Long,
        length: Int,
        dirtyPatches: NavigableMap<Long, Byte>,
    ) {
        if (dirtyPatches.isEmpty() || length <= 0) return
        val sub = dirtyPatches.subMap(fileOffset, true, fileOffset + length.toLong(), false)
        for ((offset, patchedByte) in sub) {
            val idx = bufferStartIndex + (offset - fileOffset).toInt()
            if (idx in buffer.indices) {
                buffer[idx] = patchedByte
            }
        }
    }

    private fun seekOrSkip(stream: java.io.InputStream, offset: Long) {
        if (offset <= 0L) return
        if (stream is FileInputStream) {
            stream.channel.position(offset)
            return
        }
        var rem = offset
        val skipBuf = ByteArray(16 * 1024)
        while (rem > 0L) {
            val skipped = stream.skip(rem)
            if (skipped > 0L) {
                rem -= skipped
            } else {
                val n = stream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), rem).toInt())
                if (n <= 0) break
                rem -= n.toLong()
            }
        }
    }

    private fun readFully(
        stream: java.io.InputStream,
        buffer: ByteArray,
        offset: Int,
        maxLen: Int,
    ): Int {
        var total = 0
        while (total < maxLen) {
            val n = stream.read(buffer, offset + total, maxLen - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun indexOfBytes(haystack: ByteArray, validLen: Int, needle: ByteArray): Int {
        val limit = validLen - needle.size
        if (limit < 0) return -1
        val first = needle[0]
        var i = 0
        while (i <= limit) {
            if (haystack[i] == first) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i++
        }
        return -1
    }

    private fun lastIndexOfBytes(haystack: ByteArray, maxStartIndex: Int, needle: ByteArray): Int {
        if (maxStartIndex < 0) return -1
        val first = needle[0]
        var i = maxStartIndex
        while (i >= 0) {
            if (haystack[i] == first) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i--
        }
        return -1
    }
}

data class HexSaveResult(
    val patchedBytes: Int,
    val patchRuns: Int,
    val fileSizeBytes: Long,
)

/**
 * Commits sparse in-place byte patches without altering file size, preserving inode, POSIX mode,
 * UID:GID, and SELinux context on Ordinary, Root, and Shizuku paths.
 */
object HexFileSaver {
    fun saveInPlace(
        session: HexEditSession,
        isReadOnlyMount: Boolean,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
    ): Result<HexSaveResult> = runCatching {
        if (isReadOnlyMount) {
            throw IOException("当前目录为只读挂载 (ro)，禁止原地覆写保存")
        }
        val runs = session.buildPatchRuns()
        if (runs.isEmpty()) {
            return@runCatching HexSaveResult(
                patchedBytes = 0,
                patchRuns = 0,
                fileSizeBytes = session.totalBytes,
            )
        }
        val currentSize = ops.fileSizeNoFollow(session.path)
            ?: throw IOException("目标文件不存在或无法读取文件大小: ${session.path}")
        val maxEnd = runs.maxOf { it.endOffsetExclusive }
        if (maxEnd > currentSize) {
            throw IOException(
                "文件长度已发生变化 (当前 $currentSize 字节 < 补丁终点 $maxEnd 字节)，为避免损坏已取消原地保存",
            )
        }
        ops.writeInPlacePatches(
            path = session.path,
            runs = runs.map { it.offset to it.bytes },
        )
        HexSaveResult(
            patchedBytes = session.dirtyCount,
            patchRuns = runs.size,
            fileSizeBytes = currentSize,
        )
    }
}

/**
 * Bounded OOM-safe sliding LRU cache of fixed 64 KiB file chunks for continuous virtual Hex scrolling.
 *
 * Because `CHUNK_SIZE_BYTES` (65536) is an exact multiple of 16 bytes/row, every 16-byte Hex row lives
 * completely inside a single chunk, while keeping at most `maxChunks * 64 KiB` (default 1 MiB) in RAM
 * even when scrolling across multi-gigabyte files.
 */
class HexChunkCache(
    val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES,
    val maxChunks: Int = DEFAULT_MAX_CHUNKS,
) {
    init {
        require(chunkSizeBytes > 0 && chunkSizeBytes % 16 == 0) {
            "chunkSizeBytes must be a positive multiple of 16"
        }
        require(maxChunks >= 2) { "maxChunks must be at least 2" }
    }

    private val chunks = object : LinkedHashMap<Long, ByteArray>(maxChunks + 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean {
            return size > maxChunks
        }
    }

    fun chunkIndexForOffset(offsetBytes: Long): Long =
        (offsetBytes.coerceAtLeast(0L)) / chunkSizeBytes.toLong()

    fun chunkStartOffset(chunkIndex: Long): Long =
        chunkIndex.coerceAtLeast(0L) * chunkSizeBytes.toLong()

    @Synchronized
    fun getChunk(chunkIndex: Long): ByteArray? = chunks[chunkIndex]

    @Synchronized
    fun hasChunk(chunkIndex: Long): Boolean = chunks.containsKey(chunkIndex)

    @Synchronized
    fun putChunk(chunkIndex: Long, data: ByteArray) {
        chunks[chunkIndex] = data
    }

    @Synchronized
    fun cachedChunkCount(): Int = chunks.size

    @Synchronized
    fun clear() {
        chunks.clear()
    }

    /**
     * Reads a single raw (unpatched) disk byte if its containing chunk is cached; otherwise null.
     */
    @Synchronized
    fun readDiskByte(offsetBytes: Long): Byte? {
        if (offsetBytes < 0L) return null
        val chunkIdx = offsetBytes / chunkSizeBytes.toLong()
        val chunk = chunks[chunkIdx] ?: return null
        val inChunk = (offsetBytes - chunkIdx * chunkSizeBytes.toLong()).toInt()
        return if (inChunk in chunk.indices) chunk[inChunk] else null
    }

    /**
     * Reads up to [maxLength] effective bytes starting at [startOffset], transparently crossing
     * 64 KiB chunk boundaries and overlaying any unpersisted [session] dirty patches.
     * Stops early if a required chunk is not yet cached or [totalBytes] is reached.
     */
    @Synchronized
    fun readEffectiveBytes(
        startOffset: Long,
        maxLength: Int,
        totalBytes: Long,
        session: HexEditSession,
    ): ByteArray {
        if (startOffset < 0L || startOffset >= totalBytes || maxLength <= 0) return ByteArray(0)
        val clampedLen = minOf(maxLength.toLong(), totalBytes - startOffset).toInt()
        val out = ByteArray(clampedLen)
        var filled = 0
        while (filled < clampedLen) {
            val absOff = startOffset + filled.toLong()
            val chunkIdx = absOff / chunkSizeBytes.toLong()
            val chunk = chunks[chunkIdx] ?: break
            val inChunk = (absOff - chunkIdx * chunkSizeBytes.toLong()).toInt()
            if (inChunk !in chunk.indices) break
            out[filled] = session.effectiveByte(absOff, chunk[inChunk])
            filled++
        }
        return if (filled == clampedLen) out else out.copyOf(filled)
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE_BYTES = 64 * 1024
        const val DEFAULT_MAX_CHUNKS = 16 // 1 MiB max resident chunk cache
    }
}

/**
 * Pure 64-bit floating-point virtual scroll math for arbitrarily large files (0 bytes to multi-GiB)
 * without hitting Compose `Constraints` integer-height limits or 32-bit `Float` precision loss.
 */
object HexVirtualScrollMath {
    fun totalRows(totalBytes: Long, bytesPerRow: Int = 16): Long {
        if (totalBytes <= 0L) return 0L
        return (totalBytes + bytesPerRow.toLong() - 1L) / bytesPerRow.toLong()
    }

    fun maxScrollYPx(totalRows: Long, rowHeightPx: Double, viewportHeightPx: Double): Double {
        if (totalRows <= 0L || rowHeightPx <= 0.0) return 0.0
        return (totalRows.toDouble() * rowHeightPx - viewportHeightPx.coerceAtLeast(0.0)).coerceAtLeast(0.0)
    }

    fun visibleRowRange(
        scrollYPx: Double,
        viewportHeightPx: Double,
        rowHeightPx: Double,
        totalRows: Long,
    ): LongRange {
        if (totalRows <= 0L || rowHeightPx <= 0.0 || viewportHeightPx <= 0.0) return LongRange.EMPTY
        val maxRow = totalRows - 1L
        val first = kotlin.math.floor(scrollYPx / rowHeightPx).toLong().coerceIn(0L, maxRow)
        val last = kotlin.math.floor((scrollYPx + viewportHeightPx) / rowHeightPx).toLong().coerceIn(first, maxRow)
        return first..last
    }

    fun rowTopInViewportPx(row: Long, rowHeightPx: Double, scrollYPx: Double): Float {
        return (row.toDouble() * rowHeightPx - scrollYPx).toFloat()
    }

    fun scrollFraction(scrollYPx: Double, maxScrollYPx: Double): Float {
        if (maxScrollYPx <= 0.0) return 0f
        return (scrollYPx / maxScrollYPx).toFloat().coerceIn(0f, 1f)
    }
}
