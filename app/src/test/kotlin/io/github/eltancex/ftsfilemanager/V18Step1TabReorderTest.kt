package io.github.eltancex.ftsfilemanager

import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.fluent2.TabReorderLogic
import io.github.eltancex.ftsfilemanager.ui.fluent2.TabSlotMetrics
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V18Step1TabReorderTest {

    @Test
    fun adaptiveTabWidthShrinksSmoothlyBeforeOverflow() {
        // 3 tabs on 980dp tablet viewport -> capped at max 220dp
        assertEquals(220f, TabReorderLogic.computeAdaptiveTabWidthDp(980f, 3), 0.01f)
        // 5 tabs on 980dp -> (980 - 40 - 8) / 5 = 186.4dp (all 5 fit with zero overflow)
        assertEquals(186.4f, TabReorderLogic.computeAdaptiveTabWidthDp(980f, 5), 0.1f)
        // 12 tabs on 980dp -> clamped at min 124dp so scrolling kicks in cleanly
        assertEquals(124f, TabReorderLogic.computeAdaptiveTabWidthDp(980f, 12), 0.01f)
        // Unmeasured first frame -> safe default
        assertEquals(TabReorderLogic.DEFAULT_TAB_WIDTH_DP, TabReorderLogic.computeAdaptiveTabWidthDp(0f, 3), 0.01f)
    }

    @Test
    fun moveItemHandlesForwardBackwardAndBounds() {
        val list = listOf("A", "B", "C", "D")
        assertEquals(listOf("B", "C", "A", "D"), TabReorderLogic.moveItem(list, 0, 2))
        assertEquals(listOf("D", "A", "B", "C"), TabReorderLogic.moveItem(list, 3, 0))
        assertEquals(list, TabReorderLogic.moveItem(list, 1, 1))
        assertEquals(list, TabReorderLogic.moveItem(list, -1, 2))
        assertEquals(list, TabReorderLogic.moveItem(list, 0, 9))
    }

    @Test
    fun clampDragOffsetKeepsTabWithinRail() {
        val slots = listOf(
            TabSlotMetrics("t1", leftPx = 0f, widthPx = 150f),
            TabSlotMetrics("t2", leftPx = 152f, widthPx = 180f),
            TabSlotMetrics("t3", leftPx = 334f, widthPx = 140f),
        )
        // t2 rail range: min = 0 - 152 = -152, max = 474 - 332 = +142
        assertEquals(-152f, TabReorderLogic.clampDragOffset(slots, 1, -500f), 0.01f)
        assertEquals(142f, TabReorderLogic.clampDragOffset(slots, 1, 500f), 0.01f)
        assertEquals(40f, TabReorderLogic.clampDragOffset(slots, 1, 40f), 0.01f)
    }

    @Test
    fun swapDecisionAndSlotPredictionHaveZeroJumpAndZeroOscillationForUnequalWidths() {
        // Unequal widths: A=130, gap=2, B=230, gap=2, C=150
        val initial = listOf(
            TabSlotMetrics("A", leftPx = 0f, widthPx = 130f),
            TabSlotMetrics("B", leftPx = 132f, widthPx = 230f),
            TabSlotMetrics("C", leftPx = 364f, widthPx = 150f),
        )
        // B 55% trigger = 132 + 230 * 0.55 = 258.5 -> A.right (130) + offset > 258.5 -> offset > 128.5
        assertNull(TabReorderLogic.computeSwapDecision(initial, 0, 125f))

        val dragOffset = 132f
        val visualLeftBefore = initial[0].leftPx + dragOffset
        val decision = TabReorderLogic.computeSwapDecision(initial, 0, dragOffset)
        assertNotNull(decision)
        assertEquals(0, decision!!.fromIndex)
        assertEquals(1, decision.toIndex)

        val afterSlots = TabReorderLogic.applyAdjacentSwapToSlots(initial, decision.fromIndex, decision.toIndex)
        assertEquals("B", afterSlots[0].id)
        assertEquals(0f, afterSlots[0].leftPx, 0.01f)
        assertEquals("A", afterSlots[1].id)
        assertEquals(232f, afterSlots[1].leftPx, 0.01f)

        val compensatedOffset = dragOffset + decision.offsetCompensationPx
        val visualLeftAfter = afterSlots[1].leftPx + compensatedOffset
        // Exact visual continuity under pointer!
        assertEquals(visualLeftBefore, visualLeftAfter, 0.01f)
        // Must NOT immediately oscillate back left!
        assertNull(TabReorderLogic.computeSwapDecision(afterSlots, 1, compensatedOffset))
    }

    @Test
    fun swapIntoFirstAndLastSlotWorksWithinClampedRail() {
        // Equal-width tabs clamped at index 0 and index 1
        val slots = listOf(
            TabSlotMetrics("B", leftPx = 0f, widthPx = 315f),
            TabSlotMetrics("A", leftPx = 320f, widthPx = 315f),
        )
        // Dragging A left into slot 0 must trigger well before hitting clamp (-320)
        val clampedLeft = TabReorderLogic.clampDragOffset(slots, 1, -200f)
        assertEquals(-200f, clampedLeft, 0.01f)
        val leftDecision = TabReorderLogic.computeSwapDecision(slots, 1, clampedLeft)
        assertNotNull(leftDecision)
        assertEquals(1, leftDecision!!.fromIndex)
        assertEquals(0, leftDecision.toIndex)

        val afterLeft = TabReorderLogic.applyAdjacentSwapToSlots(slots, 1, 0)
        val compensatedLeft = clampedLeft + leftDecision.offsetCompensationPx
        assertEquals(slots[1].leftPx + clampedLeft, afterLeft[0].leftPx + compensatedLeft, 0.01f)
        assertNull(TabReorderLogic.computeSwapDecision(afterLeft, 0, compensatedLeft))

        // Dragging A right into last slot (index 1) must also trigger well before hitting clamp (+320)
        val clampedRight = TabReorderLogic.clampDragOffset(afterLeft, 0, 200f)
        assertEquals(200f, clampedRight, 0.01f)
        val rightDecision = TabReorderLogic.computeSwapDecision(afterLeft, 0, clampedRight)
        assertNotNull(rightDecision)
        assertEquals(0, rightDecision!!.fromIndex)
        assertEquals(1, rightDecision.toIndex)
    }

    @Test
    fun edgeAutoScrollComputesDirectionalIntensity() {
        // Near left edge
        val leftStep = TabReorderLogic.computeEdgeAutoScrollStepPx(
            visualLeftInViewportPx = 12f,
            visualRightInViewportPx = 160f,
            viewportWidthPx = 600f,
            edgeZonePx = 48f,
            maxStepPx = 12f,
            canScrollLeft = true,
            canScrollRight = true,
        )
        assertTrue(leftStep < 0f)
        assertEquals(-9f, leftStep, 0.01f)

        // Near right edge
        val rightStep = TabReorderLogic.computeEdgeAutoScrollStepPx(
            visualLeftInViewportPx = 440f,
            visualRightInViewportPx = 588f,
            viewportWidthPx = 600f,
            edgeZonePx = 48f,
            maxStepPx = 12f,
            canScrollLeft = true,
            canScrollRight = true,
        )
        assertTrue(rightStep > 0f)
        assertEquals(9f, rightStep, 0.01f)

        // Dead zone in center
        val centerStep = TabReorderLogic.computeEdgeAutoScrollStepPx(
            visualLeftInViewportPx = 200f,
            visualRightInViewportPx = 360f,
            viewportWidthPx = 600f,
            edgeZonePx = 48f,
            maxStepPx = 12f,
            canScrollLeft = true,
            canScrollRight = true,
        )
        assertEquals(0f, centerStep, 0.001f)
    }

    @Test
    fun explorerControllerReorderPersistsOrderAndTracksActiveTab() {
        val controller = ExplorerController(repository = MockVfsRepository())
        val initialTabs = controller.uiState.value.primaryTabs
        assertTrue("Expected at least 3 default tabs", initialTabs.size >= 3)

        val firstId = initialTabs[0].id
        val firstPath = initialTabs[0].path
        val secondId = initialTabs[1].id
        val thirdId = initialTabs[2].id

        controller.selectTab(firstId)
        controller.reorderPrimaryTab(0, 2)

        val after = controller.uiState.value
        assertEquals(listOf(secondId, thirdId, firstId), after.primaryTabs.take(3).map { it.id })
        assertEquals(firstId, after.activePrimaryTabId)

        // Snapshot export + cold-start restore must preserve the new order and active index
        val snapshot = controller.exportSessionSnapshot()
        assertEquals(2, snapshot.activePrimaryIndex)
        assertEquals(firstPath, snapshot.primaryTabs[2].path)

        val restored = ExplorerController(
            repository = MockVfsRepository(),
            initialSession = snapshot,
        )
        val restoredState = restored.uiState.value
        assertEquals(snapshot.primaryTabs.map { it.path }, restoredState.primaryTabs.map { it.path })
        assertEquals(firstPath, restoredState.activePrimaryTab.path)

        // Ctrl+Tab cycling follows the new visual order
        restored.cycleNextTab()
        val expectedNextIdx = (2 + 1) % restoredState.primaryTabs.size
        assertEquals(restoredState.primaryTabs[expectedNextIdx].id, restored.uiState.value.activePrimaryTabId)
    }
}
