package io.github.eltancex.ftsfilemanager.player

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class SmfMetadata(
    val isValidSmf: Boolean,
    val format: Int = 0,
    val trackCount: Int = 0,
    val ticksPerQuarterNote: Int = 480,
    val durationMs: Long = 0L,
    val initialBpm: Int? = null,
    val title: String? = null,
    val copyright: String? = null,
    val instrumentNames: List<String> = emptyList(),
    val noteCount: Int = 0,
    val isRiffWrapped: Boolean = false,
) {
    fun formatTechSummary(): String {
        if (!isValidSmf) return "MIDI"
        val parts = ArrayList<String>(4)
        parts += "MIDI Type $format"
        if (trackCount > 0) {
            parts += "${trackCount} 轨"
        }
        if (initialBpm != null && initialBpm > 0) {
            parts += "$initialBpm BPM"
        }
        return parts.joinToString(" · ")
    }
}

/**
 * Pure Kotlin Standard MIDI File (SMF / RMID) metadata & exact Tempo-Map duration parser.
 *
 * - Supports SMF Type 0 / 1 / 2 (`MThd` + `MTrk`) as well as RIFF-wrapped `.rmi` (`RIFF....RMID`).
 * - Builds a global sorted Tempo Map across all tracks (`FF 51 03 tt tt tt`, defaulting to
 *   500,000 µs/quarter = 120 BPM) to compute exact playback duration even for tempo-varying scores.
 * - Handles running status, VLQ delta-times, SysEx, and UTF-8 / GB18030 text decoding for
 *   Track Name (`FF 03`), Copyright (`FF 02`), and Instrument Name (`FF 04`) meta events.
 */
object SmfMetadataParser {
    private const val DEFAULT_US_PER_QUARTER = 500_000L

    private data class TempoEvent(
        val tick: Long,
        val microsPerQuarter: Long,
        val order: Int,
    )

    /**
     * Unwraps a RIFF RMID container if present and returns raw SMF bytes starting with `MThd`,
     * or returns [rawBytes] directly if it already starts with `MThd`, or `null` if invalid.
     */
    fun extractSmfBytes(rawBytes: ByteArray): ByteArray? {
        if (rawBytes.size < 14) return null
        if (matchesFourCc(rawBytes, 0, 'M', 'T', 'h', 'd')) {
            return rawBytes
        }
        if (rawBytes.size >= 20 &&
            matchesFourCc(rawBytes, 0, 'R', 'I', 'F', 'F') &&
            matchesFourCc(rawBytes, 8, 'R', 'M', 'I', 'D')
        ) {
            var offset = 12
            while (offset + 8 <= rawBytes.size) {
                val chunkSize = readUInt32LE(rawBytes, offset + 4)
                val dataStart = offset + 8
                if (chunkSize < 0L || dataStart.toLong() + chunkSize > rawBytes.size.toLong()) {
                    break
                }
                if (matchesFourCc(rawBytes, offset, 'd', 'a', 't', 'a')) {
                    val end = (dataStart + chunkSize.toInt()).coerceAtMost(rawBytes.size)
                    if (end - dataStart >= 14 && matchesFourCc(rawBytes, dataStart, 'M', 'T', 'h', 'd')) {
                        return rawBytes.copyOfRange(dataStart, end)
                    }
                }
                val padded = chunkSize + (chunkSize and 1L)
                val next = dataStart.toLong() + padded
                if (next <= offset.toLong() || next > rawBytes.size.toLong()) break
                offset = next.toInt()
            }
        }
        return null
    }

