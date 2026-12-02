package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun FluentFileViewport(
    paneId: PaneId,
    tab: TabState,
    viewMode: ViewLayoutMode,
    isDesktopInteraction: Boolean,
    columnWidths: ColumnWidthState,
    onPointerTypeDetected: (Boolean) -> Unit,
    onFocusPane: () -> Unit,
    onSelectSingle: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectRange: (String) -> Unit,
    onMarqueeSelection: (Set<String>) -> Unit,
    onClearSelection: () -> Unit,
    onOpenEntry: (FsEntry) -> Unit,
    onRequestContextMenu: (FsEntry, IntOffset) -> Unit,
    onClickSortColumn: (SortField) -> Unit,
    onResizeColumn: (String, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val density = LocalDensity.current

    val itemBounds = remember(tab.path, viewMode) { mutableStateMapOf<String, Rect>() }
    var marqueeStart by remember { mutableStateOf<Offset?>(null) }
    var marqueeCurrent by remember { mutableStateOf<Offset?>(null) }
    var viewportOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var ctrlHeld by remember { mutableStateOf(false) }
    var shiftHeld by remember { mutableStateOf(false) }

    val marqueeRect: Rect? = remember(marqueeStart, marqueeCurrent) {
        val s = marqueeStart
        val c = marqueeCurrent
        if (s != null && c != null && (abs(c.x - s.x) > 6f || abs(c.y - s.y) > 6f)) {
            Rect(
                left = min(s.x, c.x),
                top = min(s.y, c.y),
                right = max(s.x, c.x),
                bottom = max(s.y, c.y),
            )
        } else {
            null
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.layerContent)
            .onGloballyPositioned { coords ->
                viewportOriginInRoot = coords.positionInRoot()
            }
            .pointerInput(paneId) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        ctrlHeld = event.keyboardModifiers.isCtrlPressed
                        shiftHeld = event.keyboardModifiers.isShiftPressed
                        val pType = event.changes.firstOrNull()?.type
                        if (pType == PointerType.Mouse || pType == PointerType.Stylus) {
                            onPointerTypeDetected(true)
                        } else if (pType == PointerType.Touch && event.type == PointerEventType.Press) {
                            onPointerTypeDetected(false)
                        }
                    }
                }
            },
    ) {
        val viewportWidth = maxWidth
        val showTypeCol = viewportWidth >= 520.dp && viewMode == ViewLayoutMode.DETAILS
        val showModeCol = viewportWidth >= 640.dp && viewMode == ViewLayoutMode.DETAILS
        val showOwnerCol = viewportWidth >= 800.dp && viewMode == ViewLayoutMode.DETAILS
        val showModifiedCol = viewportWidth >= 420.dp && viewMode == ViewLayoutMode.DETAILS

        Column(modifier = Modifier.fillMaxSize()) {
            if (viewMode != ViewLayoutMode.GRID) {
                DetailsHeaderRow(
                    sortField = tab.sortField,
                    sortDirection = tab.sortDirection,
                    columnWidths = columnWidths,
                    showModified = showModifiedCol,
                    showType = showTypeCol,
                    showMode = showModeCol,
                    showOwner = showOwnerCol,
                    allSelected = tab.entries.isNotEmpty() && tab.selectedPaths.size == tab.entries.size,
                    onToggleAll = {
                        if (tab.selectedPaths.size == tab.entries.size) onClearSelection()
                        else onMarqueeSelection(tab.entries.mapTo(LinkedHashSet()) { it.path })
                    },
                    onClickSort = onClickSortColumn,
                    onResizeColumn = onResizeColumn,
                )
                FluentHorizontalDivider()
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(tab.path, tab.entries, isDesktopInteraction) {
                        detectDragGestures(
                            onDragStart = { startOffset ->
                                onFocusPane()
                                marqueeStart = startOffset
                                marqueeCurrent = startOffset
                            },
                            onDragEnd = {
                                marqueeStart = null
                                marqueeCurrent = null
                            },
                            onDragCancel = {
                                marqueeStart = null
                                marqueeCurrent = null
                            },
                            onDrag = { change, _ ->
                                marqueeCurrent = change.position
                                val s = marqueeStart ?: return@detectDragGestures
                                val c = change.position
                                val rect = Rect(
                                    left = min(s.x, c.x),
                                    top = min(s.y, c.y),
                                    right = max(s.x, c.x),
                                    bottom = max(s.y, c.y),
                                )
                                val hits = itemBounds.entries
                                    .filter { (_, bounds) -> bounds.overlaps(rect) }
                                    .mapTo(LinkedHashSet()) { it.key }
                                onMarqueeSelection(hits)
                            },
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            onFocusPane()
                            onClearSelection()
                        },
                    ),
            ) {
                if (tab.entries.isEmpty()) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FluentGlyph(FluentIcon.Search, colors.textDisabled, size = 28.dp)
                        BasicText(
                            text = if (tab.filterQuery.isNotEmpty()) "没有匹配「${tab.filterQuery}」的条目" else "此文件夹为空",
                            style = typography.body.copy(color = colors.textSecondary),
                        )
                    }
                } else if (viewMode == ViewLayoutMode.GRID) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 128.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(tab.entries, key = { it.path }) { entry ->
                            FileGridTile(
                                entry = entry,
                                selected = entry.path in tab.selectedPaths,
                                anySelected = tab.selectedPaths.isNotEmpty(),
                                isDesktopInteraction = isDesktopInteraction,
                                onBoundsChanged = { itemBounds[entry.path] = it },
                                onClick = {
                                    onFocusPane()
                                    when {
                                        ctrlHeld -> onToggleSelect(entry.path)
                                        shiftHeld -> onSelectRange(entry.path)
                                        isDesktopInteraction -> onSelectSingle(entry.path)
                                        tab.selectedPaths.isNotEmpty() -> onToggleSelect(entry.path)
                                        else -> onOpenEntry(entry)
                                    }
                                },
                                onDoubleClick = {
                                    onFocusPane()
                                    onOpenEntry(entry)
                                },
                                onLongClick = { offset ->
                                    onFocusPane()
                                    if (entry.path !in tab.selectedPaths) onSelectSingle(entry.path)
                                    onRequestContextMenu(entry, offset)
                                },
                                onRightClick = { offset ->
                                    onFocusPane()
                                    if (entry.path !in tab.selectedPaths) onSelectSingle(entry.path)
                                    onRequestContextMenu(entry, offset)
                                },
                                onToggleCheckbox = {
                                    onFocusPane()
                                    onToggleSelect(entry.path)
                                },
                                viewportOriginInRoot = viewportOriginInRoot,
                            )
                        }
                    }
                } else {
                    val rowHeight = if (viewMode == ViewLayoutMode.COMPACT) 32.dp else 40.dp
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(tab.entries, key = { it.path }) { entry ->
                            FileDetailsRow(
                                entry = entry,
                                rowHeight = rowHeight,
                                selected = entry.path in tab.selectedPaths,
                                anySelected = tab.selectedPaths.isNotEmpty(),
                                isDesktopInteraction = isDesktopInteraction,
                                columnWidths = columnWidths,
                                showModified = showModifiedCol,
                                showType = showTypeCol,
                                showMode = showModeCol,
                                showOwner = showOwnerCol,
                                viewportOriginInRoot = viewportOriginInRoot,
                                onBoundsChanged = { itemBounds[entry.path] = it },
                                onClick = {
                                    onFocusPane()
                                    when {
                                        ctrlHeld -> onToggleSelect(entry.path)
                                        shiftHeld -> onSelectRange(entry.path)
                                        isDesktopInteraction -> onSelectSingle(entry.path)
                                        tab.selectedPaths.isNotEmpty() -> onToggleSelect(entry.path)
                                        else -> onOpenEntry(entry)
                                    }
                                },
                                onDoubleClick = {
                                    onFocusPane()
                                    onOpenEntry(entry)
                                },
                                onLongClick = { offset ->
                                    onFocusPane()
                                    if (entry.path !in tab.selectedPaths) onSelectSingle(entry.path)
                                    onRequestContextMenu(entry, offset)
                                },
                                onRightClick = { offset ->
                                    onFocusPane()
                                    if (entry.path !in tab.selectedPaths) onSelectSingle(entry.path)
                                    onRequestContextMenu(entry, offset)
                                },
                                onToggleCheckbox = {
                                    onFocusPane()
                                    onToggleSelect(entry.path)
                                },
                            )
                        }
                    }
                }

                // Translucent Win11 Marquee Rectangle Overlay
                if (marqueeRect != null) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(
                            color = colors.marqueeFill,
                            topLeft = Offset(marqueeRect.left, marqueeRect.top),
                            size = Size(marqueeRect.width, marqueeRect.height),
                        )
                        drawRect(
                            color = colors.marqueeStroke,
                            topLeft = Offset(marqueeRect.left, marqueeRect.top),
                            size = Size(marqueeRect.width, marqueeRect.height),
                            style = Stroke(width = with(density) { 1.2.dp.toPx() }),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailsHeaderRow(
    sortField: SortField,
    sortDirection: SortDirection,
    columnWidths: ColumnWidthState,
    showModified: Boolean,
    showType: Boolean,
    showMode: Boolean,
    showOwner: Boolean,
    allSelected: Boolean,
    onToggleAll: () -> Unit,
    onClickSort: (SortField) -> Unit,
    onResizeColumn: (String, Float) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(colors.layerSubChrome)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(28.dp), contentAlignment = Alignment.Center) {
            FluentCheckbox(
                checked = allSelected,
                onToggle = onToggleAll,
                contentDescription = "全选",
            )
        }
        SortableColumnHeader(
            label = "名称",
            active = sortField == SortField.NAME,
            direction = sortDirection,
            onClick = { onClickSort(SortField.NAME) },
            modifier = Modifier.weight(1f),
        )
        if (showModified) {
            ColumnResizeGrip(onDeltaDp = { onResizeColumn("modified", -it) })
            SortableColumnHeader(
                label = "修改日期",
                active = sortField == SortField.MODIFIED,
                direction = sortDirection,
                onClick = { onClickSort(SortField.MODIFIED) },
                modifier = Modifier.width(columnWidths.modifiedWidthDp.dp),
            )
        }
        if (showType) {
            ColumnResizeGrip(onDeltaDp = { onResizeColumn("type", -it) })
            SortableColumnHeader(
                label = "类型",
                active = sortField == SortField.TYPE,
                direction = sortDirection,
                onClick = { onClickSort(SortField.TYPE) },
                modifier = Modifier.width(columnWidths.typeWidthDp.dp),
            )
        }
        if (showMode) {
            ColumnResizeGrip(onDeltaDp = { onResizeColumn("mode", -it) })
            SortableColumnHeader(
                label = "权限",
                active = sortField == SortField.MODE,
                direction = sortDirection,
                onClick = { onClickSort(SortField.MODE) },
                modifier = Modifier.width(columnWidths.modeWidthDp.dp),
            )
        }
        if (showOwner) {
            ColumnResizeGrip(onDeltaDp = { onResizeColumn("owner", -it) })
            SortableColumnHeader(
                label = "所有者",
                active = false,
                direction = sortDirection,
                onClick = {},
                modifier = Modifier.width(columnWidths.ownerWidthDp.dp),
            )
        }
        ColumnResizeGrip(onDeltaDp = { onResizeColumn("size", -it) })
        SortableColumnHeader(
            label = "大小",
            active = sortField == SortField.SIZE,
            direction = sortDirection,
            alignEnd = true,
            onClick = { onClickSort(SortField.SIZE) },
            modifier = Modifier.width(columnWidths.sizeWidthDp.dp),
        )
        Spacer(modifier = Modifier.width(28.dp))
    }
}

