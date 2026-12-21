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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.dnd.SystemDragAndDrop
import io.github.eltancex.ftsfilemanager.settings.DetailsColumnConfig
import io.github.eltancex.ftsfilemanager.settings.DetailsColumnId
import io.github.eltancex.ftsfilemanager.settings.RenderedDetailsTableLayout
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentMenuEntry
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentMenuFlyout
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val DOUBLE_CLICK_WINDOW_MS = 380L
internal const val CUT_ICON_ALPHA = 0.42f
private val RowShape = RoundedCornerShape(FluentTokens.CornerSmall)
private val GridTileShape = RoundedCornerShape(FluentTokens.CornerMedium)
private val ThumbSmallShape = RoundedCornerShape(3.dp)
private val ThumbGridShape = RoundedCornerShape(6.dp)

/** Plain non-snapshot holder so scroll-time layout coordinates never trigger Compose recompositions. */
private class MutableRef<T>(var value: T)

private class RowTextStyles(
    val namePrimary: TextStyle,
    val nameHidden: TextStyle,
    val metaMono: TextStyle,
    val metaCaption: TextStyle,
    val sizeMono: TextStyle,
    val gridNamePrimary: TextStyle,
    val gridNameHidden: TextStyle,
)

private data class HeaderMenuRequest(
    val targetColumn: DetailsColumnId,
    val offset: IntOffset,
)

