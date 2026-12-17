package io.github.eltancex.ftsfilemanager.viewer

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Lightweight immutable snapshot of a visible LazyColumn row in viewport coordinates.
 */
data class PdfVisibleRowSnapshot(
    val rowIndex: Int,
    /** LazyListItemInfo.offset (relative to content top after beforeContentPadding). */
    val offsetPx: Int,
    /** LazyListItemInfo.size (row height in px). */
    val sizePx: Int,
)

/**
 * Resulting vertical scroll target for [androidx.compose.foundation.lazy.LazyListState.requestScrollToItem]
 * after an anchored zoom / pan step. [targetScrollOffsetPx] is guaranteed to be non-negative.
 */
data class PdfVerticalAnchorResult(
    /** Exact visual Y top of the anchor row inside the viewport after clamping. */
    val newAnchorRowVisualTopPx: Float,
    val targetRowIndex: Int,
    val targetScrollOffsetPx: Int,
)

/**
 * Pure, JVM-testable zero-drift anchor zoom & pan math for the built-in PDF viewer.
 *
 * Guarantees:
 * - Pinch zoom anchors on the two-finger centroid `(centroidX, centroidY)` with simultaneous pan.
 * - Button zoom (`+`/`-`/`适应宽度`), keyboard shortcuts, and double-tap anchor on viewport center.
 * - Desktop `Ctrl+Scroll` wheel zoom anchors on the mouse pointer position.
 * - Properly handles centered content when `contentWidth < viewportWidth` (e.g. `0.35x..1.0x`).
 * - Always resolves non-negative `LazyListState` scroll offsets by walking preceding/following rows.
 */
object PdfViewportTransformMath {

    fun computeContainerWidthPx(
        viewportWidthPx: Float,
        baseRowWidthPx: Float,
        scale: Float,
        horizontalPaddingPx: Float,
    ): Float {
        val contentWidth = baseRowWidthPx.coerceAtLeast(0f) * scale.coerceAtLeast(0f)
        val pad = horizontalPaddingPx.coerceAtLeast(0f)
        return max(viewportWidthPx.coerceAtLeast(0f), contentWidth + 2f * pad)
    }

    fun computeContentLeftInContainerPx(
        viewportWidthPx: Float,
        baseRowWidthPx: Float,
        scale: Float,
        horizontalPaddingPx: Float,
    ): Float {
        val contentWidth = baseRowWidthPx.coerceAtLeast(0f) * scale.coerceAtLeast(0f)
        val containerWidth = computeContainerWidthPx(viewportWidthPx, baseRowWidthPx, scale, horizontalPaddingPx)
        return (containerWidth - contentWidth) / 2f
    }

    fun computeMaxScrollXPx(
        viewportWidthPx: Float,
        baseRowWidthPx: Float,
        scale: Float,
        horizontalPaddingPx: Float,
    ): Float {
        val containerWidth = computeContainerWidthPx(viewportWidthPx, baseRowWidthPx, scale, horizontalPaddingPx)
        return (containerWidth - viewportWidthPx.coerceAtLeast(0f)).coerceAtLeast(0f)
    }

    /**
     * Computes the exact new horizontal scroll position so that the document X coordinate under
     * [anchorXPx] moves to `[anchorXPx] + [panXPx]` after scaling from [oldScale] to [newScale].
     */
    fun computeAnchoredScrollX(
        oldScale: Float,
        newScale: Float,
        oldScrollXPx: Float,
        anchorXPx: Float,
        panXPx: Float,
        viewportWidthPx: Float,
        baseRowWidthPx: Float,
        horizontalPaddingPx: Float,
    ): Float {
        if (oldScale <= 0f || newScale <= 0f || baseRowWidthPx <= 0f) return 0f
        val oldLeft = computeContentLeftInContainerPx(viewportWidthPx, baseRowWidthPx, oldScale, horizontalPaddingPx)
        val newLeft = computeContentLeftInContainerPx(viewportWidthPx, baseRowWidthPx, newScale, horizontalPaddingPx)
        val ratio = newScale / oldScale
        val docXBefore = anchorXPx + oldScrollXPx - oldLeft
        val docXAfter = docXBefore * ratio
        val rawNewScrollX = newLeft + docXAfter - (anchorXPx + panXPx)
        val maxScroll = computeMaxScrollXPx(viewportWidthPx, baseRowWidthPx, newScale, horizontalPaddingPx)
        return rawNewScrollX.coerceIn(0f, maxScroll)
    }

