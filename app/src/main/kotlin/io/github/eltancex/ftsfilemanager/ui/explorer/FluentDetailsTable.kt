package io.github.eltancex.ftsfilemanager.ui.explorer

import android.os.SystemClock
import android.view.DragEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.dnd.SystemDragAndDrop
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val DOUBLE_CLICK_WINDOW_MS = 380L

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
    onRequestAllFilesPermission: () -> Unit,
    onConnectPrivileged: (AccessBackend) -> Unit = {},
    onStartEntryDrag: ((FsEntry) -> Boolean)? = null,
    onDropOnFolder: ((FsEntry, DragEvent) -> Boolean)? = null,
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)? = null,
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

    // Manual double-click window so first click selects at 0ms (never waits for Compose doubleTapTimeout!)
    var lastClickedPath by remember(tab.path) { mutableStateOf<String?>(null) }
    var lastClickUptimeMs by remember(tab.path) { mutableLongStateOf(0L) }

    fun handlePrimaryClick(entry: FsEntry) {
        onFocusPane()
        when {
            ctrlHeld -> {
                lastClickedPath = null
                onToggleSelect(entry.path)
            }
            shiftHeld -> {
                lastClickedPath = null
                onSelectRange(entry.path)
            }
            isDesktopInteraction -> {
                val now = SystemClock.uptimeMillis()
                if (lastClickedPath == entry.path && now - lastClickUptimeMs <= DOUBLE_CLICK_WINDOW_MS) {
                    lastClickedPath = null
                    lastClickUptimeMs = 0L
                    onOpenEntry(entry)
                } else {
                    lastClickedPath = entry.path
                    lastClickUptimeMs = now
                    onSelectSingle(entry.path)
                }
            }
            tab.selectedPaths.isNotEmpty() -> {
                lastClickedPath = null
                onToggleSelect(entry.path)
            }
            else -> {
                lastClickedPath = null
                onOpenEntry(entry)
            }
        }
    }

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
            if (tab.requiresAllFilesPermission) {
                PermissionGuidanceStrip(
                    onGrantClick = onRequestAllFilesPermission,
                )
                FluentHorizontalDivider()
            }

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
                    // Mouse/Stylus-only marquee box selection so Touch vertical scrolling has 0 contention
                    .pointerInput(tab.path, tab.entries) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            if (down.type != PointerType.Mouse && down.type != PointerType.Stylus) {
                                return@awaitEachGesture
                            }
                            if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                            val startPos = down.position
                            var dragging = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                val pos = change.position
                                if (!dragging && (abs(pos.x - startPos.x) > 8f || abs(pos.y - startPos.y) > 8f)) {
                                    dragging = true
                                    onFocusPane()
                                    marqueeStart = startPos
                                }
                                if (dragging) {
                                    change.consume()
                                    marqueeCurrent = pos
                                    val rect = Rect(
                                        left = min(startPos.x, pos.x),
                                        top = min(startPos.y, pos.y),
                                        right = max(startPos.x, pos.x),
                                        bottom = max(startPos.y, pos.y),
                                    )
                                    val hits = itemBounds.entries
                                        .filter { (_, bounds) -> bounds.overlaps(rect) }
                                        .mapTo(LinkedHashSet()) { it.key }
                                    onMarqueeSelection(hits)
                                }
                            }
                            marqueeStart = null
                            marqueeCurrent = null
                        }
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
                when {
                    tab.isLoading && tab.entries.isEmpty() -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FluentGlyph(FluentIcon.Refresh, colors.accent, size = 24.dp)
                            BasicText(
                                text = "正在读取目录...",
                                style = typography.body.copy(color = colors.textSecondary),
                            )
                        }
                    }
                    tab.errorMessage != null && tab.entries.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FluentGlyph(FluentIcon.Shield, colors.textSecondary, size = 28.dp)
                            BasicText(
                                text = tab.errorMessage,
                                style = typography.body.copy(color = colors.textSecondary, textAlign = TextAlign.Center),
                            )
                            if (tab.requiresAllFilesPermission) {
                                FluentButton(
                                    label = "授予所有文件访问权限",
                                    variant = FluentButtonVariant.ACCENT,
                                    onClick = onRequestAllFilesPermission,
                                    modifier = Modifier.testTag("grant_all_files_btn"),
                                )
                            }
                            val reqPriv = tab.requiresPrivilegedBackend
                            if (reqPriv != null) {
                                FluentButton(
                                    label = if (reqPriv == AccessBackend.ROOT) {
                                        "显式连接 Root (libsu)"
                                    } else {
                                        "连接 Shizuku 服务"
                                    },
                                    leadingIcon = FluentIcon.Shield,
                                    variant = FluentButtonVariant.ACCENT,
                                    onClick = { onConnectPrivileged(reqPriv) },
                                    modifier = Modifier.testTag("connect_priv_btn"),
                                )
                            }
                        }
                    }
                    tab.entries.isEmpty() -> {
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
                    }
                    viewMode == ViewLayoutMode.GRID -> {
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
                                    loadThumbnail = loadThumbnail,
                                    onBoundsChanged = { itemBounds[entry.path] = it },
                                    onClick = { handlePrimaryClick(entry) },
                                    onStartDrag = {
                                        onFocusPane()
                                        onStartEntryDrag?.invoke(entry) ?: false
                                    },
                                    onDropOnFolder = if (entry.isDirectory && onDropOnFolder != null) {
                                        { dragEvent -> onDropOnFolder(entry, dragEvent) }
                                    } else {
                                        null
                                    },
                                    onLongClickFallback = { offset ->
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
                    }
                    else -> {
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
                                    loadThumbnail = loadThumbnail,
                                    onBoundsChanged = { itemBounds[entry.path] = it },
                                    onClick = { handlePrimaryClick(entry) },
                                    onStartDrag = {
                                        onFocusPane()
                                        onStartEntryDrag?.invoke(entry) ?: false
                                    },
                                    onDropOnFolder = if (entry.isDirectory && onDropOnFolder != null) {
                                        { dragEvent -> onDropOnFolder(entry, dragEvent) }
                                    } else {
                                        null
                                    },
                                    onLongClickFallback = { offset ->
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
private fun PermissionGuidanceStrip(onGrantClick: () -> Unit) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.accentSubtle)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FluentGlyph(FluentIcon.Info, colors.accent, size = 15.dp)
        BasicText(
            text = "尚未授予「所有文件访问权限」，共享存储可能仅显示部分条目或无法读取。",
            style = typography.caption.copy(color = colors.textPrimary),
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        FluentButton(
            label = "前往授权",
            variant = FluentButtonVariant.ACCENT,
            onClick = onGrantClick,
            modifier = Modifier.testTag("banner_grant_all_files"),
        )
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
        Box(modifier = Modifier.width(34.dp), contentAlignment = Alignment.Center) {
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
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)?,
    onBoundsChanged: (Rect) -> Unit,
    onClick: () -> Unit,
    onStartDrag: () -> Boolean,
    onDropOnFolder: ((DragEvent) -> Boolean)?,
    onLongClickFallback: (IntOffset) -> Unit,
    onRightClick: (IntOffset) -> Unit,
    onToggleCheckbox: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val haptic = LocalHapticFeedback.current
    val interaction = remember(entry.path) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var rowOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var menuAnchorInRoot by remember { mutableStateOf(Offset.Zero) }
    var isDropHovered by remember(entry.path) { mutableStateOf(false) }
    val density = LocalDensity.current
    val mouseDragSlopPx = with(density) { 10.dp.toPx() }

    val folderDropTarget = remember(entry.path, onDropOnFolder) {
        if (onDropOnFolder == null) {
            null
        } else {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) {
                    val internal = SystemDragAndDrop.peekInternalDragPayload(event)
                    isDropHovered = internal == null || entry.path !in internal.paths
                }

                override fun onExited(event: DragAndDropEvent) {
                    isDropHovered = false
                }

                override fun onEnded(event: DragAndDropEvent) {
                    isDropHovered = false
                }

                override fun onDrop(event: DragAndDropEvent): Boolean {
                    isDropHovered = false
                    return onDropOnFolder(event.toAndroidDragEvent())
                }
            }
        }
    }

    var thumbnail by remember(entry.path, entry.modifiedEpochMs) { mutableStateOf<ImageBitmap?>(null) }
    if (loadThumbnail != null && entry.supportsThumbnail) {
        LaunchedEffect(entry.path, entry.modifiedEpochMs) {
            thumbnail = loadThumbnail(entry, 64)
        }
    }

    val rowBg = when {
        isDropHovered -> colors.accentSubtle
        selected && hovered -> colors.subtleSelectedHover
        selected -> colors.subtleSelected
        hovered -> colors.subtleHover
        else -> Color.Transparent
    }
    val shape = RoundedCornerShape(FluentTokens.CornerSmall)
    val showCheckbox = selected || hovered || anySelected || !isDesktopInteraction

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .testTag("entry_row_${entry.name}")
            .onGloballyPositioned { coords ->
                onBoundsChanged(coords.boundsInParent())
                rowOriginInRoot = coords.positionInRoot()
            }
            .then(
                if (folderDropTarget != null) {
                    Modifier.dragAndDropTarget(
                        shouldStartDragAndDrop = SystemDragAndDrop::acceptsDragEvent,
                        target = folderDropTarget,
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(rowBg)
            .then(
                when {
                    isDropHovered -> Modifier.border(1.5.dp, colors.accent, shape)
                    selected -> Modifier.border(FluentTokens.StrokeWidth, colors.accent.copy(alpha = 0.35f), shape)
                    else -> Modifier
                },
            )
            .hoverable(interaction)
            .pointerInput(entry.path, selected, mouseDragSlopPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (currentEvent.buttons.isSecondaryPressed) {
                        val global = rowOriginInRoot + down.position - viewportOriginInRoot
                        onRightClick(IntOffset(global.x.roundToInt(), global.y.roundToInt()))
                        return@awaitEachGesture
                    }
                    // Direct desktop Mouse/Stylus drag immediately starts system Drag & Drop (>10dp)
                    if (down.type != PointerType.Mouse && down.type != PointerType.Stylus) {
                        return@awaitEachGesture
                    }
                    val start = down.position
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val dx = change.position.x - start.x
                        val dy = change.position.y - start.y
                        if (dx * dx + dy * dy >= mouseDragSlopPx * mouseDragSlopPx) {
                            change.consume()
                            onStartDrag()
                            break
                        }
                    }
                }
            }
            // onDoubleClick MUST stay null so single-click selection/open has 0ms latency!
            // Touch long-press initiates native Android system Drag & Drop (use ⋮ button for context menu).
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (!onStartDrag()) {
                        val rel = rowOriginInRoot - viewportOriginInRoot
                        onLongClickFallback(IntOffset(rel.x.roundToInt() + 140, rel.y.roundToInt() + 36))
                    }
                },
            )
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(34.dp)
                .fillMaxHeight()
                .testTag("entry_check_${entry.name}")
                .clickable(
                    interactionSource = remember(entry.path) { MutableInteractionSource() },
                    indication = null,
                    onClick = onToggleCheckbox,
                ),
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

        // Name + Thumbnail/Icon + optional symlink target
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val bmp = thumbnail
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(3.dp)),
                )
            } else {
                FluentFileBadgeIcon(category = entry.iconCategory, size = 19.dp)
            }
            BasicText(
                text = if (entry.symlinkTarget != null) "${entry.name} → ${entry.symlinkTarget}" else entry.name,
                style = typography.body.copy(
                    color = if (entry.isHidden) colors.textSecondary else colors.textPrimary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (isDropHovered) {
                FluentBadge(
                    text = "放入此文件夹",
                    background = colors.accent,
                    foreground = colors.onAccent,
                )
            }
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
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)?,
    viewportOriginInRoot: Offset,
    onBoundsChanged: (Rect) -> Unit,
    onClick: () -> Unit,
    onStartDrag: () -> Boolean,
    onDropOnFolder: ((DragEvent) -> Boolean)?,
    onLongClickFallback: (IntOffset) -> Unit,
    onRightClick: (IntOffset) -> Unit,
    onToggleCheckbox: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val mouseDragSlopPx = with(density) { 10.dp.toPx() }
    val interaction = remember(entry.path) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var tileOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var isDropHovered by remember(entry.path) { mutableStateOf(false) }
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)

    val folderDropTarget = remember(entry.path, onDropOnFolder) {
        if (onDropOnFolder == null) {
            null
        } else {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) {
                    val internal = SystemDragAndDrop.peekInternalDragPayload(event)
                    isDropHovered = internal == null || entry.path !in internal.paths
                }

                override fun onExited(event: DragAndDropEvent) {
                    isDropHovered = false
                }

                override fun onEnded(event: DragAndDropEvent) {
                    isDropHovered = false
                }

                override fun onDrop(event: DragAndDropEvent): Boolean {
                    isDropHovered = false
                    return onDropOnFolder(event.toAndroidDragEvent())
                }
            }
        }
    }

    var thumbnail by remember(entry.path, entry.modifiedEpochMs) { mutableStateOf<ImageBitmap?>(null) }
    if (loadThumbnail != null && entry.supportsThumbnail) {
        LaunchedEffect(entry.path, entry.modifiedEpochMs) {
            thumbnail = loadThumbnail(entry, 192)
        }
    }

    val bg = when {
        isDropHovered -> colors.accentSubtle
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
            .then(
                if (folderDropTarget != null) {
                    Modifier.dragAndDropTarget(
                        shouldStartDragAndDrop = SystemDragAndDrop::acceptsDragEvent,
                        target = folderDropTarget,
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(bg)
            .then(
                when {
                    isDropHovered -> Modifier.border(1.5.dp, colors.accent, shape)
                    selected -> Modifier.border(FluentTokens.StrokeWidth, colors.accent.copy(alpha = 0.45f), shape)
                    else -> Modifier
                },
            )
            .hoverable(interaction)
            .pointerInput(entry.path, selected, mouseDragSlopPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (currentEvent.buttons.isSecondaryPressed) {
                        val global = tileOriginInRoot + down.position - viewportOriginInRoot
                        onRightClick(IntOffset(global.x.roundToInt(), global.y.roundToInt()))
                        return@awaitEachGesture
                    }
                    if (down.type != PointerType.Mouse && down.type != PointerType.Stylus) {
                        return@awaitEachGesture
                    }
                    val start = down.position
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val dx = change.position.x - start.x
                        val dy = change.position.y - start.y
                        if (dx * dx + dy * dy >= mouseDragSlopPx * mouseDragSlopPx) {
                            change.consume()
                            onStartDrag()
                            break
                        }
                    }
                }
            }
            // onDoubleClick MUST stay null so single-click selection/open has 0ms latency!
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (!onStartDrag()) {
                        val rel = tileOriginInRoot - viewportOriginInRoot
                        onLongClickFallback(IntOffset(rel.x.roundToInt() + 40, rel.y.roundToInt() + 40))
                    }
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
            Box(modifier = Modifier.align(Alignment.TopEnd)) {
                FluentIconButton(
                    icon = FluentIcon.MoreVertical,
                    contentDescription = "菜单 ${entry.name}",
                    onClick = {
                        val rel = tileOriginInRoot - viewportOriginInRoot
                        onRightClick(IntOffset(rel.x.roundToInt() + 24, rel.y.roundToInt() + 36))
                    },
                    iconSize = 13.dp,
                    buttonSize = 22.dp,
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
            val bmp = thumbnail
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(6.dp)),
                )
            } else {
                FluentFileBadgeIcon(category = entry.iconCategory, size = 44.dp)
            }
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