    fun parse(rawBytes: ByteArray): SmfMetadata {
        val isRiff = rawBytes.size >= 12 &&
            matchesFourCc(rawBytes, 0, 'R', 'I', 'F', 'F') &&
            matchesFourCc(rawBytes, 8, 'R', 'M', 'I', 'D')
        val bytes = extractSmfBytes(rawBytes) ?: return SmfMetadata(isValidSmf = false)
        if (bytes.size < 14 || !matchesFourCc(bytes, 0, 'M', 'T', 'h', 'd')) {
            return SmfMetadata(isValidSmf = false)
        }

        val headerLen = readUInt32BE(bytes, 4)
        if (headerLen < 6L || 8L + headerLen > bytes.size.toLong()) {
            return SmfMetadata(isValidSmf = false)
        }

        val format = readUInt16BE(bytes, 8)
        val declaredTracks = readUInt16BE(bytes, 10)
        val divisionRaw = readUInt16BE(bytes, 12)
        val isSmpte = (divisionRaw and 0x8000) != 0
        val ppqn = if (!isSmpte) (divisionRaw and 0x7FFF).coerceAtLeast(1) else 0
        val smpteTicksPerSecond: Double = if (isSmpte) {
            val fpsSigned = ((divisionRaw shr 8) and 0xFF).toByte().toInt()
            val fps = when (-fpsSigned) {
                24 -> 24.0
                25 -> 25.0
                29 -> 29.97
                30 -> 30.0
                else -> 25.0
            }
            val subFrames = (divisionRaw and 0xFF).coerceAtLeast(1)
            fps * subFrames.toDouble()
        } else {
            0.0
        }

        val tempoEvents = ArrayList<TempoEvent>(16)
        var tempoOrder = 0
        var maxTick = 0L
        var actualTracks = 0
        var noteCount = 0
        var firstTrackName: String? = null
        var firstTextFallback: String? = null
        var copyright: String? = null
        val instruments = LinkedHashSet<String>()

        var offset = (8L + headerLen).toInt()
        while (offset + 8 <= bytes.size) {
            val isTrack = matchesFourCc(bytes, offset, 'M', 'T', 'r', 'k')
            val chunkLen = readUInt32BE(bytes, offset + 4)
            val chunkStart = offset + 8
            if (chunkLen < 0L) break
            val chunkEnd = (chunkStart.toLong() + chunkLen).coerceAtMost(bytes.size.toLong()).toInt()
            if (isTrack) {
                actualTracks++
                var pos = chunkStart
                var absTick = 0L
                var runningStatus = 0
                while (pos < chunkEnd) {
                    val deltaRes = readVlq(bytes, pos, chunkEnd) ?: break
                    absTick += deltaRes.value
                    pos = deltaRes.nextOffset
                    if (pos >= chunkEnd) break

                    val peek = bytes[pos].toInt() and 0xFF
                    val status: Int
                    if (peek >= 0x80) {
                        status = peek
                        pos++
                        if (status < 0xF0) {
                            runningStatus = status
                        } else if (status == 0xF0 || status == 0xF7) {
                            runningStatus = 0
                        }
                    } else {
                        if (runningStatus == 0) break
                        status = runningStatus
                    }

                    when {
                        status == 0xFF -> {
                            // Meta event: FF <type> <vlq len> <data>
                            if (pos >= chunkEnd) break
                            val metaType = bytes[pos].toInt() and 0xFF
                            pos++
                            val lenRes = readVlq(bytes, pos, chunkEnd) ?: break
                            pos = lenRes.nextOffset
                            val dataLen = lenRes.value.toInt().coerceAtLeast(0)
                            val dataEnd = (pos + dataLen).coerceAtMost(chunkEnd)
                            when (metaType) {
                                0x51 -> {
                                    // Set Tempo (3 bytes, microseconds per quarter note)
                                    if (dataEnd - pos >= 3) {
                                        val us = ((bytes[pos].toInt() and 0xFF) shl 16) or
                                            ((bytes[pos + 1].toInt() and 0xFF) shl 8) or
                                            (bytes[pos + 2].toInt() and 0xFF)
                                        if (us > 0) {
                                            tempoEvents += TempoEvent(
                                                tick = absTick,
                                                microsPerQuarter = us.toLong(),
                                                order = tempoOrder++,
                                            )
                                        }
                                    }
                                }
                                0x03 -> {
                                    if (firstTrackName == null && dataEnd > pos) {
                                        val decoded = decodeMetaText(bytes, pos, dataEnd)
                                        if (decoded != null && !isGenericTrackLabel(decoded)) {
                                            firstTrackName = decoded
                                        }
                                    }
                                }
                                0x01 -> {
                                    if (firstTextFallback == null && dataEnd > pos) {
                                        val decoded = decodeMetaText(bytes, pos, dataEnd)
                                        if (decoded != null && decoded.length <= 80 && !isGenericTrackLabel(decoded)) {
                                            firstTextFallback = decoded
                                        }
                                    }
                                }
                                0x02 -> {
                                    if (copyright == null && dataEnd > pos) {
                                        copyright = decodeMetaText(bytes, pos, dataEnd)
                                    }
                                }
                                0x04 -> {
                                    if (instruments.size < 6 && dataEnd > pos) {
                                        val decoded = decodeMetaText(bytes, pos, dataEnd)
                                        if (decoded != null) {
                                            instruments += decoded
                                        }
                                    }
                                }
                                0x2F -> {
                                    // End of Track
                                    pos = dataEnd
                                    break
                                }
                            }
                            pos = dataEnd
                        }
                        status == 0xF0 || status == 0xF7 -> {
                            // SysEx event
                            val lenRes = readVlq(bytes, pos, chunkEnd) ?: break
                            pos = (lenRes.nextOffset + lenRes.value.toInt().coerceAtLeast(0)).coerceAtMost(chunkEnd)
                        }
                        status in 0x80..0xEF -> {
                            val highNibble = status and 0xF0
                            val dataBytes = if (highNibble == 0xC0 || highNibble == 0xD0) 1 else 2
                            if (pos + dataBytes > chunkEnd) break
                            if (highNibble == 0x90) {
                                val velocity = bytes[pos + 1].toInt() and 0x7F
                                if (velocity > 0) {
                                    noteCount++
                                }
                            }
                            pos += dataBytes
                        }
                        else -> {
                            // Unexpected system common / real-time byte inside SMF; stop track safely
                            break
                        }
                    }
                }
                if (absTick > maxTick) {
                    maxTick = absTick
                }
            }
            if (chunkEnd <= offset) break
            offset = chunkEnd
        }

        val durationMs = if (isSmpte) {
            if (smpteTicksPerSecond > 0.0) {
                ((maxTick.toDouble() / smpteTicksPerSecond) * 1000.0).roundToLong().coerceAtLeast(0L)
            } else {
                0L
            }
        } else {
            computeDurationMsFromTempoMap(maxTick, ppqn, tempoEvents)
        }

        val sortedTempos = tempoEvents.sortedWith(compareBy<TempoEvent> { it.tick }.thenBy { it.order })
        val initialUs = sortedTempos.firstOrNull()?.microsPerQuarter ?: DEFAULT_US_PER_QUARTER
        val initialBpm = if (initialUs > 0L) {
            (60_000_000.0 / initialUs.toDouble()).roundToInt().coerceIn(20, 400)
        } else {
            null
        }

        return SmfMetadata(
            isValidSmf = true,
            format = format,
            trackCount = actualTracks.coerceAtLeast(declaredTracks),
            ticksPerQuarterNote = ppqn,
            durationMs = durationMs,
            initialBpm = initialBpm,
            title = firstTrackName ?: firstTextFallback,
            copyright = copyright,
            instrumentNames = instruments.toList(),
            noteCount = noteCount,
            isRiffWrapped = isRiff,
        )
    }