    /**
     * Picks the visible row best anchored to [anchorYPx] (viewport coordinates, `0 = top of viewport`).
     */
    fun findAnchorRow(
        visibleRows: List<PdfVisibleRowSnapshot>,
        beforeContentPaddingPx: Float,
        anchorYPx: Float,
    ): PdfVisibleRowSnapshot? {
        if (visibleRows.isEmpty()) return null
        return visibleRows.minByOrNull { row ->
            val top = row.offsetPx + beforeContentPaddingPx
            val bottom = top + row.sizePx
            when {
                anchorYPx < top -> top - anchorYPx
                anchorYPx > bottom -> anchorYPx - bottom
                else -> 0f
            }
        }
    }

    /**
     * Computes the exact vertical `LazyColumn` scroll target so the document Y coordinate under
     * [anchorYPx] stays locked at `[anchorYPx] + [panYPx]` across `oldScale -> newScale`.
     */
    fun computeAnchoredVerticalTarget(
        oldScale: Float,
        newScale: Float,
        anchorRowIndex: Int,
        anchorRowVisualTopPx: Float,
        anchorRowHeightBeforePx: Float,
        anchorYPx: Float,
        panYPx: Float,
        beforeContentPaddingPx: Float,
        rowSpacingPx: Float,
        rowCount: Int,
        rowHeightPxAtScale: (rowIndex: Int, scale: Float) -> Float,
    ): PdfVerticalAnchorResult {
        if (rowCount <= 0) return PdfVerticalAnchorResult(beforeContentPaddingPx, 0, 0)
        val safeRowIndex = anchorRowIndex.coerceIn(0, rowCount - 1)
        val safeOldScale = oldScale.coerceAtLeast(0.01f)
        val safeNewScale = newScale.coerceAtLeast(0.01f)
        val ratio = safeNewScale / safeOldScale

        val rawOffsetInRowBefore = anchorYPx - anchorRowVisualTopPx
        val clampedInRowBefore = rawOffsetInRowBefore.coerceIn(0f, anchorRowHeightBeforePx.coerceAtLeast(0f))
        val residualGap = rawOffsetInRowBefore - clampedInRowBefore
        val offsetInRowAfter = clampedInRowBefore * ratio + residualGap

        val desiredVisualTop = anchorYPx + panYPx - offsetInRowAfter
        val desiredScrollOffset = beforeContentPaddingPx - desiredVisualTop

        return resolveNonNegativeScrollTarget(
            anchorRowIndex = safeRowIndex,
            desiredScrollOffsetPx = desiredScrollOffset,
            beforeContentPaddingPx = beforeContentPaddingPx,
            rowSpacingPx = rowSpacingPx,
            rowCount = rowCount,
            rowHeightAtNewScale = { idx -> rowHeightPxAtScale(idx, safeNewScale) },
        )
    }

