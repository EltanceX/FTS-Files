package io.github.eltancex.ftsfilemanager.ui.fluent2

import android.view.DragEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.eltancex.ftsfilemanager.dnd.SystemDragAndDrop
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.delay
import kotlin.math.abs

data class FluentTabItem(
    val id: String,
    val title: String,
    val backend: AccessBackend,
    val isArchive: Boolean = false,
)

private class TabCoordsRef(var value: LayoutCoordinates? = null)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FluentTabStrip(
    tabs: List<FluentTabItem>,
    activeTabId: String,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onAddTab: () -> Unit,
    onReorderTab: ((fromIndex: Int, toIndex: Int) -> Unit)? = null,
    isSplitView: Boolean,
    onToggleSplitView: () -> Unit,
    showNavDrawerButton: Boolean,
    onToggleNavDrawer: () -> Unit,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onShowShortcuts: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onDropOnTab: ((tabId: String, DragEvent) -> Boolean)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val tabScrollState = rememberScrollState()

    // Measured layout-slot bounds (in scrollable Row content coordinates) keyed by tab.id
    val measuredSlots = remember { mutableStateMapOf<String, TabSlotMetrics>() }
    var viewportWidthPx by remember { mutableFloatStateOf(0f) }

    // Active drag-to-reorder state
    var draggingTabId by remember { mutableStateOf<String?>(null) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var liveDragSlots by remember { mutableStateOf<List<TabSlotMetrics>?>(null) }

    val viewportWidthDp = if (viewportWidthPx > 0f) viewportWidthPx / density.density else 0f
    val adaptiveTabWidthDp = TabReorderLogic.computeAdaptiveTabWidthDp(
        viewportWidthDp = viewportWidthDp,
        tabCount = tabs.size,
    )

    val latestTabs by rememberUpdatedState(tabs)
    val latestActiveTabId by rememberUpdatedState(activeTabId)
    val latestOnSelectTab by rememberUpdatedState(onSelectTab)
    val latestOnCloseTab by rememberUpdatedState(onCloseTab)
    val latestOnReorderTab by rememberUpdatedState(onReorderTab)

    val mouseDragSlopPx = with(density) { 6.dp.toPx() }
    val touchDragSlopPx = with(density) { 8.dp.toPx() }
    val edgeZonePx = with(density) { 48.dp.toPx() }
    val maxAutoScrollStepPx = with(density) { 10.dp.toPx() }
    val dragElevationPx = with(density) { 8.dp.toPx() }

    // Keep measuredSlots pruned when tabs are closed
    LaunchedEffect(tabs) {
        val validIds = tabs.mapTo(HashSet(tabs.size)) { it.id }
        val stale = measuredSlots.keys.filter { it !in validIds }
        stale.forEach { measuredSlots.remove(it) }
        if (draggingTabId != null && draggingTabId !in validIds) {
            draggingTabId = null
            dragOffsetPx = 0f
            liveDragSlots = null
        }
    }

    fun currentOrderedSlots(): List<TabSlotMetrics> {
        val snapshot = liveDragSlots
        if (snapshot != null && snapshot.size == latestTabs.size) {
            return snapshot
        }
        return latestTabs.mapNotNull { t -> measuredSlots[t.id] }
    }

    fun evaluateSwaps(tabId: String) {
        val reorderCb = latestOnReorderTab ?: return
        var slots = currentOrderedSlots()
        if (slots.size != latestTabs.size) return
        var idx = slots.indexOfFirst { it.id == tabId }
        if (idx < 0) return

        dragOffsetPx = TabReorderLogic.clampDragOffset(slots, idx, dragOffsetPx)

        // Process at most slots.size steps per event to handle fast sweeps without infinite loops
        var guard = 0
        while (guard < slots.size) {
            val decision = TabReorderLogic.computeSwapDecision(slots, idx, dragOffsetPx) ?: break
            slots = TabReorderLogic.applyAdjacentSwapToSlots(slots, decision.fromIndex, decision.toIndex)
            liveDragSlots = slots
            idx = decision.toIndex
            dragOffsetPx = TabReorderLogic.clampDragOffset(
                slots = slots,
                draggingIndex = idx,
                rawOffsetPx = dragOffsetPx + decision.offsetCompensationPx,
            )
            reorderCb(decision.fromIndex, decision.toIndex)
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            guard++
        }
    }

    // Smooth edge auto-scroll when dragging a tab close to the edges of an overflowing strip
    LaunchedEffect(draggingTabId) {
        val tabId = draggingTabId ?: return@LaunchedEffect
        while (draggingTabId == tabId) {
            val slots = currentOrderedSlots()
            val idx = slots.indexOfFirst { it.id == tabId }
            if (idx >= 0 && tabScrollState.maxValue > 0 && viewportWidthPx > 0f) {
                val slot = slots[idx]
                val visualLeftInViewport = slot.leftPx + dragOffsetPx - tabScrollState.value.toFloat()
                val visualRightInViewport = slot.rightPx + dragOffsetPx - tabScrollState.value.toFloat()
                val step = TabReorderLogic.computeEdgeAutoScrollStepPx(
                    visualLeftInViewportPx = visualLeftInViewport,
                    visualRightInViewportPx = visualRightInViewport,
                    viewportWidthPx = viewportWidthPx,
                    edgeZonePx = edgeZonePx,
                    maxStepPx = maxAutoScrollStepPx,
                    canScrollLeft = tabScrollState.value > 0,
                    canScrollRight = tabScrollState.value < tabScrollState.maxValue,
                )
                if (abs(step) > 0.5f) {
                    val consumed = tabScrollState.scrollBy(step)
                    if (abs(consumed) > 0.1f) {
                        dragOffsetPx += consumed
                        evaluateSwaps(tabId)
                    }
                }
            }
            delay(16L)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.layerBase)
            .padding(start = 8.dp, end = 8.dp, top = 4.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showNavDrawerButton) {
            Box(modifier = Modifier.padding(bottom = 4.dp)) {
                FluentIconButton(
                    icon = FluentIcon.Menu,
                    contentDescription = "切换导航栏",
                    onClick = onToggleNavDrawer,
                    modifier = Modifier.testTag("nav_drawer_toggle"),
                )
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .onSizeChanged { viewportWidthPx = it.width.toFloat() }
                .horizontalScroll(tabScrollState),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tabs.forEachIndexed { index, tab ->
                key(tab.id) {
                    val active = tab.id == activeTabId
                    val nextTab = tabs.getOrNull(index + 1)
                    val nextActive = nextTab?.id == activeTabId
                    val isDragging = draggingTabId == tab.id
                    val isNextDragging = nextTab != null && draggingTabId == nextTab.id
                    val interaction = remember(tab.id) { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    var dropHovered by remember(tab.id) { mutableStateOf(false) }
                    val coordsRef = remember(tab.id) { TabCoordsRef() }

                    // Hovering an external/file drag over an inactive tab for 600ms switches to it (Win11 / Chrome UX)
                    LaunchedEffect(dropHovered, active, tab.id) {
                        if (dropHovered && !active) {
                            delay(600L)
                            latestOnSelectTab(tab.id)
                        }
                    }

                    val tabDropTarget = remember(tab.id, onDropOnTab) {
                        if (onDropOnTab == null) {
                            null
                        } else {
                            object : DragAndDropTarget {
                                override fun onEntered(event: DragAndDropEvent) {
                                    dropHovered = true
                                }

                                override fun onExited(event: DragAndDropEvent) {
                                    dropHovered = false
                                }

                                override fun onEnded(event: DragAndDropEvent) {
                                    dropHovered = false
                                }

                                override fun onDrop(event: DragAndDropEvent): Boolean {
                                    dropHovered = false
                                    return onDropOnTab(tab.id, event.toAndroidDragEvent())
                                }
                            }
                        }
                    }

                    val tabShape = RoundedCornerShape(
                        topStart = FluentTokens.CornerTab,
                        topEnd = FluentTokens.CornerTab,
                        bottomStart = 0.dp,
                        bottomEnd = 0.dp,
                    )
                    val bg = when {
                        dropHovered -> colors.accentSubtle
                        isDragging -> colors.layerElevated
                        active -> colors.layerChrome
                        hovered -> colors.subtleHover
                        else -> Color.Transparent
                    }

                    val showTrailingDivider =
                        !active && !nextActive && !isDragging && !isNextDragging && index != tabs.lastIndex

                    Row(
                        modifier = Modifier
                            .testTag("tab_${tab.id}")
                            .fillMaxHeight()
                            .width(adaptiveTabWidthDp.dp)
                            .onGloballyPositioned { coords ->
                                // Measure pure layout-slot coordinates BEFORE graphicsLayer translation
                                measuredSlots[tab.id] = TabSlotMetrics(
                                    id = tab.id,
                                    leftPx = coords.positionInParent().x,
                                    widthPx = coords.size.width.toFloat(),
                                )
                            }
                            .zIndex(if (isDragging) 10f else 0f)
                            .graphicsLayer {
                                translationX = if (isDragging) dragOffsetPx else 0f
                                shadowElevation = if (isDragging) dragElevationPx else 0f
                                shape = tabShape
                                clip = false
                            }
                            .onPlaced { coords ->
                                // Placed AFTER graphicsLayer so positionInRoot() + change.position.x
                                // cancels out translationX and layout swaps identically!
                                coordsRef.value = coords
                            }
                            .then(
                                if (tabDropTarget != null) {
                                    Modifier.dragAndDropTarget(
                                        shouldStartDragAndDrop = SystemDragAndDrop::acceptsDragEvent,
                                        target = tabDropTarget,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .clip(tabShape)
                            .background(bg)
                            .then(
                                when {
                                    dropHovered -> Modifier.border(1.5.dp, colors.accent, tabShape)
                                    isDragging -> Modifier.border(1.25.dp, colors.accent, tabShape)
                                    active -> Modifier.drawBehind {
                                        val strokePx = FluentTokens.StrokeWidth.toPx()
                                        val r = FluentTokens.CornerTab.toPx()
                                        val c = colors.strokeDefault
                                        drawLine(c, Offset(r, strokePx / 2f), Offset(size.width - r, strokePx / 2f), strokePx)
                                        drawLine(c, Offset(strokePx / 2f, r), Offset(strokePx / 2f, size.height), strokePx)
                                        drawLine(c, Offset(size.width - strokePx / 2f, r), Offset(size.width - strokePx / 2f, size.height), strokePx)
                                    }
                                    showTrailingDivider -> Modifier.drawBehind {
                                        val strokePx = FluentTokens.StrokeWidth.toPx()
                                        val insetY = 10.dp.toPx()
                                        drawLine(
                                            color = colors.strokeDivider,
                                            start = Offset(size.width - strokePx / 2f, insetY),
                                            end = Offset(size.width - strokePx / 2f, size.height - insetY),
                                            strokeWidth = strokePx,
                                        )
                                    }
                                    else -> Modifier
                                },
                            )
                            .hoverable(interaction)
                            .pointerInput(tab.id) {
                                // Middle-click closes tab (desktop mouse UX)
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.type == PointerEventType.Press && event.buttons.isTertiaryPressed) {
                                            if (latestTabs.size > 1) latestOnCloseTab(tab.id)
                                        }
                                    }
                                }
                            }
                            .pointerInput(tab.id) {
                                // Win11 / Chrome horizontal drag-to-reorder (mouse, trackpad, stylus & touch)
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (latestTabs.size <= 1 || latestOnReorderTab == null) return@awaitEachGesture

                                    val startOriginX = coordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.x ?: 0f
                                    val startOriginY = coordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.y ?: 0f
                                    val startRootX = startOriginX + down.position.x
                                    val startRootY = startOriginY + down.position.y
                                    var lastRootX = startRootX
                                    var started = false

                                    val isTouch = down.type == PointerType.Touch
                                    val slopPx = if (isTouch) touchDragSlopPx else mouseDragSlopPx
                                    // When touch strip overflows horizontally:
                                    // - Active tab drags immediately;
                                    // - Inactive tabs hold briefly (~200ms) to reorder so quick swipes scroll smoothly.
                                    // When all tabs fit (maxValue == 0) or using mouse/trackpad/stylus, start immediately.
                                    val requireHoldToDrag =
                                        isTouch && tabScrollState.maxValue > 0 && latestActiveTabId != tab.id

                                    try {
                                        if (requireHoldToDrag) {
                                            var holdRootX = startRootX
                                            val holdCancelled = withTimeoutOrNull(220L) {
                                                while (true) {
                                                    val event = awaitPointerEvent()
                                                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                                    if (!change.pressed) return@withTimeoutOrNull true
                                                    val curOriginX = coordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.x ?: startOriginX
                                                    val curOriginY = coordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.y ?: startOriginY
                                                    val curRootXNow = curOriginX + change.position.x
                                                    val dx = curRootXNow - startRootX
                                                    val dy = (curOriginY + change.position.y) - startRootY
                                                    holdRootX = curRootXNow
                                                    if (abs(dx) > slopPx || abs(dy) > slopPx) {
                                                        // Moved before hold threshold -> let parent horizontalScroll handle it
                                                        return@withTimeoutOrNull true
                                                    }
                                                }
                                            }
                                            if (holdCancelled == true) return@awaitEachGesture
                                            // Hold threshold reached -> activate drag mode
                                            started = true
                                            lastRootX = holdRootX
                                            liveDragSlots = latestTabs.mapNotNull { measuredSlots[it.id] }
                                                .takeIf { it.size == latestTabs.size }
                                            draggingTabId = tab.id
                                            dragOffsetPx = 0f
                                            latestOnSelectTab(tab.id)
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break

                                            val curOriginX = coordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.x ?: startOriginX
                                            val curOriginY = coordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.y ?: startOriginY
                                            val curRootX = curOriginX + change.position.x
                                            val curRootY = curOriginY + change.position.y

                                            if (!started) {
                                                val totalDx = curRootX - startRootX
                                                val totalDy = curRootY - startRootY
                                                if (abs(totalDy) > slopPx * 1.6f && abs(totalDy) > abs(totalDx)) {
                                                    // Vertical gesture -> abort horizontal tab reorder
                                                    break
                                                }
                                                if (abs(totalDx) >= slopPx && abs(totalDx) >= abs(totalDy)) {
                                                    started = true
                                                    liveDragSlots = latestTabs.mapNotNull { measuredSlots[it.id] }
                                                        .takeIf { it.size == latestTabs.size }
                                                    draggingTabId = tab.id
                                                    dragOffsetPx = totalDx
                                                    lastRootX = curRootX
                                                    latestOnSelectTab(tab.id)
                                                    change.consume()
                                                    evaluateSwaps(tab.id)
                                                }
                                            } else {
                                                val deltaX = curRootX - lastRootX
                                                lastRootX = curRootX
                                                change.consume()
                                                if (abs(deltaX) > 0.01f) {
                                                    dragOffsetPx += deltaX
                                                    evaluateSwaps(tab.id)
                                                }
                                            }
                                        }
                                    } finally {
                                        if (started && draggingTabId == tab.id) {
                                            draggingTabId = null
                                            dragOffsetPx = 0f
                                            liveDragSlots = null
                                        }
                                    }
                                }
                            }
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                onClick = { latestOnSelectTab(tab.id) },
                            )
                            .padding(start = 10.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        when {
                            tab.isArchive ->
                                FluentFileBadgeIcon(FileIconCategory.ARCHIVE, size = 15.dp)
                            tab.backend == AccessBackend.ROOT ->
                                FluentGlyph(FluentIcon.Shield, colors.rootBadgeFg, size = 14.dp)
                            tab.backend.isRemote ->
                                FluentGlyph(FluentIcon.Network, colors.remoteBadgeFg, size = 14.dp)
                            else ->
                                FluentFileBadgeIcon(FileIconCategory.FOLDER, size = 15.dp)
                        }
                        BasicText(
                            text = tab.title,
                            style = (if (active) typography.captionStrong else typography.caption)
                                .copy(color = if (active) colors.textPrimary else colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (tab.backend != AccessBackend.ORDINARY) {
                            val (badgeBg, badgeFg) = when (tab.backend) {
                                AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                                AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                                AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> colors.remoteBadgeBg to colors.remoteBadgeFg
                                AccessBackend.ORDINARY -> colors.subtleHover to colors.textSecondary
                            }
                            FluentBadge(
                                text = tab.backend.badgeLabel,
                                background = badgeBg,
                                foreground = badgeFg,
                            )
                        }
                        if (tabs.size > 1) {
                            FluentIconButton(
                                icon = FluentIcon.Dismiss,
                                contentDescription = "关闭标签 ${tab.title}",
                                onClick = { latestOnCloseTab(tab.id) },
                                iconSize = 11.dp,
                                buttonSize = 22.dp,
                                modifier = Modifier.testTag("tab_close_${tab.id}"),
                            )
                        }
                    }
                }
            }

            Box(modifier = Modifier.padding(start = 4.dp, bottom = 3.dp)) {
                FluentIconButton(
                    icon = FluentIcon.Add,
                    contentDescription = "新建标签页",
                    onClick = onAddTab,
                    iconSize = 14.dp,
                    buttonSize = 30.dp,
                    modifier = Modifier.testTag("tab_add"),
                )
            }
        }

        Row(
            modifier = Modifier.padding(bottom = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FluentIconButton(
                icon = FluentIcon.SplitPane,
                contentDescription = if (isSplitView) "关闭双栏" else "开启双栏",
                active = isSplitView,
                onClick = onToggleSplitView,
                modifier = Modifier.testTag("toggle_split_view"),
            )
            FluentIconButton(
                icon = FluentIcon.Keyboard,
                contentDescription = "快捷键说明",
                onClick = onShowShortcuts,
                modifier = Modifier.testTag("show_shortcuts"),
            )
            FluentIconButton(
                icon = if (isDarkTheme) FluentIcon.Sun else FluentIcon.Moon,
                contentDescription = if (isDarkTheme) "切换浅色主题" else "切换深色主题",
                onClick = onToggleTheme,
                modifier = Modifier.testTag("toggle_theme"),
            )
            FluentIconButton(
                icon = FluentIcon.Settings,
                contentDescription = "设置",
                onClick = onOpenSettings,
                modifier = Modifier.testTag("open_settings"),
            )
        }
    }
}
