package io.github.eltancex.ftsfilemanager.player

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

data class MpegTsProbeResult(
    val packetStride: Int, // 188 (TS) or 192 (M2TS)
    val durationMs: Long,
    val bitrateBps: Int?,
    val usedPtsFallback: Boolean = false,
)

/**
 * Pure-Kotlin wide-window MPEG-TS / M2TS duration & bitrate prober.
 *
 * Handles:
 * - Standard 188-byte TS and 192-byte Blu-ray/AVCHD M2TS packet alignment.
 * - Sparse GOP-interval PCRs (scans up to [DEFAULT_WINDOW_BYTES] = 2 MiB from head & tail).
 * - 33-bit 90 kHz PCR wrap-around (`2^33` ticks ≈ 26.5 hours) and multi-PID PCR matching.
 * - Automatic PES 33-bit PTS fallback when a remuxed TS omits Adaptation-Field PCRs.
 */
object MpegTsProbe {
    const val DEFAULT_WINDOW_BYTES = 2 * 1024 * 1024 // 2 MiB per end
    private const val PCR_WRAP_MODULO = 1L shl 33 // 8,589,934,592 ticks @ 90 kHz (~26.51h)
    private const val MAX_REASONABLE_DURATION_MS = 18L * 3600L * 1000L // 18 hours sanity guard

