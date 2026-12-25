package io.github.eltancex.ftsfilemanager

import io.github.eltancex.ftsfilemanager.player.MpegTsProbe
import io.github.eltancex.ftsfilemanager.player.VideoGestureMath
import io.github.eltancex.ftsfilemanager.player.VideoViewportTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class V18Step5TsVideoGestureTest {

    @Test
    fun mpegTsProbeParses188ByteSparsePcrAnd192ByteM2tsAndWrapAround() {
        // 1. Standard 188-byte TS with sparse PCRs (12 minutes = 720,000 ms)
        val firstPcr = 90_000L * 100L // 100s
        val lastPcr = firstPcr + 90_000L * 720L // +720s
        val head = buildTsChunk(stride = 188, packetCount = 20, pcrPacketIdx = 15, pid = 0x0100, pcr90k = firstPcr)
        val tail = buildTsChunk(stride = 188, packetCount = 20, pcrPacketIdx = 2, pid = 0x0100, pcr90k = lastPcr)

        val tsRes = MpegTsProbe.probeHeadAndTailBytes(head, tail, totalLength = 360L * 1024L * 1024L)
        assertNotNull(tsRes)
        assertEquals(188, tsRes!!.packetStride)
        assertFalse(tsRes.usedPtsFallback)
        assertEquals(720_000L, tsRes.durationMs)
        assertNotNull(tsRes.bitrateBps)
        assertTrue(tsRes.bitrateBps!! > 1_000_000)

        // 2. 192-byte M2TS container (4-byte arrival timestamp + 188-byte TS packet)
        val m2tsHead = buildTsChunk(stride = 192, packetCount = 12, pcrPacketIdx = 3, pid = 0x1011, pcr90k = 90_000L * 10L)
        val m2tsTail = buildTsChunk(stride = 192, packetCount = 12, pcrPacketIdx = 8, pid = 0x1011, pcr90k = 90_000L * 190L)
        val m2tsRes = MpegTsProbe.probeHeadAndTailBytes(m2tsHead, m2tsTail, totalLength = 50L * 1024L * 1024L)
        assertNotNull(m2tsRes)
        assertEquals(192, m2tsRes!!.packetStride)
        assertEquals(180_000L, m2tsRes.durationMs)

        // 3. 33-bit PCR wrap-around across 2^33 boundary (~26.5h)
        val wrapStart = (1L shl 33) - 90_000L * 30L // 30s before wrap
        val wrapEnd = 90_000L * 90L // 90s after wrap -> 120s total
        assertEquals(120_000L, MpegTsProbe.tickDiffToDurationMs(wrapStart, wrapEnd))
    }

    @Test
    fun mpegTsProbeFallsBackToPesPtsWhenPcrMissing() {
        val head = buildTsPesPtsChunk(stride = 188, packetCount = 10, pesIdx = 2, pid = 0x0100, pts90k = 90_000L * 5L)
        val tail = buildTsPesPtsChunk(stride = 188, packetCount = 10, pesIdx = 7, pid = 0x0100, pts90k = 90_000L * 305L)

        val res = MpegTsProbe.probeHeadAndTailBytes(head, tail, totalLength = 80L * 1024L * 1024L)
        assertNotNull(res)
        assertTrue(res!!.usedPtsFallback)
        assertEquals(300_000L, res.durationMs)
    }

    @Test
    fun videoGesturePinchZoomKeepsFocalPointStableAndClampsBounds() {
        val stageW = 1200f
        val stageH = 800f
        val baseW = 1200f
        val baseH = 675f

        // Zoom in 2x anchored at (900, 400) -> +300px right of center
        val zoomed = VideoGestureMath.applyPinchTransform(
            current = VideoViewportTransform(zoom = 1.0f, panX = 0f, panY = 0f),
            zoomChange = 2.0f,
            panChangeX = 0f,
            panChangeY = 0f,
            centroidX = 900f,
            centroidY = 400f,
            baseWidthPx = baseW,
            baseHeightPx = baseH,
            stageWidthPx = stageW,
            stageHeightPx = stageH,
        )
        assertEquals(2.0f, zoomed.zoom, 0.001f)
        // Focal point at relX=+300 shifts panX by 300*(1 - 2) = -300 (within maxPanX = (2400-1200)/2 = 600)
        assertEquals(-300f, zoomed.panX, 0.5f)
        assertEquals(0f, zoomed.panY, 0.5f)
        assertTrue(zoomed.isZoomedIn)
        assertTrue(zoomed.isModified)

        // Single-finger pan clamps cleanly to edges
        val pannedFar = VideoGestureMath.applySingleFingerPan(
            current = zoomed,
            dx = 5000f,
            dy = -5000f,
            baseWidthPx = baseW,
            baseHeightPx = baseH,
            stageWidthPx = stageW,
            stageHeightPx = stageH,
        )
        assertEquals(600f, pannedFar.panX, 0.5f)
        assertEquals(-275f, pannedFar.panY, 0.5f) // maxPanY = (675*2 - 800)/2 = 275

        // Zoom out below 1.0x clamps at 0.5x and re-centers pan to (0, 0)
        val zoomedOut = VideoGestureMath.applyPinchTransform(
            current = zoomed,
            zoomChange = 0.1f,
            panChangeX = 200f,
            panChangeY = 100f,
            centroidX = 600f,
            centroidY = 400f,
            baseWidthPx = baseW,
            baseHeightPx = baseH,
            stageWidthPx = stageW,
            stageHeightPx = stageH,
        )
        assertEquals(VideoGestureMath.MIN_ZOOM, zoomedOut.zoom, 0.001f)
        assertEquals(0f, zoomedOut.panX, 0.01f)
        assertEquals(0f, zoomedOut.panY, 0.01f)
        assertFalse(zoomedOut.isZoomedIn)
        assertTrue(zoomedOut.isModified)
    }

    @Test
    fun videoGestureHorizontalSeekAndEdgeGuardWorkAccurately() {
        assertTrue(VideoGestureMath.isInsideSystemEdgeGuard(10f, 1200f, 48f))
        assertTrue(VideoGestureMath.isInsideSystemEdgeGuard(1180f, 1200f, 48f))
        assertFalse(VideoGestureMath.isInsideSystemEdgeGuard(600f, 1200f, 48f))

        assertTrue(VideoGestureMath.isHorizontalDragDominant(60f, 20f))
        assertFalse(VideoGestureMath.isHorizontalDragDominant(20f, 50f))

        // 1-hour video: full-width span caps at 180s -> dragging +25% width seeks +45s
        val preview = VideoGestureMath.computeHorizontalSeek(
            startPositionMs = 600_000L,
            durationMs = 3_600_000L,
            totalDxPx = 300f,
            stageWidthPx = 1200f,
        )
        assertNotNull(preview)
        assertEquals(645_000L, preview!!.targetPositionMs)
        assertEquals(45_000L, preview.deltaMs)
        assertEquals("+45s", VideoGestureMath.formatSignedDelta(preview.deltaMs))
        assertEquals("-1:30", VideoGestureMath.formatSignedDelta(-90_000L))

        // Dragging past beginning clamps to 0
        val clampedZero = VideoGestureMath.computeHorizontalSeek(
            startPositionMs = 10_000L,
            durationMs = 300_000L,
            totalDxPx = -800f,
            stageWidthPx = 1200f,
        )
        assertNotNull(clampedZero)
        assertEquals(0L, clampedZero!!.targetPositionMs)
        assertTrue(abs(clampedZero.deltaMs + 10_000L) <= 1L)
    }

    // ---- Synthetic TS / M2TS packet builders ----

    private fun buildTsChunk(
        stride: Int,
        packetCount: Int,
        pcrPacketIdx: Int,
        pid: Int,
        pcr90k: Long,
    ): ByteArray {
        val out = ByteArray(stride * packetCount)
        val tsOffInPacket = stride - 188
        for (i in 0 until packetCount) {
            val base = i * stride + tsOffInPacket
            out[base] = 0x47
            out[base + 1] = ((pid ushr 8) and 0x1F).toByte()
            out[base + 2] = (pid and 0xFF).toByte()
            if (i == pcrPacketIdx) {
                out[base + 3] = 0x30.toByte() // adaptation + payload
                out[base + 4] = 7.toByte() // adaptation_field_length
                out[base + 5] = 0x10.toByte() // PCR_flag = 1
                // Write 33-bit PCR base
                out[base + 6] = ((pcr90k ushr 25) and 0xFF).toByte()
                out[base + 7] = ((pcr90k ushr 17) and 0xFF).toByte()
                out[base + 8] = ((pcr90k ushr 9) and 0xFF).toByte()
                out[base + 9] = ((pcr90k ushr 1) and 0xFF).toByte()
                out[base + 10] = (((pcr90k and 1L) shl 7) or 0x7EL).toByte()
                out[base + 11] = 0x00
            } else {
                out[base + 3] = 0x10.toByte() // payload only
            }
        }
        return out
    }

    private fun buildTsPesPtsChunk(
        stride: Int,
        packetCount: Int,
        pesIdx: Int,
        pid: Int,
        pts90k: Long,
    ): ByteArray {
        val out = ByteArray(stride * packetCount)
        val tsOffInPacket = stride - 188
        for (i in 0 until packetCount) {
            val base = i * stride + tsOffInPacket
            out[base] = 0x47
            out[base + 1] = (((if (i == pesIdx) 0x40 else 0) or ((pid ushr 8) and 0x1F))).toByte()
            out[base + 2] = (pid and 0xFF).toByte()
            out[base + 3] = 0x10.toByte() // payload only
            if (i == pesIdx) {
                val p = base + 4
                out[p] = 0x00
                out[p + 1] = 0x00
                out[p + 2] = 0x01
                out[p + 3] = 0xE0.toByte() // video stream
                out[p + 4] = 0x00
                out[p + 5] = 0x00
                out[p + 6] = 0x80.toByte()
                out[p + 7] = 0x80.toByte() // PTS only (10b)
                out[p + 8] = 5.toByte() // header data len
                out[p + 9] = (0x21 or (((pts90k ushr 29) and 0x0E).toInt())).toByte()
                out[p + 10] = ((pts90k ushr 22) and 0xFF).toByte()
                out[p + 11] = (0x01 or (((pts90k ushr 14) and 0xFE).toInt())).toByte()
                out[p + 12] = ((pts90k ushr 7) and 0xFF).toByte()
                out[p + 13] = (0x01 or (((pts90k shl 1) and 0xFE).toInt())).toByte()
            }
        }
        return out
    }
}