    private fun computeDurationMsFromTempoMap(
        maxTick: Long,
        ppqn: Int,
        rawTempoEvents: List<TempoEvent>,
    ): Long {
        if (maxTick <= 0L || ppqn <= 0) return 0L
        val sorted = rawTempoEvents.sortedWith(compareBy<TempoEvent> { it.tick }.thenBy { it.order })
        var currentTick = 0L
        var currentUsPerQuarter = DEFAULT_US_PER_QUARTER
        var totalMicros = 0.0

        for (ev in sorted) {
            if (ev.tick >= maxTick) break
            if (ev.tick > currentTick) {
                val deltaTicks = ev.tick - currentTick
                totalMicros += (deltaTicks.toDouble() * currentUsPerQuarter.toDouble()) / ppqn.toDouble()
                currentTick = ev.tick
            }
            currentUsPerQuarter = ev.microsPerQuarter
        }

        if (maxTick > currentTick) {
            val remainingTicks = maxTick - currentTick
            totalMicros += (remainingTicks.toDouble() * currentUsPerQuarter.toDouble()) / ppqn.toDouble()
        }
        return (totalMicros / 1000.0).roundToLong().coerceAtLeast(0L)
    }

    private data class VlqResult(val value: Long, val nextOffset: Int)

    private fun readVlq(bytes: ByteArray, start: Int, end: Int): VlqResult? {
        var pos = start
        var value = 0L
        var count = 0
        while (pos < end && count < 4) {
            val b = bytes[pos++].toInt() and 0xFF
            value = (value shl 7) or (b and 0x7F).toLong()
            count++
            if ((b and 0x80) == 0) {
                return VlqResult(value, pos)
            }
        }
        return null
    }

    private fun decodeMetaText(bytes: ByteArray, start: Int, end: Int): String? {
        if (end <= start) return null
        val slice = bytes.copyOfRange(start, end)
        val decoded = decodeStrictUtf8(slice)
            ?: decodeWithCharset(slice, "GB18030")
            ?: String(slice, StandardCharsets.ISO_8859_1)
        val cleaned = decoded
            .replace("\u0000", "")
            .replace(Regex("[\\p{Cntrl}&&[^\t]]"), " ")
            .trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    private fun decodeStrictUtf8(slice: ByteArray): String? {
        return runCatching {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(slice)).toString()
        }.getOrNull()
    }

    private fun decodeWithCharset(slice: ByteArray, charsetName: String): String? {
        return runCatching {
            val cs = Charset.forName(charsetName)
            String(slice, cs)
        }.getOrNull()
    }

    private fun isGenericTrackLabel(text: String): Boolean {
        val lower = text.lowercase()
        return lower == "untitled" ||
            lower == "track 1" ||
            lower == "track 0" ||
            lower == "tempo" ||
            lower == "tempo track" ||
            lower == "conductor" ||
            lower.startsWith("midi out")
    }

    private fun matchesFourCc(bytes: ByteArray, offset: Int, c0: Char, c1: Char, c2: Char, c3: Char): Boolean {
        if (offset < 0 || offset + 4 > bytes.size) return false
        return bytes[offset].toInt() == c0.code &&
            bytes[offset + 1].toInt() == c1.code &&
            bytes[offset + 2].toInt() == c2.code &&
            bytes[offset + 3].toInt() == c3.code
    }

    private fun readUInt16BE(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun readUInt32BE(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 3].toLong() and 0xFFL)

    private fun readUInt32LE(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
}
