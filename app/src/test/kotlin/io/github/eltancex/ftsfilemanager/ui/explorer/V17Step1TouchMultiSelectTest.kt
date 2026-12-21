package io.github.eltancex.ftsfilemanager.ui.explorer

import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V17Step1TouchMultiSelectTest {

    private fun fakeEntries(count: Int): List<FsEntry> = (0 until count).map { i ->
        FsEntry(
            path = "/test/item_$i.txt",
            name = "item_$i.txt",
            kind = FsEntryKind.FILE,
            sizeBytes = 1024L * (i + 1),
            modifiedLabel = "2026-12-21 09:00",
            modifiedEpochMs = 1_797_814_800_000L + i * 1000L,
            typeLabel = "文本文件",
            posixMode = "-rw-rw----",
            owner = "u0_a1:ext_data",
            selinuxContext = "u:object_r:fuse:s0",
        )
    }

    @Test
    fun swipeSelectionSelectsContiguousSpanAndRevertsCleanlyWhenDraggingBack() {
        val entries = fakeEntries(8)
        val base = setOf("/test/item_7.txt")

        // Swipe down from index 1 -> 5 (starting on unchecked item 1 -> targetSelected = true)
        val down = TouchMultiSelectLogic.computeSwipeSelection(
            entries = entries,
            baseSelection = base,
            startIndex = 1,
            currentIndex = 5,
            targetSelected = true,
        )
        assertEquals(
            setOf(
                "/test/item_1.txt",
                "/test/item_2.txt",
                "/test/item_3.txt",
                "/test/item_4.txt",
                "/test/item_5.txt",
                "/test/item_7.txt",
            ),
            down,
        )

        // Pull finger back up to index 3 without lifting -> items 4 and 5 revert cleanly
        val pulledBack = TouchMultiSelectLogic.computeSwipeSelection(
            entries = entries,
            baseSelection = base,
            startIndex = 1,
            currentIndex = 3,
            targetSelected = true,
        )
        assertEquals(
            setOf(
                "/test/item_1.txt",
                "/test/item_2.txt",
                "/test/item_3.txt",
                "/test/item_7.txt",
            ),
            pulledBack,
        )
    }

    @Test
    fun swipeSelectionCanDeselectContiguousSpanWhilePreservingOutsideItems() {
        val entries = fakeEntries(6)
        val base = entries.mapTo(LinkedHashSet()) { it.path }

        val deselected = TouchMultiSelectLogic.computeSwipeSelection(
            entries = entries,
            baseSelection = base,
            startIndex = 4,
            currentIndex = 2,
            targetSelected = false,
        )
        assertEquals(
            setOf("/test/item_0.txt", "/test/item_1.txt", "/test/item_5.txt"),
            deselected,
        )
    }

    @Test
    fun edgeAutoScrollRampsSmoothlyNearTopAndBottomEdgesOnly() {
        val vpHeight = 1000f
        val edge = 100f
        val maxStep = 36f

        // Safe middle band produces 0 scroll
        assertEquals(0f, TouchMultiSelectLogic.computeEdgeAutoScrollDeltaPx(500f, vpHeight, edge, maxStep), 0.001f)
        assertEquals(0f, TouchMultiSelectLogic.computeEdgeAutoScrollDeltaPx(100f, vpHeight, edge, maxStep), 0.001f)
        assertEquals(0f, TouchMultiSelectLogic.computeEdgeAutoScrollDeltaPx(900f, vpHeight, edge, maxStep), 0.001f)

        // Near top edge scrolls up (negative) and accelerates closer to 0
        val topMild = TouchMultiSelectLogic.computeEdgeAutoScrollDeltaPx(60f, vpHeight, edge, maxStep)
        val topStrong = TouchMultiSelectLogic.computeEdgeAutoScrollDeltaPx(5f, vpHeight, edge, maxStep)
        assertTrue(topMild < 0f)
        assertTrue(topStrong < topMild)
        assertTrue(topStrong >= -maxStep)

        // Near bottom edge scrolls down (positive) and accelerates closer to vpHeight
        val bottomMild = TouchMultiSelectLogic.computeEdgeAutoScrollDeltaPx(940f, vpHeight, edge, maxStep)
        val bottomStrong = TouchMultiSelectLogic.computeEdgeAutoScrollDeltaPx(995f, vpHeight, edge, maxStep)
        assertTrue(bottomMild > 0f)
        assertTrue(bottomStrong > bottomMild)
        assertTrue(bottomStrong <= maxStep)
    }

    @Test
    fun fillSpanDetectsGapsAndFillsInclusiveBounds() {
        val entries = fakeEntries(8)

        assertFalse(TouchMultiSelectLogic.canFillSelectionSpan(entries, emptySet()))
        assertFalse(TouchMultiSelectLogic.canFillSelectionSpan(entries, setOf("/test/item_1.txt")))
        assertFalse(
            TouchMultiSelectLogic.canFillSelectionSpan(
                entries,
                setOf("/test/item_2.txt", "/test/item_3.txt", "/test/item_4.txt"),
            ),
        )

        val gapped = setOf("/test/item_1.txt", "/test/item_5.txt")
        assertTrue(TouchMultiSelectLogic.canFillSelectionSpan(entries, gapped))
        assertEquals(
            setOf(
                "/test/item_1.txt",
                "/test/item_2.txt",
                "/test/item_3.txt",
                "/test/item_4.txt",
                "/test/item_5.txt",
            ),
            TouchMultiSelectLogic.computeRangeFillPaths(entries, gapped),
        )
    }

    @Test
    fun additiveRangeFromAnchorSupportsMultipleContiguousBlocks() {
        val entries = fakeEntries(10)
        val firstRange = TouchMultiSelectLogic.computeInclusiveRangeFromAnchor(
            entries = entries,
            existingSelection = setOf("/test/item_1.txt"),
            anchorPath = "/test/item_1.txt",
            targetPath = "/test/item_3.txt",
            additive = true,
        )
        assertEquals(
            setOf("/test/item_1.txt", "/test/item_2.txt", "/test/item_3.txt"),
            firstRange,
        )

        val combined = TouchMultiSelectLogic.computeInclusiveRangeFromAnchor(
            entries = entries,
            existingSelection = firstRange + "/test/item_8.txt",
            anchorPath = "/test/item_8.txt",
            targetPath = "/test/item_6.txt",
            additive = true,
        )
        assertEquals(
            setOf(
                "/test/item_1.txt",
                "/test/item_2.txt",
                "/test/item_3.txt",
                "/test/item_6.txt",
                "/test/item_7.txt",
                "/test/item_8.txt",
            ),
            combined,
        )
    }

    @Test
    fun checkboxSwipeZoneAccountsForHorizontalTableScroll() {
        // Normal unscrolled table: x=24px is inside 96px checkbox gutter
        assertTrue(TouchMultiSelectLogic.isInCheckboxSwipeZone(24f, horizontalScrollPx = 0, checkboxGutterWidthPx = 96f))
        assertFalse(TouchMultiSelectLogic.isInCheckboxSwipeZone(120f, horizontalScrollPx = 0, checkboxGutterWidthPx = 96f))
        // After scrolling horizontally 100px right, checkbox gutter is scrolled off-screen
        assertFalse(TouchMultiSelectLogic.isInCheckboxSwipeZone(24f, horizontalScrollPx = 100, checkboxGutterWidthPx = 96f))

        // Grid top-left checkbox hotspot
        assertTrue(TouchMultiSelectLogic.isInGridCheckboxHotspot(118f, 222f, tileLeft = 100f, tileTop = 200f, hotspotSizePx = 88f))
        assertFalse(TouchMultiSelectLogic.isInGridCheckboxHotspot(210f, 222f, tileLeft = 100f, tileTop = 200f, hotspotSizePx = 88f))
    }

    @Test
    fun explorerControllerSupportsFillSpanAdditiveRangeAndClearSelection() {
        val controller = ExplorerController(repository = MockVfsRepository())
        val entries = controller.state.focusedTab.entries
        assertTrue(entries.size >= 5)

        // Toggle 0 and 3 -> gap -> fillSelectionSpan selects 0..3
        controller.toggleSelection(entries[0].path)
        controller.toggleSelection(entries[3].path)
        assertEquals(2, controller.state.focusedTab.selectedPaths.size)
        controller.fillSelectionSpan()
        assertEquals(
            entries.subList(0, 4).map { it.path }.toSet(),
            controller.state.focusedTab.selectedPaths,
        )

        // Clear selection
        controller.clearSelection()
        assertTrue(controller.state.focusedTab.selectedPaths.isEmpty())

        // Additive range from 1 -> 4
        controller.toggleSelection(entries[1].path)
        controller.selectRangeAdditive(entries[4].path)
        assertEquals(
            entries.subList(1, 5).map { it.path }.toSet(),
            controller.state.focusedTab.selectedPaths,
        )
    }
}