    fun probeFile(
        file: File,
        windowBytes: Int = DEFAULT_WINDOW_BYTES,
    ): MpegTsProbeResult? {
        if (!file.isFile || !file.canRead()) return null
        val fileLength = file.length()
        if (fileLength < 188L * 4L) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                probeRandomAccess(
                    totalLength = fileLength,
                    windowBytes = windowBytes,
                ) { offset, length ->
                    val buf = ByteArray(length)
                    raf.seek(offset)
                    var read = 0
                    while (read < length) {
                        val n = raf.read(buf, read, length - read)
                        if (n <= 0) break
                        read += n
                    }
                    if (read == length) buf else buf.copyOf(read)
                }
            }
        }.getOrNull()
    }

    fun probeChannel(
        channel: FileChannel,
        totalLength: Long = channel.size(),
        windowBytes: Int = DEFAULT_WINDOW_BYTES,
    ): MpegTsProbeResult? {
        if (totalLength < 188L * 4L) return null
        return runCatching {
            probeRandomAccess(
                totalLength = totalLength,
                windowBytes = windowBytes,
            ) { offset, length ->
                val buf = ByteArray(length)
                val bb = ByteBuffer.wrap(buf)
                var pos = offset
                while (bb.hasRemaining()) {
                    val n = channel.read(bb, pos)
                    if (n <= 0) break
                    pos += n
                }
                val read = bb.position()
                if (read == length) buf else buf.copyOf(read)
            }
        }.getOrNull()
    }

    fun probeRandomAccess(
        totalLength: Long,
        windowBytes: Int = DEFAULT_WINDOW_BYTES,
        readSlice: (offset: Long, length: Int) -> ByteArray,
    ): MpegTsProbeResult? {
        if (totalLength < 188L * 4L) return null
        val capWindow = windowBytes.coerceIn(64 * 1024, 4 * 1024 * 1024)
        val headLen = minOf(totalLength, capWindow.toLong()).toInt()
        val headBytes = readSlice(0L, headLen)
        val stride = detectStride(headBytes) ?: return null

        val tailOffset = (totalLength - capWindow.toLong()).coerceAtLeast(0L)
        val tailBytes = if (tailOffset == 0L) {
            headBytes
        } else {
            val tailLen = (totalLength - tailOffset).toInt().coerceAtLeast(0)
            readSlice(tailOffset, tailLen)
        }

        return probeHeadAndTailBytes(
            headBytes = headBytes,
            tailBytes = tailBytes,
            totalLength = totalLength,
            stride = stride,
        )
    }

    /**
     * Pure in-memory probe entrypoint (directly unit-testable on synthetic TS/M2TS buffers).
     */
    fun probeHeadAndTailBytes(
        headBytes: ByteArray,
        tailBytes: ByteArray,
        totalLength: Long,
        stride: Int = detectStride(headBytes) ?: 188,
    ): MpegTsProbeResult? {
        if (stride != 188 && stride != 192) return null

        val headFirstPcr = scanPcrByPid(headBytes, stride, keepLast = false)
        val tailLastPcr = scanPcrByPid(tailBytes, stride, keepLast = true)

        val pcrDurationMs = resolveDurationMs(headFirstPcr, tailLastPcr)
        if (pcrDurationMs != null && pcrDurationMs > 0L) {
            val bitrate = estimateBitrateBps(totalLength, pcrDurationMs)
            return MpegTsProbeResult(
                packetStride = stride,
                durationMs = pcrDurationMs,
                bitrateBps = bitrate,
                usedPtsFallback = false,
            )
        }

        // Fallback: scan PES 33-bit PTS when PCRs are absent
        val headFirstPts = scanPesPtsByPid(headBytes, stride, keepLast = false)
        val tailLastPts = scanPesPtsByPid(tailBytes, stride, keepLast = true)
        val ptsDurationMs = resolveDurationMs(headFirstPts, tailLastPts)
        if (ptsDurationMs != null && ptsDurationMs > 0L) {
            val bitrate = estimateBitrateBps(totalLength, ptsDurationMs)
            return MpegTsProbeResult(
                packetStride = stride,
                durationMs = ptsDurationMs,
                bitrateBps = bitrate,
                usedPtsFallback = true,
            )
        }

        return null
    }

    fun detectStride(bytes: ByteArray): Int? {
        if (findSyncOffset(bytes, 188) >= 0) return 188
        if (findSyncOffset(bytes, 192) >= 0) return 192
        return null
    }

    private fun findSyncOffset(bytes: ByteArray, stride: Int): Int {
        val required = stride * 4 + 1
        if (bytes.size < required) return -1
        val limit = minOf(bytes.size - stride * 4, stride * 8)
        for (i in 0 until limit) {
            if (bytes[i] == 0x47.toByte() &&
                bytes[i + stride] == 0x47.toByte() &&
                bytes[i + stride * 2] == 0x47.toByte() &&
                bytes[i + stride * 3] == 0x47.toByte() &&
                bytes[i + stride * 4] == 0x47.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    private fun scanPcrByPid(
        bytes: ByteArray,
        stride: Int,
        keepLast: Boolean,
    ): Map<Int, Long> {
        val start = findSyncOffset(bytes, stride)
        if (start < 0) return emptyMap()
        val result = LinkedHashMap<Int, Long>()
        var pos = start
        val limit = bytes.size - 188
        while (pos <= limit) {
            if (bytes[pos] != 0x47.toByte()) {
                // Re-sync after a possible corrupt packet
                val next = findNextSync(bytes, pos + 1, stride)
                if (next < 0) break
                pos = next
                continue
            }
            val pid = ((bytes[pos + 1].toInt() and 0x1F) shl 8) or (bytes[pos + 2].toInt() and 0xFF)
            val afc = (bytes[pos + 3].toInt() ushr 4) and 0x03
            if ((afc == 2 || afc == 3)) {
                val afLen = bytes[pos + 4].toInt() and 0xFF
                if (afLen >= 7 && pos + 12 <= bytes.size) {
                    val flags = bytes[pos + 5].toInt() and 0xFF
                    if ((flags and 0x10) != 0) {
                        val pcrBase = readPcrBase90k(bytes, pos + 6)
                        if (keepLast || !result.containsKey(pid)) {
                            result[pid] = pcrBase
                        }
                    }
                }
            }
            pos += stride
        }
        return result
    }

    private fun scanPesPtsByPid(
        bytes: ByteArray,
        stride: Int,
        keepLast: Boolean,
    ): Map<Int, Long> {
        val start = findSyncOffset(bytes, stride)
        if (start < 0) return emptyMap()
        val result = LinkedHashMap<Int, Long>()
        var pos = start
        val limit = bytes.size - 188
        while (pos <= limit) {
            if (bytes[pos] != 0x47.toByte()) {
                val next = findNextSync(bytes, pos + 1, stride)
                if (next < 0) break
                pos = next
                continue
            }
            val pusi = (bytes[pos + 1].toInt() and 0x40) != 0
            if (pusi) {
                val pid = ((bytes[pos + 1].toInt() and 0x1F) shl 8) or (bytes[pos + 2].toInt() and 0xFF)
                val afc = (bytes[pos + 3].toInt() ushr 4) and 0x03
                val payloadOff = when (afc) {
                    1 -> pos + 4
                    3 -> pos + 5 + (bytes[pos + 4].toInt() and 0xFF)
                    else -> -1
                }
                if (payloadOff in (pos + 4)..(pos + 188 - 14)) {
                    // Check PES start code 00 00 01 and video/audio stream_id (0xC0..0xEF)
                    val streamId = bytes[payloadOff + 3].toInt() and 0xFF
                    if (bytes[payloadOff] == 0x00.toByte() &&
                        bytes[payloadOff + 1] == 0x00.toByte() &&
                        bytes[payloadOff + 2] == 0x01.toByte() &&
                        streamId in 0xC0..0xEF
                    ) {
                        val ptsDtsFlags = (bytes[payloadOff + 7].toInt() ushr 6) and 0x03
                        val headerDataLen = bytes[payloadOff + 8].toInt() and 0xFF
                        if ((ptsDtsFlags == 2 || ptsDtsFlags == 3) && headerDataLen >= 5) {
                            val pts = readPesPts90k(bytes, payloadOff + 9)
                            if (pts != null && (keepLast || !result.containsKey(pid))) {
                                result[pid] = pts
                            }
                        }
                    }
                }
            }
            pos += stride
        }
        return result
    }

    private fun resolveDurationMs(
        firstByPid: Map<Int, Long>,
        lastByPid: Map<Int, Long>,
    ): Long? {
        if (firstByPid.isEmpty() || lastByPid.isEmpty()) return null
        // Prefer matching PIDs first
        var bestMs: Long? = null
        for ((pid, firstTick) in firstByPid) {
            val lastTick = lastByPid[pid] ?: continue
            val ms = tickDiffToDurationMs(firstTick, lastTick) ?: continue
            if (bestMs == null || ms > bestMs) {
                bestMs = ms
            }
        }
        if (bestMs != null) return bestMs

        // Fallback across PIDs if PAT/PMT changed PCR PID mid-recording
        val firstAny = firstByPid.values.first()
        val lastAny = lastByPid.values.first()
        return tickDiffToDurationMs(firstAny, lastAny)
    }

    internal fun tickDiffToDurationMs(firstTick90k: Long, lastTick90k: Long): Long? {
        val diffTicks = if (lastTick90k >= firstTick90k) {
            lastTick90k - firstTick90k
        } else {
            (PCR_WRAP_MODULO - firstTick90k) + lastTick90k
        }
        val ms = (diffTicks * 1000L) / 90_000L
        if (ms <= 0L || ms > MAX_REASONABLE_DURATION_MS) return null
        return ms
    }

    private fun readPcrBase90k(bytes: ByteArray, offset: Int): Long {
        val b0 = (bytes[offset].toLong() and 0xFFL)
        val b1 = (bytes[offset + 1].toLong() and 0xFFL)
        val b2 = (bytes[offset + 2].toLong() and 0xFFL)
        val b3 = (bytes[offset + 3].toLong() and 0xFFL)
        val b4 = (bytes[offset + 4].toLong() and 0xFFL)
        return (b0 shl 25) or (b1 shl 17) or (b2 shl 9) or (b3 shl 1) or (b4 ushr 7)
    }

    private fun readPesPts90k(bytes: ByteArray, offset: Int): Long? {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        val b3 = bytes[offset + 3].toInt() and 0xFF
        val b4 = bytes[offset + 4].toInt() and 0xFF
        // Validate marker bits (bit 0 of b0, b2, b4 must be 1)
        if ((b0 and 0x01) == 0 || (b2 and 0x01) == 0 || (b4 and 0x01) == 0) return null
        return (((b0.toLong() and 0x0EL) shl 29) or
            ((b1.toLong() and 0xFFL) shl 22) or
            ((b2.toLong() and 0xFEL) shl 14) or
            ((b3.toLong() and 0xFFL) shl 7) or
            ((b4.toLong() and 0xFEL) ushr 1))
    }

    private fun findNextSync(bytes: ByteArray, from: Int, stride: Int): Int {
        val limit = bytes.size - stride * 2 - 1
        var i = from
        while (i < limit) {
            if (bytes[i] == 0x47.toByte() &&
                bytes[i + stride] == 0x47.toByte() &&
                bytes[i + stride * 2] == 0x47.toByte()
            ) {
                return i
            }
            i++
        }
        return -1
    }

    private fun estimateBitrateBps(totalLength: Long, durationMs: Long): Int? {
        if (totalLength <= 0L || durationMs <= 0L) return null
        val bps = (totalLength * 8000L) / durationMs
        return bps.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt()
    }
}
