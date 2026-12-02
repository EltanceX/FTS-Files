package io.github.eltancex.ftsfilemanager.ui.explorer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBreadcrumbBar
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCommandBar
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentInfoBar
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentMenuEntry
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentMenuFlyout
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTabItem
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTabStrip
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTreeView
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentVerticalDivider
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode

private data class ContextMenuRequest(
    val pane: PaneId,
    val entry: FsEntry,
    val offset: IntOffset,
)

@Composable
fun ExplorerScreen(
    capabilities: CapabilitySnapshot,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    controller: ExplorerController = remember { ExplorerController() },
) {
    // Recomposition version tick paired with immutable state snapshot inside controller
    var revision by remember { mutableIntStateOf(0) }
    fun mutate(block: ExplorerController.() -> Unit) {
        controller.block()
        revision++
    }

    val uiState = remember(revision) { controller.state }
    val focusedTab = uiState.focusedTab
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val context = LocalContext.current
    val filterFocusRequester = remember { FocusRequester() }
    val navSections = remember(controller) { controller.repository.navigationSections() }

    var contextMenu by remember { mutableStateOf<ContextMenuRequest?>(null) }
    var compactDrawerOpen by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.infoMessage) {
        if (uiState.infoMessage != null) {
            delay(4_000L)
            mutate { dismissInfo() }
        }
    }

    fun copyPathToSystemClipboard(path: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        manager?.setPrimaryClip(ClipData.newPlainText("path", path))
        mutate { showInfo("已复制路径: $path") }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.layerBase)
            .safeDrawingPadding()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (uiState.activeDialog != null) {
                    if (event.key == Key.Escape) {
                        mutate { dismissDialog() }
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (uiState.isEditingAddress) return@onPreviewKeyEvent false

                when {
                    event.isCtrlPressed && event.isShiftPressed && event.key == Key.N -> {
                        mutate { openCreateDialog(isDirectory = true) }
                        true
                    }
                    event.isCtrlPressed && event.isShiftPressed && event.key == Key.S -> {
                        mutate { toggleSplitView() }
                        true
                    }
                    event.isCtrlPressed && event.key == Key.L -> {
                        mutate { setEditingAddress(true) }
                        true
                    }
                    event.isCtrlPressed && event.key == Key.F -> {
                        filterFocusRequester.requestFocus()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.T -> {
                        mutate { addTab() }
                        true
                    }
                    event.isCtrlPressed && event.key == Key.W -> {
                        mutate { closeTab(uiState.activePrimaryTabId) }
                        true
                    }
                    event.isCtrlPressed && event.key == Key.Tab -> {
                        mutate { cycleNextTab() }
                        true
                    }
                    event.isCtrlPressed && event.key == Key.A -> {
                        mutate { selectAll() }
                        true
                    }
                    event.isCtrlPressed && event.key == Key.C -> {
                        mutate { copySelection() }
                        true
                    }
                    event.isCtrlPressed && event.key == Key.X -> {
                        mutate { cutSelection() }
                        true
                    }
                    event.isCtrlPressed && event.key == Key.V -> {
                        mutate { pasteClipboard() }
                        true
                    }
                    event.isCtrlPressed && event.key == Key.H -> {
                        mutate { toggleHidden() }
                        true
                    }
                    event.isAltPressed && event.key == Key.DirectionLeft -> {
                        mutate { goBack() }
                        true
                    }
                    event.isAltPressed && event.key == Key.DirectionRight -> {
                        mutate { goForward() }
                        true
                    }
                    event.isAltPressed && event.key == Key.P -> {
                        mutate { toggleDetailsPane() }
                        true
                    }
                    event.key == Key.F2 -> {
                        mutate { openRenameDialog() }
                        true
                    }
                    event.key == Key.F5 -> {
                        mutate { refresh() }
                        true
                    }
                    event.key == Key.F1 -> {
                        mutate { openShortcutsDialog() }
                        true
                    }
                    event.key == Key.Delete -> {
                        mutate { openDeleteDialog() }
                        true
                    }
                    event.key == Key.Backspace -> {
                        mutate { goUp() }
                        true
                    }
                    event.key == Key.Spacebar -> {
                        mutate { toggleDetailsPane() }
                        true
                    }
                    event.key == Key.Escape -> {
                        contextMenu = null
                        mutate { clearSelection() }
                        true
                    }
                    else -> false
                }
            },
    ) {
        val windowWidthDp = maxWidth.value.toInt()
        val windowHeightDp = maxHeight.value.toInt()
        val isExpanded = maxWidth >= 840.dp
        val isMedium = maxWidth >= 600.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Win11 24H2 Tab Strip
            FluentTabStrip(
                tabs = uiState.primaryTabs.map {
                    FluentTabItem(id = it.id, title = it.title, backend = it.backend)
                },
                activeTabId = uiState.activePrimaryTabId,
                onSelectTab = { id -> mutate { selectTab(id) } },
                onCloseTab = { id -> mutate { closeTab(id) } },
                onAddTab = { mutate { addTab() } },
                isSplitView = uiState.isSplitView,
                onToggleSplitView = { mutate { toggleSplitView() } },
                showNavDrawerButton = !isMedium,
                onToggleNavDrawer = { compactDrawerOpen = !compactDrawerOpen },
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onShowShortcuts = { mutate { openShortcutsDialog() } },
            )

            // 2. Navigation + Breadcrumb Address Bar + Filter Box (merged directly below active tab)
            FluentBreadcrumbBar(
                path = focusedTab.path,
                backend = focusedTab.backend,
                isReadOnlyMount = focusedTab.isReadOnlyMount,
                canGoBack = focusedTab.canGoBack,
                canGoForward = focusedTab.canGoForward,
                canGoUp = focusedTab.canGoUp,
                onBack = { mutate { goBack() } },
                onForward = { mutate { goForward() } },
                onUp = { mutate { goUp() } },
                onRefresh = { mutate { refresh() } },
                onNavigatePath = { path -> mutate { navigateTo(path) } },
                isEditingPath = uiState.isEditingAddress,
                onEditingPathChange = { editing -> mutate { setEditingAddress(editing) } },
                filterQuery = focusedTab.filterQuery,
                onFilterQueryChange = { q -> mutate { setFilterQuery(q) } },
                showSearchBox = isMedium,
                filterFocusRequester = filterFocusRequester,
            )

            FluentHorizontalDivider()

            // 3. Win11 Command Bar
            FluentCommandBar(
                hasSelection = focusedTab.selectedPaths.isNotEmpty(),
                singleSelection = focusedTab.selectedPaths.size == 1,
                clipboardCount = uiState.clipboard?.sourcePaths?.size ?: 0,
                isReadOnlyMount = focusedTab.isReadOnlyMount,
                sortField = focusedTab.sortField,
                sortDirection = focusedTab.sortDirection,
                viewMode = uiState.viewMode,
                showHidden = focusedTab.showHidden,
                showDetailsPane = uiState.showDetailsPane,
                canShowDetailsToggle = isExpanded && !uiState.isSplitView,
                onCreateFolder = { mutate { openCreateDialog(isDirectory = true) } },
                onCreateFile = { mutate { openCreateDialog(isDirectory = false) } },
                onCut = { mutate { cutSelection() } },
                onCopy = { mutate { copySelection() } },
                onPaste = { mutate { pasteClipboard() } },
                onRename = { mutate { openRenameDialog() } },
                onDelete = { mutate { openDeleteDialog() } },
                onSelectSortField = { field -> mutate { setSortField(field) } },
                onToggleSortDirection = { mutate { toggleSortDirection() } },
                onSelectViewMode = { mode -> mutate { setViewMode(mode) } },
                onToggleHidden = { mutate { toggleHidden() } },
                onSelectAll = { mutate { selectAll() } },
                onInvertSelection = { mutate { invertSelection() } },
                onCopyCurrentPath = { copyPathToSystemClipboard(focusedTab.path) },
                onToggleDetailsPane = { mutate { toggleDetailsPane() } },
            )

            FluentHorizontalDivider()

            // 4. Main Workspace (Left TreeView + Single/Split File Viewport + Optional Details Pane)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (isMedium) {
                        FluentTreeView(
                            sections = navSections,
                            currentPath = focusedTab.path,
                            onSelectLocation = { loc -> mutate { navigateToLocation(loc) } },
                            modifier = Modifier.width(if (isExpanded) 216.dp else 188.dp),
                        )
                        FluentVerticalDivider()
                    }

                    // Center Viewport (Single or Dual-Pane Split View)
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        val totalCenterWidthPx = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(1f)
                        if (uiState.isSplitView && isMedium) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                ExplorerPaneContainer(
                                    paneId = PaneId.PRIMARY,
                                    tab = uiState.activePrimaryTab,
                                    isFocused = uiState.activePane == PaneId.PRIMARY,
                                    showPaneHeader = true,
                                    viewMode = uiState.viewMode,
                                    isDesktopInteraction = uiState.effectiveDesktopInteraction,
                                    columnWidths = uiState.columnWidths,
                                    onPointerTypeDetected = { mutate { reportPointerDesktop(it) } },
                                    onFocusPane = { mutate { focusPane(PaneId.PRIMARY) } },
                                    onSelectSingle = { p -> mutate { selectSingle(p, PaneId.PRIMARY) } },
                                    onToggleSelect = { p -> mutate { toggleSelection(p, PaneId.PRIMARY) } },
                                    onSelectRange = { p -> mutate { selectRange(p, PaneId.PRIMARY) } },
                                    onMarqueeSelection = { ps -> mutate { setMarqueeSelection(ps, PaneId.PRIMARY) } },
                                    onClearSelection = { mutate { clearSelection(PaneId.PRIMARY) } },
                                    onOpenEntry = { e -> mutate { openEntry(e, PaneId.PRIMARY) } },
                                    onRequestContextMenu = { e, off ->
                                        contextMenu = ContextMenuRequest(PaneId.PRIMARY, e, off)
                                    },
                                    onClickSortColumn = { f -> mutate { setSortField(f, PaneId.PRIMARY) } },
                                    onResizeColumn = { col, delta -> mutate { resizeColumn(col, delta) } },
                                    modifier = Modifier.weight(uiState.splitRatio),
                                )

                                // Draggable vertical splitter
                                Box(
                                    modifier = Modifier
                                        .width(8.dp)
                                        .fillMaxHeight()
                                        .testTag("split_divider")
                                        .background(colors.layerChrome)
                                        .pointerInput(totalCenterWidthPx) {
                                            detectHorizontalDragGestures { _, dragPx ->
                                                mutate { updateSplitRatio(dragPx / totalCenterWidthPx) }
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(2.dp)
                                            .height(36.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(colors.strokeControl),
                                    )
                                }

                                ExplorerPaneContainer(
                                    paneId = PaneId.SECONDARY,
                                    tab = uiState.secondaryTab,
                                    isFocused = uiState.activePane == PaneId.SECONDARY,
                                    showPaneHeader = true,
                                    viewMode = uiState.viewMode,
                                    isDesktopInteraction = uiState.effectiveDesktopInteraction,
                                    columnWidths = uiState.columnWidths,
                                    onPointerTypeDetected = { mutate { reportPointerDesktop(it) } },
                                    onFocusPane = { mutate { focusPane(PaneId.SECONDARY) } },
                                    onSelectSingle = { p -> mutate { selectSingle(p, PaneId.SECONDARY) } },
                                    onToggleSelect = { p -> mutate { toggleSelection(p, PaneId.SECONDARY) } },
                                    onSelectRange = { p -> mutate { selectRange(p, PaneId.SECONDARY) } },
                                    onMarqueeSelection = { ps -> mutate { setMarqueeSelection(ps, PaneId.SECONDARY) } },
                                    onClearSelection = { mutate { clearSelection(PaneId.SECONDARY) } },
                                    onOpenEntry = { e -> mutate { openEntry(e, PaneId.SECONDARY) } },
                                    onRequestContextMenu = { e, off ->
                                        contextMenu = ContextMenuRequest(PaneId.SECONDARY, e, off)
                                    },
                                    onClickSortColumn = { f -> mutate { setSortField(f, PaneId.SECONDARY) } },
                                    onResizeColumn = { col, delta -> mutate { resizeColumn(col, delta) } },
                                    modifier = Modifier.weight(1f - uiState.splitRatio),
                                )
                            }
                        } else {
                            ExplorerPaneContainer(
                                paneId = PaneId.PRIMARY,
                                tab = uiState.activePrimaryTab,
                                isFocused = true,
                                showPaneHeader = false,
                                viewMode = uiState.viewMode,
                                isDesktopInteraction = uiState.effectiveDesktopInteraction,
                                columnWidths = uiState.columnWidths,
                                onPointerTypeDetected = { mutate { reportPointerDesktop(it) } },
                                onFocusPane = { mutate { focusPane(PaneId.PRIMARY) } },
                                onSelectSingle = { p -> mutate { selectSingle(p, PaneId.PRIMARY) } },
                                onToggleSelect = { p -> mutate { toggleSelection(p, PaneId.PRIMARY) } },
                                onSelectRange = { p -> mutate { selectRange(p, PaneId.PRIMARY) } },
                                onMarqueeSelection = { ps -> mutate { setMarqueeSelection(ps, PaneId.PRIMARY) } },
                                onClearSelection = { mutate { clearSelection(PaneId.PRIMARY) } },
                                onOpenEntry = { e -> mutate { openEntry(e, PaneId.PRIMARY) } },
                                onRequestContextMenu = { e, off ->
                                    contextMenu = ContextMenuRequest(PaneId.PRIMARY, e, off)
                                },
                                onClickSortColumn = { f -> mutate { setSortField(f, PaneId.PRIMARY) } },
                                onResizeColumn = { col, delta -> mutate { resizeColumn(col, delta) } },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        // Floating Context Menu Flyout for the viewport
                        val menuReq = contextMenu
                        if (menuReq != null) {
                            val menuTab = if (menuReq.pane == PaneId.SECONDARY) uiState.secondaryTab else uiState.activePrimaryTab
                            FluentMenuFlyout(
                                expanded = true,
                                onDismissRequest = { contextMenu = null },
                                offset = menuReq.offset,
                                entries = listOf(
                                    FluentMenuEntry(
                                        id = "ctx_open",
                                        label = if (menuReq.entry.isDirectory) "打开文件夹" else "查看预览",
                                        shortcut = "Enter",
                                        onClick = { mutate { openEntry(menuReq.entry, menuReq.pane) } },
                                    ),
                                    FluentMenuEntry(
                                        id = "ctx_open_new_tab",
                                        label = "在新标签页中打开",
                                        enabled = menuReq.entry.isDirectory,
                                        onClick = {
                                            mutate { addTab(menuReq.entry.path, menuTab.backend) }
                                        },
                                    ),
                                    FluentMenuEntry.divider("ctx_d1"),
                                    FluentMenuEntry(
                                        id = "ctx_cut",
                                        label = "剪切",
                                        icon = FluentIcon.Cut,
                                        shortcut = "Ctrl+X",
                                        enabled = !menuTab.isReadOnlyMount,
                                        onClick = { mutate { cutSelection(menuReq.pane) } },
                                    ),
                                    FluentMenuEntry(
                                        id = "ctx_copy",
                                        label = "复制",
                                        icon = FluentIcon.Copy,
                                        shortcut = "Ctrl+C",
                                        onClick = { mutate { copySelection(menuReq.pane) } },
                                    ),
                                    FluentMenuEntry(
                                        id = "ctx_copy_path",
                                        label = "复制完整路径",
                                        icon = FluentIcon.Copy,
                                        onClick = { copyPathToSystemClipboard(menuReq.entry.path) },
                                    ),
                                    FluentMenuEntry.divider("ctx_d2"),
                                    FluentMenuEntry(
                                        id = "ctx_rename",
                                        label = "重命名",
                                        icon = FluentIcon.Rename,
                                        shortcut = "F2",
                                        enabled = !menuTab.isReadOnlyMount,
                                        onClick = { mutate { openRenameDialog(menuReq.entry) } },
                                    ),
                                    FluentMenuEntry(
                                        id = "ctx_delete",
                                        label = "删除",
                                        icon = FluentIcon.Delete,
                                        shortcut = "Del",
                                        danger = true,
                                        enabled = !menuTab.isReadOnlyMount,
                                        onClick = { mutate { openDeleteDialog(listOf(menuReq.entry)) } },
                                    ),
                                ),
                            )
                        }
                        // Floating Win11 InfoBar Notification inside center viewport (never overlaps Details Pane)
                        val message = uiState.infoMessage
                        if (message != null) {
                            FluentInfoBar(
                                message = message,
                                onDismiss = { mutate { dismissInfo() } },
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(14.dp)
                                    .testTag("info_bar"),
                            )
                        }
                    }

                    // Right Details / Preview Pane
                    if (isExpanded && uiState.showDetailsPane && !uiState.isSplitView) {
                        FluentVerticalDivider()
                        FluentDetailsPane(
                            tab = focusedTab,
                            capabilities = capabilities,
                            windowWidthDp = windowWidthDp,
                            windowHeightDp = windowHeightDp,
                            onCopyPath = ::copyPathToSystemClipboard,
                            onRenameEntry = { entry -> mutate { openRenameDialog(entry) } },
                            modifier = Modifier.width(292.dp),
                        )
                    }
                }

                // Compact Navigation Overlay Drawer
                if (!isMedium && compactDrawerOpen) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.35f))
                            .clickable { compactDrawerOpen = false },
                    ) {
                        FluentTreeView(
                            sections = navSections,
                            currentPath = focusedTab.path,
                            onSelectLocation = { loc ->
                                compactDrawerOpen = false
                                mutate { navigateToLocation(loc) }
                            },
                            modifier = Modifier
                                .width(248.dp)
                                .clickable(enabled = false, onClick = {}),
                        )
                    }
                }
            }

            FluentHorizontalDivider()

            // 5. Win11 Status Bar
            FluentStatusBar(
                tab = focusedTab,
                clipboard = uiState.clipboard,
                viewMode = uiState.viewMode,
                inputMode = uiState.inputMode,
                effectiveDesktop = uiState.effectiveDesktopInteraction,
                onCycleInputMode = { mutate { cycleInputMode() } },
                onSelectViewMode = { mode -> mutate { setViewMode(mode) } },
            )
        }

        // Modal Fluent 2 Dialogs
        when (val dialog = uiState.activeDialog) {
            is ExplorerDialogState.CreateItem -> {
                var inputName by remember(dialog) {
                    mutableStateOf(if (dialog.isDirectory) "新建文件夹" else "untitled.txt")
                }
                FluentDialog(
                    title = if (dialog.isDirectory) "新建文件夹" else "新建空文件",
                    onDismissRequest = { mutate { dismissDialog() } },
                    confirmLabel = "创建",
                    confirmEnabled = inputName.isNotBlank(),
                    onConfirm = { mutate { confirmCreateItem(inputName, dialog.isDirectory) } },
                ) {
                    BasicText(
                        text = "目标目录: ${focusedTab.path}",
                        style = typography.monoCaption.copy(color = colors.textSecondary),
                    )
                    FluentTextBox(
                        value = inputName,
                        onValueChange = { inputName = it },
                        placeholder = "输入名称",
                        modifier = Modifier.fillMaxWidth(),
                        inputModifier = Modifier.testTag("dialog_name_input"),
                    )
                }
            }
            is ExplorerDialogState.Rename -> {
                var inputName by remember(dialog) { mutableStateOf(dialog.targetEntry.name) }
                FluentDialog(
                    title = "重命名",
                    onDismissRequest = { mutate { dismissDialog() } },
                    confirmLabel = "确定",
                    confirmEnabled = inputName.isNotBlank() && inputName != dialog.targetEntry.name,
                    onConfirm = { mutate { confirmRename(dialog.targetEntry.path, inputName) } },
                ) {
                    BasicText(
                        text = "原路径: ${dialog.targetEntry.path}",
                        style = typography.monoCaption.copy(color = colors.textSecondary),
                    )
                    FluentTextBox(
                        value = inputName,
                        onValueChange = { inputName = it },
                        placeholder = "新名称",
                        modifier = Modifier.fillMaxWidth(),
                        inputModifier = Modifier.testTag("dialog_rename_input"),
                    )
                }
            }
            is ExplorerDialogState.DeleteConfirm -> {
                val previewNames = dialog.targets.take(4).joinToString("\n") { "• ${it.path}" } +
                    if (dialog.targets.size > 4) "\n… 等共 ${dialog.targets.size} 项" else ""
                FluentDialog(
                    title = "确认删除 ${dialog.targets.size} 个项目？",
                    onDismissRequest = { mutate { dismissDialog() } },
                    warningBanner = if (dialog.isRootContext) {
                        "当前处于 Root 上下文，请仔细核对路径范围，删除后无法从系统回收站恢复。"
                    } else {
                        null
                    },
                    confirmLabel = "删除",
                    confirmVariant = FluentButtonVariant.DANGER,
                    onConfirm = { mutate { confirmDelete(dialog.targets) } },
                ) {
                    BasicText(
                        text = previewNames,
                        style = typography.monoCaption.copy(color = colors.textPrimary),
                    )
                }
            }
            ExplorerDialogState.ShortcutsHelp -> {
                FluentDialog(
                    title = "键鼠操作与快捷键",
                    onDismissRequest = { mutate { dismissDialog() } },
                    confirmLabel = "知道了",
                    dismissLabel = null,
                    onConfirm = { mutate { dismissDialog() } },
                ) {
                    val shortcuts = listOf(
                        "Ctrl+L" to "编辑地址栏路径",
                        "Ctrl+F" to "聚焦当前目录过滤框",
                        "Ctrl+T / Ctrl+W / Ctrl+Tab" to "新建 / 关闭 / 切换标签页",
                        "Ctrl+Shift+S" to "开启或关闭双栏 Split View",
                        "Alt+← / Alt+→ / Backspace" to "后退 / 前进 / 上一级目录",
                        "Ctrl+C / X / V / A" to "复制 / 剪切 / 粘贴 / 全选",
                        "Ctrl+Shift+N / F2 / Del" to "新建文件夹 / 重命名 / 删除",
                        "Ctrl+H / Space / F5" to "隐藏项 / 详情栏 / 刷新",
                        "鼠标拖拽空白处" to "矩形框选多个文件",
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        shortcuts.forEach { (keys, desc) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                BasicText(
                                    text = keys,
                                    style = typography.monoCaption.copy(color = colors.accent),
                                )
                                BasicText(
                                    text = desc,
                                    style = typography.caption.copy(color = colors.textSecondary),
                                )
                            }
                        }
                    }
                }
            }
            null -> Unit
        }
    }
}

