package io.github.eltancex.ftsfilemanager.viewer

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure, JVM-testable math & cache-key helpers for the built-in PDF viewer.
 */
object PdfViewerMath {
    const val MIN_ZOOM = 0.35f
    const val MAX_ZOOM = 4.0f
    const val ZOOM_STEP_FACTOR = 1.25f
    const val DOUBLE_TAP_ZOOM = 2.0f
    const val MAX_RENDER_SIDE_PX = 2800
    const val MIN_RENDER_SIDE_PX = 120
    const val DEFAULT_ASPECT_RATIO = 595f / 842f // Standard A4 portrait
    const val SPREAD_GUTTER_DP = 8f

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
     * Builds display rows for either single-page vertical scrolling or side-by-side two-page
     * spread mode. When [coverPageSolo] is true in two-page mode, page 1 (index 0) sits centered
     * on its own row and subsequent pages pair as (2-3), (4-5), etc.
     */
    fun buildSpreadRows(
        pageCount: Int,
        layoutMode: PdfPageLayoutMode,
        coverPageSolo: Boolean = true,
    ): List<PdfSpreadRow> {
        if (pageCount <= 0) return emptyList()
        if (layoutMode == PdfPageLayoutMode.SINGLE_PAGE) {
            return List(pageCount) { idx -> PdfSpreadRow(leftPageIndex = idx, rightPageIndex = null) }
        }
        val rows = ArrayList<PdfSpreadRow>((pageCount + 1) / 2 + 1)
        var cursor = 0
        if (coverPageSolo) {
            rows += PdfSpreadRow(leftPageIndex = 0, rightPageIndex = null)
            cursor = 1
        }
        while (cursor < pageCount) {
            val right = if (cursor + 1 < pageCount) cursor + 1 else null
            rows += PdfSpreadRow(leftPageIndex = cursor, rightPageIndex = right)
            cursor += 2
        }
        return rows
    }

    /**
     * Finds the row index in [rows] containing [pageIndex], or clamps cleanly if out of bounds.
     */
    fun rowIndexForPage(pageIndex: Int, rows: List<PdfSpreadRow>): Int {
        if (rows.isEmpty()) return 0
        val idx = rows.indexOfFirst { it.containsPage(pageIndex) }
        if (idx >= 0) return idx
        return if (pageIndex <= 0) 0 else rows.lastIndex
    }

    /**
     * Formats compact page range badge for the header, e.g. `"1 / 16"` or `"2-3 / 16"`.
     */
    fun formatRowPageRange(row: PdfSpreadRow?, totalPages: Int): String {
        if (totalPages <= 0) return "0 / 0"
        if (row == null) return "1 / $totalPages"
        val left = (row.leftPageIndex + 1).coerceIn(1, totalPages)
        val right = row.rightPageIndex?.let { (it + 1).coerceIn(1, totalPages) }
        return if (right != null && right != left) {
            "$left-$right / $totalPages"
        } else {
            "$left / $totalPages"
        }
    }

    /**
     * Formats status strip page range, e.g. `"第 2-3 / 16 页"`.
     */
    fun formatStatusRowPageRange(row: PdfSpreadRow?, totalPages: Int): String {
        if (totalPages <= 0) return "第 0 / 0 页"
        return "第 ${formatRowPageRange(row, totalPages)} 页"
    }

    /**
     * Computes single-card base width (at 1.0x zoom) in dp/px given the total spread base width.
     */
    fun computeBaseCardWidth(
        baseSpreadWidth: Float,
        layoutMode: PdfPageLayoutMode,
        spreadGutter: Float,
    ): Float = when (layoutMode) {
        PdfPageLayoutMode.SINGLE_PAGE -> baseSpreadWidth.coerceAtLeast(1f)
        PdfPageLayoutMode.TWO_PAGE_SPREAD -> ((baseSpreadWidth - spreadGutter) / 2f).coerceAtLeast(1f)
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

enum class PdfPageLayoutMode {
    SINGLE_PAGE,
    TWO_PAGE_SPREAD,
}

data class PdfSpreadRow(
    val leftPageIndex: Int,
    val rightPageIndex: Int? = null,
) {
    val pageCount: Int get() = if (rightPageIndex != null) 2 else 1

    fun containsPage(pageIndex: Int): Boolean =
        leftPageIndex == pageIndex || rightPageIndex == pageIndex
}