    /**
     * Converts a signed [desiredScrollOffsetPx] relative to [anchorRowIndex] into a guaranteed
     * non-negative `(targetRowIndex, targetScrollOffsetPx)` pair for `LazyListState`.
     */
    fun resolveNonNegativeScrollTarget(
        anchorRowIndex: Int,
        desiredScrollOffsetPx: Float,
        beforeContentPaddingPx: Float,
        rowSpacingPx: Float,
        rowCount: Int,
        rowHeightAtNewScale: (rowIndex: Int) -> Float,
    ): PdfVerticalAnchorResult {
        if (rowCount <= 0) return PdfVerticalAnchorResult(beforeContentPaddingPx, 0, 0)
        val safeAnchor = anchorRowIndex.coerceIn(0, rowCount - 1)
        val spacing = rowSpacingPx.coerceAtLeast(0f)

        if (desiredScrollOffsetPx >= 0f) {
            var curIdx = safeAnchor
            var rem = desiredScrollOffsetPx
            while (curIdx < rowCount - 1) {
                val step = rowHeightAtNewScale(curIdx).coerceAtLeast(1f) + spacing
                if (rem < step) break
                rem -= step
                curIdx++
            }
            val curHeight = rowHeightAtNewScale(curIdx).coerceAtLeast(1f)
            val clampedOffset = rem.coerceIn(0f, curHeight)
            val actualAnchorVisualTop = computeVisualTopFromTarget(
                anchorRowIndex = safeAnchor,
                targetRowIndex = curIdx,
                targetScrollOffsetPx = clampedOffset,
                beforeContentPaddingPx = beforeContentPaddingPx,
                rowSpacingPx = spacing,
                rowHeightAtNewScale = rowHeightAtNewScale,
            )
            return PdfVerticalAnchorResult(
                newAnchorRowVisualTopPx = actualAnchorVisualTop,
                targetRowIndex = curIdx,
                targetScrollOffsetPx = clampedOffset.roundToInt().coerceAtLeast(0),
            )
        }

        // desiredScrollOffsetPx < 0: walk backwards across preceding rows
        var remainingAbove = -desiredScrollOffsetPx
        var idx = safeAnchor - 1
        while (idx >= 0) {
            val step = rowHeightAtNewScale(idx).coerceAtLeast(1f) + spacing
            if (remainingAbove <= step) {
                val offset = (step - remainingAbove).coerceAtLeast(0f)
                val actualAnchorVisualTop = beforeContentPaddingPx + remainingAbove
                return PdfVerticalAnchorResult(
                    newAnchorRowVisualTopPx = actualAnchorVisualTop,
                    targetRowIndex = idx,
                    targetScrollOffsetPx = offset.roundToInt().coerceAtLeast(0),
                )
            }
            remainingAbove -= step
            idx--
        }

        // Clamped at the very top of the document
        val actualAnchorVisualTop = computeVisualTopFromTarget(
            anchorRowIndex = safeAnchor,
            targetRowIndex = 0,
            targetScrollOffsetPx = 0f,
            beforeContentPaddingPx = beforeContentPaddingPx,
            rowSpacingPx = spacing,
            rowHeightAtNewScale = rowHeightAtNewScale,
        )
        return PdfVerticalAnchorResult(
            newAnchorRowVisualTopPx = actualAnchorVisualTop,
            targetRowIndex = 0,
            targetScrollOffsetPx = 0,
        )
    }

    private fun computeVisualTopFromTarget(
        anchorRowIndex: Int,
        targetRowIndex: Int,
        targetScrollOffsetPx: Float,
        beforeContentPaddingPx: Float,
        rowSpacingPx: Float,
        rowHeightAtNewScale: (rowIndex: Int) -> Float,
    ): Float {
        var top = beforeContentPaddingPx - targetScrollOffsetPx
        if (anchorRowIndex == targetRowIndex) return top
        if (anchorRowIndex > targetRowIndex) {
            for (i in targetRowIndex until anchorRowIndex) {
                top += rowHeightAtNewScale(i).coerceAtLeast(1f) + rowSpacingPx
            }
        } else {
            for (i in anchorRowIndex until targetRowIndex) {
                top -= rowHeightAtNewScale(i).coerceAtLeast(1f) + rowSpacingPx
            }
        }
        return top
    }
}
