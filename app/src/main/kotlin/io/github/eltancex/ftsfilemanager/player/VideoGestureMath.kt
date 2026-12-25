package io.github.eltancex.ftsfilemanager.player

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class VideoViewportTransform(
    val zoom: Float = 1.0f,
    val panX: Float = 0f,
    val panY: Float = 0f,
) {
    val isZoomedIn: Boolean get() = zoom > VideoGestureMath.PAN_THRESHOLD_ZOOM
    val isModified: Boolean get() = abs(zoom - 1.0f) > 0.02f || abs(panX) > 1f || abs(panY) > 1f
    val zoomPercent: Int get() = (zoom * 100f).roundToInt()
}

data class HorizontalSeekPreview(
    val startPositionMs: Long,
    val targetPositionMs: Long,
    val deltaMs: Long,
    val durationMs: Long,
) {
    val fraction: Float
        get() = if (durationMs > 0L) (targetPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Pure, JVM-testable math & gesture policy for the Bilibili-style video player overlay:
 * - Pinch-to-zoom (`0.5x–4.0x`) anchored at pinch midpoint + bounded single-finger pan when zoomed in
 * - Single-finger horizontal seek scrub at `1.0x` (with 24dp system edge-back guard)
 * - Long-press (`>= 320ms`) temporary `2.0x` speed boost
 * - Double-tap anywhere to play/pause (replaces legacy left/right ±10s double-tap)
 */
object VideoGestureMath {
    const val MIN_ZOOM = 0.50f
    const val MAX_ZOOM = 4.00f
    const val PAN_THRESHOLD_ZOOM = 1.01f
    const val LONG_PRESS_DELAY_MS = 320L
    const val LONG_PRESS_BOOST_SPEED = 2.0f
    const val DOUBLE_TAP_TIMEOUT_MS = 260L
    const val DOUBLE_TAP_MAX_DIST_DP = 44f
    const val TOUCH_SLOP_DP = 10f
    const val EDGE_GUARD_DP = 24f

    private const val HORIZONTAL_DOMINANCE_RATIO = 1.15f
    private const val MIN_FULL_WIDTH_SEEK_MS = 45_000L
    private const val MAX_FULL_WIDTH_SEEK_MS = 180_000L

    fun clampZoom(zoom: Float): Float =
        if (zoom.isFinite()) zoom.coerceIn(MIN_ZOOM, MAX_ZOOM) else 1.0f

    fun isInsideSystemEdgeGuard(xPx: Float, stageWidthPx: Float, edgeGuardPx: Float): Boolean {
        if (stageWidthPx <= edgeGuardPx * 2f) return false
        return xPx < edgeGuardPx || xPx > (stageWidthPx - edgeGuardPx)
    }

    fun isHorizontalDragDominant(dx: Float, dy: Float): Boolean =
        abs(dx) >= abs(dy) * HORIZONTAL_DOMINANCE_RATIO

    /**
     * Computes maximum pan translation along an axis so the zoomed content can be inspected
     * edge-to-edge without sliding off-screen into empty black space.
     * When zoomed out (`<= 1.0x`), pan collapses cleanly to `0f` (centered).
     */
    fun clampPan(
        zoom: Float,
        panX: Float,
        panY: Float,
        baseWidthPx: Float,
        baseHeightPx: Float,
        stageWidthPx: Float,
        stageHeightPx: Float,
    ): Pair<Float, Float> {
        if (zoom <= PAN_THRESHOLD_ZOOM) return 0f to 0f
        val scaledW = baseWidthPx * zoom
        val scaledH = baseHeightPx * zoom
        val maxPanX = ((scaledW - stageWidthPx) * 0.5f).coerceAtLeast(0f)
        val maxPanY = ((scaledH - stageHeightPx) * 0.5f).coerceAtLeast(0f)
        return panX.coerceIn(-maxPanX, maxPanX) to panY.coerceIn(-maxPanY, maxPanY)
    }

    /**
     * Applies pinch zoom around [centroidX]/[centroidY] (in stage coordinates) plus two-finger pan,
     * keeping the focal video pixel stationary beneath the fingers.
     */
    fun applyPinchTransform(
        current: VideoViewportTransform,
        zoomChange: Float,
        panChangeX: Float,
        panChangeY: Float,
        centroidX: Float,
        centroidY: Float,
        baseWidthPx: Float,
        baseHeightPx: Float,
        stageWidthPx: Float,
        stageHeightPx: Float,
    ): VideoViewportTransform {
        val nextZoom = clampZoom(current.zoom * zoomChange)
        val ratio = if (current.zoom > 0.0001f) nextZoom / current.zoom else 1f
        val relX = centroidX - stageWidthPx * 0.5f
        val relY = centroidY - stageHeightPx * 0.5f
        val rawPanX = current.panX * ratio + relX * (1f - ratio) + panChangeX
        val rawPanY = current.panY * ratio + relY * (1f - ratio) + panChangeY
        val (clampedX, clampedY) = clampPan(
            zoom = nextZoom,
            panX = rawPanX,
            panY = rawPanY,
            baseWidthPx = baseWidthPx,
            baseHeightPx = baseHeightPx,
            stageWidthPx = stageWidthPx,
            stageHeightPx = stageHeightPx,
        )
        return VideoViewportTransform(
            zoom = nextZoom,
            panX = clampedX,
            panY = clampedY,
        )
    }

    fun applySingleFingerPan(
        current: VideoViewportTransform,
        dx: Float,
        dy: Float,
        baseWidthPx: Float,
        baseHeightPx: Float,
        stageWidthPx: Float,
        stageHeightPx: Float,
    ): VideoViewportTransform {
        if (!current.isZoomedIn) return current
        val (clampedX, clampedY) = clampPan(
            zoom = current.zoom,
            panX = current.panX + dx,
            panY = current.panY + dy,
            baseWidthPx = baseWidthPx,
            baseHeightPx = baseHeightPx,
            stageWidthPx = stageWidthPx,
            stageHeightPx = stageHeightPx,
        )
        return current.copy(panX = clampedX, panY = clampedY)
    }

    /**
     * Maps cumulative horizontal finger delta [totalDxPx] across a stage of width [stageWidthPx]
     * to a preview seek target, tuned so both short clips and multi-hour recordings scrub smoothly.
     */
    fun computeHorizontalSeek(
        startPositionMs: Long,
        durationMs: Long,
        totalDxPx: Float,
        stageWidthPx: Float,
    ): HorizontalSeekPreview? {
        if (durationMs <= 0L || stageWidthPx <= 1f) return null
        val fullWidthSpanMs = minOf(
            durationMs,
            (durationMs * 0.20).toLong().coerceIn(
                minOf(durationMs, MIN_FULL_WIDTH_SEEK_MS),
                MAX_FULL_WIDTH_SEEK_MS,
            ),
        ).coerceAtLeast(1_000L)
        val rawDelta = ((totalDxPx / stageWidthPx) * fullWidthSpanMs.toFloat()).toLong()
        val target = (startPositionMs + rawDelta).coerceIn(0L, durationMs)
        return HorizontalSeekPreview(
            startPositionMs = startPositionMs,
            targetPositionMs = target,
            deltaMs = target - startPositionMs,
            durationMs = durationMs,
        )
    }

    fun formatSignedDelta(deltaMs: Long): String {
        val sign = if (deltaMs >= 0L) "+" else "-"
        val absSec = abs(deltaMs) / 1000L
        val mins = absSec / 60L
        val secs = absSec % 60L
        return if (mins > 0L) {
            String.format(Locale.US, "%s%d:%02d", sign, mins, secs)
        } else {
            String.format(Locale.US, "%s%ds", sign, secs)
        }
    }
}
