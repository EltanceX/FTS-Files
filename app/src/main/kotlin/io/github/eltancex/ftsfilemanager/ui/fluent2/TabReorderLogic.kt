package io.github.eltancex.ftsfilemanager.ui.fluent2

/**
 * Pure, JVM-testable geometry and list-mutation helpers for Win11-style horizontal
 * tab strip drag-to-reorder.
 */
data class TabSlotMetrics(
    val id: String,
    val leftPx: Float,
    val widthPx: Float,
) {
    val rightPx: Float get() = leftPx + widthPx
    val centerX: Float get() = leftPx + widthPx * 0.5f
}

data class TabSwapDecision(
    val fromIndex: Int,
    val toIndex: Int,
    val offsetCompensationPx: Float,
)

object TabReorderLogic {
    const val MIN_TAB_WIDTH_DP = 124f
    const val MAX_TAB_WIDTH_DP = 220f
    const val DEFAULT_TAB_WIDTH_DP = 184f
    const val ADD_BUTTON_RESERVE_DP = 40f
    const val TAB_SPACING_DP = 2f

    /**
     * Computes Win11 / Edge style adaptive tab width so tabs shrink smoothly from
     * [MAX_TAB_WIDTH_DP] down to [MIN_TAB_WIDTH_DP] before horizontal scrolling kicks in.
     */
    fun computeAdaptiveTabWidthDp(
        viewportWidthDp: Float,
        tabCount: Int,
    ): Float {
        if (tabCount <= 0) return DEFAULT_TAB_WIDTH_DP
        if (viewportWidthDp <= 0f) return DEFAULT_TAB_WIDTH_DP
        val spacing = (tabCount - 1).coerceAtLeast(0) * TAB_SPACING_DP
        val available = (viewportWidthDp - ADD_BUTTON_RESERVE_DP - spacing).coerceAtLeast(MIN_TAB_WIDTH_DP)
        return (available / tabCount.toFloat()).coerceIn(MIN_TAB_WIDTH_DP, MAX_TAB_WIDTH_DP)
    }

    /**
     * Returns a new list with the element at [fromIndex] moved to [toIndex].
     * Returns [items] unchanged if indices are invalid or equal.
     */
    fun <T> moveItem(items: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) {
            return items
        }
        val mutable = items.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }

    /**
     * Clamps the visual horizontal translation of the dragged tab so it remains
     * inside the `[first.leftPx, last.rightPx]` strip rail.
     */
    fun clampDragOffset(
        slots: List<TabSlotMetrics>,
        draggingIndex: Int,
        rawOffsetPx: Float,
    ): Float {
        if (slots.size <= 1 || draggingIndex !in slots.indices) return 0f
        val current = slots[draggingIndex]
        val minOffset = slots.first().leftPx - current.leftPx
        val maxOffset = slots.last().rightPx - current.rightPx
        return rawOffsetPx.coerceIn(minOffset, maxOffset)
    }

    private const val SWAP_OVERLAP_FRACTION = 0.55f

    /**
     * Determines whether the dragged tab's leading edge has covered [SWAP_OVERLAP_FRACTION]
     * (55%) of its immediate left or right neighbor, returning the swap target index and the
     * exact pixel offset compensation that keeps the dragged tab glued to the pointer with
     * zero visual jump and a guaranteed 10% anti-oscillation hysteresis band — including
     * when swapping into index 0 or lastIndex inside the clamped strip rail.
     */
    fun computeSwapDecision(
        slots: List<TabSlotMetrics>,
        draggingIndex: Int,
        dragOffsetPx: Float,
    ): TabSwapDecision? {
        if (slots.size <= 1 || draggingIndex !in slots.indices) return null
        val current = slots[draggingIndex]
        val visualLeft = current.leftPx + dragOffsetPx
        val visualRight = current.rightPx + dragOffsetPx

        if (dragOffsetPx > 0f && draggingIndex < slots.lastIndex) {
            val next = slots[draggingIndex + 1]
            val triggerX = next.leftPx + next.widthPx * SWAP_OVERLAP_FRACTION
            if (visualRight > triggerX) {
                val layoutShiftPx = next.rightPx - current.rightPx
                return TabSwapDecision(
                    fromIndex = draggingIndex,
                    toIndex = draggingIndex + 1,
                    offsetCompensationPx = -layoutShiftPx,
                )
            }
        } else if (dragOffsetPx < 0f && draggingIndex > 0) {
            val prev = slots[draggingIndex - 1]
            val triggerX = prev.rightPx - prev.widthPx * SWAP_OVERLAP_FRACTION
            if (visualLeft < triggerX) {
                val layoutShiftPx = prev.leftPx - current.leftPx
                return TabSwapDecision(
                    fromIndex = draggingIndex,
                    toIndex = draggingIndex - 1,
                    offsetCompensationPx = -layoutShiftPx,
                )
            }
        }
        return null
    }

    /**
     * Immediately predicts the updated slot bounds after swapping two adjacent tabs
     * so high-frequency pointer events (120Hz/240Hz) arriving before Compose finishes
     * the next layout pass never see stale coordinates.
     */
    fun applyAdjacentSwapToSlots(
        slots: List<TabSlotMetrics>,
        fromIndex: Int,
        toIndex: Int,
    ): List<TabSlotMetrics> {
        if (fromIndex !in slots.indices || toIndex !in slots.indices || kotlin.math.abs(fromIndex - toIndex) != 1) {
            return slots
        }
        val low = minOf(fromIndex, toIndex)
        val high = maxOf(fromIndex, toIndex)
        val first = slots[low]
        val second = slots[high]
        val gapPx = (second.leftPx - first.rightPx).coerceAtLeast(0f)

        val newFirst = second.copy(leftPx = first.leftPx)
        val newSecond = first.copy(leftPx = first.leftPx + second.widthPx + gapPx)

        val updated = slots.toMutableList()
        updated[low] = newFirst
        updated[high] = newSecond
        return updated
    }

    /**
     * Computes smooth horizontal edge auto-scroll step (in px per tick) when dragging a tab
     * close to the left or right viewport edge of an overflowing tab strip.
     */
    fun computeEdgeAutoScrollStepPx(
        visualLeftInViewportPx: Float,
        visualRightInViewportPx: Float,
        viewportWidthPx: Float,
        edgeZonePx: Float,
        maxStepPx: Float,
        canScrollLeft: Boolean,
        canScrollRight: Boolean,
    ): Float {
        if (viewportWidthPx <= 0f || edgeZonePx <= 0f || maxStepPx <= 0f) return 0f
        if (canScrollLeft && visualLeftInViewportPx < edgeZonePx) {
            val intensity = ((edgeZonePx - visualLeftInViewportPx) / edgeZonePx).coerceIn(0f, 1f)
            return -maxStepPx * intensity
        }
        if (canScrollRight && visualRightInViewportPx > viewportWidthPx - edgeZonePx) {
            val overflow = visualRightInViewportPx - (viewportWidthPx - edgeZonePx)
            val intensity = (overflow / edgeZonePx).coerceIn(0f, 1f)
            return maxStepPx * intensity
        }
        return 0f
    }
}