@Composable
fun FluentFileViewport(
    paneId: PaneId,
    tab: TabState,
    viewMode: ViewLayoutMode,
    isDesktopInteraction: Boolean,
    detailsColumnConfig: DetailsColumnConfig = DetailsColumnConfig.DEFAULT,
    cutPaths: Set<String> = emptySet(),
    onPointerTypeDetected: (Boolean) -> Unit,
    onFocusPane: () -> Unit,
    onSelectSingle: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectRange: (String) -> Unit,
    onMarqueeSelection: (Set<String>) -> Unit,
    onSelectRangeAdditive: (String) -> Unit = onSelectRange,
    onSwipeSelection: (paths: Set<String>, anchorPath: String?, focusedPath: String?) -> Unit = { paths, _, _ ->
        onMarqueeSelection(paths)
    },
    onClearSelection: () -> Unit,
    isRangeSelectMode: Boolean = false,
    onOpenEntry: (FsEntry) -> Unit,
    onRequestContextMenu: (FsEntry, IntOffset) -> Unit,
    onClickSortColumn: (SortField) -> Unit,
    onUpdateDetailsColumnConfig: ((DetailsColumnConfig) -> DetailsColumnConfig) -> Unit = {},
    onOpenColumnChooser: () -> Unit = {},
    onRequestAllFilesPermission: () -> Unit,
    onConnectPrivileged: (AccessBackend) -> Unit = {},
    onStartEntryDrag: ((FsEntry) -> Boolean)? = null,
    onDropOnFolder: ((FsEntry, DragEvent) -> Boolean)? = null,
    onDropOnArchiveFile: ((FsEntry, DragEvent) -> Boolean)? = null,
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)? = null,
    getCachedThumbnail: ((FsEntry, Int) -> ImageBitmap?)? = null,
    onGridColumnsChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val density = LocalDensity.current
    val rowStyles = remember(colors, typography) {
        RowTextStyles(
            namePrimary = typography.body.copy(color = colors.textPrimary),
            nameHidden = typography.body.copy(color = colors.textSecondary),
            metaMono = typography.monoCaption.copy(color = colors.textSecondary),
            metaCaption = typography.caption.copy(color = colors.textSecondary),
            sizeMono = typography.monoCaption.copy(color = colors.textSecondary, textAlign = TextAlign.End),
            gridNamePrimary = typography.caption.copy(color = colors.textPrimary, textAlign = TextAlign.Center),
            gridNameHidden = typography.caption.copy(color = colors.textSecondary, textAlign = TextAlign.Center),
        )
    }

    // Non-snapshot coordinate refs: onPlaced avoids per-frame OnPositionedDispatcher traversals while scrolling!
    val itemCoordsMap = remember(tab.path, viewMode) { HashMap<String, LayoutCoordinates>(64) }
    var marqueeStart by remember { mutableStateOf<Offset?>(null) }
    var marqueeCurrent by remember { mutableStateOf<Offset?>(null) }
    val viewportCoordsRef = remember { MutableRef<LayoutCoordinates?>(null) }
    val marqueeBoxCoordsRef = remember { MutableRef<LayoutCoordinates?>(null) }
    val ctrlHeldRef = remember { MutableRef(false) }
    val shiftHeldRef = remember { MutableRef(false) }

    val latestTab by rememberUpdatedState(tab)
    val latestOnPointerTypeDetected by rememberUpdatedState(onPointerTypeDetected)
    val latestOnFocusPane by rememberUpdatedState(onFocusPane)
    val latestOnMarqueeSelection by rememberUpdatedState(onMarqueeSelection)
    val latestOnSwipeSelection by rememberUpdatedState(onSwipeSelection)
    val latestOnClearSelection by rememberUpdatedState(onClearSelection)
    val latestIsRangeSelectMode by rememberUpdatedState(isRangeSelectMode)
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val checkboxGutterPx = with(density) { 48.dp.toPx() }
    val gridPadPx = with(density) { 12.dp.toPx() }
    val gridCheckboxHotspotPx = with(density) { 44.dp.toPx() }
    val edgeZonePx = with(density) { 56.dp.toPx() }
    val maxAutoScrollStepPx = with(density) { 18.dp.toPx() }

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val tableHScrollState = rememberScrollState()
    var liveColumnConfig by remember { mutableStateOf(detailsColumnConfig.normalized()) }
    var headerMenuRequest by remember { mutableStateOf<HeaderMenuRequest?>(null) }

    LaunchedEffect(detailsColumnConfig) {
        liveColumnConfig = detailsColumnConfig.normalized()
    }

    LaunchedEffect(tab.focusedEntryPath, tab.path, viewMode) {
        val focusedPath = tab.focusedEntryPath ?: return@LaunchedEffect
        val idx = tab.entries.indexOfFirst { it.path == focusedPath }
        if (idx < 0) return@LaunchedEffect
        if (viewMode == ViewLayoutMode.GRID) {
            val visible = gridState.layoutInfo.visibleItemsInfo
            val first = visible.firstOrNull()?.index ?: 0
            val last = visible.lastOrNull()?.index ?: 0
            if (visible.isEmpty() || idx < first || idx > last) {
                gridState.scrollToItem(idx)
            }
        } else {
            val visible = listState.layoutInfo.visibleItemsInfo
            val first = visible.firstOrNull()?.index ?: 0
            val last = visible.lastOrNull()?.index ?: 0
            if (visible.isEmpty() || idx < first || idx > last) {
                listState.scrollToItem(idx)
            }
        }
    }

    // Manual double-click window so first click selects at 0ms (never waits for Compose doubleTapTimeout!)
    var lastClickedPath by remember(tab.path) { mutableStateOf<String?>(null) }
    var lastClickUptimeMs by remember(tab.path) { mutableLongStateOf(0L) }

    fun handlePrimaryClick(entry: FsEntry) {
        onFocusPane()
        when {
            ctrlHeldRef.value -> {
                lastClickedPath = null
                onToggleSelect(entry.path)
            }
            shiftHeldRef.value -> {
                lastClickedPath = null
                onSelectRange(entry.path)
            }
            isRangeSelectMode && tab.selectedPaths.isNotEmpty() -> {
                lastClickedPath = null
                onSelectRangeAdditive(entry.path)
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
            .onPlaced { coords ->
                viewportCoordsRef.value = coords
            }
            .pointerInput(paneId) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press || event.type == PointerEventType.Enter) {
                            ctrlHeldRef.value = event.keyboardModifiers.isCtrlPressed
                            shiftHeldRef.value = event.keyboardModifiers.isShiftPressed
                            val pType = event.changes.firstOrNull()?.type
                            if (pType != null) {
                                PointerInputGuards.maybeRecordTrackpadTelemetry(pType, event)
                                if (pType == PointerType.Mouse || pType == PointerType.Stylus) {
                                    onPointerTypeDetected(true)
                                } else if (PointerInputGuards.shouldSwitchToTouchInteraction(pType, event)) {
                                    onPointerTypeDetected(false)
                                }
                            }
                        }
                    }
                }
            },
    ) {
        val viewportWidth = maxWidth
        val estimatedGridCols = ((viewportWidth.value - 24f + 8f) / (128f + 8f)).toInt().coerceAtLeast(1)
        LaunchedEffect(estimatedGridCols) {
            onGridColumnsChanged(estimatedGridCols)
        }
        val isCompactView = viewMode == ViewLayoutMode.COMPACT
        val tableLayout = remember(liveColumnConfig, viewportWidth.value, isCompactView) {
            liveColumnConfig.resolveTableLayout(
                viewportWidthDp = viewportWidth.value,
                compactMode = isCompactView,
            )
        }
        LaunchedEffect(tableLayout.needsHorizontalScroll) {
            if (!tableLayout.needsHorizontalScroll && tableHScrollState.value != 0) {
                tableHScrollState.scrollTo(0)
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            if (tab.requiresAllFilesPermission) {
                PermissionGuidanceStrip(
                    onGrantClick = onRequestAllFilesPermission,
                )
                FluentHorizontalDivider()
            }

            if (viewMode != ViewLayoutMode.GRID) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(tableHScrollState, enabled = tableLayout.needsHorizontalScroll),
                    ) {
                        DetailsHeaderRow(
                            sortField = tab.sortField,
                            sortDirection = tab.sortDirection,
                            tableLayout = tableLayout,
                            allSelected = tab.entries.isNotEmpty() && tab.selectedPaths.size == tab.entries.size,
                            viewportCoordsRef = viewportCoordsRef,
                            onToggleAll = {
                                if (tab.selectedPaths.size == tab.entries.size) onClearSelection()
                                else onMarqueeSelection(tab.entries.mapTo(LinkedHashSet()) { it.path })
                            },
                            onClickSort = onClickSortColumn,
                            onResizeColumnLive = { col, startWidthDp, deltaDp ->
                                liveColumnConfig = liveColumnConfig.resizeColumn(col, startWidthDp + deltaDp)
                            },
                            onResizeColumnFinished = {
                                val finalConfig = liveColumnConfig
                                onUpdateDetailsColumnConfig { finalConfig }
                            },
                            onDoubleTapAutoFitColumn = { col ->
                                val fitted = liveColumnConfig.autoFitColumn(col, tab.entries)
                                liveColumnConfig = fitted
                                onUpdateDetailsColumnConfig { fitted }
                            },
                            onOpenHeaderMenu = { col, offset ->
                                headerMenuRequest = HeaderMenuRequest(col, offset)
                            },
                            modifier = Modifier.width(tableLayout.tableWidthDp.dp),
                        )
                    }
                    // Always-reachable Win11 column customization button at header far right
                    if (!isCompactView) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .height(34.dp)
                                .width(34.dp)
                                .background(colors.layerSubChrome),
                            contentAlignment = Alignment.Center,
                        ) {
                            FluentIconButton(
                                icon = FluentIcon.MoreHorizontal,
                                contentDescription = "自定义列头",
                                iconSize = 14.dp,
                                buttonSize = 26.dp,
                                onClick = {
                                    val menuX = with(density) { (viewportWidth - 240.dp).toPx().roundToInt().coerceAtLeast(8) }
                                    val menuY = with(density) { 36.dp.toPx().roundToInt() }
                                    headerMenuRequest = HeaderMenuRequest(
                                        targetColumn = DetailsColumnId.NAME,
                                        offset = IntOffset(menuX, menuY),
                                    )
                                },
                                modifier = Modifier.testTag("details_header_columns_btn"),
                            )
                        }
                    }

                    val hdrMenu = headerMenuRequest
                    if (hdrMenu != null) {
                        FluentMenuFlyout(
                            expanded = true,
                            onDismissRequest = { headerMenuRequest = null },
                            offset = hdrMenu.offset,
                            minWidth = 236.dp,
                            entries = buildList {
                                add(
                                    FluentMenuEntry(
                                        id = "header_autofit_col",
                                        label = "将列调整为合适的大小 (S)",
                                        onClick = {
                                            val fitted = liveColumnConfig.autoFitColumn(hdrMenu.targetColumn, tab.entries)
                                            liveColumnConfig = fitted
                                            onUpdateDetailsColumnConfig { fitted }
                                        },
                                    ),
                                )
                                add(
                                    FluentMenuEntry(
                                        id = "header_autofit_all",
                                        label = "将所有列调整为合适的大小 (A)",
                                        onClick = {
                                            val fitted = liveColumnConfig.autoFitAllVisible(tab.entries)
                                            liveColumnConfig = fitted
                                            onUpdateDetailsColumnConfig { fitted }
                                        },
                                    ),
                                )
                                add(FluentMenuEntry.divider("header_cols_div1"))
                                liveColumnConfig.columnOrder.forEach { col ->
                                    add(
                                        FluentMenuEntry(
                                            id = "header_col_${col.key}",
                                            label = col.label,
                                            checked = liveColumnConfig.isVisible(col),
                                            enabled = !col.isLocked,
                                            onClick = {
                                                val toggled = liveColumnConfig.toggleColumn(col)
                                                liveColumnConfig = toggled
                                                onUpdateDetailsColumnConfig { toggled }
                                            },
                                        ),
                                    )
                                }
                                add(FluentMenuEntry.divider("header_cols_div2"))
                                add(
                                    FluentMenuEntry(
                                        id = "header_more_columns",
                                        label = "其他 (M)...",
                                        onClick = onOpenColumnChooser,
                                    ),
                                )
                            },
                        )
                    }
                }
                FluentHorizontalDivider()
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("viewport_marquee_surface")
                    .onPlaced { coords -> marqueeBoxCoordsRef.value = coords }
                    // Unified blank-area mouse marquee & click handler:
                    // - Intercepts Mouse/Stylus primary drag on blank space in Initial pass so LazyColumn/Grid
                    //   cannot steal vertical mouse drag as touch scroll (mouse wheel still scrolls normally!).
                    // - Leaves Touch gestures completely uncontested for smooth touch fling scrolling.
                    // - Leaves presses directly on file rows/tiles untouched for row click & Win11 drag-out.
                    .pointerInput(tab.path, viewMode) {
                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial,
                            )
                            val isMouseOrStylus = down.type == PointerType.Mouse || down.type == PointerType.Stylus
                            if (!isMouseOrStylus) {
                                // Real touch checkbox-gutter swipe-to-select (with smooth edge auto-scroll).
                                // Leaves content-area touch scrolling and trackpad synthetic swipes 100% uncontested.
                                val isRealTouch = PointerInputGuards.shouldSwitchToTouchInteraction(down.type, currentEvent)
                                val startPos = down.position
                                val swipeStartIdx = if (isRealTouch && latestTab.entries.isNotEmpty()) {
                                    if (viewMode == ViewLayoutMode.GRID) {
                                        if (latestTab.selectedPaths.isNotEmpty()) {
                                            findGridCheckboxHitIndex(
                                                gridState = gridState,
                                                pointerX = startPos.x,
                                                pointerY = startPos.y,
                                                horizontalPadPx = gridPadPx,
                                                hotspotSizePx = gridCheckboxHotspotPx,
                                            )
                                        } else {
                                            -1
                                        }
                                    } else {
                                        if (TouchMultiSelectLogic.isInCheckboxSwipeZone(
                                                xInViewportPx = startPos.x,
                                                horizontalScrollPx = tableHScrollState.value,
                                                checkboxGutterWidthPx = checkboxGutterPx,
                                            )
                                        ) {
                                            findListItemIndexAtY(listState, startPos.y)
                                        } else {
                                            -1
                                        }
                                    }
                                } else {
                                    -1
                                }

                                if (swipeStartIdx in latestTab.entries.indices) {
                                    val swipeSlopPx = (viewConfiguration.touchSlop * 0.55f).coerceAtLeast(8f)
                                    var swipeActive = false
                                    var baseSelection: Set<String> = emptySet()
                                    var targetSelected = true
                                    var lastAppliedIdx = -1
                                    var curPointerX = startPos.x
                                    var curPointerY = startPos.y
                                    var autoScrollJob: Job? = null

                                    fun applySwipeToIndex(curIdx: Int) {
                                        val entriesNow = latestTab.entries
                                        if (curIdx !in entriesNow.indices || swipeStartIdx !in entriesNow.indices) return
                                        if (curIdx == lastAppliedIdx) return
                                        lastAppliedIdx = curIdx
                                        val nextSel = TouchMultiSelectLogic.computeSwipeSelection(
                                            entries = entriesNow,
                                            baseSelection = baseSelection,
                                            startIndex = swipeStartIdx,
                                            currentIndex = curIdx,
                                            targetSelected = targetSelected,
                                        )
                                        latestOnSwipeSelection(
                                            nextSel,
                                            entriesNow[swipeStartIdx].path,
                                            entriesNow[curIdx].path,
                                        )
                                    }

                                    try {
                                        while (true) {
                                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!ch.pressed) {
                                                if (swipeActive) {
                                                    ch.consume()
                                                }
                                                break
                                            }
                                            val pos = ch.position
                                            curPointerX = pos.x
                                            curPointerY = pos.y
                                            if (!swipeActive) {
                                                val dx = pos.x - startPos.x
                                                val dy = pos.y - startPos.y
                                                if (viewMode != ViewLayoutMode.GRID &&
                                                    abs(dx) >= swipeSlopPx &&
                                                    abs(dx) > abs(dy) * 1.4f
                                                ) {
                                                    // Deliberate horizontal drag: yield to horizontal table scroll
                                                    break
                                                }
                                                val triggered = if (viewMode == ViewLayoutMode.GRID) {
                                                    dx * dx + dy * dy >= swipeSlopPx * swipeSlopPx
                                                } else {
                                                    abs(dy) >= swipeSlopPx && abs(dy) >= abs(dx) * 0.75f
                                                }
                                                if (triggered) {
                                                    val entriesNow = latestTab.entries
                                                    if (swipeStartIdx !in entriesNow.indices) break
                                                    swipeActive = true
                                                    baseSelection = latestTab.selectedPaths
                                                    targetSelected = entriesNow[swipeStartIdx].path !in baseSelection
                                                    latestOnFocusPane()
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    ch.consume()
                                                    val hitNow = if (viewMode == ViewLayoutMode.GRID) {
                                                        findGridItemIndexAt(gridState, curPointerX, curPointerY, gridPadPx)
                                                    } else {
                                                        findListItemIndexAtY(listState, curPointerY)
                                                    }
                                                    applySwipeToIndex(if (hitNow >= 0) hitNow else swipeStartIdx)
                                                    autoScrollJob = coroutineScope.launch {
                                                        while (isActive) {
                                                            val vpHeight = marqueeBoxCoordsRef.value
                                                                ?.takeIf { it.isAttached }
                                                                ?.size?.height?.toFloat()
                                                                ?: 0f
                                                            val delta = TouchMultiSelectLogic.computeEdgeAutoScrollDeltaPx(
                                                                pointerY = curPointerY,
                                                                viewportHeightPx = vpHeight,
                                                                edgeZonePx = edgeZonePx,
                                                                maxStepPx = maxAutoScrollStepPx,
                                                            )
                                                            if (abs(delta) > 0.5f) {
                                                                if (viewMode == ViewLayoutMode.GRID) {
                                                                    gridState.scrollBy(delta)
                                                                    val idx = findGridItemIndexAt(
                                                                        gridState,
                                                                        curPointerX,
                                                                        curPointerY,
                                                                        gridPadPx,
                                                                    )
                                                                    if (idx >= 0) applySwipeToIndex(idx)
                                                                } else {
                                                                    listState.scrollBy(delta)
                                                                    val idx = findListItemIndexAtY(listState, curPointerY)
                                                                    if (idx >= 0) applySwipeToIndex(idx)
                                                                }
                                                            }
                                                            delay(16L)
                                                        }
                                                    }
                                                }
                                            } else {
                                                ch.consume()
                                                val hitIdx = if (viewMode == ViewLayoutMode.GRID) {
                                                    findGridItemIndexAt(gridState, curPointerX, curPointerY, gridPadPx)
                                                } else {
                                                    findListItemIndexAtY(listState, curPointerY)
                                                }
                                                if (hitIdx >= 0) {
                                                    applySwipeToIndex(hitIdx)
                                                }
                                            }
                                        }
                                    } finally {
                                        autoScrollJob?.cancel()
                                    }
                                    return@awaitEachGesture
                                }

                                // Touch or synthetic trackpad finger swipe outside checkbox gutter:
                                // never steal scroll; only clear selection on stationary blank tap.
                                val finalEvent = awaitPointerEvent(PointerEventPass.Final)
                                val downChange = finalEvent.changes.firstOrNull { it.id == down.id }
                                if (downChange == null || downChange.isConsumed) return@awaitEachGesture
                                var moved = false
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Final)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (abs(ch.position.x - startPos.x) > 10f || abs(ch.position.y - startPos.y) > 10f) {
                                        moved = true
                                    }
                                    if (!ch.pressed) {
                                        if (!moved && !ch.isConsumed) {
                                            latestOnFocusPane()
                                            latestOnClearSelection()
                                        }
                                        break
                                    }
                                }
                                return@awaitEachGesture
                            }

                            latestOnPointerTypeDetected(true)
                            // Guard (Issue #4): require real primary mouse button (or stylus nib) and never
                            // hijack unpressed touchpad two-finger scroll gestures in the Initial pass!
                            if (!PointerInputGuards.shouldStartMouseOrStylusPrimaryDrag(down.type, currentEvent)) {
                                return@awaitEachGesture
                            }
                            if (latestTab.entries.isEmpty()) return@awaitEachGesture

                            val boxCoords = marqueeBoxCoordsRef.value?.takeIf { it.isAttached } ?: return@awaitEachGesture
                            val startPos = down.position

                            // Check if press landed directly on an existing file row/tile; if so, let row own it.
                            var hitEntry = false
                            for (coords in itemCoordsMap.values) {
                                if (coords.isAttached) {
                                    val itemRect = runCatching {
                                        boxCoords.localBoundingBoxOf(coords, clipBounds = true)
                                    }.getOrNull()
                                    if (itemRect != null && itemRect.contains(startPos)) {
                                        hitEntry = true
                                        break
                                    }
                                }
                            }
                            if (hitEntry) return@awaitEachGesture

                            val additiveSelection = currentEvent.keyboardModifiers.isCtrlPressed || ctrlHeldRef.value
                            val baseSelection = if (additiveSelection) latestTab.selectedPaths else emptySet()
                            var dragging = false

                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (!dragging && !additiveSelection) {
                                        latestOnFocusPane()
                                        latestOnClearSelection()
                                    }
                                    break
                                }
                                val pos = change.position
                                if (!dragging && (abs(pos.x - startPos.x) > 6f || abs(pos.y - startPos.y) > 6f)) {
                                    dragging = true
                                    latestOnFocusPane()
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
                                    val activeBox = marqueeBoxCoordsRef.value?.takeIf { it.isAttached } ?: boxCoords
                                    val validPaths = latestTab.entries.mapTo(HashSet(latestTab.entries.size)) { it.path }
                                    val hits = LinkedHashSet<String>(baseSelection)
                                    for ((path, coords) in itemCoordsMap) {
                                        if (path in validPaths && coords.isAttached) {
                                            val itemRect = runCatching {
                                                activeBox.localBoundingBoxOf(coords, clipBounds = false)
                                            }.getOrNull()
                                            if (itemRect != null && itemRect.overlaps(rect)) {
                                                hits.add(path)
                                            }
                                        }
                                    }
                                    latestOnMarqueeSelection(hits)
                                }
                            }
                            marqueeStart = null
                            marqueeCurrent = null
                        }
                    },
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
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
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
                                    if (tab.allowsRootFallback && reqPriv == AccessBackend.SHIZUKU) {
                                        FluentButton(
                                            label = "显式连接 Root (libsu)",
                                            leadingIcon = FluentIcon.Shield,
                                            variant = FluentButtonVariant.STANDARD,
                                            onClick = { onConnectPrivileged(AccessBackend.ROOT) },
                                            modifier = Modifier.testTag("connect_priv_root_fallback_btn"),
                                        )
                                    }
                                }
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
                            state = gridState,
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                top = 12.dp,
                                end = 12.dp,
                                bottom = if (tab.selectedPaths.isNotEmpty()) 64.dp else 12.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .trackpadUnpressedMouseScroll(gridState),
                        ) {
                            items(
                                items = tab.entries,
                                key = { it.path },
                                contentType = { if (it.isDirectory) 0 else 1 },
                            ) { entry ->
                                FileGridTile(
                                    entry = entry,
                                    selected = entry.path in tab.selectedPaths,
                                    focused = entry.path == tab.focusedEntryPath,
                                    isCut = entry.path in cutPaths,
                                    anySelected = tab.selectedPaths.isNotEmpty(),
                                    isDesktopInteraction = isDesktopInteraction,
                                    rowStyles = rowStyles,
                                    loadThumbnail = loadThumbnail,
                                    getCachedThumbnail = getCachedThumbnail,
                                    itemCoordsMap = itemCoordsMap,
                                    onClick = { handlePrimaryClick(entry) },
                                    onStartDrag = {
                                        onFocusPane()
                                        onStartEntryDrag?.invoke(entry) ?: false
                                    },
                                    onDropOnFolder = when {
                                        entry.isDirectory && onDropOnFolder != null ->
                                            { dragEvent -> onDropOnFolder(entry, dragEvent) }
                                        !entry.isDirectory &&
                                            entry.name.endsWith(".zip", ignoreCase = true) &&
                                            onDropOnArchiveFile != null ->
                                            { dragEvent -> onDropOnArchiveFile(entry, dragEvent) }
                                        else -> null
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
                                        if (latestIsRangeSelectMode && latestTab.selectedPaths.isNotEmpty()) {
                                            onSelectRangeAdditive(entry.path)
                                        } else {
                                            onToggleSelect(entry.path)
                                        }
                                    },
                                    viewportCoordsRef = viewportCoordsRef,
                                )
                            }
                        }
                    }
                    else -> {
                        val rowHeight = if (viewMode == ViewLayoutMode.COMPACT) 32.dp else 40.dp
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(tableHScrollState, enabled = tableLayout.needsHorizontalScroll),
                        ) {
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(
                                    start = 6.dp,
                                    top = 4.dp,
                                    end = 6.dp,
                                    bottom = if (tab.selectedPaths.isNotEmpty()) 60.dp else 4.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier
                                    .width(tableLayout.tableWidthDp.dp)
                                    .fillMaxHeight()
                                    .trackpadUnpressedMouseScroll(listState),
                            ) {
                                items(
                                    items = tab.entries,
                                    key = { it.path },
                                    contentType = { if (it.isDirectory) 0 else 1 },
                                ) { entry ->
                                    FileDetailsRow(
                                        entry = entry,
                                        rowHeight = rowHeight,
                                        selected = entry.path in tab.selectedPaths,
                                        focused = entry.path == tab.focusedEntryPath,
                                        isCut = entry.path in cutPaths,
                                        anySelected = tab.selectedPaths.isNotEmpty(),
                                        isDesktopInteraction = isDesktopInteraction,
                                        tableLayout = tableLayout,
                                        rowStyles = rowStyles,
                                        viewportCoordsRef = viewportCoordsRef,
                                        itemCoordsMap = itemCoordsMap,
                                        loadThumbnail = loadThumbnail,
                                        getCachedThumbnail = getCachedThumbnail,
                                        onClick = { handlePrimaryClick(entry) },
                                        onStartDrag = {
                                            onFocusPane()
                                            onStartEntryDrag?.invoke(entry) ?: false
                                        },
                                        onDropOnFolder = when {
                                            entry.isDirectory && onDropOnFolder != null ->
                                                { dragEvent -> onDropOnFolder(entry, dragEvent) }
                                            !entry.isDirectory &&
                                                entry.name.endsWith(".zip", ignoreCase = true) &&
                                                onDropOnArchiveFile != null ->
                                                { dragEvent -> onDropOnArchiveFile(entry, dragEvent) }
                                            else -> null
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
                                            if (latestIsRangeSelectMode && latestTab.selectedPaths.isNotEmpty()) {
                                                onSelectRangeAdditive(entry.path)
                                            } else {
                                                onToggleSelect(entry.path)
                                            }
                                        },
                                    )
                                }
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
    tableLayout: RenderedDetailsTableLayout,
    allSelected: Boolean,
    viewportCoordsRef: MutableRef<LayoutCoordinates?>,
    onToggleAll: () -> Unit,
    onClickSort: (SortField) -> Unit,
    onResizeColumnLive: (DetailsColumnId, startWidthDp: Float, totalDeltaDp: Float) -> Unit,
    onResizeColumnFinished: () -> Unit,
    onDoubleTapAutoFitColumn: (DetailsColumnId) -> Unit,
    onOpenHeaderMenu: (DetailsColumnId, IntOffset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    Row(
        modifier = modifier
            .height(34.dp)
            .background(colors.layerSubChrome)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(DetailsColumnConfig.CHECKBOX_COL_DP.dp), contentAlignment = Alignment.Center) {
            FluentCheckbox(
                checked = allSelected,
                onToggle = onToggleAll,
                contentDescription = "全选",
            )
        }
        tableLayout.visibleColumns.forEach { col ->
            val colWidthDp = tableLayout.columnWidthsDp[col] ?: col.defaultWidthDp
            val colSort = col.sortField
            SortableColumnHeader(
                column = col,
                active = colSort != null && sortField == colSort,
                direction = sortDirection,
                viewportCoordsRef = viewportCoordsRef,
                onClick = { if (colSort != null) onClickSort(colSort) },
                onRequestHeaderMenu = { off -> onOpenHeaderMenu(col, off) },
                modifier = Modifier
                    .width(colWidthDp.dp)
                    .testTag("details_col_header_${col.key}"),
            )
            ColumnResizeGrip(
                column = col,
                currentWidthDp = colWidthDp,
                onDragDeltaFromStartDp = { startW, deltaDp -> onResizeColumnLive(col, startW, deltaDp) },
                onDragFinished = onResizeColumnFinished,
                onDoubleTapAutoFit = { onDoubleTapAutoFitColumn(col) },
                modifier = Modifier.testTag("details_col_grip_${col.key}"),
            )
        }
        Spacer(modifier = Modifier.width(DetailsColumnConfig.ACTION_MENU_COL_DP.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SortableColumnHeader(
    column: DetailsColumnId,
    active: Boolean,
    direction: SortDirection,
    viewportCoordsRef: MutableRef<LayoutCoordinates?>,
    onClick: () -> Unit,
    onRequestHeaderMenu: (IntOffset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val haptic = LocalHapticFeedback.current
    val interaction = remember(column) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val headerCoordsRef = remember(column) { MutableRef<LayoutCoordinates?>(null) }
    val latestOnRequestMenu by rememberUpdatedState(onRequestHeaderMenu)

    fun relativeOffsetOf(localOffset: Offset): IntOffset {
        val c = headerCoordsRef.value?.takeIf { it.isAttached } ?: return IntOffset(16, 36)
        val vp = viewportCoordsRef.value?.takeIf { it.isAttached }
        val base = if (vp != null) c.positionInRoot() - vp.positionInRoot() else c.positionInRoot()
        return IntOffset(
            x = (base.x + localOffset.x).roundToInt().coerceAtLeast(8),
            y = (base.y + localOffset.y).roundToInt().coerceAtLeast(32),
        )
    }

    Row(
        modifier = modifier
            .fillMaxHeight()
            .onPlaced { coords -> headerCoordsRef.value = coords }
            .clip(RoundedCornerShape(FluentTokens.CornerSmall))
            .background(if (hovered) colors.subtleHover else Color.Transparent)
            .hoverable(interaction)
            .pointerInput(column) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (currentEvent.buttons.isSecondaryPressed) {
                        down.consume()
                        latestOnRequestMenu(relativeOffsetOf(down.position))
                    }
                }
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    latestOnRequestMenu(relativeOffsetOf(Offset(12f, 34f)))
                },
            )
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (column.alignEnd) Arrangement.End else Arrangement.Start,
    ) {
        BasicText(
            text = if (active) {
                val arrow = if (direction == SortDirection.ASC) " ▴" else " ▾"
                "${column.label}$arrow"
            } else {
                column.label
            },
            style = (if (active) typography.captionStrong else typography.caption)
                .copy(color = if (active) colors.textPrimary else colors.textSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ColumnResizeGrip(
    column: DetailsColumnId,
    currentWidthDp: Float,
    onDragDeltaFromStartDp: (startWidthDp: Float, totalDeltaDp: Float) -> Unit,
    onDragFinished: () -> Unit,
    onDoubleTapAutoFit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val density = LocalDensity.current
    val interaction = remember(column) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember(column) { mutableStateOf(false) }
    val gripCoordsRef = remember(column) { MutableRef<LayoutCoordinates?>(null) }

    val latestWidthDp by rememberUpdatedState(currentWidthDp)
    val latestOnDrag by rememberUpdatedState(onDragDeltaFromStartDp)
    val latestOnFinished by rememberUpdatedState(onDragFinished)
    val latestOnDoubleTap by rememberUpdatedState(onDoubleTapAutoFit)

    Box(
        modifier = modifier
            .width(DetailsColumnConfig.RESIZE_GRIP_DP.dp)
            .fillMaxHeight()
            .onPlaced { coords -> gripCoordsRef.value = coords }
            .hoverable(interaction)
            .pointerInput(column) {
                detectTapGestures(
                    onDoubleTap = { latestOnDoubleTap() },
                )
            }
            .pointerInput(column, density) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startOriginX = gripCoordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.x ?: 0f
                    val startRootX = startOriginX + down.position.x
                    val startWidth = latestWidthDp
                    val slopPx = (viewConfiguration.touchSlop * 0.4f).coerceAtLeast(4f)
                    var started = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (started) {
                                dragging = false
                                latestOnFinished()
                            }
                            break
                        }
                        val curOriginX = gripCoordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.x ?: startOriginX
                        val curRootX = curOriginX + change.position.x
                        val totalDeltaPx = curRootX - startRootX
                        if (!started && abs(totalDeltaPx) >= slopPx) {
                            started = true
                            dragging = true
                        }
                        if (started) {
                            change.consume()
                            latestOnDrag(startWidth, totalDeltaPx / density.density)
                        }
                    }
                    if (dragging) {
                        dragging = false
                        latestOnFinished()
                    }
                }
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
    focused: Boolean,
    isCut: Boolean,
    anySelected: Boolean,
    isDesktopInteraction: Boolean,
    tableLayout: RenderedDetailsTableLayout,
    rowStyles: RowTextStyles,
    viewportCoordsRef: MutableRef<LayoutCoordinates?>,
    itemCoordsMap: HashMap<String, LayoutCoordinates>,
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)?,
    getCachedThumbnail: ((FsEntry, Int) -> ImageBitmap?)?,
    onClick: () -> Unit,
    onStartDrag: () -> Boolean,
    onDropOnFolder: ((DragEvent) -> Boolean)?,
    onLongClickFallback: (IntOffset) -> Unit,
    onRightClick: (IntOffset) -> Unit,
    onToggleCheckbox: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val haptic = LocalHapticFeedback.current
    // Avoid allocating InteractionSource + hover coroutines for every single row in touch mode!
    val interaction = if (isDesktopInteraction) remember(entry.path) { MutableInteractionSource() } else null
    val hovered = if (interaction != null) interaction.collectIsHoveredAsState().value else false
    val rowCoordsRef = remember(entry.path) { MutableRef<LayoutCoordinates?>(null) }
    val menuCoordsRef = remember(entry.path) { MutableRef<LayoutCoordinates?>(null) }
    var isDropHovered by remember(entry.path) { mutableStateOf(false) }
    val density = LocalDensity.current
    val mouseDragSlopPx = with(density) { 10.dp.toPx() }
    val latestDropOnFolder by rememberUpdatedState(onDropOnFolder)
    val latestStartDrag by rememberUpdatedState(onStartDrag)
    val latestRightClick by rememberUpdatedState(onRightClick)

    fun relativeOffsetOf(coords: LayoutCoordinates?): Offset {
        val c = coords?.takeIf { it.isAttached } ?: return Offset.Zero
        val vp = viewportCoordsRef.value?.takeIf { it.isAttached }
        return if (vp != null) c.positionInRoot() - vp.positionInRoot() else c.positionInRoot()
    }

    val canDropOnFolder = onDropOnFolder != null
    val folderDropTarget = remember(entry.path, canDropOnFolder) {
        if (!canDropOnFolder) {
            null
        } else {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) {
                    val archiveDrag = SystemDragAndDrop.peekArchiveDragPayload(event)
                    if (archiveDrag != null) {
                        isDropHovered = entry.isDirectory
                        return
                    }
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
                    return latestDropOnFolder?.invoke(event.toAndroidDragEvent()) ?: false
                }
            }
        }
    }

    var thumbnail by remember(entry.path, entry.modifiedEpochMs) {
        mutableStateOf(getCachedThumbnail?.invoke(entry, 64))
    }
    if (thumbnail == null && loadThumbnail != null && entry.supportsThumbnail) {
        LaunchedEffect(entry.path, entry.modifiedEpochMs) {
            // Brief debounce so items flung rapidly past the viewport cancel before decoding
            delay(45L)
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
    val showCheckbox = selected || hovered || anySelected || !isDesktopInteraction

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .testTag("entry_row_${entry.name}")
            .onPlaced { coords ->
                rowCoordsRef.value = coords
                itemCoordsMap[entry.path] = coords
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
            .clip(RowShape)
            .background(rowBg)
            .then(
                when {
                    isDropHovered -> Modifier.border(1.5.dp, colors.accent, RowShape)
                    focused -> Modifier.border(1.2.dp, colors.accent.copy(alpha = 0.75f), RowShape)
                    selected -> Modifier.border(FluentTokens.StrokeWidth, colors.accent.copy(alpha = 0.35f), RowShape)
                    else -> Modifier
                },
            )
            .then(
                if (interaction != null) Modifier.hoverable(interaction) else Modifier,
            )
            // Attach mouse right-click / direct-drag pointerInput ONLY in desktop pointer mode
            // so touch scrolling spawns 0 SuspendingPointerInput coroutines per row!
            .then(
                if (isDesktopInteraction) {
                    Modifier.pointerInput(entry.path, mouseDragSlopPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (currentEvent.buttons.isSecondaryPressed) {
                                val global = relativeOffsetOf(rowCoordsRef.value) + down.position
                                latestRightClick(IntOffset(global.x.roundToInt(), global.y.roundToInt()))
                                return@awaitEachGesture
                            }
                            if (!PointerInputGuards.shouldStartMouseOrStylusPrimaryDrag(down.type, currentEvent)) {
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
                                    latestStartDrag()
                                    break
                                }
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            // onDoubleClick MUST stay null so single-click selection/open has 0ms latency!
            // Touch long-press initiates native Android system Drag & Drop (use ⋮ button for context menu).
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (!latestStartDrag()) {
                        val rel = relativeOffsetOf(rowCoordsRef.value)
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
                    interactionSource = null,
                    indication = null,
                    onClick = onToggleCheckbox,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (showCheckbox) {
                FluentCheckbox(
                    checked = selected,
                    onToggle = null,
                    contentDescription = "勾选 ${entry.name}",
                )
            }
        }

        // Dynamic columns in exact user-configured order and width (pixel-aligned with DetailsHeaderRow)
        tableLayout.visibleColumns.forEach { col ->
            val colWidthDp = tableLayout.columnWidthsDp[col] ?: col.defaultWidthDp
            if (col == DetailsColumnId.NAME) {
                Row(
                    modifier = Modifier
                        .width(colWidthDp.dp)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val bmp = thumbnail
                    val cutIconModifier = if (isCut) {
                        Modifier
                            .testTag("entry_icon_${entry.name}")
                            .semantics { stateDescription = "已剪切" }
                            .graphicsLayer { alpha = CUT_ICON_ALPHA }
                    } else {
                        Modifier.testTag("entry_icon_${entry.name}")
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = cutIconModifier
                                .size(20.dp)
                                .clip(ThumbSmallShape),
                        )
                    } else {
                        FluentFileBadgeIcon(
                            category = entry.iconCategory,
                            size = 19.dp,
                            modifier = cutIconModifier,
                        )
                    }
                    BasicText(
                        text = DetailsColumnConfig.formatCellText(DetailsColumnId.NAME, entry),
                        style = if (entry.isHidden) rowStyles.nameHidden else rowStyles.namePrimary,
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
            } else {
                val cellStyle = when {
                    col.alignEnd -> rowStyles.sizeMono
                    col.isMonospace -> rowStyles.metaMono
                    else -> rowStyles.metaCaption
                }
                BasicText(
                    text = DetailsColumnConfig.formatCellText(col, entry),
                    style = cellStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .width(colWidthDp.dp)
                        .padding(horizontal = 6.dp),
                )
            }
            Spacer(modifier = Modifier.width(DetailsColumnConfig.RESIZE_GRIP_DP.dp))
        }
        Box(
            modifier = Modifier
                .width(DetailsColumnConfig.ACTION_MENU_COL_DP.dp)
                .onPlaced { coords -> menuCoordsRef.value = coords },
            contentAlignment = Alignment.Center,
        ) {
            if (!isDesktopInteraction || hovered || selected) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .testTag("entry_menu_${entry.name}")
                        .semantics { contentDescription = "菜单 ${entry.name}" }
                        .clip(RowShape)
                        .clickable(
                            interactionSource = null,
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                val menuWidthPx = with(density) { 220.dp.toPx() }
                                val rel = relativeOffsetOf(menuCoordsRef.value)
                                val targetX = (rel.x - menuWidthPx + with(density) { 28.dp.toPx() }).coerceAtLeast(8f)
                                val targetY = rel.y + with(density) { 30.dp.toPx() }
                                onRightClick(IntOffset(targetX.roundToInt(), targetY.roundToInt()))
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    FluentGlyph(
                        icon = FluentIcon.MoreVertical,
                        tint = colors.textPrimary,
                        size = 14.dp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridTile(
    entry: FsEntry,
    selected: Boolean,
    focused: Boolean,
    isCut: Boolean,
    anySelected: Boolean,
    isDesktopInteraction: Boolean,
    rowStyles: RowTextStyles,
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)?,
    getCachedThumbnail: ((FsEntry, Int) -> ImageBitmap?)?,
    viewportCoordsRef: MutableRef<LayoutCoordinates?>,
    itemCoordsMap: HashMap<String, LayoutCoordinates>,
    onClick: () -> Unit,
    onStartDrag: () -> Boolean,
    onDropOnFolder: ((DragEvent) -> Boolean)?,
    onLongClickFallback: (IntOffset) -> Unit,
    onRightClick: (IntOffset) -> Unit,
    onToggleCheckbox: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val mouseDragSlopPx = with(density) { 10.dp.toPx() }
    val interaction = if (isDesktopInteraction) remember(entry.path) { MutableInteractionSource() } else null
    val hovered = if (interaction != null) interaction.collectIsHoveredAsState().value else false
    val tileCoordsRef = remember(entry.path) { MutableRef<LayoutCoordinates?>(null) }
    var isDropHovered by remember(entry.path) { mutableStateOf(false) }
    val latestDropOnFolder by rememberUpdatedState(onDropOnFolder)
    val latestStartDrag by rememberUpdatedState(onStartDrag)
    val latestRightClick by rememberUpdatedState(onRightClick)

    fun relativeTileOffset(): Offset {
        val c = tileCoordsRef.value?.takeIf { it.isAttached } ?: return Offset.Zero
        val vp = viewportCoordsRef.value?.takeIf { it.isAttached }
        return if (vp != null) c.positionInRoot() - vp.positionInRoot() else c.positionInRoot()
    }

    val canDropOnFolder = onDropOnFolder != null
    val folderDropTarget = remember(entry.path, canDropOnFolder) {
        if (!canDropOnFolder) {
            null
        } else {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) {
                    val archiveDrag = SystemDragAndDrop.peekArchiveDragPayload(event)
                    if (archiveDrag != null) {
                        isDropHovered = entry.isDirectory
                        return
                    }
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
                    return latestDropOnFolder?.invoke(event.toAndroidDragEvent()) ?: false
                }
            }
        }
    }

    var thumbnail by remember(entry.path, entry.modifiedEpochMs) {
        mutableStateOf(getCachedThumbnail?.invoke(entry, 192))
    }
    if (thumbnail == null && loadThumbnail != null && entry.supportsThumbnail) {
        LaunchedEffect(entry.path, entry.modifiedEpochMs) {
            delay(45L)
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
            .onPlaced { coords ->
                tileCoordsRef.value = coords
                itemCoordsMap[entry.path] = coords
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
            .clip(GridTileShape)
            .background(bg)
            .then(
                when {
                    isDropHovered -> Modifier.border(1.5.dp, colors.accent, GridTileShape)
                    focused -> Modifier.border(1.5.dp, colors.accent.copy(alpha = 0.8f), GridTileShape)
                    selected -> Modifier.border(FluentTokens.StrokeWidth, colors.accent.copy(alpha = 0.45f), GridTileShape)
                    else -> Modifier
                },
            )
            .then(if (interaction != null) Modifier.hoverable(interaction) else Modifier)
            .then(
                if (isDesktopInteraction) {
                    Modifier.pointerInput(entry.path, mouseDragSlopPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (currentEvent.buttons.isSecondaryPressed) {
                                val global = relativeTileOffset() + down.position
                                latestRightClick(IntOffset(global.x.roundToInt(), global.y.roundToInt()))
                                return@awaitEachGesture
                            }
                            if (!PointerInputGuards.shouldStartMouseOrStylusPrimaryDrag(down.type, currentEvent)) {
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
                                    latestStartDrag()
                                    break
                                }
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            // onDoubleClick MUST stay null so single-click selection/open has 0ms latency!
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (!latestStartDrag()) {
                        val rel = relativeTileOffset()
                        onLongClickFallback(IntOffset(rel.x.roundToInt() + 40, rel.y.roundToInt() + 40))
                    }
                },
            )
            .padding(10.dp),
    ) {
        if (selected || hovered || anySelected || !isDesktopInteraction) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .testTag("entry_check_${entry.name}"),
            ) {
                FluentCheckbox(
                    checked = selected,
                    onToggle = onToggleCheckbox,
                    contentDescription = "勾选 ${entry.name}",
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(22.dp)
                    .semantics { contentDescription = "菜单 ${entry.name}" }
                    .clip(RowShape)
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        role = Role.Button,
                        onClick = {
                            val rel = relativeTileOffset()
                            onRightClick(IntOffset(rel.x.roundToInt() + 24, rel.y.roundToInt() + 36))
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                FluentGlyph(
                    icon = FluentIcon.MoreVertical,
                    tint = colors.textPrimary,
                    size = 13.dp,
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
            val cutIconModifier = if (isCut) {
                Modifier
                    .testTag("entry_icon_${entry.name}")
                    .semantics { stateDescription = "已剪切" }
                    .graphicsLayer { alpha = CUT_ICON_ALPHA }
            } else {
                Modifier.testTag("entry_icon_${entry.name}")
            }
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = cutIconModifier
                        .size(56.dp)
                        .clip(ThumbGridShape),
                )
            } else {
                FluentFileBadgeIcon(
                    category = entry.iconCategory,
                    size = 44.dp,
                    modifier = cutIconModifier,
                )
            }
            BasicText(
                text = entry.name,
                style = if (entry.isHidden) rowStyles.gridNameHidden else rowStyles.gridNamePrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                text = if (entry.isDirectory) entry.posixMode else PathFormat.formatBytes(entry.sizeBytes),
                style = rowStyles.metaMono,
                maxLines = 1,
            )
        }
    }
}

private fun findListItemIndexAtY(
    listState: LazyListState,
    pointerY: Float,
): Int {
    val info = listState.layoutInfo
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return -1
    val contentY = pointerY - info.beforeContentPadding
    for (item in items) {
        if (contentY >= item.offset && contentY <= item.offset + item.size) {
            return item.index
        }
    }
    if (contentY < items.first().offset) return items.first().index
    if (contentY > items.last().offset + items.last().size) return items.last().index
    return items.minByOrNull { abs(contentY - (it.offset + it.size * 0.5f)) }?.index ?: -1
}

private fun findGridCheckboxHitIndex(
    gridState: LazyGridState,
    pointerX: Float,
    pointerY: Float,
    horizontalPadPx: Float,
    hotspotSizePx: Float,
): Int {
    val info = gridState.layoutInfo
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return -1
    val contentX = pointerX - horizontalPadPx
    val contentY = pointerY - info.beforeContentPadding
    for (tile in items) {
        if (TouchMultiSelectLogic.isInGridCheckboxHotspot(
                pointerX = contentX,
                pointerY = contentY,
                tileLeft = tile.offset.x.toFloat(),
                tileTop = tile.offset.y.toFloat(),
                hotspotSizePx = hotspotSizePx,
            )
        ) {
            return tile.index
        }
    }
    return -1
}

private fun findGridItemIndexAt(
    gridState: LazyGridState,
    pointerX: Float,
    pointerY: Float,
    horizontalPadPx: Float,
): Int {
    val info = gridState.layoutInfo
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return -1
    val contentX = pointerX - horizontalPadPx
    val contentY = pointerY - info.beforeContentPadding
    for (tile in items) {
        if (contentX >= tile.offset.x && contentX <= tile.offset.x + tile.size.width &&
            contentY >= tile.offset.y && contentY <= tile.offset.y + tile.size.height
        ) {
            return tile.index
        }
    }
    if (contentY < items.first().offset.y) return items.first().index
    if (contentY > items.last().offset.y + items.last().size.height) return items.last().index
    return items.minByOrNull { tile ->
        val cx = tile.offset.x + tile.size.width * 0.5f
        val cy = tile.offset.y + tile.size.height * 0.5f
        (contentX - cx) * (contentX - cx) + (contentY - cy) * (contentY - cy)
    }?.index ?: -1
}