@Composable
private fun SortableColumnHeader(
    label: String,
    active: Boolean,
    direction: SortDirection,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val interaction = remember(label) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Row(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(FluentTokens.CornerSmall))
            .background(if (hovered) colors.subtleHover else Color.Transparent)
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start,
    ) {
        BasicText(
            text = if (active) {
                val arrow = if (direction == SortDirection.ASC) " ▴" else " ▾"
                "$label$arrow"
            } else {
                label
            },
            style = (if (active) typography.captionStrong else typography.caption)
                .copy(color = if (active) colors.textPrimary else colors.textSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ColumnResizeGrip(onDeltaDp: (Float) -> Unit) {
    val colors = FluentThemeAccessor.colors
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .width(8.dp)
            .fillMaxHeight()
            .hoverable(interaction)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { _, dragAmountPx ->
                        onDeltaDp(dragAmountPx / density.density)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(if (hovered || dragging) 2.dp else 1.dp)
                .height(18.dp)
                .background(if (hovered || dragging) colors.accent else colors.strokeDivider),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileDetailsRow(
    entry: FsEntry,
    rowHeight: Dp,
    selected: Boolean,
    anySelected: Boolean,
    isDesktopInteraction: Boolean,
    columnWidths: ColumnWidthState,
    showModified: Boolean,
    showType: Boolean,
    showMode: Boolean,
    showOwner: Boolean,
    viewportOriginInRoot: Offset,
    onBoundsChanged: (Rect) -> Unit,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onLongClick: (IntOffset) -> Unit,
    onRightClick: (IntOffset) -> Unit,
    onToggleCheckbox: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val interaction = remember(entry.path) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var rowOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var menuAnchorInRoot by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current

    val rowBg = when {
        selected && hovered -> colors.subtleSelectedHover
        selected -> colors.subtleSelected
        hovered -> colors.subtleHover
        else -> Color.Transparent
    }
    val shape = RoundedCornerShape(FluentTokens.CornerSmall)
    val showCheckbox = selected || hovered || anySelected

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .testTag("entry_row_${entry.name}")
            .onGloballyPositioned { coords ->
                onBoundsChanged(coords.boundsInParent())
                rowOriginInRoot = coords.positionInRoot()
            }
            .clip(shape)
            .background(rowBg)
            .then(
                if (selected) {
                    Modifier.border(FluentTokens.StrokeWidth, colors.accent.copy(alpha = 0.35f), shape)
                } else {
                    Modifier
                },
            )
            .hoverable(interaction)
            .pointerInput(entry.path) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            val localPos = event.changes.firstOrNull()?.position ?: Offset.Zero
                            val global = rowOriginInRoot + localPos - viewportOriginInRoot
                            onRightClick(IntOffset(global.x.roundToInt(), global.y.roundToInt()))
                        }
                    }
                }
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onDoubleClick = onDoubleClick,
                onLongClick = {
                    val rel = rowOriginInRoot - viewportOriginInRoot
                    onLongClick(IntOffset(rel.x.roundToInt() + 140, rel.y.roundToInt() + 36))
                },
            )
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(28.dp)
                .fillMaxHeight()
                .testTag("entry_check_${entry.name}")
                .clickable(onClick = onToggleCheckbox),
            contentAlignment = Alignment.Center,
        ) {
            if (showCheckbox) {
                FluentCheckbox(
                    checked = selected,
                    onToggle = onToggleCheckbox,
                    contentDescription = "勾选 ${entry.name}",
                )
            }
        }

        // Name + Icon + optional symlink target
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentFileBadgeIcon(category = entry.iconCategory, size = 19.dp)
            BasicText(
                text = if (entry.symlinkTarget != null) "${entry.name} → ${entry.symlinkTarget}" else entry.name,
                style = typography.body.copy(
                    color = if (entry.isHidden) colors.textSecondary else colors.textPrimary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (showModified) {
            Spacer(modifier = Modifier.width(8.dp))
            BasicText(
                text = entry.modifiedLabel,
                style = typography.monoCaption.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .width(columnWidths.modifiedWidthDp.dp)
                    .padding(horizontal = 6.dp),
            )
        }
        if (showType) {
            Spacer(modifier = Modifier.width(8.dp))
            BasicText(
                text = entry.typeLabel,
                style = typography.caption.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .width(columnWidths.typeWidthDp.dp)
                    .padding(horizontal = 6.dp),
            )
        }
        if (showMode) {
            Spacer(modifier = Modifier.width(8.dp))
            BasicText(
                text = entry.posixMode,
                style = typography.monoCaption.copy(color = colors.textSecondary),
                maxLines = 1,
                modifier = Modifier
                    .width(columnWidths.modeWidthDp.dp)
                    .padding(horizontal = 6.dp),
            )
        }
        if (showOwner) {
            Spacer(modifier = Modifier.width(8.dp))
            BasicText(
                text = entry.owner,
                style = typography.monoCaption.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .width(columnWidths.ownerWidthDp.dp)
                    .padding(horizontal = 6.dp),
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        BasicText(
            text = PathFormat.formatBytes(entry.sizeBytes),
            style = typography.monoCaption.copy(
                color = colors.textSecondary,
                textAlign = TextAlign.End,
            ),
            maxLines = 1,
            modifier = Modifier
                .width(columnWidths.sizeWidthDp.dp)
                .padding(horizontal = 6.dp),
        )
        Box(
            modifier = Modifier
                .width(28.dp)
                .onGloballyPositioned { coords -> menuAnchorInRoot = coords.positionInRoot() },
            contentAlignment = Alignment.Center,
        ) {
            if (!isDesktopInteraction || hovered || selected) {
                FluentIconButton(
                    icon = FluentIcon.MoreVertical,
                    contentDescription = "菜单 ${entry.name}",
                    onClick = {
                        val menuWidthPx = with(density) { 220.dp.toPx() }
                        val rel = menuAnchorInRoot - viewportOriginInRoot
                        val targetX = (rel.x - menuWidthPx + with(density) { 28.dp.toPx() }).coerceAtLeast(8f)
                        val targetY = rel.y + with(density) { 30.dp.toPx() }
                        onRightClick(IntOffset(targetX.roundToInt(), targetY.roundToInt()))
                    },
                    iconSize = 14.dp,
                    buttonSize = 26.dp,
                    modifier = Modifier.testTag("entry_menu_${entry.name}"),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridTile(
    entry: FsEntry,
    selected: Boolean,
    anySelected: Boolean,
    isDesktopInteraction: Boolean,
    viewportOriginInRoot: Offset,
    onBoundsChanged: (Rect) -> Unit,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onLongClick: (IntOffset) -> Unit,
    onRightClick: (IntOffset) -> Unit,
    onToggleCheckbox: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val interaction = remember(entry.path) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var tileOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)

    val bg = when {
        selected && hovered -> colors.subtleSelectedHover
        selected -> colors.subtleSelected
        hovered -> colors.subtleHover
        else -> Color.Transparent
    }

    Box(
        modifier = Modifier
            .testTag("entry_grid_${entry.name}")
            .onGloballyPositioned { coords ->
                onBoundsChanged(coords.boundsInParent())
                tileOriginInRoot = coords.positionInRoot()
            }
            .clip(shape)
            .background(bg)
            .then(
                if (selected) {
                    Modifier.border(FluentTokens.StrokeWidth, colors.accent.copy(alpha = 0.45f), shape)
                } else {
                    Modifier
                },
            )
            .hoverable(interaction)
            .pointerInput(entry.path) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            val localPos = event.changes.firstOrNull()?.position ?: Offset.Zero
                            val global = tileOriginInRoot + localPos - viewportOriginInRoot
                            onRightClick(IntOffset(global.x.roundToInt(), global.y.roundToInt()))
                        }
                    }
                }
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onDoubleClick = onDoubleClick,
                onLongClick = {
                    val rel = tileOriginInRoot - viewportOriginInRoot
                    onLongClick(IntOffset(rel.x.roundToInt() + 40, rel.y.roundToInt() + 40))
                },
            )
            .padding(10.dp),
    ) {
        if (selected || hovered || anySelected || !isDesktopInteraction) {
            Box(modifier = Modifier.align(Alignment.TopStart)) {
                FluentCheckbox(
                    checked = selected,
                    onToggle = onToggleCheckbox,
                    contentDescription = "勾选 ${entry.name}",
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentFileBadgeIcon(category = entry.iconCategory, size = 44.dp)
            BasicText(
                text = entry.name,
                style = typography.caption.copy(
                    color = if (entry.isHidden) colors.textSecondary else colors.textPrimary,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                text = if (entry.isDirectory) entry.posixMode else PathFormat.formatBytes(entry.sizeBytes),
                style = typography.monoCaption.copy(color = colors.textSecondary),
                maxLines = 1,
            )
        }
    }
}