@Composable
private fun ExplorerPaneContainer(
    paneId: PaneId,
    tab: TabState,
    isFocused: Boolean,
    showPaneHeader: Boolean,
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

    Column(
        modifier = modifier
            .fillMaxHeight()
            .testTag("pane_${paneId.name.lowercase()}"),
    ) {
        if (showPaneHeader) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(if (isFocused) colors.accent else Color.Transparent),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isFocused) colors.layerSubChrome else colors.layerChrome)
                    .clickable(onClick = onFocusPane)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    text = if (paneId == PaneId.PRIMARY) "左栏" else "右栏",
                    style = typography.captionStrong.copy(
                        color = if (isFocused) colors.accent else colors.textSecondary,
                    ),
                )
                BasicText(
                    text = tab.path,
                    style = typography.monoCaption.copy(color = colors.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (tab.backend != AccessBackend.ORDINARY) {
                    FluentBadge(
                        text = tab.backend.badgeLabel,
                        background = if (tab.backend == AccessBackend.ROOT) colors.rootBadgeBg else colors.shizukuBadgeBg,
                        foreground = if (tab.backend == AccessBackend.ROOT) colors.rootBadgeFg else colors.shizukuBadgeFg,
                    )
                }
            }
            FluentHorizontalDivider()
        }

        FluentFileViewport(
            paneId = paneId,
            tab = tab,
            viewMode = viewMode,
            isDesktopInteraction = isDesktopInteraction,
            columnWidths = columnWidths,
            onPointerTypeDetected = onPointerTypeDetected,
            onFocusPane = onFocusPane,
            onSelectSingle = onSelectSingle,
            onToggleSelect = onToggleSelect,
            onSelectRange = onSelectRange,
            onMarqueeSelection = onMarqueeSelection,
            onClearSelection = onClearSelection,
            onOpenEntry = onOpenEntry,
            onRequestContextMenu = onRequestContextMenu,
            onClickSortColumn = onClickSortColumn,
            onResizeColumn = onResizeColumn,
            modifier = Modifier.weight(1f),
        )
    }
}
