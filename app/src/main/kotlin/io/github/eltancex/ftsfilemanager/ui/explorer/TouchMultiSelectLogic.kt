package io.github.eltancex.ftsfilemanager.ui.explorer

import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import kotlin.math.max
import kotlin.math.min

/**
 * Pure, JVM-testable selection algorithms for touch-mode contiguous multi-select:
 * - Snapshot-based swipe-to-select (drag over checkbox column or grid checkboxes; dragging back
 *   cleanly restores pre-swipe states without stuck toggles).
 * - Smooth edge auto-scroll speed calculation when swiping near the top/bottom viewport edges.
 * - Contiguous span filling ("填充区间") and inclusive anchor-to-target range selection ("范围连选").
 */
object TouchMultiSelectLogic {

    /**
     * Computes the live selection set during a swipe-to-select gesture.
     *
     * Every entry in `min(startIndex, currentIndex)..max(startIndex, currentIndex)` is forced to
     * [targetSelected] (`true` = select, `false` = deselect), while all entries outside that span
     * retain their exact pre-swipe state from [baseSelection].
     */
    fun computeSwipeSelection(
        entries: List<FsEntry>,
        baseSelection: Set<String>,
        startIndex: Int,
        currentIndex: Int,
        targetSelected: Boolean,
    ): Set<String> {
        if (entries.isEmpty()) return emptySet()
        val safeStart = startIndex.coerceIn(0, entries.lastIndex)
        val safeCurrent = currentIndex.coerceIn(0, entries.lastIndex)
        val lo = min(safeStart, safeCurrent)
        val hi = max(safeStart, safeCurrent)

        val validPaths = entries.mapTo(HashSet(entries.size)) { it.path }
        val result = LinkedHashSet<String>(baseSelection.size + (hi - lo + 1))
        for (p in baseSelection) {
            if (p in validPaths) {
                result.add(p)
            }
        }
        if (targetSelected) {
            for (idx in lo..hi) {
                result.add(entries[idx].path)
            }
        } else {
            for (idx in lo..hi) {
                result.remove(entries[idx].path)
            }
        }
        return result
    }

    /**
     * Computes per-frame auto-scroll delta in pixels when the pointer approaches the top or bottom
     * edge of the viewport during a swipe-select drag.
     *
     * Returns `< 0` near the top edge (scroll up), `> 0` near the bottom edge (scroll down),
     * or `0f` inside the safe middle band.
     */
    fun computeEdgeAutoScrollDeltaPx(
        pointerY: Float,
        viewportHeightPx: Float,
        edgeZonePx: Float,
        maxStepPx: Float,
    ): Float {
        if (viewportHeightPx <= 0f || edgeZonePx <= 0f || maxStepPx <= 0f) return 0f
        val effectiveZone = min(edgeZonePx, viewportHeightPx * 0.35f)
        if (effectiveZone <= 0f) return 0f
        return when {
            pointerY < effectiveZone -> {
                val ratio = ((effectiveZone - pointerY) / effectiveZone).coerceIn(0f, 1f)
                val eased = 0.25f * ratio + 0.75f * ratio * ratio
                -maxStepPx * eased
            }
            pointerY > viewportHeightPx - effectiveZone -> {
                val ratio = ((pointerY - (viewportHeightPx - effectiveZone)) / effectiveZone).coerceIn(0f, 1f)
                val eased = 0.25f * ratio + 0.75f * ratio * ratio
                maxStepPx * eased
            }
            else -> 0f
        }
    }

    /**
     * Returns `true` when [selectedPaths] contains at least 2 entries in [entries] and there is
     * at least 1 unselected gap item between the earliest and latest selected indices.
     */
    fun canFillSelectionSpan(
        entries: List<FsEntry>,
        selectedPaths: Set<String>,
    ): Boolean {
        if (selectedPaths.size < 2 || entries.size < 3) return false
        var firstIdx = -1
        var lastIdx = -1
        var selectedInEntries = 0
        for (idx in entries.indices) {
            if (entries[idx].path in selectedPaths) {
                if (firstIdx < 0) firstIdx = idx
                lastIdx = idx
                selectedInEntries++
            }
        }
        if (selectedInEntries < 2 || firstIdx < 0 || lastIdx <= firstIdx) return false
        return (lastIdx - firstIdx + 1) > selectedInEntries
    }

    /**
     * Fills every entry between the earliest and latest currently selected entries (inclusive).
     */
    fun computeRangeFillPaths(
        entries: List<FsEntry>,
        selectedPaths: Set<String>,
    ): Set<String> {
        if (entries.isEmpty() || selectedPaths.isEmpty()) return emptySet()
        var firstIdx = -1
        var lastIdx = -1
        for (idx in entries.indices) {
            if (entries[idx].path in selectedPaths) {
                if (firstIdx < 0) firstIdx = idx
                lastIdx = idx
            }
        }
        if (firstIdx < 0 || lastIdx < 0) return emptySet()
        val result = LinkedHashSet<String>(lastIdx - firstIdx + 1)
        for (idx in firstIdx..lastIdx) {
            result.add(entries[idx].path)
        }
        return result
    }

    /**
     * Selects the inclusive span between [anchorPath] and [targetPath].
     * When [additive] is `true`, preserves existing selections outside that span so touch users
     * can build multiple contiguous ranges effortlessly.
     */
    fun computeInclusiveRangeFromAnchor(
        entries: List<FsEntry>,
        existingSelection: Set<String>,
        anchorPath: String?,
        targetPath: String,
        additive: Boolean = true,
    ): Set<String> {
        val targetIdx = entries.indexOfFirst { it.path == targetPath }
        if (targetIdx < 0) return existingSelection

        val anchorIdx = anchorPath?.let { ap -> entries.indexOfFirst { it.path == ap } }
            ?.takeIf { it >= 0 }
            ?: entries.indexOfFirst { it.path in existingSelection }.takeIf { it >= 0 }
            ?: targetIdx

        val lo = min(anchorIdx, targetIdx)
        val hi = max(anchorIdx, targetIdx)
        val validPaths = entries.mapTo(HashSet(entries.size)) { it.path }
        val result = LinkedHashSet<String>()
        if (additive) {
            for (p in existingSelection) {
                if (p in validPaths) result.add(p)
            }
        }
        for (idx in lo..hi) {
            result.add(entries[idx].path)
        }
        return result
    }

    /**
     * Checks whether a touch-down X coordinate lies within the left checkbox column gutter in
     * Details/Compact views, accounting for horizontal table scroll offset.
     */
    fun isInCheckboxSwipeZone(
        xInViewportPx: Float,
        horizontalScrollPx: Int,
        checkboxGutterWidthPx: Float,
    ): Boolean {
        if (xInViewportPx < 0f || checkboxGutterWidthPx <= 0f) return false
        val contentX = xInViewportPx + horizontalScrollPx.coerceAtLeast(0)
        return contentX <= checkboxGutterWidthPx
    }

    /**
     * Checks whether a touch-down coordinate lies inside the top-left checkbox hotspot of a Grid
     * tile when the viewport is already in selection mode.
     */
    fun isInGridCheckboxHotspot(
        pointerX: Float,
        pointerY: Float,
        tileLeft: Float,
        tileTop: Float,
        hotspotSizePx: Float,
    ): Boolean {
        val localX = pointerX - tileLeft
        val localY = pointerY - tileTop
        return localX in 0f..hotspotSizePx && localY in 0f..hotspotSizePx
    }
}
