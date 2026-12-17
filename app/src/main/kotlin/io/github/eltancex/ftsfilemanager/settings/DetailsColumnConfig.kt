package io.github.eltancex.ftsfilemanager.settings

import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.SortField
import kotlin.math.ceil

/**
 * Zero-extra-IO customizable columns for the Details view table (Win11 File Explorer parity).
 * Every field is already populated by the POSIX/Remote directory listing with zero per-file I/O.
 */
enum class DetailsColumnId(
    val key: String,
    val label: String,
    val defaultVisible: Boolean,
    val isLocked: Boolean,
    val defaultWidthDp: Float,
    val minWidthDp: Float,
    val maxWidthDp: Float,
    val sortField: SortField?,
    val alignEnd: Boolean = false,
    val isMonospace: Boolean = false,
) {
    NAME(
        key = "name",
        label = "名称",
        defaultVisible = true,
        isLocked = true,
        defaultWidthDp = 240f,
        minWidthDp = 150f,
        maxWidthDp = 560f,
        sortField = SortField.NAME,
        alignEnd = false,
        isMonospace = false,
    ),
    MODIFIED(
        key = "modified",
        label = "修改日期",
        defaultVisible = true,
        isLocked = false,
        defaultWidthDp = 144f,
        minWidthDp = 96f,
        maxWidthDp = 260f,
        sortField = SortField.MODIFIED,
        alignEnd = false,
        isMonospace = true,
    ),
    TYPE(
        key = "type",
        label = "类型",
        defaultVisible = true,
        isLocked = false,
        defaultWidthDp = 116f,
        minWidthDp = 72f,
        maxWidthDp = 260f,
        sortField = SortField.TYPE,
        alignEnd = false,
        isMonospace = false,
    ),
    SIZE(
        key = "size",
        label = "大小",
        defaultVisible = true,
        isLocked = false,
        defaultWidthDp = 92f,
        minWidthDp = 64f,
        maxWidthDp = 220f,
        sortField = SortField.SIZE,
        alignEnd = true,
        isMonospace = true,
    ),
    MODE(
        key = "mode",
        label = "权限",
        defaultVisible = false,
        isLocked = false,
        defaultWidthDp = 100f,
        minWidthDp = 72f,
        maxWidthDp = 180f,
        sortField = SortField.MODE,
        alignEnd = false,
        isMonospace = true,
    ),
    OWNER(
        key = "owner",
        label = "所有者",
        defaultVisible = false,
        isLocked = false,
        defaultWidthDp = 124f,
        minWidthDp = 76f,
        maxWidthDp = 240f,
        sortField = SortField.OWNER,
        alignEnd = false,
        isMonospace = true,
    ),
    EXTENSION(
        key = "extension",
        label = "扩展名",
        defaultVisible = false,
        isLocked = false,
        defaultWidthDp = 84f,
        minWidthDp = 56f,
        maxWidthDp = 180f,
        sortField = SortField.EXTENSION,
        alignEnd = false,
        isMonospace = true,
    ),
    SYMLINK_TARGET(
        key = "symlink_target",
        label = "符号链接目标",
        defaultVisible = false,
        isLocked = false,
        defaultWidthDp = 168f,
        minWidthDp = 96f,
        maxWidthDp = 360f,
        sortField = null,
        alignEnd = false,
        isMonospace = true,
    ),
    SELINUX(
        key = "selinux",
        label = "SELinux",
        defaultVisible = false,
        isLocked = false,
        defaultWidthDp = 180f,
        minWidthDp = 110f,
        maxWidthDp = 380f,
        sortField = null,
        alignEnd = false,
        isMonospace = true,
    );

    fun clampWidth(widthDp: Float): Float = widthDp.coerceIn(minWidthDp, maxWidthDp)

    companion object {
        fun fromKey(raw: String?): DetailsColumnId? =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) || it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class RenderedDetailsTableLayout(
    val visibleColumns: List<DetailsColumnId>,
    val columnWidthsDp: Map<DetailsColumnId, Float>,
    val tableWidthDp: Float,
    val needsHorizontalScroll: Boolean,
)

/**
 * Pure, JVM-testable Details table column configuration: visibility, ordering, custom widths,
 * Win11-style auto-fit computation, cell formatting, and synchronized horizontal-scroll layout math.
 */
data class DetailsColumnConfig(
    val columnOrder: List<DetailsColumnId> = DEFAULT_ORDER,
    val visibleColumns: Set<DetailsColumnId> = DEFAULT_VISIBLE,
    val widthsDp: Map<DetailsColumnId, Float> = emptyMap(),
) {
    fun normalized(): DetailsColumnConfig {
        val seen = LinkedHashSet<DetailsColumnId>()
        // Keep NAME pinned at column index 0 just like Win11 File Explorer
        seen.add(DetailsColumnId.NAME)
        columnOrder.forEach { col -> seen.add(col) }
        DetailsColumnId.entries.forEach { col -> seen.add(col) }

        val normVisible = LinkedHashSet<DetailsColumnId>(visibleColumns.size + 1).apply {
            add(DetailsColumnId.NAME)
            addAll(visibleColumns)
        }

        val normWidths = LinkedHashMap<DetailsColumnId, Float>(widthsDp.size)
        widthsDp.forEach { (col, w) ->
            if (w.isFinite()) {
                normWidths[col] = col.clampWidth(w)
            }
        }
        return DetailsColumnConfig(
            columnOrder = seen.toList(),
            visibleColumns = normVisible,
            widthsDp = normWidths,
        )
    }

    fun orderedVisibleColumns(): List<DetailsColumnId> {
        val norm = normalized()
        return norm.columnOrder.filter { it.isLocked || it in norm.visibleColumns }
    }

    fun isVisible(column: DetailsColumnId): Boolean =
        column.isLocked || column in visibleColumns

    fun widthDpFor(column: DetailsColumnId): Float =
        column.clampWidth(widthsDp[column] ?: column.defaultWidthDp)

    fun toggleColumn(column: DetailsColumnId): DetailsColumnConfig {
        if (column.isLocked) return normalized()
        val norm = normalized()
        val next = LinkedHashSet(norm.visibleColumns)
        if (!next.add(column)) {
            next.remove(column)
        }
        return norm.copy(visibleColumns = next)
    }

    fun setColumnVisible(column: DetailsColumnId, visible: Boolean): DetailsColumnConfig {
        if (column.isLocked) return normalized()
        val norm = normalized()
        val next = LinkedHashSet(norm.visibleColumns)
        if (visible) next.add(column) else next.remove(column)
        return norm.copy(visibleColumns = next)
    }

    /**
     * Moves a non-locked column up (`delta < 0`) or down (`delta > 0`) within indices `1..lastIndex`,
     * keeping [DetailsColumnId.NAME] anchored at index 0.
     */
    fun moveColumn(column: DetailsColumnId, delta: Int): DetailsColumnConfig {
        if (column.isLocked || delta == 0) return normalized()
        val norm = normalized()
        val list = norm.columnOrder.toMutableList()
        val idx = list.indexOf(column)
        if (idx <= 0) return norm
        val target = (idx + delta).coerceIn(1, list.lastIndex)
        if (target == idx) return norm
        list.removeAt(idx)
        list.add(target, column)
        return norm.copy(columnOrder = list)
    }

    fun resizeColumn(column: DetailsColumnId, newWidthDp: Float): DetailsColumnConfig {
        val norm = normalized()
        val nextWidths = LinkedHashMap(norm.widthsDp)
        nextWidths[column] = column.clampWidth(newWidthDp)
        return norm.copy(widthsDp = nextWidths)
    }

    fun resizeColumnByDelta(column: DetailsColumnId, deltaDp: Float): DetailsColumnConfig =
        resizeColumn(column, widthDpFor(column) + deltaDp)

    fun autoFitColumn(column: DetailsColumnId, entries: List<FsEntry>): DetailsColumnConfig =
        resizeColumn(column, computeAutoFitWidthDp(column, entries))

    fun autoFitAllVisible(entries: List<FsEntry>): DetailsColumnConfig {
        val norm = normalized()
        val nextWidths = LinkedHashMap(norm.widthsDp)
        norm.orderedVisibleColumns().forEach { col ->
            nextWidths[col] = computeAutoFitWidthDp(col, entries)
        }
        return norm.copy(widthsDp = nextWidths)
    }

    /**
     * Computes actual rendered column widths for [viewportWidthDp].
     * - Never silently hides user-selected columns when the viewport narrows (unlike width breakpoints).
     * - When total configured width is narrower than [viewportWidthDp], expands [DetailsColumnId.NAME]
     *   to absorb remaining width so there is no dead gap on the right.
     * - When total configured width exceeds [viewportWidthDp], preserves exact user widths and enables
     *   synchronized horizontal scrolling across the header and rows.
     */
    fun resolveTableLayout(
        viewportWidthDp: Float,
        compactMode: Boolean = false,
    ): RenderedDetailsTableLayout {
        val visible = if (compactMode) {
            listOf(DetailsColumnId.NAME, DetailsColumnId.SIZE)
        } else {
            orderedVisibleColumns()
        }
        val baseWidths = LinkedHashMap<DetailsColumnId, Float>(visible.size)
        visible.forEach { col ->
            baseWidths[col] = widthDpFor(col)
        }
        val gripsCount = visible.size // one resize grip after every visible column
        val fixedChromeDp = ROW_HORIZONTAL_PADDING_DP + CHECKBOX_COL_DP + ACTION_MENU_COL_DP + gripsCount * RESIZE_GRIP_DP
        val configuredTotal = fixedChromeDp + baseWidths.values.sum()
        val safeViewport = viewportWidthDp.coerceAtLeast(240f)

        return if (configuredTotal < safeViewport) {
            val extra = safeViewport - configuredTotal
            baseWidths[DetailsColumnId.NAME] = (baseWidths[DetailsColumnId.NAME] ?: DetailsColumnId.NAME.defaultWidthDp) + extra
            RenderedDetailsTableLayout(
                visibleColumns = visible,
                columnWidthsDp = baseWidths,
                tableWidthDp = safeViewport,
                needsHorizontalScroll = false,
            )
        } else {
            RenderedDetailsTableLayout(
                visibleColumns = visible,
                columnWidthsDp = baseWidths,
                tableWidthDp = configuredTotal,
                needsHorizontalScroll = configuredTotal > safeViewport + 1f,
            )
        }
    }

    companion object {
        const val CHECKBOX_COL_DP = 34f
        const val ACTION_MENU_COL_DP = 32f
        const val RESIZE_GRIP_DP = 8f
        const val ROW_HORIZONTAL_PADDING_DP = 20f
        private const val AUTO_FIT_SAMPLE_LIMIT = 200

        val DEFAULT_ORDER: List<DetailsColumnId> = DetailsColumnId.entries.toList()
        val DEFAULT_VISIBLE: Set<DetailsColumnId> = DetailsColumnId.entries
            .filterTo(LinkedHashSet()) { it.defaultVisible }

        val DEFAULT = DetailsColumnConfig()

        fun formatCellText(column: DetailsColumnId, entry: FsEntry): String = when (column) {
            DetailsColumnId.NAME ->
                if (entry.symlinkTarget != null) "${entry.name} → ${entry.symlinkTarget}" else entry.name
            DetailsColumnId.MODIFIED -> entry.modifiedLabel
            DetailsColumnId.TYPE -> entry.typeLabel
            DetailsColumnId.SIZE -> PathFormat.formatBytes(entry.sizeBytes)
            DetailsColumnId.MODE -> entry.posixMode
            DetailsColumnId.OWNER -> entry.owner
            DetailsColumnId.EXTENSION ->
                if (entry.isDirectory) "" else entry.extensionLower.takeIf { it.isNotEmpty() }?.let { ".$it" } ?: "—"
            DetailsColumnId.SYMLINK_TARGET -> entry.symlinkTarget ?: "—"
            DetailsColumnId.SELINUX -> entry.selinuxContext.ifBlank { "—" }
        }

        fun computeAutoFitWidthDp(column: DetailsColumnId, entries: List<FsEntry>): Float {
            // Minimum width to comfortably display the header label + sort indicator
            var bestDp = estimateTextWidthDp(column.label, isBody = false, isMonospace = false) + 34f
            val limit = entries.size.coerceAtMost(AUTO_FIT_SAMPLE_LIMIT)
            val cellPaddingDp = if (column == DetailsColumnId.NAME) 48f else 20f
            for (i in 0 until limit) {
                val text = formatCellText(column, entries[i])
                if (text.isEmpty()) continue
                val estimated = estimateTextWidthDp(
                    text = text,
                    isBody = column == DetailsColumnId.NAME,
                    isMonospace = column.isMonospace,
                ) + cellPaddingDp
                if (estimated > bestDp) {
                    bestDp = estimated
                }
            }
            return column.clampWidth(ceil(bestDp))
        }

        private fun estimateTextWidthDp(
            text: String,
            isBody: Boolean,
            isMonospace: Boolean,
        ): Float {
            val wideCharDp = if (isBody) 13.5f else 12.0f
            val narrowCharDp = when {
                isBody -> 7.6f
                isMonospace -> 7.4f
                else -> 6.8f
            }
            var total = 0f
            for (ch in text) {
                total += if (ch.code > 0x7F) wideCharDp else narrowCharDp
            }
            return total
        }
    }
}
