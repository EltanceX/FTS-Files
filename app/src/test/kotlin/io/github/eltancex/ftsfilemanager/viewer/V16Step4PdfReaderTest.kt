package io.github.eltancex.ftsfilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class V16Step4PdfReaderTest {

    @Test
    fun minZoomExtendsDownTo35PercentAndPreservesAspect() {
        assertEquals(0.35f, PdfViewerMath.MIN_ZOOM, 0.0001f)
        assertEquals(0.35f, PdfViewerMath.clampZoom(0.10f), 0.0001f)
        assertEquals(0.35f, PdfViewerMath.clampZoom(0.35f), 0.0001f)
        assertEquals(0.50f, PdfViewerMath.clampZoom(0.50f), 0.0001f)
        assertEquals(4.00f, PdfViewerMath.clampZoom(9.00f), 0.0001f)

        assertEquals(0.35f, PdfViewerMath.quantizeZoomBucket(0.35f), 0.001f)
        assertEquals(0.50f, PdfViewerMath.quantizeZoomBucket(0.48f), 0.001f)
        assertEquals(0.75f, PdfViewerMath.quantizeZoomBucket(0.74f), 0.001f)

        val (wSmall, hSmall) = PdfViewerMath.computeRenderDimensions(
            pageWidthPt = 595,
            pageHeightPt = 842,
            viewportWidthPx = 1000,
            zoomScale = 0.35f,
        )
        assertEquals(350, wSmall)
        assertEquals(495, hSmall)
        assertEquals(595f / 842f, wSmall.toFloat() / hSmall.toFloat(), 0.01f)
    }

    @Test
    fun buildSpreadRowsHandlesSinglePageCoverSoloAndDirectPairing() {
        // Single page mode: 1 row per page
        val single = PdfViewerMath.buildSpreadRows(5, PdfPageLayoutMode.SINGLE_PAGE, coverPageSolo = true)
        assertEquals(5, single.size)
        assertEquals(listOf(0, 1, 2, 3, 4), single.map { it.leftPageIndex })
        assertTrue(single.all { it.rightPageIndex == null })

        // Two-page spread with cover solo ON (default): [0], [1,2], [3,4], [5]
        val soloEven = PdfViewerMath.buildSpreadRows(6, PdfPageLayoutMode.TWO_PAGE_SPREAD, coverPageSolo = true)
        assertEquals(
            listOf(
                PdfSpreadRow(0, null),
                PdfSpreadRow(1, 2),
                PdfSpreadRow(3, 4),
                PdfSpreadRow(5, null),
            ),
            soloEven,
        )
        assertEquals(0, PdfViewerMath.rowIndexForPage(0, soloEven))
        assertEquals(1, PdfViewerMath.rowIndexForPage(1, soloEven))
        assertEquals(1, PdfViewerMath.rowIndexForPage(2, soloEven))
        assertEquals(2, PdfViewerMath.rowIndexForPage(4, soloEven))
        assertEquals(3, PdfViewerMath.rowIndexForPage(5, soloEven))
        assertEquals("1 / 6", PdfViewerMath.formatRowPageRange(soloEven[0], 6))
        assertEquals("2-3 / 6", PdfViewerMath.formatRowPageRange(soloEven[1], 6))
        assertEquals("第 2-3 / 6 页", PdfViewerMath.formatStatusRowPageRange(soloEven[1], 6))
        assertEquals("6 / 6", PdfViewerMath.formatRowPageRange(soloEven[3], 6))

        // Two-page spread with cover solo OFF: [0,1], [2,3], [4]
        val directOdd = PdfViewerMath.buildSpreadRows(5, PdfPageLayoutMode.TWO_PAGE_SPREAD, coverPageSolo = false)
        assertEquals(
            listOf(
                PdfSpreadRow(0, 1),
                PdfSpreadRow(2, 3),
                PdfSpreadRow(4, null),
            ),
            directOdd,
        )
        assertEquals(0, PdfViewerMath.rowIndexForPage(0, directOdd))
        assertEquals(0, PdfViewerMath.rowIndexForPage(1, directOdd))
        assertEquals(1, PdfViewerMath.rowIndexForPage(3, directOdd))
        assertEquals(2, PdfViewerMath.rowIndexForPage(4, directOdd))
        assertEquals("1-2 / 5", PdfViewerMath.formatRowPageRange(directOdd[0], 5))

        // 1-page document edge case
        val onePage = PdfViewerMath.buildSpreadRows(1, PdfPageLayoutMode.TWO_PAGE_SPREAD, coverPageSolo = true)
        assertEquals(listOf(PdfSpreadRow(0, null)), onePage)
        assertNull(onePage[0].rightPageIndex)
    }

    @Test
    fun horizontalCenterAnchoredZoomKeepsViewportCenterLockedWithZeroDrift() {
        val viewportW = 1000f
        val baseRowW = 960f
        val hPad = 12f

        // Zoom 1.0x -> 2.0x anchored at viewport center (500px)
        val scrollAt2x = PdfViewportTransformMath.computeAnchoredScrollX(
            oldScale = 1.0f,
            newScale = 2.0f,
            oldScrollXPx = 0f,
            anchorXPx = viewportW / 2f,
            panXPx = 0f,
            viewportWidthPx = viewportW,
            baseRowWidthPx = baseRowW,
            horizontalPaddingPx = hPad,
        )
        val maxScroll2x = PdfViewportTransformMath.computeMaxScrollXPx(viewportW, baseRowW, 2.0f, hPad)
        assertEquals(944f, maxScroll2x, 0.01f)
        assertEquals(maxScroll2x / 2f, scrollAt2x, 0.01f)

        // Zoom back down to 0.35x -> container fits viewport, scrollX resets cleanly to 0 (centered)
        val scrollAt035 = PdfViewportTransformMath.computeAnchoredScrollX(
            oldScale = 2.0f,
            newScale = 0.35f,
            oldScrollXPx = scrollAt2x,
            anchorXPx = viewportW / 2f,
            panXPx = 0f,
            viewportWidthPx = viewportW,
            baseRowWidthPx = baseRowW,
            horizontalPaddingPx = hPad,
        )
        assertEquals(0f, scrollAt035, 0.001f)
    }

    @Test
    fun horizontalPinchCentroidAndPanKeepsDocumentPointUnderFingers() {
        val viewportW = 1000f
        val baseRowW = 960f
        val hPad = 12f
        val oldScale = 1.5f
        val newScale = 2.4f
        val oldScrollX = 180f
        val anchorX = 680f // right-of-center pinch centroid
        val panX = -35f    // fingers shifted left by 35px while pinching

        val oldLeft = PdfViewportTransformMath.computeContentLeftInContainerPx(viewportW, baseRowW, oldScale, hPad)
        val docFractionBefore = (anchorX + oldScrollX - oldLeft) / (baseRowW * oldScale)

        val newScrollX = PdfViewportTransformMath.computeAnchoredScrollX(
            oldScale = oldScale,
            newScale = newScale,
            oldScrollXPx = oldScrollX,
            anchorXPx = anchorX,
            panXPx = panX,
            viewportWidthPx = viewportW,
            baseRowWidthPx = baseRowW,
            horizontalPaddingPx = hPad,
        )

        val newLeft = PdfViewportTransformMath.computeContentLeftInContainerPx(viewportW, baseRowW, newScale, hPad)
        val docFractionAfter = ((anchorX + panX) + newScrollX - newLeft) / (baseRowW * newScale)
        assertEquals(docFractionBefore, docFractionAfter, 0.0005f)
    }

    @Test
    fun verticalAnchoredZoomAndShrinkWalksRowsAndNeverProducesNegativeScrollOffset() {
        val beforePad = 30f
        val rowSpacing = 24f
        val baseRowHeight = 1000f
        val rowCount = 10
        val rowHeightAt: (Int, Float) -> Float = { _, sc -> baseRowHeight * sc }

        // Scenario 1: Row 2 at visual top = -70px (offset = -100px, beforePad = 30px) at 1.0x.
        // Viewport center anchorY = 400px -> hits 470px (47%) inside row 2.
        // Zoom to 2.0x -> row 2 height becomes 2000px; 47% is 940px -> desired visual top = 400 - 940 = -540px
        // -> desired scrollOffset = 30 - (-540) = 570px on row 2.
        val zoomedIn = PdfViewportTransformMath.computeAnchoredVerticalTarget(
            oldScale = 1.0f,
            newScale = 2.0f,
            anchorRowIndex = 2,
            anchorRowVisualTopPx = -70f,
            anchorRowHeightBeforePx = 1000f,
            anchorYPx = 400f,
            panYPx = 0f,
            beforeContentPaddingPx = beforePad,
            rowSpacingPx = rowSpacing,
            rowCount = rowCount,
            rowHeightPxAtScale = rowHeightAt,
        )
        assertEquals(2, zoomedIn.targetRowIndex)
        assertEquals(570, zoomedIn.targetScrollOffsetPx)
        assertEquals(-540f, zoomedIn.newAnchorRowVisualTopPx, 0.5f)
        // Verify locked document point (47% of 2000px = 940px) lands at visual Y = -540 + 940 = 400px
        assertEquals(400f, zoomedIn.newAnchorRowVisualTopPx + 940f, 0.5f)

        // Scenario 2: Shrink from 2.0x down to 0.5x around the same viewport center 400px.
        // Desired visual top of row 2 = 400 - 235 = +165px -> desired scrollOffset = 30 - 165 = -135px!
        // Must walk back to row 1 (height 500px + spacing 24px = 524px) with non-negative offset = 524 - 135 = 389px.
        val zoomedOut = PdfViewportTransformMath.computeAnchoredVerticalTarget(
            oldScale = 2.0f,
            newScale = 0.5f,
            anchorRowIndex = 2,
            anchorRowVisualTopPx = zoomedIn.newAnchorRowVisualTopPx,
            anchorRowHeightBeforePx = 2000f,
            anchorYPx = 400f,
            panYPx = 0f,
            beforeContentPaddingPx = beforePad,
            rowSpacingPx = rowSpacing,
            rowCount = rowCount,
            rowHeightPxAtScale = rowHeightAt,
        )
        assertTrue("targetScrollOffsetPx must always be non-negative", zoomedOut.targetScrollOffsetPx >= 0)
        assertEquals(1, zoomedOut.targetRowIndex)
        assertEquals(389, zoomedOut.targetScrollOffsetPx)
        // Verify row 2's 47% (235px) still lands at visual Y = 400px
        assertEquals(400f, zoomedOut.newAnchorRowVisualTopPx + 235f, 1.0f)

        // Scenario 3: Row 0 near top shrunk + panned down must clamp cleanly at (row 0, offset 0)
        val clampedTop = PdfViewportTransformMath.computeAnchoredVerticalTarget(
            oldScale = 1.0f,
            newScale = 0.35f,
            anchorRowIndex = 0,
            anchorRowVisualTopPx = 30f,
            anchorRowHeightBeforePx = 1000f,
            anchorYPx = 300f,
            panYPx = 200f,
            beforeContentPaddingPx = beforePad,
            rowSpacingPx = rowSpacing,
            rowCount = rowCount,
            rowHeightPxAtScale = rowHeightAt,
        )
        assertEquals(0, clampedTop.targetRowIndex)
        assertEquals(0, clampedTop.targetScrollOffsetPx)
        assertTrue(abs(clampedTop.newAnchorRowVisualTopPx - beforePad) < 0.5f)
    }

    @Test
    fun findAnchorRowSelectsContainingOrNearestVisibleRow() {
        val visible = listOf(
            PdfVisibleRowSnapshot(rowIndex = 1, offsetPx = -200, sizePx = 500), // visual [-170, 330]
            PdfVisibleRowSnapshot(rowIndex = 2, offsetPx = 324, sizePx = 500),  // visual [354, 854]
        )
        assertEquals(1, PdfViewportTransformMath.findAnchorRow(visible, beforeContentPaddingPx = 30f, anchorYPx = 250f)?.rowIndex)
        assertEquals(2, PdfViewportTransformMath.findAnchorRow(visible, beforeContentPaddingPx = 30f, anchorYPx = 500f)?.rowIndex)
        // Gap between 330 and 354: 335 is closer to row 1 (5px away) than row 2 (19px away)
        assertEquals(1, PdfViewportTransformMath.findAnchorRow(visible, beforeContentPaddingPx = 30f, anchorYPx = 335f)?.rowIndex)
        // 350 is closer to row 2 (4px away) than row 1 (20px away)
        assertEquals(2, PdfViewportTransformMath.findAnchorRow(visible, beforeContentPaddingPx = 30f, anchorYPx = 350f)?.rowIndex)
    }
}
