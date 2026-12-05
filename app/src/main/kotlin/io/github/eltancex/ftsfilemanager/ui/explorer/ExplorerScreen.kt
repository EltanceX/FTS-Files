package io.github.eltancex.ftsfilemanager.ui.explorer

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.draganddrop.dragAndDropTarget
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.FileJobManager
import io.github.eltancex.ftsfilemanager.jobs.JobManagerUiState
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
import io.github.eltancex.ftsfilemanager.privileged.BackendAwareOpsProvider
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedConnectionsState
import io.github.eltancex.ftsfilemanager.search.ActiveDirectoryWatcher
import io.github.eltancex.ftsfilemanager.search.FileSearchEngine
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.QuickAccessManager
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentArchiveBrowserDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentBatchRenameDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentChecksumDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentCreateArchiveDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentFileViewerDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentSearchDialog
import io.github.eltancex.ftsfilemanager.ui.settings.FluentSettingsDialog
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
import io.github.eltancex.ftsfilemanager.ui.jobs.FluentConflictDialog
import io.github.eltancex.ftsfilemanager.ui.jobs.FluentJobProgressCard
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FolderSizeEngine
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val FTS_DND_MIME = "application/x-fts-file-paths"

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
    jobManager: FileJobManager? = controller.jobManager,
    privilegedManager: PrivilegedBackendManager? = null,
    onRequestAllFilesPermission: () -> Unit = {},
    onOpenNewWindow: (String) -> Unit = {},
    onOpenExternal: (FsEntry) -> Unit = {},
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)? = null,
    settings: AppSettings = AppSettings(),
    hasSavedSession: Boolean = false,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit = {},
    onClearSavedSession: () -> Unit = {},
    onResetSettings: () -> Unit = {},
) {
    val uiState by controller.uiState.collectAsState()
    val jobState = jobManager?.uiState?.collectAsState()?.value ?: JobManagerUiState()
    val privilegedState = privilegedManager?.state?.collectAsState()?.value ?: PrivilegedConnectionsState()
    val focusedTab = uiState.focusedTab
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val filterFocusRequester = remember { FocusRequester() }
    val searchEngine = remember(controller.repository, privilegedManager) {
        FileSearchEngine(controller.repository, privilegedManager)
    }
    val folderSizeEngine = remember(controller.repository, privilegedManager) {
        FolderSizeEngine(controller.repository, privilegedManager)
    }
    val opsProvider = remember(privilegedManager) {
        privilegedManager?.let { BackendAwareOpsProvider(it) }
    }
    fun resolveOps(backend: AccessBackend): PosixOpsAdapter =
        opsProvider?.resolveAdapter(backend, backend) ?: DefaultPosixOpsAdapter()

    val dirWatcher = remember(controller) {
        ActiveDirectoryWatcher {
            uiScope.launch(Dispatchers.Main.immediate) {
                controller.refreshAllSilent()
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { dirWatcher.stop() }
    }
    LaunchedEffect(focusedTab.path, focusedTab.backend, controller.repository.isRealFileSystem) {
        if (controller.repository.isRealFileSystem && focusedTab.backend == AccessBackend.ORDINARY) {
            dirWatcher.watch(focusedTab.path)
        } else {
            dirWatcher.stop()
        }
    }

    val baseNavSections = remember(controller, privilegedState.root.phase, privilegedState.root.mounts.size) {
        controller.repository.navigationSections()
    }
    val navSections = remember(baseNavSections, settings.pinnedQuickAccess) {
        QuickAccessManager.applyQuickAccess(baseNavSections, settings.pinnedQuickAccess)
    }
    fun isQuickPinned(path: String, backend: AccessBackend): Boolean =
        QuickAccessManager.isPinned(path, backend, baseNavSections, settings.pinnedQuickAccess)

    fun toggleQuickAccessPin(path: String, label: String, backend: AccessBackend) {
        if (isQuickPinned(path, backend)) {
            val updated = QuickAccessManager.unpinFolder(path, backend, baseNavSections, settings.pinnedQuickAccess)
            onUpdateSettings { it.copy(pinnedQuickAccess = updated) }
            controller.showInfo("已从快速访问取消固定: $label")
        } else {
            val updated = QuickAccessManager.pinFolder(path, label, backend, baseNavSections, settings.pinnedQuickAccess)
            onUpdateSettings { it.copy(pinnedQuickAccess = updated) }
            controller.showInfo("已固定到快速访问: $label")
        }
    }

    fun moveQuickAccessItem(index: Int, delta: Int) {
        val updated = QuickAccessManager.movePinned(index, delta, baseNavSections, settings.pinnedQuickAccess)
        onUpdateSettings { it.copy(pinnedQuickAccess = updated) }
    }

    fun resetQuickAccess() {
        onUpdateSettings { it.copy(pinnedQuickAccess = null) }
        controller.showInfo("已恢复默认快速访问")
    }

    var contextMenu by remember { mutableStateOf<ContextMenuRequest?>(null) }
    var compactDrawerOpen by remember { mutableStateOf(false) }

    BackHandler(
        enabled = contextMenu != null ||
            compactDrawerOpen ||
            uiState.isEditingAddress ||
            focusedTab.selectedPaths.isNotEmpty() ||
            focusedTab.canGoBack,
    ) {
        when {
            contextMenu != null -> contextMenu = null
            compactDrawerOpen -> compactDrawerOpen = false
            uiState.isEditingAddress -> controller.setEditingAddress(false)
            focusedTab.selectedPaths.isNotEmpty() -> controller.clearSelection()
            focusedTab.canGoBack -> controller.goBack()
        }
    }

    LaunchedEffect(privilegedState.root.phase, privilegedState.shizuku.phase) {
        if (privilegedState.root.isConnected || privilegedState.shizuku.isConnected) {
            controller.refreshAllSilent()
        }
        val msg = privilegedState.root.message?.takeIf { privilegedState.root.phase.name in setOf("CONNECTED", "ERROR") }
            ?: privilegedState.shizuku.message?.takeIf { privilegedState.shizuku.phase.name in setOf("CONNECTED", "ERROR") }
        if (msg != null) {
            controller.showInfo(msg)
        }
    }

    fun requestPrivilegedBackend(backend: AccessBackend) {
        when (backend) {
            AccessBackend.ROOT -> privilegedManager?.connectRoot()
                ?: controller.showInfo("当前为 Mock 模式，无法连接真实 Root 服务")
            AccessBackend.SHIZUKU -> privilegedManager?.connectShizuku()
                ?: controller.showInfo("当前为 Mock 模式，无法连接真实 Shizuku 服务")
            AccessBackend.ORDINARY -> Unit
        }
    }

    LaunchedEffect(uiState.infoMessage) {
        if (uiState.infoMessage != null) {
            delay(4_000L)
            controller.dismissInfo()
        }
    }

    fun copyTextToSystemClipboard(label: String, text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        manager?.setPrimaryClip(ClipData.newPlainText(label, text))
        controller.showInfo("已复制 $label")
    }

    fun copyPathToSystemClipboard(path: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        manager?.setPrimaryClip(ClipData.newPlainText("path", path))
        controller.showInfo("已复制路径: $path")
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
                        controller.dismissDialog()
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (uiState.isEditingAddress) return@onPreviewKeyEvent false

                when {
                    event.isCtrlPressed && event.isShiftPressed && event.key == Key.N -> {
                        controller.openCreateDialog(isDirectory = true)
                        true
                    }
                    event.isCtrlPressed && event.isShiftPressed && event.key == Key.S -> {
                        controller.toggleSplitView()
                        true
                    }
                    event.isCtrlPressed && event.isShiftPressed && event.key == Key.F -> {
                        controller.openRecursiveSearchDialog()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.R -> {
                        controller.openBatchRenameDialog()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.L -> {
                        controller.setEditingAddress(true)
                        true
                    }
                    event.isCtrlPressed && event.key == Key.F -> {
                        filterFocusRequester.requestFocus()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.T -> {
                        controller.addTab()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.W -> {
                        controller.closeTab(uiState.activePrimaryTabId)
                        true
                    }
                    event.isCtrlPressed && event.key == Key.Tab -> {
                        controller.cycleNextTab()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.A -> {
                        controller.selectAll()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.C -> {
                        controller.copySelection()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.X -> {
                        controller.cutSelection()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.V -> {
                        controller.pasteClipboard()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.H -> {
                        controller.toggleHidden()
                        true
                    }
                    event.isCtrlPressed && event.key == Key.Comma -> {
                        controller.openSettingsDialog()
                        true
                    }
                    event.isAltPressed && event.key == Key.DirectionLeft -> {
                        controller.goBack()
                        true
                    }
                    event.isAltPressed && event.key == Key.DirectionRight -> {
                        controller.goForward()
                        true
                    }
                    event.isAltPressed && event.key == Key.P -> {
                        controller.toggleDetailsPane()
                        true
                    }
                    event.isAltPressed && event.key == Key.Enter -> {
                        controller.openPropertiesDialog()
                        true
                    }
                    event.key == Key.F2 -> {
                        controller.openRenameDialog()
                        true
                    }
                    event.key == Key.F5 -> {
                        controller.refresh()
                        true
                    }
                    event.key == Key.F1 || (event.isCtrlPressed && event.key == Key.Slash) -> {
                        controller.openShortcutsDialog()
                        true
                    }
                    event.key == Key.Delete -> {
                        controller.openDeleteDialog()
                        true
                    }
                    event.key == Key.Backspace -> {
                        controller.goUp()
                        true
                    }
                    event.key == Key.Spacebar -> {
                        controller.toggleDetailsPane()
                        true
                    }
                    event.key == Key.Escape -> {
                        contextMenu = null
                        controller.clearSelection()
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
                onSelectTab = controller::selectTab,
                onCloseTab = controller::closeTab,
                onAddTab = { controller.addTab() },
                isSplitView = uiState.isSplitView,
                onToggleSplitView = controller::toggleSplitView,
                showNavDrawerButton = !isMedium,
                onToggleNavDrawer = { compactDrawerOpen = !compactDrawerOpen },
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onShowShortcuts = controller::openShortcutsDialog,
                onOpenSettings = controller::openSettingsDialog,
            )

            // 2. Navigation + Breadcrumb Address Bar + Filter Box
            FluentBreadcrumbBar(
                path = focusedTab.path,
                backend = focusedTab.backend,
                isReadOnlyMount = focusedTab.isReadOnlyMount,
                canGoBack = focusedTab.canGoBack,
                canGoForward = focusedTab.canGoForward,
                canGoUp = focusedTab.canGoUp,
                onBack = controller::goBack,
                onForward = controller::goForward,
                onUp = controller::goUp,
                onRefresh = controller::refresh,
                onNavigatePath = { path -> controller.navigateTo(path) },
                isEditingPath = uiState.isEditingAddress,
                onEditingPathChange = controller::setEditingAddress,
                filterQuery = focusedTab.filterQuery,
                onFilterQueryChange = { q -> controller.setFilterQuery(q) },
                onOpenRecursiveSearch = controller::openRecursiveSearchDialog,
                showSearchBox = isMedium,
                filterFocusRequester = filterFocusRequester,
            )

            FluentHorizontalDivider()

            // 3. Win11 Command Bar
            FluentCommandBar(
                hasSelection = focusedTab.selectedPaths.isNotEmpty(),
                singleSelection = focusedTab.selectedPaths.size == 1,
                singleFileSelection = focusedTab.selectedEntries.singleOrNull()?.isDirectory == false,
                clipboardCount = uiState.clipboard?.sourcePaths?.size ?: 0,
                isReadOnlyMount = focusedTab.isReadOnlyMount,
                sortField = focusedTab.sortField,
                sortDirection = focusedTab.sortDirection,
                viewMode = uiState.viewMode,
                showHidden = focusedTab.showHidden,
                showDetailsPane = uiState.showDetailsPane,
                canShowDetailsToggle = isExpanded && !uiState.isSplitView,
                privilegedState = privilegedState,
                onCreateFolder = { controller.openCreateDialog(isDirectory = true) },
                onCreateFile = { controller.openCreateDialog(isDirectory = false) },
                onCreateSymlink = controller::openCreateSymlinkDialog,
                onCut = controller::cutSelection,
                onCopy = controller::copySelection,
                onPaste = controller::pasteClipboard,
                onRename = { controller.openRenameDialog() },
                onDelete = { controller.openDeleteDialog() },
                onOpenProperties = { controller.openPropertiesDialog() },
                onOpenRecursiveSearch = controller::openRecursiveSearchDialog,
                onOpenBatchRename = { controller.openBatchRenameDialog() },
                onOpenCreateArchive = { controller.openCreateArchiveDialog() },
                onOpenChecksum = { controller.openChecksumDialog() },
                onOpenFileViewer = { controller.openFileViewerDialog() },
                onSelectSortField = { field -> controller.setSortField(field) },
                onToggleSortDirection = controller::toggleSortDirection,
                onSelectViewMode = controller::setViewMode,
                onToggleHidden = controller::toggleHidden,
                onSelectAll = controller::selectAll,
                onInvertSelection = controller::invertSelection,
                onCopyCurrentPath = { copyPathToSystemClipboard(focusedTab.path) },
                onOpenNewWindow = { onOpenNewWindow(focusedTab.path) },
                onToggleDetailsPane = controller::toggleDetailsPane,
                onConnectRoot = { requestPrivilegedBackend(AccessBackend.ROOT) },
                onDisconnectRoot = {
                    privilegedManager?.disconnectRoot()
                    controller.refreshAllSilent()
                },
                onConnectShizuku = { requestPrivilegedBackend(AccessBackend.SHIZUKU) },
                onDisconnectShizuku = {
                    privilegedManager?.disconnectShizuku()
                    controller.refreshAllSilent()
                },
            )

            FluentHorizontalDivider()

            // 4. Main Workspace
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
                            onSelectLocation = controller::navigateToLocation,
                            isQuickAccessCustomized = settings.pinnedQuickAccess != null,
                            onOpenLocationInNewTab = { loc -> controller.addTab(loc.path, loc.backend) },
                            onPinQuickAccess = { loc -> toggleQuickAccessPin(loc.path, loc.title, loc.backend) },
                            onUnpinQuickAccess = { loc -> toggleQuickAccessPin(loc.path, loc.title, loc.backend) },
                            onMoveQuickAccess = ::moveQuickAccessItem,
                            onResetQuickAccess = ::resetQuickAccess,
                            modifier = Modifier.width(if (isExpanded) 216.dp else 188.dp),
                        )
                        FluentVerticalDivider()
                    }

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
                                    onPointerTypeDetected = controller::reportPointerDesktop,
                                    onFocusPane = { controller.focusPane(PaneId.PRIMARY) },
                                    onSelectSingle = { p -> controller.selectSingle(p, PaneId.PRIMARY) },
                                    onToggleSelect = { p -> controller.toggleSelection(p, PaneId.PRIMARY) },
                                    onSelectRange = { p -> controller.selectRange(p, PaneId.PRIMARY) },
                                    onMarqueeSelection = { ps -> controller.setMarqueeSelection(ps, PaneId.PRIMARY) },
                                    onClearSelection = { controller.clearSelection(PaneId.PRIMARY) },
                                    onOpenEntry = { e -> controller.openEntry(e, PaneId.PRIMARY, onOpenExternal) },
                                    onRequestContextMenu = { e, off ->
                                        contextMenu = ContextMenuRequest(PaneId.PRIMARY, e, off)
                                    },
                                    onClickSortColumn = { f -> controller.setSortField(f, PaneId.PRIMARY) },
                                    onResizeColumn = controller::resizeColumn,
                                    onRequestAllFilesPermission = onRequestAllFilesPermission,
                                    onConnectPrivileged = ::requestPrivilegedBackend,
                                    onDropPaths = { paths, copy -> controller.dropPathsIntoPane(paths, PaneId.PRIMARY, copy) },
                                    loadThumbnail = loadThumbnail,
                                    modifier = Modifier.weight(uiState.splitRatio),
                                )

                                Box(
                                    modifier = Modifier
                                        .width(8.dp)
                                        .fillMaxHeight()
                                        .testTag("split_divider")
                                        .background(colors.layerChrome)
                                        .pointerInput(totalCenterWidthPx) {
                                            detectHorizontalDragGestures { _, dragPx ->
                                                controller.updateSplitRatio(dragPx / totalCenterWidthPx)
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
                                    onPointerTypeDetected = controller::reportPointerDesktop,
                                    onFocusPane = { controller.focusPane(PaneId.SECONDARY) },
                                    onSelectSingle = { p -> controller.selectSingle(p, PaneId.SECONDARY) },
                                    onToggleSelect = { p -> controller.toggleSelection(p, PaneId.SECONDARY) },
                                    onSelectRange = { p -> controller.selectRange(p, PaneId.SECONDARY) },
                                    onMarqueeSelection = { ps -> controller.setMarqueeSelection(ps, PaneId.SECONDARY) },
                                    onClearSelection = { controller.clearSelection(PaneId.SECONDARY) },
                                    onOpenEntry = { e -> controller.openEntry(e, PaneId.SECONDARY, onOpenExternal) },
                                    onRequestContextMenu = { e, off ->
                                        contextMenu = ContextMenuRequest(PaneId.SECONDARY, e, off)
                                    },
                                    onClickSortColumn = { f -> controller.setSortField(f, PaneId.SECONDARY) },
                                    onResizeColumn = controller::resizeColumn,
                                    onRequestAllFilesPermission = onRequestAllFilesPermission,
                                    onConnectPrivileged = ::requestPrivilegedBackend,
                                    onDropPaths = { paths, copy -> controller.dropPathsIntoPane(paths, PaneId.SECONDARY, copy) },
                                    loadThumbnail = loadThumbnail,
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
                                onPointerTypeDetected = controller::reportPointerDesktop,
                                onFocusPane = { controller.focusPane(PaneId.PRIMARY) },
                                onSelectSingle = { p -> controller.selectSingle(p, PaneId.PRIMARY) },
                                onToggleSelect = { p -> controller.toggleSelection(p, PaneId.PRIMARY) },
                                onSelectRange = { p -> controller.selectRange(p, PaneId.PRIMARY) },
                                onMarqueeSelection = { ps -> controller.setMarqueeSelection(ps, PaneId.PRIMARY) },
                                onClearSelection = { controller.clearSelection(PaneId.PRIMARY) },
                                onOpenEntry = { e -> controller.openEntry(e, PaneId.PRIMARY, onOpenExternal) },
                                onRequestContextMenu = { e, off ->
                                    contextMenu = ContextMenuRequest(PaneId.PRIMARY, e, off)
                                },
                                onClickSortColumn = { f -> controller.setSortField(f, PaneId.PRIMARY) },
                                onResizeColumn = controller::resizeColumn,
                                onRequestAllFilesPermission = onRequestAllFilesPermission,
                                onConnectPrivileged = ::requestPrivilegedBackend,
                                onDropPaths = { paths, copy -> controller.dropPathsIntoPane(paths, PaneId.PRIMARY, copy) },
                                loadThumbnail = loadThumbnail,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        val menuReq = contextMenu
                        if (menuReq != null) {
                            val menuTab = if (menuReq.pane == PaneId.SECONDARY) uiState.secondaryTab else uiState.activePrimaryTab
                            val oppositePane = if (menuReq.pane == PaneId.PRIMARY) PaneId.SECONDARY else PaneId.PRIMARY
                            val transferPaths = if (menuReq.entry.path in menuTab.selectedPaths) {
                                menuTab.selectedPaths.toList()
                            } else {
                                listOf(menuReq.entry.path)
                            }
                            FluentMenuFlyout(
                                expanded = true,
                                onDismissRequest = { contextMenu = null },
                                offset = menuReq.offset,
                                entries = buildList {
                                    add(
                                        FluentMenuEntry(
                                            id = "ctx_open",
                                            label = if (menuReq.entry.isDirectory) "打开文件夹" else "使用外部应用打开",
                                            shortcut = "Enter",
                                            onClick = { controller.openEntry(menuReq.entry, menuReq.pane, onOpenExternal) },
                                        ),
                                    )
                                    if (!menuReq.entry.isDirectory) {
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_viewer",
                                                label = "内置查看器 (文本/JSON/Hex)",
                                                icon = FluentIcon.Terminal,
                                                onClick = { controller.openFileViewerDialog(menuReq.entry) },
                                            ),
                                        )
                                        if (ArchiveFormat.isSupportedArchive(menuReq.entry.name)) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_archive_browse",
                                                    label = "浏览与解压归档",
                                                    icon = FluentIcon.FolderAdd,
                                                    onClick = { controller.openArchiveBrowserDialog(menuReq.entry) },
                                                ),
                                            )
                                        }
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_checksum",
                                                label = "计算校验和 (MD5/SHA-256)",
                                                icon = FluentIcon.Shield,
                                                onClick = { controller.openChecksumDialog(menuReq.entry) },
                                            ),
                                        )
                                    } else {
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_open_new_tab",
                                                label = "在新标签页中打开",
                                                onClick = { controller.addTab(menuReq.entry.path, menuTab.backend) },
                                            ),
                                        )
                                        val pinned = isQuickPinned(menuReq.entry.path, menuTab.backend)
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_toggle_pin",
                                                label = if (pinned) "从快速访问取消固定" else "固定到快速访问",
                                                icon = FluentIcon.Pin,
                                                onClick = {
                                                    toggleQuickAccessPin(
                                                        menuReq.entry.path,
                                                        menuReq.entry.name,
                                                        menuTab.backend,
                                                    )
                                                },
                                            ),
                                        )
                                    }
                                    if (uiState.isSplitView) {
                                        add(FluentMenuEntry.divider("ctx_split_div"))
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_copy_other",
                                                label = "复制到对侧栏 (${transferPaths.size} 项)",
                                                icon = FluentIcon.Copy,
                                                onClick = { controller.dropPathsIntoPane(transferPaths, oppositePane, copyMode = true) },
                                            ),
                                        )
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_move_other",
                                                label = "移动到对侧栏 (${transferPaths.size} 项)",
                                                icon = FluentIcon.Cut,
                                                enabled = !menuTab.isReadOnlyMount,
                                                onClick = { controller.dropPathsIntoPane(transferPaths, oppositePane, copyMode = false) },
                                            ),
                                        )
                                    }
                                    add(FluentMenuEntry.divider("ctx_d1"))
                                    add(
                                        FluentMenuEntry(
                                            id = "ctx_cut",
                                            label = "剪切",
                                            icon = FluentIcon.Cut,
                                            shortcut = "Ctrl+X",
                                            enabled = !menuTab.isReadOnlyMount,
                                            onClick = { controller.cutSelection(menuReq.pane) },
                                        ),
                                    )
                                    add(
                                        FluentMenuEntry(
                                            id = "ctx_copy",
                                            label = "复制",
                                            icon = FluentIcon.Copy,
                                            shortcut = "Ctrl+C",
                                            onClick = { controller.copySelection(menuReq.pane) },
                                        ),
                                    )
                                    add(
                                        FluentMenuEntry(
                                            id = "ctx_copy_path",
                                            label = "复制完整路径",
                                            icon = FluentIcon.Copy,
                                            onClick = { copyPathToSystemClipboard(menuReq.entry.path) },
                                        ),
                                    )
                                    add(
                                        FluentMenuEntry(
                                            id = "ctx_pack_archive",
                                            label = "打包压缩 (${transferPaths.size} 项)",
                                            icon = FluentIcon.FolderAdd,
                                            enabled = !menuTab.isReadOnlyMount,
                                            onClick = {
                                                val targets = menuTab.entries.filter { it.path in transferPaths }.ifEmpty { listOf(menuReq.entry) }
                                                controller.openCreateArchiveDialog(targets)
                                            },
                                        ),
                                    )
                                    if (transferPaths.size > 1) {
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_batch_rename",
                                                label = "正则批量重命名 (${transferPaths.size} 项)",
                                                icon = FluentIcon.Rename,
                                                shortcut = "Ctrl+R",
                                                enabled = !menuTab.isReadOnlyMount,
                                                onClick = {
                                                    val targets = menuTab.entries.filter { it.path in transferPaths }
                                                    controller.openBatchRenameDialog(targets)
                                                },
                                            ),
                                        )
                                    }
                                    add(FluentMenuEntry.divider("ctx_d2"))
                                    add(
                                        FluentMenuEntry(
                                            id = "ctx_properties",
                                            label = "属性与权限",
                                            icon = FluentIcon.Info,
                                            shortcut = "Alt+Enter",
                                            onClick = { controller.openPropertiesDialog(menuReq.entry) },
                                        ),
                                    )
                                    add(
                                        FluentMenuEntry(
                                            id = "ctx_rename",
                                            label = "重命名",
                                            icon = FluentIcon.Rename,
                                            shortcut = "F2",
                                            enabled = !menuTab.isReadOnlyMount,
                                            onClick = { controller.openRenameDialog(menuReq.entry) },
                                        ),
                                    )
                                    add(
                                        FluentMenuEntry(
                                            id = "ctx_delete",
                                            label = "删除",
                                            icon = FluentIcon.Delete,
                                            shortcut = "Del",
                                            danger = true,
                                            enabled = !menuTab.isReadOnlyMount,
                                            onClick = { controller.openDeleteDialog(listOf(menuReq.entry)) },
                                        ),
                                    )
                                },
                            )
                        }

                        // Bottom-right overlay stack: Job Progress Card + InfoBar
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(14.dp),
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val message = uiState.infoMessage
                            if (message != null) {
                                FluentInfoBar(
                                    message = message,
                                    onDismiss = controller::dismissInfo,
                                    modifier = Modifier.testTag("info_bar"),
                                )
                            }
                            if (jobManager != null && jobState.hasVisibleJobs) {
                                FluentJobProgressCard(
                                    jobState = jobState,
                                    onToggleExpanded = jobManager::togglePanelExpanded,
                                    onTogglePause = jobManager::togglePause,
                                    onCancelJob = jobManager::cancelJob,
                                    onDismissJob = jobManager::dismissJob,
                                    onClearFinished = jobManager::clearFinishedJobs,
                                )
                            }
                        }
                    }

                    if (isExpanded && uiState.showDetailsPane && !uiState.isSplitView) {
                        FluentVerticalDivider()
                        FluentDetailsPane(
                            tab = focusedTab,
                            capabilities = capabilities,
                            windowWidthDp = windowWidthDp,
                            windowHeightDp = windowHeightDp,
                            supportsWriteMutations = controller.repository.supportsWriteMutations,
                            onCopyPath = ::copyPathToSystemClipboard,
                            onRenameEntry = { entry -> controller.openRenameDialog(entry) },
                            onOpenExternal = onOpenExternal,
                            onOpenProperties = { entry -> controller.openPropertiesDialog(entry) },
                            onOpenViewer = { entry -> controller.openFileViewerDialog(entry) },
                            onOpenArchive = { entry -> controller.openArchiveBrowserDialog(entry) },
                            onOpenChecksum = { entry -> controller.openChecksumDialog(entry) },
                            isPathPinned = ::isQuickPinned,
                            onTogglePinPath = ::toggleQuickAccessPin,
                            measureFolderSize = folderSizeEngine::measureDirectory,
                            loadEntryDetails = controller.repository::loadEntryDetails,
                            loadThumbnail = loadThumbnail,
                            modifier = Modifier.width(292.dp),
                        )
                    }
                }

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
                                controller.navigateToLocation(loc)
                            },
                            isQuickAccessCustomized = settings.pinnedQuickAccess != null,
                            onOpenLocationInNewTab = { loc ->
                                compactDrawerOpen = false
                                controller.addTab(loc.path, loc.backend)
                            },
                            onPinQuickAccess = { loc -> toggleQuickAccessPin(loc.path, loc.title, loc.backend) },
                            onUnpinQuickAccess = { loc -> toggleQuickAccessPin(loc.path, loc.title, loc.backend) },
                            onMoveQuickAccess = ::moveQuickAccessItem,
                            onResetQuickAccess = ::resetQuickAccess,
                            modifier = Modifier
                                .width(248.dp)
                                .clickable(enabled = false, onClick = {}),
                        )
                    }
                }
            }

            FluentHorizontalDivider()

            FluentStatusBar(
                tab = focusedTab,
                clipboard = uiState.clipboard,
                viewMode = uiState.viewMode,
                inputMode = uiState.inputMode,
                effectiveDesktop = uiState.effectiveDesktopInteraction,
                onCycleInputMode = controller::cycleInputMode,
                onSelectViewMode = controller::setViewMode,
            )
        }

        // Conflict Resolution Modal Dialog
        val conflict = jobState.activeConflict
        if (conflict != null && jobManager != null) {
            FluentConflictDialog(
                prompt = conflict,
                onResolve = jobManager::resolveConflict,
                onCancelJob = { jobManager.cancelJob(conflict.jobId) },
            )
        }

        when (val dialog = uiState.activeDialog) {
            is ExplorerDialogState.CreateItem -> {
                var inputName by remember(dialog) {
                    mutableStateOf(if (dialog.isDirectory) "新建文件夹" else "untitled.txt")
                }
                FluentDialog(
                    title = if (dialog.isDirectory) "新建文件夹" else "新建空文件",
                    onDismissRequest = controller::dismissDialog,
                    confirmLabel = "创建",
                    confirmEnabled = inputName.isNotBlank(),
                    onConfirm = { controller.confirmCreateItem(inputName, dialog.isDirectory) },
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
            is ExplorerDialogState.CreateSymlink -> {
                FluentCreateSymlinkDialog(
                    parentPath = focusedTab.path,
                    onDismiss = controller::dismissDialog,
                    onConfirm = { name, target -> controller.confirmCreateSymlink(name, target) },
                )
            }
            is ExplorerDialogState.Properties -> {
                FluentPropertiesDialog(
                    entry = dialog.targetEntry,
                    backend = dialog.backend,
                    isReadOnlyMount = dialog.isReadOnlyMount,
                    loadDetails = controller.repository::loadEntryDetails,
                    measureFolderSize = folderSizeEngine::measureDirectory,
                    onDismiss = controller::dismissDialog,
                    onApply = { mode, uid, gid, selinux ->
                        controller.confirmApplyAttributes(
                            path = dialog.targetEntry.path,
                            backend = dialog.backend,
                            chmodMode = mode,
                            chownUid = uid,
                            chownGid = gid,
                            selinuxContext = selinux,
                        )
                    },
                )
            }
            is ExplorerDialogState.Rename -> {
                var inputName by remember(dialog) { mutableStateOf(dialog.targetEntry.name) }
                FluentDialog(
                    title = "重命名",
                    onDismissRequest = controller::dismissDialog,
                    confirmLabel = "确定",
                    confirmEnabled = inputName.isNotBlank() && inputName != dialog.targetEntry.name,
                    onConfirm = { controller.confirmRename(dialog.targetEntry.path, inputName) },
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
                    onDismissRequest = controller::dismissDialog,
                    warningBanner = if (dialog.isRootContext) {
                        "当前处于 Root 上下文，请仔细核对路径范围，删除后无法从系统回收站恢复。"
                    } else {
                        null
                    },
                    confirmLabel = "删除",
                    confirmVariant = FluentButtonVariant.DANGER,
                    onConfirm = { controller.confirmDelete(dialog.targets) },
                ) {
                    BasicText(
                        text = previewNames,
                        style = typography.monoCaption.copy(color = colors.textPrimary),
                    )
                }
            }
            is ExplorerDialogState.RecursiveSearch -> {
                FluentSearchDialog(
                    initialRootPath = dialog.rootPath,
                    backend = dialog.backend,
                    initialIncludeHidden = dialog.includeHidden,
                    searchEngine = searchEngine,
                    onDismiss = controller::dismissDialog,
                    onNavigateToResult = controller::navigateToSearchResult,
                )
            }
            is ExplorerDialogState.ArchiveBrowser -> {
                FluentArchiveBrowserDialog(
                    entry = dialog.targetEntry,
                    backend = dialog.backend,
                    isReadOnlyMount = dialog.isReadOnlyMount,
                    resolveOps = ::resolveOps,
                    onDismiss = controller::dismissDialog,
                    onExtracted = { outDir, count ->
                        controller.dismissDialog()
                        controller.refreshAllSilent()
                        controller.showInfo("已解压 $count 项到: $outDir")
                    },
                )
            }
            is ExplorerDialogState.CreateArchive -> {
                FluentCreateArchiveDialog(
                    targets = dialog.targets,
                    parentDir = dialog.parentDir,
                    backend = dialog.backend,
                    resolveOps = ::resolveOps,
                    onDismiss = controller::dismissDialog,
                    onCreated = { outPath, count ->
                        controller.dismissDialog()
                        controller.refreshAllSilent()
                        controller.showInfo("已打包 $count 项到: $outPath")
                    },
                )
            }
            is ExplorerDialogState.Checksum -> {
                FluentChecksumDialog(
                    entry = dialog.targetEntry,
                    backend = dialog.backend,
                    resolveOps = ::resolveOps,
                    onCopyText = ::copyTextToSystemClipboard,
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.FileViewer -> {
                FluentFileViewerDialog(
                    entry = dialog.targetEntry,
                    backend = dialog.backend,
                    resolveOps = ::resolveOps,
                    onCopyText = ::copyTextToSystemClipboard,
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.BatchRename -> {
                FluentBatchRenameDialog(
                    targets = dialog.targets,
                    siblingNamesInDir = dialog.siblingNames,
                    onDismiss = controller::dismissDialog,
                    onApply = controller::confirmBatchRename,
                )
            }
            ExplorerDialogState.ShortcutsHelp -> {
                FluentDialog(
                    title = "键鼠操作与快捷键",
                    onDismissRequest = controller::dismissDialog,
                    confirmLabel = "知道了",
                    dismissLabel = null,
                    onConfirm = controller::dismissDialog,
                ) {
                    val shortcuts = listOf(
                        "Ctrl+L" to "编辑地址栏路径",
                        "Ctrl+F / Ctrl+Shift+F" to "目录实时过滤 / C++ 原生递归搜索",
                        "Ctrl+T / Ctrl+W / Ctrl+Tab" to "新建 / 关闭 / 切换标签页",
                        "Ctrl+Shift+S" to "开启或关闭双栏 Split View",
                        "Alt+← / Alt+→ / Backspace" to "后退 / 前进 / 上一级目录",
                        "Ctrl+C / X / V / A" to "复制 / 剪切 / 粘贴 / 全选",
                        "Ctrl+Shift+N / F2 / Ctrl+R / Del" to "新建 / 重命名 / 批量重命名 / 删除",
                        "Alt+Enter" to "属性与权限 (chmod / chown / SELinux)",
                        "Ctrl+H / Space / F5 / F1 (Ctrl+/)" to "隐藏项 / 详情栏 / 刷新 / 快捷键说明",
                        "Ctrl+," to "打开设置",
                        "鼠标拖拽空白处 / 双栏拖放" to "矩形框选 / 跨栏拖拽移动",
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
            ExplorerDialogState.Settings -> {
                FluentSettingsDialog(
                    settings = settings,
                    hasSavedSession = hasSavedSession,
                    onUpdateSettings = onUpdateSettings,
                    onClearSavedSession = {
                        onClearSavedSession()
                        controller.showInfo("已清除保存的历史标签页会话")
                    },
                    onResetDefaults = {
                        onResetSettings()
                        controller.showInfo("已恢复默认设置")
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            null -> Unit
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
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
    onRequestAllFilesPermission: () -> Unit,
    onConnectPrivileged: (AccessBackend) -> Unit,
    onDropPaths: (List<String>, Boolean) -> Unit,
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)?,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var isDropTargetHovered by remember { mutableStateOf(false) }

    val dndTarget = remember(tab.path) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                isDropTargetHovered = true
            }

            override fun onExited(event: DragAndDropEvent) {
                isDropTargetHovered = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                isDropTargetHovered = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                isDropTargetHovered = false
                val clip = event.toAndroidDragEvent().clipData ?: return false
                if (clip.itemCount <= 0) return false
                val payload = clip.getItemAt(0)?.text?.toString() ?: return false
                val paths = payload.lineSequence().map { it.trim() }.filter { it.startsWith("/") }.toList()
                if (paths.isEmpty()) return false
                onDropPaths(paths, false)
                return true
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .testTag("pane_${paneId.name.lowercase()}")
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event ->
                    event.mimeTypes().any { it == FTS_DND_MIME || it == ClipDescription.MIMETYPE_TEXT_PLAIN }
                },
                target = dndTarget,
            ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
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
                    if (tab.selectedPaths.isNotEmpty() && !tab.isReadOnlyMount) {
                        val selectedList = tab.selectedPaths.toList()
                        Box(
                            modifier = Modifier
                                .testTag("pane_drag_chip_${paneId.name.lowercase()}")
                                .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                                .background(colors.accentSubtle)
                                .border(
                                    FluentTokens.StrokeWidth,
                                    colors.accent.copy(alpha = 0.45f),
                                    RoundedCornerShape(FluentTokens.CornerSmall),
                                )
                                .dragAndDropSource(
                                    transferData = {
                                        val desc = ClipDescription(
                                            "FTS Files (${selectedList.size})",
                                            arrayOf(FTS_DND_MIME, ClipDescription.MIMETYPE_TEXT_PLAIN),
                                        )
                                        val clip = ClipData(desc, ClipData.Item(selectedList.joinToString("\n")))
                                        DragAndDropTransferData(
                                            clipData = clip,
                                            flags = View.DRAG_FLAG_GLOBAL,
                                        )
                                    },
                                )
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            BasicText(
                                text = "长按拖放 ${selectedList.size} 项",
                                style = typography.micro.copy(color = colors.accent),
                            )
                        }
                    }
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
                onRequestAllFilesPermission = onRequestAllFilesPermission,
                onConnectPrivileged = onConnectPrivileged,
                loadThumbnail = loadThumbnail,
                modifier = Modifier.weight(1f),
            )
        }

        if (isDropTargetHovered) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.accentSubtle)
                    .border(2.dp, colors.accent, RoundedCornerShape(FluentTokens.CornerSmall)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                        .background(colors.flyoutSurface)
                        .border(FluentTokens.StrokeWidth, colors.accent, RoundedCornerShape(FluentTokens.CornerLarge))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    BasicText(
                        text = "松开以移动到 ${tab.path}",
                        style = typography.bodyStrong.copy(color = colors.accent),
                    )
                }
            }
        }
    }
}
