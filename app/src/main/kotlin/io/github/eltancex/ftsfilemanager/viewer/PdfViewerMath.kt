package io.github.eltancex.ftsfilemanager.viewer

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure, JVM-testable math & cache-key helpers for the built-in PDF viewer.
 */
object PdfViewerMath {
    const val MIN_ZOOM = 1.0f
    const val MAX_ZOOM = 4.0f
    const val ZOOM_STEP_FACTOR = 1.25f
    const val DOUBLE_TAP_ZOOM = 2.0f
    const val MAX_RENDER_SIDE_PX = 2800
    const val MIN_RENDER_SIDE_PX = 120
    const val DEFAULT_ASPECT_RATIO = 595f / 842f // Standard A4 portrait

    fun clampZoom(scale: Float): Float = scale.coerceIn(MIN_ZOOM, MAX_ZOOM)

    /**
     * Quantizes continuous pinch zoom into stable 0.25x steps so the LRU bitmap cache
     * gets high hit rates while zoomed pages re-render crisply after gesture settle.
     */
    fun quantizeZoomBucket(scale: Float): Float {
        val clamped = clampZoom(scale)
        val stepped = (clamped * 4f).roundToInt() / 4f
        return stepped.coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    /**
     * Computes safe pixel dimensions for rendering a PDF page at [viewportWidthPx] * [zoomScale],
     * preserving the page's exact aspect ratio and capping the longest side to [maxSidePx] to
     * prevent OOM on giant architectural/poster pages.
     */
    fun computeRenderDimensions(
        pageWidthPt: Int,
        pageHeightPt: Int,
        viewportWidthPx: Int,
        zoomScale: Float,
        maxSidePx: Int = MAX_RENDER_SIDE_PX,
    ): Pair<Int, Int> {
        val safeW = pageWidthPt.coerceAtLeast(1).toFloat()
        val safeH = pageHeightPt.coerceAtLeast(1).toFloat()
        val aspect = safeW / safeH

        val desiredW = (viewportWidthPx.coerceAtLeast(MIN_RENDER_SIDE_PX) * clampZoom(zoomScale))
            .coerceAtLeast(MIN_RENDER_SIDE_PX.toFloat())
        val desiredH = desiredW / aspect

        val longest = max(desiredW, desiredH)
        val scaleDown = if (longest > maxSidePx) maxSidePx.toFloat() / longest else 1f

        val finalW = (desiredW * scaleDown).roundToInt().coerceIn(MIN_RENDER_SIDE_PX, maxSidePx)
        val finalH = (desiredH * scaleDown).roundToInt().coerceIn(MIN_RENDER_SIDE_PX, maxSidePx)
        return finalW to finalH
    }

    /**
     * Parses a user-entered 1-based page number string into a 0-based page index.
     * Returns null if input is blank or not a valid positive integer.
     */
    fun parseJumpPageInput(raw: String, pageCount: Int): Int? {
        if (pageCount <= 0) return null
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val parsed = trimmed.toIntOrNull() ?: return null
        if (parsed <= 0) return null
        return (parsed - 1).coerceIn(0, pageCount - 1)
    }

    /**
     * Formats page dimensions in PDF points (72 pt = 1 inch) with common paper hints.
     */
    fun formatPageSizeSummary(widthPt: Int, heightPt: Int): String {
        if (widthPt <= 0 || heightPt <= 0) return "—"
        val orientation = when {
            widthPt > heightPt -> "横版"
            heightPt > widthPt -> "竖版"
            else -> "方形"
        }
        val minSide = minOf(widthPt, heightPt)
        val maxSide = maxOf(widthPt, heightPt)
        val standardName = when {
            minSide in 590..600 && maxSide in 836..848 -> "A4 "
            minSide in 606..618 && maxSide in 786..798 -> "Letter "
            minSide in 415..425 && maxSide in 590..600 -> "A5 "
            minSide in 836..848 && maxSide in 1184..1198 -> "A3 "
            else -> ""
        }
        return "$widthPt × $heightPt pt ($standardName$orientation)"
    }

    fun formatCompactPageBadge(pageCount: Int, widthPt: Int, heightPt: Int): String {
        if (pageCount <= 0) return "PDF 文档"
        if (widthPt <= 0 || heightPt <= 0) return "共 $pageCount 页"
        val orientation = when {
            widthPt > heightPt -> "横版"
            heightPt > widthPt -> "竖版"
            else -> "方形"
        }
        val minSide = minOf(widthPt, heightPt)
        val maxSide = maxOf(widthPt, heightPt)
        val paper = when {
            minSide in 590..600 && maxSide in 836..848 -> "A4 $orientation"
            minSide in 606..618 && maxSide in 786..798 -> "Letter $orientation"
            minSide in 415..425 && maxSide in 590..600 -> "A5 $orientation"
            minSide in 836..848 && maxSide in 1184..1198 -> "A3 $orientation"
            else -> "${widthPt}×${heightPt} pt"
        }
        return "共 $pageCount 页 · $paper"
    }
}

data class PdfPageKey(
    val pageIndex: Int,
    val renderWidthPx: Int,
    val renderHeightPx: Int,
)

data class PdfPageMetrics(
    val widthPt: Int,
    val heightPt: Int,
) {
    val aspectRatio: Float
        get() = if (widthPt > 0 && heightPt > 0) {
            (widthPt.toFloat() / heightPt.toFloat()).coerceIn(0.2f, 5.0f)
        } else {
            PdfViewerMath.DEFAULT_ASPECT_RATIO
        }
}
