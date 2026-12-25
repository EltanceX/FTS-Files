package io.github.eltancex.ftsfilemanager.ui.explorer

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.view.DragEvent
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.archive.ArchiveClipboardTransfer
import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.archive.ArchiveMetadataFormatter
import io.github.eltancex.ftsfilemanager.archive.ArchivePasswordRequiredException
import io.github.eltancex.ftsfilemanager.archive.ArchiveVirtualNode
import io.github.eltancex.ftsfilemanager.dnd.ExternalDropImporter
import io.github.eltancex.ftsfilemanager.dnd.ParsedDropPayload
import io.github.eltancex.ftsfilemanager.dnd.SystemDragAndDrop
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.FileJobManager
import io.github.eltancex.ftsfilemanager.jobs.JobManagerUiState
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.BuiltInTargetCompatibility
import io.github.eltancex.ftsfilemanager.open.ExternalOpenResult
import io.github.eltancex.ftsfilemanager.open.ExternalOpener
import io.github.eltancex.ftsfilemanager.open.FileContentInspector
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.player.BuiltInAudioController
import io.github.eltancex.ftsfilemanager.player.BuiltInVideoController
import io.github.eltancex.ftsfilemanager.ui.player.FluentVideoPlayerOverlay
import io.github.eltancex.ftsfilemanager.terminal.TerminalBackendResolver
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionManager
import io.github.eltancex.ftsfilemanager.privileged.BackendAwareOpsProvider
import io.github.eltancex.ftsfilemanager.privileged.ConnectionPhase
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedConnectionsState
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.search.ActiveDirectoryWatcher
import io.github.eltancex.ftsfilemanager.search.FileSearchEngine
import io.github.eltancex.ftsfilemanager.settings.AppBuildInfo
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DetailsColumnConfig
import io.github.eltancex.ftsfilemanager.settings.PaneLayoutBounds
import io.github.eltancex.ftsfilemanager.settings.QuickAccessManager
import io.github.eltancex.ftsfilemanager.shortcut.DesktopShortcutManager
import io.github.eltancex.ftsfilemanager.shortcut.ShortcutLaunchRequest
import io.github.eltancex.ftsfilemanager.shortcut.ShortcutPinOutcome
import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropAction
import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropDecision
import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropOptionsLogic
import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropRequest
import io.github.eltancex.ftsfilemanager.ui.archive.FluentArchiveDropOptionsDialog
import io.github.eltancex.ftsfilemanager.ui.archive.FluentArchivePane
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentApkInstallDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentAppExtractorDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentArchiveBrowserDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentBatchRenameDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentChecksumDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentCreateArchiveDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentFileViewerDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentHexEditorDialog
import io.github.eltancex.ftsfilemanager.ui.devtools.FluentSearchDialog
import io.github.eltancex.ftsfilemanager.ui.diagnostics.FluentErrorReportDialog
import io.github.eltancex.ftsfilemanager.ui.editor.FluentTextEditorDialog
import io.github.eltancex.ftsfilemanager.ui.open.FluentOpenWithDialog
import io.github.eltancex.ftsfilemanager.ui.player.FluentMiniAudioBar
import io.github.eltancex.ftsfilemanager.ui.player.FluentMusicPlayerDialog
import io.github.eltancex.ftsfilemanager.ui.terminal.FluentMiniTerminalBar
import io.github.eltancex.ftsfilemanager.ui.terminal.FluentTerminalDialog
import io.github.eltancex.ftsfilemanager.ui.remote.FluentRemoteProfileDialog
import io.github.eltancex.ftsfilemanager.ui.settings.FluentSettingsDialog
import io.github.eltancex.ftsfilemanager.ui.settings.openExternalBrowserUrl
import io.github.eltancex.ftsfilemanager.ui.viewer.FluentImageViewerDialog
import io.github.eltancex.ftsfilemanager.ui.viewer.FluentFontViewerDialog
import io.github.eltancex.ftsfilemanager.ui.viewer.FluentPdfViewerDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBreadcrumbBar
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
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
import io.github.eltancex.ftsfilemanager.ui.jobs.FluentConflictDialog
import io.github.eltancex.ftsfilemanager.ui.jobs.FluentJobProgressCard
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.ClipboardMode
import io.github.eltancex.ftsfilemanager.vfs.FolderSizeEngine
import io.github.eltancex.ftsfilemanager.vfs.FolderSizeSnapshot
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.RightPaneMode
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun Context.findHostActivity(): Activity? {
    var cur: Context? = this
    while (cur is ContextWrapper) {
        if (cur is Activity) return cur
        cur = cur.baseContext
    }
    return cur as? Activity
}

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
    remoteManager: RemoteConnectionManager? = null,
    onRequestAllFilesPermission: () -> Unit = {},
    onOpenNewWindow: (String) -> Unit = {},
    onOpenExternal: (FsEntry) -> Unit = {},
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)? = null,
    loadDetailsThumbnail: (suspend (FsEntry, AccessBackend, Int) -> ImageBitmap?)? = null,
    getCachedThumbnail: ((FsEntry, Int) -> ImageBitmap?)? = null,
    settings: AppSettings = AppSettings(),
    hasSavedSession: Boolean = false,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit = {},
    onClearSavedSession: () -> Unit = {},
    onResetSettings: () -> Unit = {},
    onRequestExitApp: (onBeforeFinish: () -> Unit) -> Unit = { it() },
    pendingShortcutLaunch: ShortcutLaunchRequest? = null,
    onConsumeShortcutLaunch: () -> Unit = {},
    onRegisterHardwareKeyHandler: (((AndroidKeyEvent) -> Boolean)?) -> Unit = {},
) {
    val uiState by controller.uiState.collectAsState()
    val undoState by controller.undoState.collectAsState()
    val jobState = jobManager?.uiState?.collectAsState()?.value ?: JobManagerUiState()
    val privilegedState = privilegedManager?.state?.collectAsState()?.value ?: PrivilegedConnectionsState()
    val remoteProfiles = remoteManager?.profiles?.collectAsState()?.value ?: emptyList()
    val remoteConnStates = remoteManager?.connectionStates?.collectAsState()?.value ?: emptyMap()
    val connectedRemoteIds = remember(remoteConnStates) {
        remoteConnStates.filterValues { it.isConnected }.keys
    }
    val focusedTab = uiState.focusedTab
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val context = LocalContext.current
    val hostView = LocalView.current
    val focusManager = LocalFocusManager.current
    val hostActivity = remember(context) { context.findHostActivity() }
    val uiScope = rememberCoroutineScope()
    val rootFocusRequester = remember { FocusRequester() }
    val filterFocusRequester = remember { FocusRequester() }
    var isFilterFocused by remember { mutableStateOf(false) }
    var activeGridColumns by remember { mutableIntStateOf(4) }
    var liveLeftSidebarWidthDp by remember { mutableFloatStateOf(settings.leftSidebarWidthDp) }
    var liveDetailsPaneWidthDp by remember { mutableFloatStateOf(settings.detailsPaneWidthDp) }
    var livePreviewPaneWidthDp by remember { mutableFloatStateOf(settings.previewPaneWidthDp) }
    LaunchedEffect(settings.leftSidebarWidthDp) {
        liveLeftSidebarWidthDp = PaneLayoutBounds.clampLeftSidebarWidth(settings.leftSidebarWidthDp)
    }
    LaunchedEffect(settings.detailsPaneWidthDp) {
        liveDetailsPaneWidthDp = PaneLayoutBounds.clampDetailsPaneWidth(settings.detailsPaneWidthDp)
    }
    LaunchedEffect(settings.previewPaneWidthDp) {
        livePreviewPaneWidthDp = settings.previewPaneWidthDp.coerceIn(
            PaneLayoutBounds.MIN_PREVIEW_PANE_DP,
            PaneLayoutBounds.MAX_PREVIEW_PANE_DP,
        )
    }
    val searchEngine = remember(controller.repository, privilegedManager) {
        FileSearchEngine(controller.repository, privilegedManager)
    }
    val folderSizeEngine = remember(controller.repository, privilegedManager) {
        FolderSizeEngine(controller.repository, privilegedManager)
    }

    val focusedSelectionKey = buildSelectionSizeKey(focusedTab)
    var selectionSizeState by remember { mutableStateOf(SelectionSizeState()) }
    var selectionMeasureRequestedKey by remember { mutableStateOf("") }
    var selectionMeasureRunSeq by remember { mutableIntStateOf(0) }

    fun startManualSelectionSizeMeasure() {
        val selected = focusedTab.selectedEntries
        if (selected.isEmpty() || focusedSelectionKey.isEmpty()) return
        selectionMeasureRequestedKey = focusedSelectionKey
        selectionMeasureRunSeq++
    }

    fun cancelManualSelectionSizeMeasure() {
        selectionMeasureRequestedKey = ""
        val cur = selectionSizeState
        if (cur.selectionKey == focusedSelectionKey && cur.isMeasuring) {
            selectionSizeState = cur.copy(
                snapshot = (cur.snapshot ?: FolderSizeSnapshot()).copy(isCancelled = true, isCompleted = true),
                isMeasuring = false,
                isManualPending = false,
            )
        }
    }

    LaunchedEffect(focusedSelectionKey) {
        val selected = focusedTab.selectedEntries
        if (selected.isEmpty() || focusedSelectionKey.isEmpty()) {
            selectionMeasureRequestedKey = ""
            selectionSizeState = SelectionSizeState()
            return@LaunchedEffect
        }
        val dirCount = selected.count { it.isDirectory }
        val fileCount = selected.size - dirCount
        val directFileBytes = selected.asSequence()
            .filter { !it.isDirectory }
            .mapNotNull { it.sizeBytes }
            .sum()
        if (dirCount == 0) {
            selectionMeasureRequestedKey = ""
            selectionSizeState = SelectionSizeState(
                selectionKey = focusedSelectionKey,
                itemCount = selected.size,
                selectedFileCount = fileCount,
                selectedDirCount = 0,
                directFileBytes = directFileBytes,
                snapshot = FolderSizeSnapshot(
                    logicalBytes = directFileBytes,
                    fileCount = fileCount.toLong(),
                    dirCount = 0L,
                    isCompleted = true,
                ),
                isMeasuring = false,
                isManualPending = false,
            )
        } else {
            // Never auto-crawl folders on selection; wait for explicit user click
            selectionMeasureRequestedKey = ""
            selectionSizeState = SelectionSizeState(
                selectionKey = focusedSelectionKey,
                itemCount = selected.size,
                selectedFileCount = fileCount,
                selectedDirCount = dirCount,
                directFileBytes = directFileBytes,
                snapshot = null,
                isMeasuring = false,
                isManualPending = true,
            )
        }
    }

    LaunchedEffect(focusedSelectionKey, selectionMeasureRequestedKey, selectionMeasureRunSeq) {
        if (selectionMeasureRunSeq == 0 || selectionMeasureRequestedKey != focusedSelectionKey || focusedSelectionKey.isEmpty()) {
            return@LaunchedEffect
        }
        val selected = focusedTab.selectedEntries
        if (selected.isEmpty()) return@LaunchedEffect
        val dirCount = selected.count { it.isDirectory }
        val fileCount = selected.size - dirCount
        val directFileBytes = selected.asSequence()
            .filter { !it.isDirectory }
            .mapNotNull { it.sizeBytes }
            .sum()
        val backend = focusedTab.backend

        selectionSizeState = SelectionSizeState(
            selectionKey = focusedSelectionKey,
            itemCount = selected.size,
            selectedFileCount = fileCount,
            selectedDirCount = dirCount,
            directFileBytes = directFileBytes,
            snapshot = null,
            isMeasuring = true,
            isManualPending = false,
        )
        folderSizeEngine.measureEntries(selected, backend).collect { snap ->
            selectionSizeState = SelectionSizeState(
                selectionKey = focusedSelectionKey,
                itemCount = selected.size,
                selectedFileCount = fileCount,
                selectedDirCount = dirCount,
                directFileBytes = directFileBytes,
                snapshot = snap,
                isMeasuring = !snap.isCompleted,
                isManualPending = false,
            )
        }
    }
    val opsProvider = remember(privilegedManager, remoteManager) {
        privilegedManager?.let { BackendAwareOpsProvider(it, remoteManager) }
    }
    fun resolveOps(backend: AccessBackend): PosixOpsAdapter =
        opsProvider?.resolveSingleAdapter(backend) ?: DefaultPosixOpsAdapter()

    val audioController = remember(context, privilegedManager, remoteManager) {
        BuiltInAudioController(
            context = context,
            privilegedManager = privilegedManager,
            resolveOps = ::resolveOps,
            remoteManager = remoteManager,
            initialAllowConcurrentPlayback = settings.allowConcurrentAudioPlayback,
            initialRelativeVolume = settings.audioRelativeVolume,
            initialMidiSoundFontPath = settings.midiSoundFontPath,
            onPersistAudioSettings = { allowConcurrent, relativeVol ->
                onUpdateSettings { cur ->
                    cur.copy(
                        allowConcurrentAudioPlayback = allowConcurrent,
                        audioRelativeVolume = relativeVol,
                    )
                }
            },
            onPersistMidiSoundFontPath = { sf2Path ->
                onUpdateSettings { cur ->
                    cur.copy(midiSoundFontPath = sf2Path)
                }
            },
        )
    }
    LaunchedEffect(settings.midiSoundFontPath) {
        audioController.syncExternalMidiSoundFontPath(settings.midiSoundFontPath)
    }
    DisposableEffect(audioController) {
        onDispose { audioController.dispose() }
    }
    val audioState by audioController.state.collectAsState()

    val videoController = remember(context, privilegedManager, remoteManager, audioController) {
        BuiltInVideoController(
            context = context,
            privilegedManager = privilegedManager,
            remoteManager = remoteManager,
            resolveOps = ::resolveOps,
            onBeforeStartPlayback = {
                audioController.pauseForInAppMedia("已为内置视频播放暂停音乐")
            },
        )
    }
    DisposableEffect(videoController) {
        onDispose { videoController.dispose() }
    }
    val videoState by videoController.state.collectAsState()

    val terminalManager = remember(privilegedManager, remoteManager) {
        TerminalSessionManager(
            privilegedManager = privilegedManager,
            remoteManager = remoteManager,
            onClipboardCopy = { text ->
                val mgr = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                mgr?.setPrimaryClip(ClipData.newPlainText("terminal", text))
                controller.showInfo("已复制终端选中文本")
            },
        )
    }
    DisposableEffect(terminalManager) {
        onDispose { terminalManager.disposeAll() }
    }
    // Isolate terminal state changes (cols/rows, sticky modifiers, tab switches) from recomposing ExplorerScreen
    val terminalStateHolder = terminalManager.state.collectAsState()
    val hasActiveTerminal by remember(terminalManager) {
        derivedStateOf { terminalStateHolder.value.hasActiveSessions }
    }
    val runningTerminalCount by remember(terminalManager) {
        derivedStateOf { terminalStateHolder.value.runningCount }
    }
    val isTerminalExpanded by remember(terminalManager) {
        derivedStateOf { terminalStateHolder.value.hasActiveSessions && terminalStateHolder.value.isDialogExpanded }
    }

    fun openTerminalAt(path: String, backend: AccessBackend, forceNewTab: Boolean = true) {
        val profileId = PathFormat.remoteProfileId(path)
        val profileName = profileId?.let { id -> remoteProfiles.firstOrNull { it.id == id }?.displayName }
        val spec = TerminalBackendResolver.resolveDefaultSpec(
            tabPath = path,
            tabBackend = backend,
            rootConnected = privilegedState.root.isConnected,
            shizukuConnected = privilegedState.shizuku.isConnected,
            remoteProfileName = profileName,
        )
        terminalManager.openSession(spec, forceNewTab = forceNewTab)
    }

    fun readTextFromSystemClipboard(): String? {
        val mgr = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = mgr.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }

    fun openAudioInBuiltInPlayer(entry: FsEntry, pane: PaneId = uiState.activePane) {
        val tab = if (pane == PaneId.SECONDARY && uiState.isSplitView) {
            uiState.secondaryTab
        } else {
            uiState.activePrimaryTab
        }
        audioController.playTrack(
            entry = entry,
            siblingEntries = tab.entries,
            backend = tab.backend,
            directoryPath = tab.path,
            expandDialog = true,
        )
    }

    fun openVideoInBuiltInPlayer(entry: FsEntry, pane: PaneId = uiState.activePane) {
        val tab = if (pane == PaneId.SECONDARY && uiState.isSplitView) {
            uiState.secondaryTab
        } else {
            uiState.activePrimaryTab
        }
        videoController.playVideo(
            entry = entry,
            siblingEntries = tab.entries,
            backend = tab.backend,
            directoryPath = tab.path,
        )
    }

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

    val baseNavSections = remember(
        controller,
        privilegedState.root.phase,
        privilegedState.root.mounts.size,
        privilegedState.shizuku.phase,
        remoteProfiles,
    ) {
        controller.repository.navigationSections()
    }
    val remoteRootLabelResolver: (String) -> String? = remember(remoteProfiles) {
        { profileId ->
            remoteProfiles.firstOrNull { it.id == profileId }?.let { p ->
                "${p.protocol.name} · ${p.displayName}"
            }
        }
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

    fun startEntryDrag(entry: FsEntry, tab: TabState): Boolean {
        val targets = if (entry.path in tab.selectedPaths) {
            tab.selectedEntries.ifEmpty { listOf(entry) }
        } else {
            listOf(entry)
        }
        return SystemDragAndDrop.startSystemFileDrag(
            view = hostView,
            context = context,
            entries = targets,
            sourceBackend = tab.backend,
            isRealFileSystem = controller.repository.isRealFileSystem,
            darkTheme = isDarkTheme,
        )
    }

    fun startSelectedDrag(tab: TabState): Boolean {
        val targets = tab.selectedEntries
        if (targets.isEmpty()) return false
        return SystemDragAndDrop.startSystemFileDrag(
            view = hostView,
            context = context,
            entries = targets,
            sourceBackend = tab.backend,
            isRealFileSystem = controller.repository.isRealFileSystem,
            darkTheme = isDarkTheme,
        )
    }

    fun startArchiveDrag(
        session: ArchivePaneSession,
        nodes: List<ArchiveVirtualNode>,
        password: String?,
        pane: PaneId,
    ): Boolean {
        if (nodes.isEmpty()) return false
        return SystemDragAndDrop.startArchiveEntryDrag(
            view = hostView,
            context = context,
            archivePath = session.archivePath,
            archiveName = session.archiveName,
            archiveBackend = session.archiveBackend,
            nodes = nodes,
            baseVirtualDir = session.virtualDir,
            password = password,
            sourcePaneName = pane.name,
            darkTheme = isDarkTheme,
        )
    }

    fun handleDropOnArchiveTarget(
        dragEvent: DragEvent,
        targetArchivePath: String,
        targetArchiveName: String,
        targetArchiveBackend: AccessBackend,
        targetVirtualDir: String,
        targetPane: PaneId,
        targetIsMutableZip: Boolean,
        targetIsReadOnlyMount: Boolean,
        targetExistingPassword: String?,
    ): Boolean {
        val parsed = SystemDragAndDrop.parseDropEvent(dragEvent) ?: return false
        return when (parsed) {
            is ParsedDropPayload.ArchiveEntries -> {
                val normSource = PathFormat.normalizePosixPath(parsed.archivePath)
                val normTarget = PathFormat.normalizePosixPath(targetArchivePath)
                if (normSource == normTarget) {
                    false
                } else {
                    controller.showInfo("暂不支持压缩包间直接互拖，请先拖出到目标文件夹")
                    false
                }
            }
            is ParsedDropPayload.InternalPaths -> {
                val req = ArchiveDropOptionsLogic.buildRequest(
                    targetArchivePath = targetArchivePath,
                    targetArchiveName = targetArchiveName,
                    targetArchiveBackend = targetArchiveBackend,
                    targetVirtualDir = targetVirtualDir,
                    targetPane = targetPane,
                    targetIsMutableZip = targetIsMutableZip,
                    targetIsReadOnlyMount = targetIsReadOnlyMount,
                    targetExistingPassword = targetExistingPassword,
                    rawSourcePaths = parsed.paths,
                    sourceBackend = parsed.sourceBackend,
                )
                if (req == null) {
                    controller.showInfo("拖入项仅包含当前压缩包自身，已忽略")
                    return false
                }
                controller.openArchiveDropOptionsDialog(req)
                true
            }
            is ParsedDropPayload.ExternalUris -> {
                if (!targetIsMutableZip || !controller.repository.isRealFileSystem || !controller.repository.supportsWriteMutations) {
                    controller.showInfo("仅非分卷可写 .zip 支持外部文件拖入添加")
                    return false
                }
                val permissions = ExternalDropImporter.acquirePermissionsSync(hostActivity, dragEvent)
                controller.showInfo("正在将 ${parsed.uris.size} 个外部项目添加到 $targetArchiveName…")
                uiScope.launch {
                    val stageDir = File(context.cacheDir, "fts_arc_ext_drop_${System.nanoTime()}").apply { mkdirs() }
                    try {
                        val imported = withContext(Dispatchers.IO) {
                            ExternalDropImporter.importExternalUris(
                                context = context,
                                permissions = permissions,
                                uris = parsed.uris,
                                targetDirPath = PathFormat.normalizePosixPath(stageDir.absolutePath),
                                ops = DefaultPosixOpsAdapter(),
                            )
                        }
                        if (imported.importedPaths.isEmpty()) {
                            controller.showInfo("外部拖入失败: ${imported.firstError ?: "无法读取来源 URI"}")
                            return@launch
                        }
                        val addRes = withContext(Dispatchers.IO) {
                            runCatching {
                                ArchiveEngine().addEntriesToZip(
                                    archivePath = targetArchivePath,
                                    sourcePaths = imported.importedPaths,
                                    targetVirtualDir = targetVirtualDir,
                                    archiveOps = resolveOps(targetArchiveBackend),
                                    sourceOps = DefaultPosixOpsAdapter(),
                                    existingPassword = targetExistingPassword,
                                )
                            }
                        }
                        addRes.fold(
                            onSuccess = { op ->
                                controller.reloadMatchingArchiveSessions(targetArchivePath)
                                controller.refreshAllSilent()
                                controller.showInfo("已向 $targetArchiveName 添加 ${op.entryCount} 个外部文件")
                            },
                            onFailure = { err ->
                                controller.showInfo(err.message ?: "添加外部文件到压缩包失败")
                            },
                        )
                    } finally {
                        runCatching { stageDir.deleteRecursively() }
                    }
                }
                true
            }
            is ParsedDropPayload.ExternalPlainText -> false
        }
    }

    fun executeArchiveDropDecision(request: ArchiveDropRequest, decision: ArchiveDropDecision) {
        controller.dismissDialog()
        when (decision.action) {
            ArchiveDropAction.OPEN_ARCHIVE -> {
                val archivePath = request.droppedFirstSupportedArchivePath ?: return
                val archiveName = PathFormat.fileName(archivePath)
                uiScope.launch {
                    val fileSize = withContext(Dispatchers.IO) {
                        runCatching { resolveOps(request.sourceBackend).fileSizeNoFollow(archivePath) ?: -1L }
                            .getOrDefault(-1L)
                    }
                    val entry = FsEntry(
                        path = archivePath,
                        name = archiveName,
                        kind = FsEntryKind.FILE,
                        sizeBytes = fileSize.takeIf { it >= 0L },
                        modifiedLabel = "",
                        modifiedEpochMs = 0L,
                        typeLabel = ArchiveMetadataFormatter.inferTypeLabel(archiveName, false),
                        posixMode = "-rw-rw----",
                        owner = "",
                        selinuxContext = "",
                        isReadOnlyMount = controller.repository.isReadOnlyPath(archivePath, request.sourceBackend),
                    )
                    controller.openArchiveInPane(
                        entry = entry,
                        pane = request.targetPane,
                        inNewTab = false,
                        explicitBackend = request.sourceBackend,
                    )
                }
            }
            ArchiveDropAction.CREATE_NEW_ARCHIVE -> {
                val parentDir = PathFormat.parentPath(request.targetArchivePath)
                val outPath = PathFormat.childPath(parentDir, decision.newArchiveName)
                controller.showInfo("正在新建压缩文件 ${decision.newArchiveName}…")
                uiScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            if (request.sourceBackend == request.targetArchiveBackend) {
                                ArchiveEngine().createArchive(
                                    sourcePaths = request.sourcePaths,
                                    outputArchivePath = outPath,
                                    format = ArchiveFormat.ZIP,
                                    ops = resolveOps(request.targetArchiveBackend),
                                    options = decision.options,
                                )
                            } else {
                                // Cross-backend create: stage ZIP locally then stream to target backend
                                val stageZip = File(context.cacheDir, "fts_new_zip_${System.nanoTime()}.zip")
                                try {
                                    val srcOps = resolveOps(request.sourceBackend)
                                    val dstOps = resolveOps(request.targetArchiveBackend)
                                    val created = ArchiveEngine().createArchive(
                                        sourcePaths = request.sourcePaths,
                                        outputArchivePath = PathFormat.normalizePosixPath(stageZip.absolutePath),
                                        format = ArchiveFormat.ZIP,
                                        ops = srcOps,
                                        options = decision.options,
                                    )
                                    val buf = ByteArray(128 * 1024)
                                    stageZip.inputStream().use { input ->
                                        dstOps.openOutputStream(outPath).use { out ->
                                            while (true) {
                                                val n = input.read(buf)
                                                if (n <= 0) break
                                                out.write(buf, 0, n)
                                            }
                                            out.flush()
                                        }
                                    }
                                    created.copy(outputPath = outPath)
                                } finally {
                                    runCatching { stageZip.delete() }
                                }
                            }
                        }
                    }
                    res.fold(
                        onSuccess = { op ->
                            controller.refreshAllSilent()
                            controller.showInfo("已新建压缩文件: ${decision.newArchiveName}（${op.entryCount} 项）")
                        },
                        onFailure = { err ->
                            controller.showInfo(err.message ?: "新建压缩文件失败")
                        },
                    )
                }
            }
            ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE -> {
                controller.showInfo("正在向 ${request.targetArchiveName} 添加 ${request.sourcePaths.size} 项…")
                uiScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            ArchiveEngine().addEntriesToZip(
                                archivePath = request.targetArchivePath,
                                sourcePaths = request.sourcePaths,
                                targetVirtualDir = request.targetVirtualDir,
                                archiveOps = resolveOps(request.targetArchiveBackend),
                                sourceOps = resolveOps(request.sourceBackend),
                                options = decision.options,
                                existingPassword = request.targetExistingPassword,
                            )
                        }
                    }
                    res.fold(
                        onSuccess = { op ->
                            controller.reloadMatchingArchiveSessions(request.targetArchivePath)
                            controller.refreshAllSilent()
                            val loc = if (request.targetVirtualDir.isEmpty()) "根目录" else "/${request.targetVirtualDir}"
                            controller.showInfo("已向 ${request.targetArchiveName} ($loc) 添加 ${op.entryCount} 个条目")
                        },
                        onFailure = { err ->
                            controller.showInfo(err.message ?: "添加到压缩文件失败")
                        },
                    )
                }
            }
        }
    }

    fun launchBuiltInTargetDirect(
        entry: FsEntry,
        backend: AccessBackend,
        pane: PaneId,
        target: BuiltInOpenTarget,
        detectedArchiveFormat: ArchiveFormat? = null,
    ) {
        when (target) {
            BuiltInOpenTarget.TEXT_EDITOR ->
                controller.openTextEditorDialog(entry, pane)
            BuiltInOpenTarget.IMAGE_VIEWER ->
                controller.openImageViewerDialog(entry, pane)
            BuiltInOpenTarget.PDF_VIEWER ->
                controller.openPdfViewerDialog(entry, pane)
            BuiltInOpenTarget.FONT_VIEWER ->
                controller.openFontViewerDialog(entry, pane)
            BuiltInOpenTarget.AUDIO_PLAYER ->
                openAudioInBuiltInPlayer(entry, pane)
            BuiltInOpenTarget.VIDEO_PLAYER ->
                openVideoInBuiltInPlayer(entry, pane)
            BuiltInOpenTarget.READ_ONLY_VIEWER ->
                controller.openFileViewerDialog(entry, pane)
            BuiltInOpenTarget.HEX_EDITOR ->
                controller.openHexEditorDialog(entry, pane)
            BuiltInOpenTarget.ARCHIVE_BROWSER -> {
                val fmt = detectedArchiveFormat ?: ArchiveFormat.detect(entry.name)
                if (fmt != null) {
                    controller.openArchiveInPane(
                        entry = entry,
                        pane = pane,
                        explicitBackend = backend,
                        explicitFormat = fmt,
                    )
                } else {
                    controller.openArchiveBrowserDialog(entry)
                }
            }
        }
    }

    fun openBuiltInTargetWithContentCheck(
        entry: FsEntry,
        backend: AccessBackend,
        pane: PaneId,
        target: BuiltInOpenTarget,
    ) {
        if (target == BuiltInOpenTarget.TEXT_EDITOR ||
            target == BuiltInOpenTarget.HEX_EDITOR ||
            target == BuiltInOpenTarget.READ_ONLY_VIEWER ||
            !controller.repository.isRealFileSystem
        ) {
            launchBuiltInTargetDirect(entry, backend, pane, target)
            return
        }
        uiScope.launch {
            val inspected = withContext(Dispatchers.IO) {
                runCatching {
                    FileContentInspector.inspectFile(
                        path = entry.path,
                        ops = resolveOps(backend),
                        fileNameHint = entry.name,
                    )
                }.getOrNull()
            }
            if (inspected == null) {
                launchBuiltInTargetDirect(entry, backend, pane, target)
                return@launch
            }
            when (val compat = FileContentInspector.checkTargetCompatibility(target, inspected)) {
                is BuiltInTargetCompatibility.Supported -> {
                    launchBuiltInTargetDirect(
                        entry = entry,
                        backend = backend,
                        pane = pane,
                        target = target,
                        detectedArchiveFormat = inspected.detectedArchiveFormat,
                    )
                }
                is BuiltInTargetCompatibility.Unsupported -> {
                    controller.openToolMismatchDialog(
                        entry = entry,
                        backend = backend,
                        pane = pane,
                        attemptedTarget = target,
                        inspection = inspected,
                        reason = compat.reason,
                        suggestedTarget = compat.suggestedTarget,
                    )
                }
            }
        }
    }

    fun handlePasteAction(pane: PaneId = uiState.activePane) {
        val stateNow = controller.uiState.value
        val clip = stateNow.clipboard ?: return
        val targetTab = if (pane == PaneId.SECONDARY && stateNow.isSplitView) {
            stateNow.secondaryTab
        } else {
            stateNow.activePrimaryTab
        }
        val targetArc = targetTab.archiveSession
        val arcSource = clip.archiveSource

        // 1. Folder -> Folder: existing fast path (FileJobManager / Undo)
        if (arcSource == null && targetArc == null) {
            controller.pasteClipboard(pane)
            return
        }

        if (!controller.repository.isRealFileSystem || !controller.repository.supportsWriteMutations) {
            controller.showInfo("当前后端不支持归档剪贴板粘贴写入")
            return
        }

        // 2. Archive -> Folder: targeted extract stripping current virtual directory prefix
        if (arcSource != null && targetArc == null) {
            if (targetTab.isReadOnlyMount || controller.repository.isReadOnlyPath(targetTab.path, targetTab.backend)) {
                controller.showInfo("目标目录为只读挂载: ${targetTab.path}")
                return
            }
            val targetLabel = targetTab.title
            controller.showInfo("正在从 ${arcSource.archiveName} 粘贴 ${arcSource.selectedVirtualPaths.size} 项到 $targetLabel…")
            uiScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        ArchiveClipboardTransfer.pasteArchiveToDirectory(
                            source = arcSource,
                            targetDirPath = targetTab.path,
                            sourceOps = resolveOps(arcSource.archiveBackend),
                            targetOps = resolveOps(targetTab.backend),
                        )
                    }
                }
                res.fold(
                    onSuccess = { out ->
                        controller.refreshAllSilent()
                        controller.showInfo("已从 ${arcSource.archiveName} 粘贴解压 ${out.entryCount} 项到 $targetLabel")
                    },
                    onFailure = { err ->
                        val msg = if (err is ArchivePasswordRequiredException) {
                            "压缩包 ${arcSource.archiveName} 已加密，请先在归档视图中输入密码后再复制"
                        } else {
                            err.message ?: "从归档粘贴失败"
                        }
                        controller.showInfo(msg)
                    },
                )
            }
            return
        }

        val dstArc = targetArc ?: return
        if (!dstArc.isMutableZip) {
            controller.showInfo("目标归档 ${dstArc.archiveName} 为只读格式或分卷，仅可写 .zip 支持粘贴添加")
            return
        }

        // 3. Folder -> Writable ZIP
        if (arcSource == null) {
            val sources = clip.sourcePaths
            if (sources.isEmpty()) return
            val cutNote = if (clip.mode == ClipboardMode.CUT) "（原文件已保留）" else ""
            controller.showInfo("正在将 ${sources.size} 项粘贴添加到 ${dstArc.archiveName}…")
            uiScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        ArchiveClipboardTransfer.pasteFilesToZip(
                            sourcePaths = sources,
                            targetArchivePath = dstArc.archivePath,
                            targetVirtualDir = dstArc.virtualDir,
                            sourceOps = resolveOps(clip.sourceBackend),
                            targetArchiveOps = resolveOps(dstArc.archiveBackend),
                            targetExistingPassword = dstArc.password,
                        )
                    }
                }
                res.fold(
                    onSuccess = { out ->
                        controller.reloadMatchingArchiveSessions(dstArc.archivePath)
                        controller.refreshAllSilent()
                        controller.showInfo("已粘贴添加 ${out.entryCount} 项到 ${dstArc.archiveName}$cutNote")
                    },
                    onFailure = { err ->
                        controller.showInfo(err.message ?: "粘贴到压缩包失败")
                    },
                )
            }
            return
        }

        // 4. Archive -> Writable ZIP
        controller.showInfo("正在从 ${arcSource.archiveName} 粘贴 ${arcSource.selectedVirtualPaths.size} 项到 ${dstArc.archiveName}…")
        uiScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    ArchiveClipboardTransfer.pasteArchiveToZip(
                        source = arcSource,
                        targetArchivePath = dstArc.archivePath,
                        targetVirtualDir = dstArc.virtualDir,
                        sourceOps = resolveOps(arcSource.archiveBackend),
                        targetArchiveOps = resolveOps(dstArc.archiveBackend),
                        stagingRootDir = File(context.cacheDir, "fts_arc_clip_stage"),
                        targetExistingPassword = dstArc.password,
                    )
                }
            }
            res.fold(
                onSuccess = { out ->
                    controller.reloadMatchingArchiveSessions(dstArc.archivePath)
                    controller.refreshAllSilent()
                    controller.showInfo("已从 ${arcSource.archiveName} 粘贴 ${out.entryCount} 项到 ${dstArc.archiveName}")
                },
                onFailure = { err ->
                    val msg = if (err is ArchivePasswordRequiredException) {
                        "压缩包 ${arcSource.archiveName} 已加密，请先在归档视图中输入密码后再复制"
                    } else {
                        err.message ?: "跨压缩包粘贴失败"
                    }
                    controller.showInfo(msg)
                },
            )
        }
    }

    fun handleSystemDrop(
        dragEvent: DragEvent,
        targetDirPath: String,
        targetBackend: AccessBackend,
        targetLabel: String? = null,
    ): Boolean {
        val parsed = SystemDragAndDrop.parseDropEvent(dragEvent) ?: return false
        val displayTarget = targetLabel ?: PathFormat.fileName(targetDirPath).ifBlank { targetDirPath }
        return when (parsed) {
            is ParsedDropPayload.ArchiveEntries -> {
                if (!controller.repository.isRealFileSystem || !controller.repository.supportsWriteMutations) {
                    controller.showInfo("当前后端不支持拖出解压写入")
                    return false
                }
                if (controller.repository.isReadOnlyPath(targetDirPath, targetBackend)) {
                    controller.showInfo("目标目录为只读挂载: $targetDirPath")
                    return false
                }
                controller.showInfo("正在从 ${parsed.archiveName} 解压 ${parsed.virtualPaths.size} 项到 $displayTarget…")
                uiScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            ArchiveEngine().extractArchive(
                                archivePath = parsed.archivePath,
                                targetDirPath = targetDirPath,
                                selectedPrefixes = parsed.virtualPaths.toSet(),
                                ops = resolveOps(parsed.archiveBackend),
                                password = parsed.password,
                                stripBaseVirtualDir = parsed.baseVirtualDir,
                                targetOps = resolveOps(targetBackend),
                            )
                        }
                    }
                    res.fold(
                        onSuccess = { op ->
                            controller.refreshAllSilent()
                            controller.showInfo("已从 ${parsed.archiveName} 拖出解压 ${op.entryCount} 项到 $displayTarget")
                        },
                        onFailure = { err ->
                            controller.showInfo(err.message ?: "从压缩包拖出解压失败")
                        },
                    )
                }
                true
            }
            is ParsedDropPayload.InternalPaths -> {
                controller.dropPathsIntoDirectory(
                    sourcePaths = parsed.paths,
                    sourceBackend = parsed.sourceBackend,
                    targetDirPath = targetDirPath,
                    targetBackend = targetBackend,
                    targetLabel = displayTarget,
                )
                true
            }
            is ParsedDropPayload.ExternalUris -> {
                if (!controller.repository.isRealFileSystem || !controller.repository.supportsWriteMutations) {
                    controller.showInfo("当前后端不支持外部文件拖入")
                    return false
                }
                if (controller.repository.isReadOnlyPath(targetDirPath, targetBackend)) {
                    controller.showInfo("目标目录为只读挂载: $targetDirPath")
                    return false
                }
                // MUST acquire DragAndDropPermissions synchronously inside onDrop() before returning!
                val permissions = ExternalDropImporter.acquirePermissionsSync(hostActivity, dragEvent)
                controller.showInfo("正在导入 ${parsed.uris.size} 个外部项目到 $displayTarget…")
                uiScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        ExternalDropImporter.importExternalUris(
                            context = context,
                            permissions = permissions,
                            uris = parsed.uris,
                            targetDirPath = targetDirPath,
                            ops = resolveOps(targetBackend),
                        )
                    }
                    controller.refreshAllSilent()
                    val msg = when {
                        result.importedPaths.isNotEmpty() && result.failedCount == 0 ->
                            "已从外部拖放导入 ${result.importedPaths.size} 个文件到 $displayTarget"
                        result.importedPaths.isNotEmpty() ->
                            "已导入 ${result.importedPaths.size} 个文件，${result.failedCount} 个失败 (${result.firstError.orEmpty()})"
                        else ->
                            "外部拖放导入失败: ${result.firstError ?: "无法读取来源 URI"}"
                    }
                    controller.showInfo(msg)
                }
                true
            }
            is ParsedDropPayload.ExternalPlainText -> {
                if (!controller.repository.isRealFileSystem || !controller.repository.supportsWriteMutations) {
                    return false
                }
                if (controller.repository.isReadOnlyPath(targetDirPath, targetBackend)) {
                    controller.showInfo("目标目录为只读挂载: $targetDirPath")
                    return false
                }
                uiScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        ExternalDropImporter.importPlainText(
                            text = parsed.text,
                            targetDirPath = targetDirPath,
                            ops = resolveOps(targetBackend),
                        )
                    }
                    controller.refreshAllSilent()
                    res.fold(
                        onSuccess = { path -> controller.showInfo("已保存拖放文本: ${PathFormat.fileName(path)}") },
                        onFailure = { err -> controller.showInfo("保存拖放文本失败: ${err.message}") },
                    )
                }
                true
            }
        }
    }

    fun handleDropPinToQuickAccess(dragEvent: DragEvent): Boolean {
        val parsed = SystemDragAndDrop.parseDropEvent(dragEvent) as? ParsedDropPayload.InternalPaths ?: return false
        val dirPaths = parsed.paths.filter { p -> controller.repository.isDirectory(p, parsed.sourceBackend) }
        if (dirPaths.isEmpty()) {
            controller.showInfo("仅支持将文件夹拖拽到“快速访问”进行固定")
            return false
        }
        var currentPins = settings.pinnedQuickAccess
        var pinnedCount = 0
        dirPaths.forEach { dirPath ->
            if (!QuickAccessManager.isPinned(dirPath, parsed.sourceBackend, baseNavSections, currentPins)) {
                val label = PathFormat.fileName(dirPath).ifBlank { dirPath }
                currentPins = QuickAccessManager.pinFolder(dirPath, label, parsed.sourceBackend, baseNavSections, currentPins)
                pinnedCount++
            }
        }
        if (pinnedCount > 0) {
            onUpdateSettings { it.copy(pinnedQuickAccess = currentPins) }
            controller.showInfo("已固定 $pinnedCount 个文件夹到快速访问")
        } else {
            controller.showInfo("所拖文件夹已在快速访问中")
        }
        return true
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

    LaunchedEffect(settings.inputInteractionMode) {
        controller.setInputMode(settings.inputInteractionMode)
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
            AccessBackend.ORDINARY, AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> Unit
        }
    }

    LaunchedEffect(uiState.infoMessage, privilegedState.root.phase, privilegedState.shizuku.phase) {
        if (uiState.infoMessage != null) {
            val hasPrivError = privilegedState.root.phase == ConnectionPhase.ERROR ||
                privilegedState.shizuku.phase == ConnectionPhase.ERROR
            delay(if (hasPrivError) 9_000L else 4_000L)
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

    val latestUiState by rememberUpdatedState(uiState)
    val latestSettings by rememberUpdatedState(settings)
    val latestOnOpenExternal by rememberUpdatedState(onOpenExternal)
    val latestOnUpdateSettings by rememberUpdatedState(onUpdateSettings)
    val latestIsFilterFocused by rememberUpdatedState(isFilterFocused)
    val latestGridColumns by rememberUpdatedState(activeGridColumns)
    val latestTerminalExpanded by rememberUpdatedState(isTerminalExpanded)
    val latestVideoState by rememberUpdatedState(videoState)
    val latestVideoController by rememberUpdatedState(videoController)

    fun stageRemoteIfNeededAndOpen(
        entry: FsEntry,
        onReadyLocalEntry: (FsEntry) -> Unit,
    ) {
        if (!PathFormat.isRemotePath(entry.path)) {
            onReadyLocalEntry(entry)
            return
        }
        val rm = remoteManager
        if (rm == null) {
            controller.showInfo("网络驱动器服务未初始化")
            return
        }
        if (shouldStreamRemoteExternally(entry)) {
            if (entry.sizeBytes != null && entry.sizeBytes >= 0L) {
                onReadyLocalEntry(entry)
            } else {
                uiScope.launch {
                    val resolvedSize = withContext(Dispatchers.IO) {
                        runCatching { rm.getOrConnectDriverForPath(entry.path).stat(entry.path).sizeBytes }.getOrNull()
                    }
                    onReadyLocalEntry(entry.copy(sizeBytes = resolvedSize))
                }
            }
            return
        }
        controller.showInfo("正在缓存远程文件 ${entry.name}…")
        uiScope.launch {
            val staged = withContext(Dispatchers.IO) {
                rm.stageRemoteFileToCache(entry.path)
            }
            staged.fold(
                onSuccess = { localFile ->
                    val localEntry = entry.copy(
                        path = localFile.absolutePath,
                        sizeBytes = localFile.length(),
                    )
                    onReadyLocalEntry(localEntry)
                },
                onFailure = { err ->
                    controller.showInfo(err.message ?: "缓存远程文件失败")
                },
            )
        }
    }

    fun launchExternalComponent(
        entry: FsEntry,
        target: DefaultOpenTarget.ExternalApp,
        ruleKey: String?,
        pane: PaneId,
    ) {
        val activity = hostActivity
        if (activity == null) {
            stageRemoteIfNeededAndOpen(entry) { latestOnOpenExternal(it) }
            return
        }
        stageRemoteIfNeededAndOpen(entry) { readyEntry ->
            when (
                val result = ExternalOpener.openWithComponent(
                    activity = activity,
                    entry = readyEntry,
                    packageName = target.packageName,
                    activityName = target.activityName,
                    mimeOverride = target.mimeOverride,
                )
            ) {
                ExternalOpenResult.Opened -> Unit
                is ExternalOpenResult.TargetMissing -> {
                    if (ruleKey != null) {
                        latestOnUpdateSettings { cur ->
                            cur.copy(defaultOpenRules = cur.defaultOpenRules - ruleKey)
                        }
                        controller.showInfo(
                            "默认应用「${target.displayLabel}」已不可用，已清除 ${BuiltInFileRouter.formatRuleKeyLabel(ruleKey)} 规则，请重新选择",
                        )
                    } else {
                        controller.showInfo("目标应用「${target.displayLabel}」不可用（${result.message}）")
                    }
                    controller.openOpenWithDialog(entry, pane)
                }
                is ExternalOpenResult.Failed -> {
                    controller.showInfo(result.message)
                }
            }
        }
    }

    fun previewArchiveEntry(
        session: ArchivePaneSession,
        node: ArchiveVirtualNode,
        password: String?,
        pane: PaneId,
    ) {
        if (node.isDirectory) return
        val cacheRoot = File(context.cacheDir, "fts_archive_preview")
        controller.showInfo("正在提取预览: ${node.name}...")
        uiScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    // Prune preview files older than 24h to keep cacheDir tidy
                    val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
                    cacheRoot.listFiles()?.forEach { child ->
                        if (child.lastModified() in 1L until cutoff) {
                            runCatching { child.deleteRecursively() }
                        }
                    }
                    val bucket = (session.archivePath.hashCode().toUInt().toString(16))
                    val safeName = node.name.replace(Regex("[/\\\\:*?\"<>|]"), "_").ifBlank { "preview.bin" }
                    val destFile = File(File(cacheRoot, bucket), "${node.virtualPath.hashCode().toUInt().toString(16)}_$safeName")
                    ArchiveEngine().extractSingleFileToHost(
                        archivePath = session.archivePath,
                        virtualPath = node.virtualPath,
                        targetHostFile = destFile,
                        ops = resolveOps(session.archiveBackend),
                        password = password,
                    )
                    destFile
                }
            }
            res.fold(
                onSuccess = { extractedFile ->
                    val previewEntry = FsEntry(
                        path = PathFormat.normalizePosixPath(extractedFile.absolutePath),
                        name = node.name,
                        kind = FsEntryKind.FILE,
                        sizeBytes = extractedFile.length(),
                        modifiedLabel = node.modifiedLabel,
                        modifiedEpochMs = node.modifiedEpochMs,
                        typeLabel = node.typeLabel,
                        posixMode = "-r--r--r--",
                        owner = "archive",
                        selinuxContext = "",
                        isReadOnlyMount = true,
                    )
                    val decision = BuiltInFileRouter.resolveDefaultOpen(
                        entry = previewEntry,
                        backend = AccessBackend.ORDINARY,
                        settings = latestSettings,
                        isRealFileSystem = true,
                    )
                    when (decision.action) {
                        FileOpenAction.AUDIO_PLAYER -> {
                            audioController.playTrack(
                                entry = previewEntry,
                                siblingEntries = listOf(previewEntry),
                                backend = AccessBackend.ORDINARY,
                                directoryPath = PathFormat.parentPath(previewEntry.path),
                                expandDialog = true,
                            )
                        }
                        FileOpenAction.VIDEO_PLAYER -> {
                            videoController.playVideo(
                                entry = previewEntry,
                                siblingEntries = listOf(previewEntry),
                                backend = AccessBackend.ORDINARY,
                                directoryPath = PathFormat.parentPath(previewEntry.path),
                            )
                        }
                        else -> {
                            controller.openExtractedPreviewEntry(
                                localEntry = previewEntry,
                                action = decision.action,
                                pane = pane,
                            )
                        }
                    }
                    controller.dismissInfo()
                },
                onFailure = { err ->
                    controller.showInfo(err.message ?: "无法预览归档内文件: ${node.name}")
                },
            )
        }
    }

    fun openEntryWithRouting(entry: FsEntry, pane: PaneId) {
        controller.openEntry(
            entry = entry,
            pane = pane,
            onExternalOpen = latestOnOpenExternal,
            settings = latestSettings,
            onExternalComponentOpen = ::launchExternalComponent,
            onOpenAudioPlayer = { target, siblings, backend, dirPath ->
                audioController.playTrack(
                    entry = target,
                    siblingEntries = siblings,
                    backend = backend,
                    directoryPath = dirPath,
                    expandDialog = true,
                )
            },
            onOpenVideoPlayer = { target, siblings, backend, dirPath ->
                videoController.playVideo(
                    entry = target,
                    siblingEntries = siblings,
                    backend = backend,
                    directoryPath = dirPath,
                )
            },
            useBuiltInOpenWithChooser = true,
        )
    }

    fun focusExplorerPane(pane: PaneId) {
        if (isFilterFocused || uiState.isEditingAddress) {
            if (uiState.isEditingAddress) controller.setEditingAddress(false)
            focusManager.clearFocus(force = true)
            runCatching { rootFocusRequester.requestFocus() }
        }
        controller.focusPane(pane)
    }

    fun handleHardwareKeyDown(nativeEvent: AndroidKeyEvent): Boolean {
        if (latestTerminalExpanded) return false
        val vidState = latestVideoState
        if (vidState.isActive) {
            val vidCtrl = latestVideoController
            return when (nativeEvent.keyCode) {
                AndroidKeyEvent.KEYCODE_SPACE, AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    vidCtrl.togglePlayPause()
                    true
                }
                AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                    vidCtrl.seekRelative(-10_000L)
                    true
                }
                AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                    vidCtrl.seekRelative(10_000L)
                    true
                }
                AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                    vidCtrl.adjustVolume(+0.10f)
                    true
                }
                AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                    vidCtrl.adjustVolume(-0.10f)
                    true
                }
                AndroidKeyEvent.KEYCODE_F -> {
                    vidCtrl.toggleFullscreen()
                    true
                }
                AndroidKeyEvent.KEYCODE_M -> {
                    vidCtrl.toggleMute()
                    true
                }
                AndroidKeyEvent.KEYCODE_N, AndroidKeyEvent.KEYCODE_PAGE_DOWN -> {
                    vidCtrl.nextVideo()
                    true
                }
                AndroidKeyEvent.KEYCODE_P, AndroidKeyEvent.KEYCODE_PAGE_UP -> {
                    vidCtrl.previousVideo()
                    true
                }
                AndroidKeyEvent.KEYCODE_ESCAPE -> {
                    if (vidState.isFullscreen) {
                        vidCtrl.setFullscreen(false)
                    } else {
                        vidCtrl.stopAndRelease()
                    }
                    true
                }
                else -> false
            }
        }
        val stateNow = latestUiState
        val cmd = ExplorerKeyboardHandler.resolve(
            keyCode = nativeEvent.keyCode,
            isCtrlPressed = ExplorerKeyboardHandler.isCtrlActive(nativeEvent),
            isShiftPressed = ExplorerKeyboardHandler.isShiftActive(nativeEvent),
            isAltPressed = ExplorerKeyboardHandler.isAltActive(nativeEvent),
            repeatCount = nativeEvent.repeatCount,
            hasActiveDialog = stateNow.activeDialog != null,
            isTextEditorDialog = stateNow.activeDialog is ExplorerDialogState.TextEditor,
            isEditingAddress = stateNow.isEditingAddress,
            isFilterFocused = latestIsFilterFocused,
            isGridView = stateNow.viewMode == ViewLayoutMode.GRID,
            gridColumns = latestGridColumns,
        ) ?: return false

        when (cmd) {
            ExplorerKeyCommand.DismissDialog -> controller.dismissDialog()
            ExplorerKeyCommand.ClearTextInputFocus -> {
                if (stateNow.isEditingAddress) controller.setEditingAddress(false)
                focusManager.clearFocus(force = true)
                runCatching { rootFocusRequester.requestFocus() }
            }
            ExplorerKeyCommand.CreateFolder -> controller.openCreateDialog(isDirectory = true)
            ExplorerKeyCommand.ToggleSplitView -> controller.toggleSplitView()
            ExplorerKeyCommand.RecursiveSearch -> controller.openRecursiveSearchDialog()
            ExplorerKeyCommand.BatchRename -> controller.openBatchRenameDialog()
            ExplorerKeyCommand.EditAddress -> controller.setEditingAddress(true)
            ExplorerKeyCommand.FocusFilter -> {
                if (stateNow.isEditingAddress) controller.setEditingAddress(false)
                runCatching { filterFocusRequester.requestFocus() }
            }
            ExplorerKeyCommand.NewTab -> controller.addTab()
            ExplorerKeyCommand.CloseTab -> controller.closeTab(stateNow.activePrimaryTabId)
            ExplorerKeyCommand.CycleTab -> controller.cycleNextTab()
            ExplorerKeyCommand.SelectAll -> controller.selectAll()
            ExplorerKeyCommand.Copy -> controller.copySelection()
            ExplorerKeyCommand.Cut -> controller.cutSelection()
            ExplorerKeyCommand.Paste -> handlePasteAction()
            ExplorerKeyCommand.Undo -> controller.undoLastFileOp()
            ExplorerKeyCommand.Redo -> controller.redoLastFileOp()
            ExplorerKeyCommand.ToggleHidden -> controller.toggleHidden()
            ExplorerKeyCommand.OpenSettings -> controller.openSettingsDialog()
            ExplorerKeyCommand.OpenTerminal -> {
                val tab = stateNow.focusedTab
                openTerminalAt(tab.path, tab.backend, forceNewTab = !terminalManager.state.value.hasActiveSessions)
            }
            ExplorerKeyCommand.GoBack -> controller.goBack()
            ExplorerKeyCommand.GoForward -> controller.goForward()
            ExplorerKeyCommand.ToggleDetailsPane -> controller.toggleDetailsPane()
            ExplorerKeyCommand.TogglePreviewPane -> controller.togglePreviewPane()
            ExplorerKeyCommand.ToggleRightPane -> controller.toggleRightPane()
            ExplorerKeyCommand.OpenProperties -> controller.openPropertiesDialog()
            ExplorerKeyCommand.Rename -> controller.openRenameDialog()
            ExplorerKeyCommand.Refresh -> controller.refresh()
            ExplorerKeyCommand.ShowShortcuts -> controller.openShortcutsDialog()
            ExplorerKeyCommand.Delete -> controller.openDeleteDialog()
            ExplorerKeyCommand.GoUp -> controller.goUp()
            ExplorerKeyCommand.ClearSelectionOrDismiss -> {
                contextMenu = null
                controller.clearSelection()
                controller.clearCutClipboard()
            }
            is ExplorerKeyCommand.MoveSelection -> {
                contextMenu = null
                controller.moveKeyboardSelection(cmd.delta, extendRange = cmd.extendRange)
            }
            is ExplorerKeyCommand.MoveSelectionBoundary -> {
                contextMenu = null
                controller.moveKeyboardSelectionToBoundary(cmd.toEnd, extendRange = cmd.extendRange)
            }
            ExplorerKeyCommand.OpenSelectedEntry -> {
                contextMenu = null
                controller.openFocusedOrSelectedEntry(
                    onExternalOpen = latestOnOpenExternal,
                    settings = latestSettings,
                    onExternalComponentOpen = ::launchExternalComponent,
                    useBuiltInOpenWithChooser = true,
                )
            }
        }
        return true
    }

    DisposableEffect(onRegisterHardwareKeyHandler) {
        onRegisterHardwareKeyHandler(::handleHardwareKeyDown)
        onDispose { onRegisterHardwareKeyHandler(null) }
    }

    LaunchedEffect(Unit) {
        runCatching { rootFocusRequester.requestFocus() }
    }

    var pendingAutoOpenShortcut by remember { mutableStateOf<ShortcutLaunchRequest?>(null) }

    DisposableEffect(controller) {
        DesktopShortcutManager.setPinnedConfirmListener { label ->
            uiScope.launch(Dispatchers.Main.immediate) {
                controller.showInfo("已成功添加桌面快捷方式: $label")
            }
        }
        onDispose { DesktopShortcutManager.setPinnedConfirmListener(null) }
    }

    LaunchedEffect(pendingShortcutLaunch) {
        val req = pendingShortcutLaunch ?: return@LaunchedEffect
        onConsumeShortcutLaunch()
        controller.openShortcutTarget(
            path = req.path,
            backend = req.backend,
            isDirectory = req.isDirectory,
        )
        if (req.isDirectory) {
            pendingAutoOpenShortcut = null
            controller.showInfo("已通过桌面快捷方式打开目录: ${PathFormat.fileName(req.path)}")
        } else if (req.autoOpenFile) {
            pendingAutoOpenShortcut = req
        } else {
            pendingAutoOpenShortcut = null
            controller.showInfo("已通过桌面快捷方式定位文件: ${PathFormat.fileName(req.path)}")
        }
    }

    LaunchedEffect(
        pendingAutoOpenShortcut,
        uiState.activePrimaryTab.path,
        uiState.activePrimaryTab.backend,
        uiState.activePrimaryTab.isLoading,
        uiState.activePrimaryTab.entries,
        uiState.activePrimaryTab.rawEntries,
    ) {
        val req = pendingAutoOpenShortcut ?: return@LaunchedEffect
        val tab = uiState.activePrimaryTab
        val expectedDir = PathFormat.parentPath(req.path)
        if (tab.path != expectedDir || tab.backend != req.backend || tab.isLoading) {
            return@LaunchedEffect
        }
        pendingAutoOpenShortcut = null
        val matched = tab.entries.firstOrNull { it.path == req.path }
            ?: tab.rawEntries.firstOrNull { it.path == req.path }
        if (matched != null) {
            controller.selectSingle(matched.path, PaneId.PRIMARY)
            openEntryWithRouting(matched, PaneId.PRIMARY)
        } else if (tab.requiresPrivilegedBackend == null && tab.errorMessage == null) {
            controller.showInfo("快捷方式目标不存在或已移动: ${PathFormat.fileName(req.path)}")
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.layerBase),
    ) {
        val explorerWindowInsets = if (isTerminalExpanded) {
            // Freeze background Explorer insets while terminal overlay is open so IME animation never relayouts Explorer
            WindowInsets.systemBars.union(WindowInsets.displayCutout)
        } else {
            WindowInsets.safeDrawing
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer()
                .windowInsetsPadding(explorerWindowInsets)
                .focusRequester(rootFocusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    handleHardwareKeyDown(event.nativeKeyEvent)
                },
        ) {
        val windowWidthDp = maxWidth.value.toInt()
        val windowHeightDp = maxHeight.value.toInt()
        val isExpanded = maxWidth >= 840.dp
        val isMedium = maxWidth >= 600.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Win11 24H2 Tab Strip
            FluentTabStrip(
                tabs = uiState.primaryTabs.map { tab ->
                    val arc = tab.archiveSession
                    val displayTitle = when {
                        arc != null -> arc.archiveName
                        PathFormat.isSmbPath(tab.path) && !PathFormat.canGoUp(tab.path) -> {
                            val pid = PathFormat.remoteProfileId(tab.path)
                            remoteProfiles.firstOrNull { it.id == pid }?.displayName ?: tab.title
                        }
                        else -> tab.title
                    }
                    FluentTabItem(
                        id = tab.id,
                        title = displayTitle,
                        backend = tab.backend,
                        isArchive = arc != null,
                    )
                },
                activeTabId = uiState.activePrimaryTabId,
                onSelectTab = controller::selectTab,
                onCloseTab = controller::closeTab,
                onAddTab = { controller.addTab() },
                onReorderTab = controller::reorderPrimaryTab,
                isSplitView = uiState.isSplitView,
                onToggleSplitView = controller::toggleSplitView,
                showNavDrawerButton = !isMedium,
                onToggleNavDrawer = { compactDrawerOpen = !compactDrawerOpen },
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onShowShortcuts = controller::openShortcutsDialog,
                onOpenSettings = controller::openSettingsDialog,
                onDropOnTab = { tabId, dragEvent ->
                    val targetTab = uiState.primaryTabs.firstOrNull { it.id == tabId } ?: return@FluentTabStrip false
                    val arc = targetTab.archiveSession
                    if (arc != null) {
                        handleDropOnArchiveTarget(
                            dragEvent = dragEvent,
                            targetArchivePath = arc.archivePath,
                            targetArchiveName = arc.archiveName,
                            targetArchiveBackend = arc.archiveBackend,
                            targetVirtualDir = arc.virtualDir,
                            targetPane = PaneId.PRIMARY,
                            targetIsMutableZip = arc.isMutableZip,
                            targetIsReadOnlyMount = arc.isReadOnlyMount,
                            targetExistingPassword = arc.password,
                        )
                    } else {
                        handleSystemDrop(dragEvent, targetTab.path, targetTab.backend, targetTab.title)
                    }
                },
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
                onDropOnSegment = { targetPath, dragEvent ->
                    handleSystemDrop(dragEvent, targetPath, focusedTab.backend)
                },
                remoteRootLabelResolver = remoteRootLabelResolver,
                showSearchBox = isMedium,
                filterFocusRequester = filterFocusRequester,
                onFilterFocusChanged = { focused -> isFilterFocused = focused },
            )

            FluentHorizontalDivider()

            // 3. Win11 Command Bar
            val focusedArchive = focusedTab.archiveSession
            val cmdHasSelection = if (focusedArchive != null) {
                focusedArchive.selectedVirtualPaths.isNotEmpty()
            } else {
                focusedTab.selectedPaths.isNotEmpty()
            }
            val cmdSingleSelection = if (focusedArchive != null) {
                focusedArchive.selectedVirtualPaths.size == 1
            } else {
                focusedTab.selectedPaths.size == 1
            }
            val cmdReadOnly = if (focusedArchive != null) {
                !focusedArchive.isMutableZip
            } else {
                focusedTab.isReadOnlyMount
            }
            FluentCommandBar(
                hasSelection = cmdHasSelection,
                singleSelection = cmdSingleSelection,
                singleFileSelection = focusedArchive == null && focusedTab.selectedEntries.singleOrNull()?.isDirectory == false,
                clipboardCount = uiState.clipboard?.itemCount ?: 0,
                isReadOnlyMount = cmdReadOnly,
                isArchiveView = focusedArchive != null,
                sortField = focusedTab.sortField,
                sortDirection = focusedTab.sortDirection,
                viewMode = uiState.viewMode,
                showHidden = focusedTab.showHidden,
                rightPaneMode = uiState.rightPaneMode,
                lastActiveRightPaneMode = uiState.lastActiveRightPaneMode,
                canShowDetailsToggle = isExpanded && !uiState.isSplitView,
                privilegedState = privilegedState,
                onCreateFolder = { controller.openCreateDialog(isDirectory = true) },
                onCreateFile = { controller.openCreateDialog(isDirectory = false) },
                onCreateSymlink = controller::openCreateSymlinkDialog,
                onCut = controller::cutSelection,
                onCopy = controller::copySelection,
                onPaste = { handlePasteAction() },
                onRename = { controller.openRenameDialog() },
                onDelete = { controller.openDeleteDialog() },
                onOpenProperties = { controller.openPropertiesDialog() },
                canUndo = undoState.canUndo,
                canRedo = undoState.canRedo,
                undoDescription = undoState.nextUndoLabel?.let { "撤销 (Ctrl+Z): $it" } ?: "撤销 (Ctrl+Z)",
                redoDescription = undoState.nextRedoLabel?.let { "重做 (Ctrl+Y): $it" } ?: "重做 (Ctrl+Y)",
                onUndo = controller::undoLastFileOp,
                onRedo = controller::redoLastFileOp,
                onOpenRecursiveSearch = controller::openRecursiveSearchDialog,
                onOpenBatchRename = { controller.openBatchRenameDialog() },
                onOpenCreateArchive = { controller.openCreateArchiveDialog() },
                onOpenChecksum = { controller.openChecksumDialog() },
                onOpenFileViewer = { controller.openFileViewerDialog() },
                onOpenHexEditor = { controller.openHexEditorDialog() },
                onOpenAppExtractor = controller::openAppExtractorDialog,
                onOpenCreateShortcut = { controller.openCreateShortcutDialog() },
                hasActiveTerminal = hasActiveTerminal,
                runningTerminalCount = runningTerminalCount,
                onOpenTerminalHere = {
                    val termNow = terminalManager.state.value
                    if (termNow.hasActiveSessions && !termNow.isDialogExpanded) {
                        terminalManager.expand()
                    } else {
                        openTerminalAt(focusedTab.path, focusedTab.backend, forceNewTab = true)
                    }
                },
                onSelectSortField = { field -> controller.setSortField(field) },
                onToggleSortDirection = controller::toggleSortDirection,
                onSelectViewMode = controller::setViewMode,
                onToggleHidden = controller::toggleHidden,
                onSelectAll = controller::selectAll,
                onInvertSelection = controller::invertSelection,
                onClearSelection = controller::clearSelection,
                onCopyCurrentPath = { copyPathToSystemClipboard(focusedTab.path) },
                onOpenNewWindow = { onOpenNewWindow(focusedTab.path) },
                onToggleDetailsPane = controller::toggleDetailsPane,
                onTogglePreviewPane = controller::togglePreviewPane,
                onToggleRightPane = controller::toggleRightPane,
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
                onOpenErrorReport = controller::openErrorReportDialog,
            )

            FluentHorizontalDivider()

            // 4. Main Workspace
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val workspaceWidthDp = maxWidth.value
                val showRightPane = isExpanded && uiState.hasRightPane && !uiState.isSplitView
                val isPreviewMode = uiState.rightPaneMode == RightPaneMode.PREVIEW
                val (effectiveLeftWidthDp, effectiveRightWidthDp) = PaneLayoutBounds.resolveEffectiveWidths(
                    workspaceWidthDp = workspaceWidthDp,
                    showLeft = isMedium,
                    showRight = showRightPane,
                    isPreviewMode = isPreviewMode,
                    preferredLeftDp = liveLeftSidebarWidthDp,
                    preferredRightDp = if (isPreviewMode) livePreviewPaneWidthDp else liveDetailsPaneWidthDp,
                )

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
                            connectedRemoteIds = connectedRemoteIds,
                            onAddRemoteProfile = controller::openAddRemoteDialog,
                            onEditRemoteProfile = { id ->
                                remoteManager?.findProfile(id)?.let(controller::openEditRemoteDialog)
                            },
                            onDisconnectRemoteProfile = { id ->
                                val label = remoteManager?.findProfile(id)?.displayName ?: id
                                remoteManager?.disconnect(id)
                                controller.showInfo("已断开网络驱动器: $label")
                            },
                            onDeleteRemoteProfile = { id ->
                                val label = remoteManager?.findProfile(id)?.displayName ?: id
                                remoteManager?.deleteProfile(id)
                                controller.showInfo("已删除网络驱动器配置: $label")
                            },
                            onDropOnLocation = { loc, dragEvent ->
                                handleSystemDrop(dragEvent, loc.path, loc.backend, loc.title)
                            },
                            onDropPinFolder = ::handleDropPinToQuickAccess,
                            modifier = Modifier
                                .width(effectiveLeftWidthDp.dp)
                                .testTag("left_sidebar_pane"),
                        )
                        FluentPaneResizeSplitter(
                            contentDescriptionText = "调整左侧导航栏宽度",
                            currentWidthDp = effectiveLeftWidthDp,
                            onDragDeltaFromStartDp = { startWidthDp, totalDeltaDp ->
                                val splitterOverhead = (if (showRightPane) 2 else 1) * PaneLayoutBounds.SPLITTER_HANDLE_DP
                                val maxAllowed = (workspaceWidthDp - PaneLayoutBounds.MIN_CENTER_VIEWPORT_DP - effectiveRightWidthDp - splitterOverhead)
                                    .coerceIn(PaneLayoutBounds.MIN_LEFT_SIDEBAR_DP, PaneLayoutBounds.MAX_LEFT_SIDEBAR_DP)
                                liveLeftSidebarWidthDp = (startWidthDp + totalDeltaDp)
                                    .coerceIn(PaneLayoutBounds.MIN_LEFT_SIDEBAR_DP, maxAllowed)
                            },
                            onDragFinished = {
                                val persisted = PaneLayoutBounds.clampLeftSidebarWidth(liveLeftSidebarWidthDp)
                                onUpdateSettings { it.copy(leftSidebarWidthDp = persisted) }
                            },
                            onDoubleTapReset = {
                                liveLeftSidebarWidthDp = PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP
                                onUpdateSettings { it.copy(leftSidebarWidthDp = PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP) }
                                controller.showInfo("已重置左侧边栏宽度 (${PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP.toInt()} dp)")
                            },
                            modifier = Modifier.testTag("left_sidebar_resize_handle"),
                        )
                    }

                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        val totalCenterWidthPx = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(1f)
                        val primaryCutPaths = remember(uiState.clipboard, uiState.activePrimaryTab.backend) {
                            resolveCutPathsForBackend(uiState.clipboard, uiState.activePrimaryTab.backend)
                        }
                        if (uiState.isSplitView && isMedium) {
                            val secondaryCutPaths = remember(uiState.clipboard, uiState.secondaryTab.backend) {
                                resolveCutPathsForBackend(uiState.clipboard, uiState.secondaryTab.backend)
                            }
                            Row(modifier = Modifier.fillMaxSize()) {
                                ExplorerPaneContainer(
                                    paneId = PaneId.PRIMARY,
                                    tab = uiState.activePrimaryTab,
                                    isFocused = uiState.activePane == PaneId.PRIMARY,
                                    showPaneHeader = true,
                                    viewMode = uiState.viewMode,
                                    isDesktopInteraction = uiState.effectiveDesktopInteraction,
                                    detailsColumnConfig = settings.detailsColumns,
                                    cutPaths = primaryCutPaths,
                                    onPointerTypeDetected = controller::reportPointerDesktop,
                                    onFocusPane = { focusExplorerPane(PaneId.PRIMARY) },
                                    onSelectSingle = { p -> controller.selectSingle(p, PaneId.PRIMARY) },
                                    onToggleSelect = { p -> controller.toggleSelection(p, PaneId.PRIMARY) },
                                    onSelectRange = { p -> controller.selectRange(p, PaneId.PRIMARY) },
                                    onSelectRangeAdditive = { p -> controller.selectRangeAdditive(p, PaneId.PRIMARY) },
                                    onSwipeSelection = { ps, anchor, focused ->
                                        controller.setSwipeSelection(ps, anchor, focused, PaneId.PRIMARY)
                                    },
                                    onFillSelectionSpan = { controller.fillSelectionSpan(PaneId.PRIMARY) },
                                    onSelectAll = { controller.selectAll(PaneId.PRIMARY) },
                                    onInvertSelection = { controller.invertSelection(PaneId.PRIMARY) },
                                    onMarqueeSelection = { ps -> controller.setMarqueeSelection(ps, PaneId.PRIMARY) },
                                    onClearSelection = { controller.clearSelection(PaneId.PRIMARY) },
                                    onOpenEntry = { e -> openEntryWithRouting(e, PaneId.PRIMARY) },
                                    onRequestContextMenu = { e, off ->
                                        contextMenu = ContextMenuRequest(PaneId.PRIMARY, e, off)
                                    },
                                    onClickSortColumn = { f -> controller.setSortField(f, PaneId.PRIMARY) },
                                    onUpdateDetailsColumnConfig = { transform ->
                                        onUpdateSettings { cur -> cur.copy(detailsColumns = transform(cur.detailsColumns)) }
                                    },
                                    onOpenColumnChooser = controller::openColumnChooserDialog,
                                    onRequestAllFilesPermission = onRequestAllFilesPermission,
                                    onConnectPrivileged = ::requestPrivilegedBackend,
                                    onStartEntryDrag = { entry -> startEntryDrag(entry, uiState.activePrimaryTab) },
                                    onStartSelectedDrag = { startSelectedDrag(uiState.activePrimaryTab) },
                                    onDropOnFolder = { folder, dragEvent ->
                                        handleSystemDrop(dragEvent, folder.path, uiState.activePrimaryTab.backend, folder.name)
                                    },
                                    onDropOnArchiveFile = { zipEntry, dragEvent ->
                                        handleDropOnArchiveTarget(
                                            dragEvent = dragEvent,
                                            targetArchivePath = zipEntry.path,
                                            targetArchiveName = zipEntry.name,
                                            targetArchiveBackend = uiState.activePrimaryTab.backend,
                                            targetVirtualDir = "",
                                            targetPane = PaneId.PRIMARY,
                                            targetIsMutableZip = !uiState.activePrimaryTab.isReadOnlyMount && !zipEntry.isReadOnlyMount,
                                            targetIsReadOnlyMount = uiState.activePrimaryTab.isReadOnlyMount || zipEntry.isReadOnlyMount,
                                            targetExistingPassword = null,
                                        )
                                    },
                                    onDropOnPane = { dragEvent ->
                                        val arc = uiState.activePrimaryTab.archiveSession
                                        if (arc != null) {
                                            handleDropOnArchiveTarget(
                                                dragEvent = dragEvent,
                                                targetArchivePath = arc.archivePath,
                                                targetArchiveName = arc.archiveName,
                                                targetArchiveBackend = arc.archiveBackend,
                                                targetVirtualDir = arc.virtualDir,
                                                targetPane = PaneId.PRIMARY,
                                                targetIsMutableZip = arc.isMutableZip,
                                                targetIsReadOnlyMount = arc.isReadOnlyMount,
                                                targetExistingPassword = arc.password,
                                            )
                                        } else {
                                            handleSystemDrop(
                                                dragEvent,
                                                uiState.activePrimaryTab.path,
                                                uiState.activePrimaryTab.backend,
                                                uiState.activePrimaryTab.title,
                                            )
                                        }
                                    },
                                    onStartArchiveDrag = { session, nodes, pwd ->
                                        startArchiveDrag(session, nodes, pwd, PaneId.PRIMARY)
                                    },
                                    clipboardCount = uiState.clipboard?.itemCount ?: 0,
                                    onCopyArchiveSelected = { paths, pwd ->
                                        controller.copyArchiveSelection(
                                            pane = PaneId.PRIMARY,
                                            virtualPathsOverride = paths,
                                            passwordOverride = pwd,
                                        )
                                    },
                                    onPasteIntoArchive = { handlePasteAction(PaneId.PRIMARY) },
                                    loadThumbnail = loadThumbnail,
                                    getCachedThumbnail = getCachedThumbnail,
                                    onGridColumnsChanged = { cols ->
                                        if (uiState.activePane == PaneId.PRIMARY) activeGridColumns = cols
                                    },
                                    resolveOps = ::resolveOps,
                                    onUpdateArchiveSession = { transform ->
                                        controller.updateArchiveSessionByTabId(uiState.activePrimaryTab.id, transform)
                                    },
                                    onCloseArchiveSession = { controller.closeArchiveSession(PaneId.PRIMARY) },
                                    onOpenArchiveSideBySide = { controller.openArchiveSideBySide(PaneId.PRIMARY) },
                                    onArchiveMutated = { msg ->
                                        controller.refreshAllSilent()
                                        controller.showInfo(msg)
                                    },
                                    onArchiveExtracted = { outDir, count ->
                                        controller.refreshAllSilent()
                                        controller.showInfo("已解压 $count 项到: $outDir")
                                    },
                                    onPreviewArchiveFile = { session, node, pwd ->
                                        previewArchiveEntry(session, node, pwd, PaneId.PRIMARY)
                                    },
                                    onInfoMessage = controller::showInfo,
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
                                    detailsColumnConfig = settings.detailsColumns,
                                    cutPaths = secondaryCutPaths,
                                    onPointerTypeDetected = controller::reportPointerDesktop,
                                    onFocusPane = { focusExplorerPane(PaneId.SECONDARY) },
                                    onSelectSingle = { p -> controller.selectSingle(p, PaneId.SECONDARY) },
                                    onToggleSelect = { p -> controller.toggleSelection(p, PaneId.SECONDARY) },
                                    onSelectRange = { p -> controller.selectRange(p, PaneId.SECONDARY) },
                                    onSelectRangeAdditive = { p -> controller.selectRangeAdditive(p, PaneId.SECONDARY) },
                                    onSwipeSelection = { ps, anchor, focused ->
                                        controller.setSwipeSelection(ps, anchor, focused, PaneId.SECONDARY)
                                    },
                                    onFillSelectionSpan = { controller.fillSelectionSpan(PaneId.SECONDARY) },
                                    onSelectAll = { controller.selectAll(PaneId.SECONDARY) },
                                    onInvertSelection = { controller.invertSelection(PaneId.SECONDARY) },
                                    onMarqueeSelection = { ps -> controller.setMarqueeSelection(ps, PaneId.SECONDARY) },
                                    onClearSelection = { controller.clearSelection(PaneId.SECONDARY) },
                                    onOpenEntry = { e -> openEntryWithRouting(e, PaneId.SECONDARY) },
                                    onRequestContextMenu = { e, off ->
                                        contextMenu = ContextMenuRequest(PaneId.SECONDARY, e, off)
                                    },
                                    onClickSortColumn = { f -> controller.setSortField(f, PaneId.SECONDARY) },
                                    onUpdateDetailsColumnConfig = { transform ->
                                        onUpdateSettings { cur -> cur.copy(detailsColumns = transform(cur.detailsColumns)) }
                                    },
                                    onOpenColumnChooser = controller::openColumnChooserDialog,
                                    onRequestAllFilesPermission = onRequestAllFilesPermission,
                                    onConnectPrivileged = ::requestPrivilegedBackend,
                                    onStartEntryDrag = { entry -> startEntryDrag(entry, uiState.secondaryTab) },
                                    onStartSelectedDrag = { startSelectedDrag(uiState.secondaryTab) },
                                    onDropOnFolder = { folder, dragEvent ->
                                        handleSystemDrop(dragEvent, folder.path, uiState.secondaryTab.backend, folder.name)
                                    },
                                    onDropOnArchiveFile = { zipEntry, dragEvent ->
                                        handleDropOnArchiveTarget(
                                            dragEvent = dragEvent,
                                            targetArchivePath = zipEntry.path,
                                            targetArchiveName = zipEntry.name,
                                            targetArchiveBackend = uiState.secondaryTab.backend,
                                            targetVirtualDir = "",
                                            targetPane = PaneId.SECONDARY,
                                            targetIsMutableZip = !uiState.secondaryTab.isReadOnlyMount && !zipEntry.isReadOnlyMount,
                                            targetIsReadOnlyMount = uiState.secondaryTab.isReadOnlyMount || zipEntry.isReadOnlyMount,
                                            targetExistingPassword = null,
                                        )
                                    },
                                    onDropOnPane = { dragEvent ->
                                        val arc = uiState.secondaryTab.archiveSession
                                        if (arc != null) {
                                            handleDropOnArchiveTarget(
                                                dragEvent = dragEvent,
                                                targetArchivePath = arc.archivePath,
                                                targetArchiveName = arc.archiveName,
                                                targetArchiveBackend = arc.archiveBackend,
                                                targetVirtualDir = arc.virtualDir,
                                                targetPane = PaneId.SECONDARY,
                                                targetIsMutableZip = arc.isMutableZip,
                                                targetIsReadOnlyMount = arc.isReadOnlyMount,
                                                targetExistingPassword = arc.password,
                                            )
                                        } else {
                                            handleSystemDrop(
                                                dragEvent,
                                                uiState.secondaryTab.path,
                                                uiState.secondaryTab.backend,
                                                uiState.secondaryTab.title,
                                            )
                                        }
                                    },
                                    onStartArchiveDrag = { session, nodes, pwd ->
                                        startArchiveDrag(session, nodes, pwd, PaneId.SECONDARY)
                                    },
                                    clipboardCount = uiState.clipboard?.itemCount ?: 0,
                                    onCopyArchiveSelected = { paths, pwd ->
                                        controller.copyArchiveSelection(
                                            pane = PaneId.SECONDARY,
                                            virtualPathsOverride = paths,
                                            passwordOverride = pwd,
                                        )
                                    },
                                    onPasteIntoArchive = { handlePasteAction(PaneId.SECONDARY) },
                                    loadThumbnail = loadThumbnail,
                                    getCachedThumbnail = getCachedThumbnail,
                                    onGridColumnsChanged = { cols ->
                                        if (uiState.activePane == PaneId.SECONDARY) activeGridColumns = cols
                                    },
                                    resolveOps = ::resolveOps,
                                    onUpdateArchiveSession = { transform ->
                                        controller.updateArchiveSessionByTabId(uiState.secondaryTab.id, transform)
                                    },
                                    onCloseArchiveSession = { controller.closeArchiveSession(PaneId.SECONDARY) },
                                    onOpenArchiveSideBySide = { controller.openArchiveSideBySide(PaneId.SECONDARY) },
                                    onArchiveMutated = { msg ->
                                        controller.refreshAllSilent()
                                        controller.showInfo(msg)
                                    },
                                    onArchiveExtracted = { outDir, count ->
                                        controller.refreshAllSilent()
                                        controller.showInfo("已解压 $count 项到: $outDir")
                                    },
                                    onPreviewArchiveFile = { session, node, pwd ->
                                        previewArchiveEntry(session, node, pwd, PaneId.SECONDARY)
                                    },
                                    onInfoMessage = controller::showInfo,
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
                                detailsColumnConfig = settings.detailsColumns,
                                cutPaths = primaryCutPaths,
                                onPointerTypeDetected = controller::reportPointerDesktop,
                                onFocusPane = { focusExplorerPane(PaneId.PRIMARY) },
                                onSelectSingle = { p -> controller.selectSingle(p, PaneId.PRIMARY) },
                                onToggleSelect = { p -> controller.toggleSelection(p, PaneId.PRIMARY) },
                                onSelectRange = { p -> controller.selectRange(p, PaneId.PRIMARY) },
                                onSelectRangeAdditive = { p -> controller.selectRangeAdditive(p, PaneId.PRIMARY) },
                                onSwipeSelection = { ps, anchor, focused ->
                                    controller.setSwipeSelection(ps, anchor, focused, PaneId.PRIMARY)
                                },
                                onFillSelectionSpan = { controller.fillSelectionSpan(PaneId.PRIMARY) },
                                onSelectAll = { controller.selectAll(PaneId.PRIMARY) },
                                onInvertSelection = { controller.invertSelection(PaneId.PRIMARY) },
                                onMarqueeSelection = { ps -> controller.setMarqueeSelection(ps, PaneId.PRIMARY) },
                                onClearSelection = { controller.clearSelection(PaneId.PRIMARY) },
                                onOpenEntry = { e -> openEntryWithRouting(e, PaneId.PRIMARY) },
                                onRequestContextMenu = { e, off ->
                                    contextMenu = ContextMenuRequest(PaneId.PRIMARY, e, off)
                                },
                                onClickSortColumn = { f -> controller.setSortField(f, PaneId.PRIMARY) },
                                onUpdateDetailsColumnConfig = { transform ->
                                    onUpdateSettings { cur -> cur.copy(detailsColumns = transform(cur.detailsColumns)) }
                                },
                                onOpenColumnChooser = controller::openColumnChooserDialog,
                                onRequestAllFilesPermission = onRequestAllFilesPermission,
                                onConnectPrivileged = ::requestPrivilegedBackend,
                                onStartEntryDrag = { entry -> startEntryDrag(entry, uiState.activePrimaryTab) },
                                onStartSelectedDrag = { startSelectedDrag(uiState.activePrimaryTab) },
                                onDropOnFolder = { folder, dragEvent ->
                                    handleSystemDrop(dragEvent, folder.path, uiState.activePrimaryTab.backend, folder.name)
                                },
                                onDropOnArchiveFile = { zipEntry, dragEvent ->
                                    handleDropOnArchiveTarget(
                                        dragEvent = dragEvent,
                                        targetArchivePath = zipEntry.path,
                                        targetArchiveName = zipEntry.name,
                                        targetArchiveBackend = uiState.activePrimaryTab.backend,
                                        targetVirtualDir = "",
                                        targetPane = PaneId.PRIMARY,
                                        targetIsMutableZip = !uiState.activePrimaryTab.isReadOnlyMount && !zipEntry.isReadOnlyMount,
                                        targetIsReadOnlyMount = uiState.activePrimaryTab.isReadOnlyMount || zipEntry.isReadOnlyMount,
                                        targetExistingPassword = null,
                                    )
                                },
                                onDropOnPane = { dragEvent ->
                                    val arc = uiState.activePrimaryTab.archiveSession
                                    if (arc != null) {
                                        handleDropOnArchiveTarget(
                                            dragEvent = dragEvent,
                                            targetArchivePath = arc.archivePath,
                                            targetArchiveName = arc.archiveName,
                                            targetArchiveBackend = arc.archiveBackend,
                                            targetVirtualDir = arc.virtualDir,
                                            targetPane = PaneId.PRIMARY,
                                            targetIsMutableZip = arc.isMutableZip,
                                            targetIsReadOnlyMount = arc.isReadOnlyMount,
                                            targetExistingPassword = arc.password,
                                        )
                                    } else {
                                        handleSystemDrop(
                                            dragEvent,
                                            uiState.activePrimaryTab.path,
                                            uiState.activePrimaryTab.backend,
                                            uiState.activePrimaryTab.title,
                                        )
                                    }
                                },
                                onStartArchiveDrag = { session, nodes, pwd ->
                                    startArchiveDrag(session, nodes, pwd, PaneId.PRIMARY)
                                },
                                clipboardCount = uiState.clipboard?.itemCount ?: 0,
                                onCopyArchiveSelected = { paths, pwd ->
                                    controller.copyArchiveSelection(
                                        pane = PaneId.PRIMARY,
                                        virtualPathsOverride = paths,
                                        passwordOverride = pwd,
                                    )
                                },
                                onPasteIntoArchive = { handlePasteAction(PaneId.PRIMARY) },
                                loadThumbnail = loadThumbnail,
                                getCachedThumbnail = getCachedThumbnail,
                                onGridColumnsChanged = { cols -> activeGridColumns = cols },
                                resolveOps = ::resolveOps,
                                onUpdateArchiveSession = { transform ->
                                    controller.updateArchiveSessionByTabId(uiState.activePrimaryTab.id, transform)
                                },
                                onCloseArchiveSession = { controller.closeArchiveSession(PaneId.PRIMARY) },
                                onOpenArchiveSideBySide = { controller.openArchiveSideBySide(PaneId.PRIMARY) },
                                onArchiveMutated = { msg ->
                                    controller.refreshAllSilent()
                                    controller.showInfo(msg)
                                },
                                onArchiveExtracted = { outDir, count ->
                                    controller.refreshAllSilent()
                                    controller.showInfo("已解压 $count 项到: $outDir")
                                },
                                onPreviewArchiveFile = { session, node, pwd ->
                                    previewArchiveEntry(session, node, pwd, PaneId.PRIMARY)
                                },
                                onInfoMessage = controller::showInfo,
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
                                    val defaultDecision = if (menuReq.entry.isDirectory) null else {
                                        BuiltInFileRouter.resolveDefaultOpen(
                                            entry = menuReq.entry,
                                            backend = menuTab.backend,
                                            settings = settings,
                                            isRealFileSystem = controller.repository.isRealFileSystem,
                                        )
                                    }
                                    val defaultAction = defaultDecision?.action
                                    val openLabel = when {
                                        menuReq.entry.isDirectory -> "打开文件夹"
                                        defaultAction == FileOpenAction.TEXT_EDITOR -> "打开（内置文本编辑）"
                                        defaultAction == FileOpenAction.IMAGE_VIEWER -> "打开（内置图片查看）"
                                        defaultAction == FileOpenAction.PDF_VIEWER -> "打开（内置 PDF 阅读）"
                                        defaultAction == FileOpenAction.FONT_VIEWER -> "打开（内置字体查看）"
                                        defaultAction == FileOpenAction.AUDIO_PLAYER -> "打开（内置音乐播放）"
                                        defaultAction == FileOpenAction.VIDEO_PLAYER -> "打开（内置视频播放）"
                                        defaultAction == FileOpenAction.ARCHIVE_BROWSER -> "打开（浏览归档）"
                                        defaultAction == FileOpenAction.PRIVILEGED_APK_INSTALL ->
                                            if (menuTab.backend == AccessBackend.ROOT) "使用 Root 安装 APK" else "使用 Shizuku 安装 APK"
                                        defaultAction == FileOpenAction.READ_ONLY_VIEWER -> "打开（内置只读查看）"
                                        defaultAction == FileOpenAction.HEX_EDITOR -> "打开（内置 Hex 编辑器）"
                                        defaultAction == FileOpenAction.EXTERNAL_COMPONENT ->
                                            "打开（${defaultDecision.externalTarget?.displayLabel ?: "外部应用"}）"
                                        else -> "选择打开方式…"
                                    }
                                    add(
                                        FluentMenuEntry(
                                            id = "ctx_open",
                                            label = openLabel,
                                            shortcut = "Enter",
                                            onClick = { openEntryWithRouting(menuReq.entry, menuReq.pane) },
                                        ),
                                    )
                                    if (!menuReq.entry.isDirectory) {
                                        if (defaultAction != FileOpenAction.EXTERNAL) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_open_with",
                                                    label = "打开方式…",
                                                    icon = FluentIcon.OpenInNew,
                                                    onClick = { controller.openOpenWithDialog(menuReq.entry, menuReq.pane) },
                                                ),
                                            )
                                        }
                                        if (BuiltInFileRouter.isApkFileName(menuReq.entry.name) && controller.repository.isRealFileSystem) {
                                            if (privilegedState.root.isConnected &&
                                                !(defaultAction == FileOpenAction.PRIVILEGED_APK_INSTALL && menuTab.backend == AccessBackend.ROOT)
                                            ) {
                                                add(
                                                    FluentMenuEntry(
                                                        id = "ctx_install_apk_root",
                                                        label = "使用 Root 安装 APK",
                                                        icon = FluentIcon.Shield,
                                                        onClick = {
                                                            controller.openApkInstallDialog(
                                                                menuReq.entry,
                                                                installBackend = AccessBackend.ROOT,
                                                                pane = menuReq.pane,
                                                            )
                                                        },
                                                    ),
                                                )
                                            }
                                            if (privilegedState.shizuku.isConnected &&
                                                !(defaultAction == FileOpenAction.PRIVILEGED_APK_INSTALL && menuTab.backend == AccessBackend.SHIZUKU)
                                            ) {
                                                add(
                                                    FluentMenuEntry(
                                                        id = "ctx_install_apk_shizuku",
                                                        label = "使用 Shizuku 安装 APK",
                                                        icon = FluentIcon.Terminal,
                                                        onClick = {
                                                            controller.openApkInstallDialog(
                                                                menuReq.entry,
                                                                installBackend = AccessBackend.SHIZUKU,
                                                                pane = menuReq.pane,
                                                            )
                                                        },
                                                    ),
                                                )
                                            }
                                        }
                                        if (BuiltInFileRouter.isTextEditableFileName(menuReq.entry.name) && defaultAction != FileOpenAction.TEXT_EDITOR) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_text_editor",
                                                    label = "内置文本编辑",
                                                    icon = FluentIcon.Edit,
                                                    onClick = { controller.openTextEditorDialog(menuReq.entry, menuReq.pane) },
                                                ),
                                            )
                                        }
                                        if (BuiltInFileRouter.isImageFileName(menuReq.entry.name) && defaultAction != FileOpenAction.IMAGE_VIEWER) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_image_viewer",
                                                    label = "内置图片查看",
                                                    icon = FluentIcon.Eye,
                                                    onClick = { controller.openImageViewerDialog(menuReq.entry, menuReq.pane) },
                                                ),
                                            )
                                        }
                                        if (BuiltInFileRouter.isPdfFileName(menuReq.entry.name) && defaultAction != FileOpenAction.PDF_VIEWER) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_pdf_viewer",
                                                    label = "内置 PDF 阅读",
                                                    icon = FluentIcon.Eye,
                                                    onClick = { controller.openPdfViewerDialog(menuReq.entry, menuReq.pane) },
                                                ),
                                            )
                                        }
                                        if (BuiltInFileRouter.isFontFileName(menuReq.entry.name) && defaultAction != FileOpenAction.FONT_VIEWER) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_font_viewer",
                                                    label = "内置字体查看",
                                                    icon = FluentIcon.FontGlyph,
                                                    onClick = { controller.openFontViewerDialog(menuReq.entry, menuReq.pane) },
                                                ),
                                            )
                                        }
                                        if (BuiltInFileRouter.isAudioFileName(menuReq.entry.name) && defaultAction != FileOpenAction.AUDIO_PLAYER) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_audio_player",
                                                    label = "内置音乐播放",
                                                    icon = FluentIcon.MusicNote,
                                                    onClick = { openAudioInBuiltInPlayer(menuReq.entry, menuReq.pane) },
                                                ),
                                            )
                                        }
                                        if (BuiltInFileRouter.isVideoFileName(menuReq.entry.name) && defaultAction != FileOpenAction.VIDEO_PLAYER) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_video_player",
                                                    label = "内置视频播放",
                                                    icon = FluentIcon.VideoFilm,
                                                    onClick = { openVideoInBuiltInPlayer(menuReq.entry, menuReq.pane) },
                                                ),
                                            )
                                        }
                                        if (BuiltInFileRouter.isVideoFileName(menuReq.entry.name) && defaultAction != FileOpenAction.AUDIO_PLAYER) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_video_audio_only",
                                                    label = "仅播放音频（内置音乐播放器）",
                                                    icon = FluentIcon.MusicNote,
                                                    onClick = { openAudioInBuiltInPlayer(menuReq.entry, menuReq.pane) },
                                                ),
                                            )
                                        }
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_viewer",
                                                label = "内置查看器 (文本/JSON/Hex)",
                                                icon = FluentIcon.Terminal,
                                                onClick = { controller.openFileViewerDialog(menuReq.entry, menuReq.pane) },
                                            ),
                                        )
                                        if (defaultAction != FileOpenAction.HEX_EDITOR) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_hex_editor",
                                                    label = "内置 Hex 编辑器",
                                                    icon = FluentIcon.Edit,
                                                    onClick = { controller.openHexEditorDialog(menuReq.entry, menuReq.pane) },
                                                ),
                                            )
                                        }
                                        if (ArchiveFormat.isSupportedArchive(menuReq.entry.name)) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_archive_browse",
                                                    label = "打开压缩包",
                                                    icon = FluentIcon.FolderAdd,
                                                    onClick = { controller.openArchiveInPane(menuReq.entry, menuReq.pane, inNewTab = false) },
                                                ),
                                            )
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_archive_new_tab",
                                                    label = "在新标签页打开压缩包",
                                                    icon = FluentIcon.Add,
                                                    onClick = { controller.openArchiveInPane(menuReq.entry, menuReq.pane, inNewTab = true) },
                                                ),
                                            )
                                            add(
                                                FluentMenuEntry(
                                                    id = "ctx_archive_split",
                                                    label = "在分屏中打开压缩包",
                                                    icon = FluentIcon.SplitPane,
                                                    onClick = { controller.openArchiveInSplitView(menuReq.entry, menuReq.pane) },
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
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_open_terminal",
                                                label = "在此处打开终端",
                                                icon = FluentIcon.Terminal,
                                                onClick = { openTerminalAt(menuReq.entry.path, menuTab.backend, forceNewTab = true) },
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
                                            id = "ctx_create_shortcut",
                                            label = "发送到桌面快捷方式",
                                            icon = FluentIcon.OpenInNew,
                                            onClick = { controller.openCreateShortcutDialog(menuReq.entry, menuReq.pane) },
                                        ),
                                    )
                                    if (!menuReq.entry.isDirectory &&
                                        BuiltInFileRouter.isSoundFontFileName(menuReq.entry.name) &&
                                        menuTab.backend == AccessBackend.ORDINARY
                                    ) {
                                        add(
                                            FluentMenuEntry(
                                                id = "ctx_set_midi_sf2",
                                                label = "设为 MIDI 音色库 (.sf2)",
                                                icon = FluentIcon.MusicNote,
                                                onClick = {
                                                    audioController.setMidiSoundFontPath(
                                                        path = menuReq.entry.path,
                                                        persist = true,
                                                    ) { _, msg ->
                                                        controller.showInfo(msg)
                                                    }
                                                },
                                            ),
                                        )
                                    }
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
                                            label = if (transferPaths.size > 1) {
                                                "属性与总大小 (${transferPaths.size} 项)"
                                            } else {
                                                "属性与权限"
                                            },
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
                                val privError = when {
                                    privilegedState.root.phase == ConnectionPhase.ERROR -> privilegedState.root.lastError
                                    privilegedState.shizuku.phase == ConnectionPhase.ERROR -> privilegedState.shizuku.lastError
                                    else -> null
                                }
                                val showQuickUndo = privError == null && uiState.infoCanQuickUndo && undoState.canUndo
                                FluentInfoBar(
                                    message = message,
                                    onDismiss = controller::dismissInfo,
                                    actionLabel = when {
                                        privError != null -> "导出报告"
                                        showQuickUndo -> "撤销"
                                        else -> null
                                    },
                                    onAction = when {
                                        privError != null -> ({ controller.openErrorReportDialog(privError) })
                                        showQuickUndo -> ({ controller.undoLastFileOp() })
                                        else -> null
                                    },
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

                    if (showRightPane) {
                        FluentPaneResizeSplitter(
                            contentDescriptionText = if (isPreviewMode) "调整右侧预览窗格宽度" else "调整右侧边栏宽度",
                            currentWidthDp = effectiveRightWidthDp,
                            onDragDeltaFromStartDp = { startWidthDp, totalDeltaDp ->
                                val splitterOverhead = (if (isMedium) 2 else 1) * PaneLayoutBounds.SPLITTER_HANDLE_DP
                                if (isPreviewMode) {
                                    val dynamicMax = (workspaceWidthDp * PaneLayoutBounds.MAX_PREVIEW_WIDTH_FRACTION)
                                        .coerceIn(PaneLayoutBounds.MIN_PREVIEW_PANE_DP, PaneLayoutBounds.MAX_PREVIEW_PANE_DP)
                                    val viewportMax = (workspaceWidthDp - PaneLayoutBounds.MIN_CENTER_VIEWPORT_DP - effectiveLeftWidthDp - splitterOverhead)
                                        .coerceIn(PaneLayoutBounds.MIN_PREVIEW_PANE_DP, dynamicMax)
                                    livePreviewPaneWidthDp = (startWidthDp - totalDeltaDp)
                                        .coerceIn(PaneLayoutBounds.MIN_PREVIEW_PANE_DP, viewportMax)
                                } else {
                                    val maxAllowed = (workspaceWidthDp - PaneLayoutBounds.MIN_CENTER_VIEWPORT_DP - effectiveLeftWidthDp - splitterOverhead)
                                        .coerceIn(PaneLayoutBounds.MIN_DETAILS_PANE_DP, PaneLayoutBounds.MAX_DETAILS_PANE_DP)
                                    liveDetailsPaneWidthDp = (startWidthDp - totalDeltaDp)
                                        .coerceIn(PaneLayoutBounds.MIN_DETAILS_PANE_DP, maxAllowed)
                                }
                            },
                            onDragFinished = {
                                if (isPreviewMode) {
                                    val persisted = livePreviewPaneWidthDp.coerceIn(
                                        PaneLayoutBounds.MIN_PREVIEW_PANE_DP,
                                        PaneLayoutBounds.MAX_PREVIEW_PANE_DP,
                                    )
                                    onUpdateSettings { it.copy(previewPaneWidthDp = persisted) }
                                } else {
                                    val persisted = PaneLayoutBounds.clampDetailsPaneWidth(liveDetailsPaneWidthDp)
                                    onUpdateSettings { it.copy(detailsPaneWidthDp = persisted) }
                                }
                            },
                            onDoubleTapReset = {
                                if (isPreviewMode) {
                                    livePreviewPaneWidthDp = PaneLayoutBounds.DEFAULT_PREVIEW_PANE_DP
                                    onUpdateSettings { it.copy(previewPaneWidthDp = PaneLayoutBounds.DEFAULT_PREVIEW_PANE_DP) }
                                    controller.showInfo("已重置右侧预览窗格宽度 (${PaneLayoutBounds.DEFAULT_PREVIEW_PANE_DP.toInt()} dp)")
                                } else {
                                    liveDetailsPaneWidthDp = PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP
                                    onUpdateSettings { it.copy(detailsPaneWidthDp = PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP) }
                                    controller.showInfo("已重置右侧边栏宽度 (${PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP.toInt()} dp)")
                                }
                            },
                            modifier = Modifier.testTag("right_sidebar_resize_handle"),
                        )
                        if (isPreviewMode) {
                            FluentPreviewPane(
                                tab = focusedTab,
                                isRealFileSystem = controller.repository.isRealFileSystem,
                                maxInlineImageBytes = settings.maxInlineImageBytes,
                                privilegedManager = privilegedManager,
                                remoteManager = remoteManager,
                                resolveOps = ::resolveOps,
                                loadEntryDetails = controller.repository::loadEntryDetails,
                                loadDetailsThumbnail = loadDetailsThumbnail,
                                onSwitchToDetailsPane = controller::toggleDetailsPane,
                                onOpenDirectory = { dir -> controller.navigateTo(dir.path) },
                                onOpenPdfViewer = { entry -> controller.openPdfViewerDialog(entry) },
                                onOpenFontViewer = { entry -> controller.openFontViewerDialog(entry) },
                                onOpenImageViewer = { entry -> controller.openImageViewerDialog(entry) },
                                onOpenTextEditor = { entry -> controller.openTextEditorDialog(entry) },
                                onOpenAudioPlayer = { entry -> openAudioInBuiltInPlayer(entry, uiState.activePane) },
                                onOpenVideoPlayer = { entry -> openVideoInBuiltInPlayer(entry, uiState.activePane) },
                                onOpenArchive = { entry -> controller.openArchiveBrowserDialog(entry) },
                                onOpenViewer = { entry -> controller.openFileViewerDialog(entry) },
                                onOpenWith = { entry -> controller.openOpenWithDialog(entry) },
                                modifier = Modifier.width(effectiveRightWidthDp.dp),
                            )
                        } else {
                            FluentDetailsPane(
                                tab = focusedTab,
                                capabilities = capabilities,
                                windowWidthDp = windowWidthDp,
                                windowHeightDp = windowHeightDp,
                                supportsWriteMutations = controller.repository.supportsWriteMutations,
                                onCopyPath = ::copyPathToSystemClipboard,
                                onRenameEntry = { entry -> controller.openRenameDialog(entry) },
                                onOpenExternal = onOpenExternal,
                                onOpenWith = { entry -> controller.openOpenWithDialog(entry) },
                                onOpenProperties = { entry -> controller.openPropertiesDialog(entry) },
                                onOpenMultiProperties = { controller.openPropertiesDialog() },
                                onOpenViewer = { entry -> controller.openFileViewerDialog(entry) },
                                onOpenHexEditor = { entry -> controller.openHexEditorDialog(entry) },
                                onOpenTextEditor = { entry -> controller.openTextEditorDialog(entry) },
                                onOpenImageViewer = { entry -> controller.openImageViewerDialog(entry) },
                                onOpenPdfViewer = { entry -> controller.openPdfViewerDialog(entry) },
                                onOpenFontViewer = { entry -> controller.openFontViewerDialog(entry) },
                                onOpenAudioPlayer = { entry -> openAudioInBuiltInPlayer(entry, uiState.activePane) },
                                onOpenVideoPlayer = { entry -> openVideoInBuiltInPlayer(entry, uiState.activePane) },
                                onOpenArchive = { entry -> controller.openArchiveBrowserDialog(entry) },
                                onOpenChecksum = { entry -> controller.openChecksumDialog(entry) },
                                privilegedState = privilegedState,
                                onInstallApkPrivileged = if (controller.repository.isRealFileSystem) {
                                    { entry, backend -> controller.openApkInstallDialog(entry, installBackend = backend) }
                                } else {
                                    null
                                },
                                isPathPinned = ::isQuickPinned,
                                onTogglePinPath = ::toggleQuickAccessPin,
                                measureFolderSize = folderSizeEngine::measureDirectory,
                                selectionSize = selectionSizeState,
                                onStartSelectionSizeMeasure = ::startManualSelectionSizeMeasure,
                                onCancelSelectionSizeMeasure = ::cancelManualSelectionSizeMeasure,
                                loadEntryDetails = controller.repository::loadEntryDetails,
                                loadThumbnail = loadThumbnail,
                                loadDetailsThumbnail = loadDetailsThumbnail,
                                modifier = Modifier.width(effectiveRightWidthDp.dp),
                            )
                        }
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
                            connectedRemoteIds = connectedRemoteIds,
                            onAddRemoteProfile = {
                                compactDrawerOpen = false
                                controller.openAddRemoteDialog()
                            },
                            onEditRemoteProfile = { id ->
                                compactDrawerOpen = false
                                remoteManager?.findProfile(id)?.let(controller::openEditRemoteDialog)
                            },
                            onDisconnectRemoteProfile = { id ->
                                val label = remoteManager?.findProfile(id)?.displayName ?: id
                                remoteManager?.disconnect(id)
                                controller.showInfo("已断开网络驱动器: $label")
                            },
                            onDeleteRemoteProfile = { id ->
                                val label = remoteManager?.findProfile(id)?.displayName ?: id
                                remoteManager?.deleteProfile(id)
                                controller.showInfo("已删除网络驱动器配置: $label")
                            },
                            onDropOnLocation = { loc, dragEvent ->
                                compactDrawerOpen = false
                                handleSystemDrop(dragEvent, loc.path, loc.backend, loc.title)
                            },
                            onDropPinFolder = ::handleDropPinToQuickAccess,
                            modifier = Modifier
                                .width(248.dp)
                                .clickable(enabled = false, onClick = {}),
                        )
                    }
                }
            }

            if (audioState.isActive && !audioState.isDialogExpanded) {
                FluentHorizontalDivider()
                FluentMiniAudioBar(
                    state = audioState,
                    onTogglePlayPause = audioController::togglePlayPause,
                    onPrevious = audioController::previousTrack,
                    onNext = audioController::nextTrack,
                    onExpand = audioController::expand,
                    onStopAndClose = audioController::stopAndRelease,
                )
            }

            if (hasActiveTerminal && !isTerminalExpanded) {
                FluentHorizontalDivider()
                FluentMiniTerminalBar(
                    state = terminalStateHolder.value,
                    onExpand = terminalManager::expand,
                    onCloseAll = terminalManager::closeAllSessions,
                )
            }

            FluentHorizontalDivider()

            FluentStatusBar(
                tab = focusedTab,
                clipboard = uiState.clipboard,
                viewMode = uiState.viewMode,
                inputMode = uiState.inputMode,
                effectiveDesktop = uiState.effectiveDesktopInteraction,
                onCycleInputMode = {
                    val next = controller.cycleInputMode()
                    onUpdateSettings { it.copy(inputInteractionMode = next) }
                },
                onSelectViewMode = controller::setViewMode,
                selectionSize = selectionSizeState,
                onClickSelectionStats = {
                    val cur = selectionSizeState
                    if (cur.selectionKey == focusedSelectionKey && (cur.isManualPending || cur.snapshot?.errorMessage != null)) {
                        startManualSelectionSizeMeasure()
                    } else if (!cur.isMeasuring) {
                        controller.openPropertiesDialog()
                    }
                },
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
            is ExplorerDialogState.MultiProperties -> {
                FluentMultiPropertiesDialog(
                    targets = dialog.targets,
                    parentDir = dialog.parentDir,
                    backend = dialog.backend,
                    measureEntries = folderSizeEngine::measureEntries,
                    onCopySummary = { summary ->
                        copyTextToSystemClipboard("多选大小统计", summary)
                        controller.dismissDialog()
                    },
                    onDismiss = controller::dismissDialog,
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
            is ExplorerDialogState.ArchiveDropOptions -> {
                FluentArchiveDropOptionsDialog(
                    request = dialog.request,
                    onDismiss = controller::dismissDialog,
                    onConfirm = { decision -> executeArchiveDropDecision(dialog.request, decision) },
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
                    onSwitchToHexEditor = { currentOffset ->
                        controller.openHexEditorDialog(
                            entry = dialog.targetEntry,
                            initialOffsetBytes = currentOffset,
                        )
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.HexEditor -> {
                FluentHexEditorDialog(
                    entry = dialog.targetEntry,
                    backend = dialog.backend,
                    isReadOnlyMount = dialog.isReadOnlyMount,
                    isDesktopInteraction = uiState.effectiveDesktopInteraction,
                    initialOffsetBytes = dialog.initialOffsetBytes,
                    resolveOps = ::resolveOps,
                    onCopyText = ::copyTextToSystemClipboard,
                    onSaved = { savedPath, patchedBytes, fileSizeBytes ->
                        controller.refreshAllSilent()
                        controller.showInfo(
                            "Hex 原地保存完成: ${PathFormat.fileName(savedPath)} (修补 $patchedBytes 字节 · 共 ${PathFormat.formatBytes(fileSizeBytes)})",
                        )
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.TextEditor -> {
                FluentTextEditorDialog(
                    entry = dialog.targetEntry,
                    backend = dialog.backend,
                    isReadOnlyMount = dialog.isReadOnlyMount,
                    maxEditableBytes = settings.maxInlineTextEditBytes,
                    isDarkTheme = isDarkTheme,
                    resolveOps = ::resolveOps,
                    onSaved = { savedPath, bytesWritten ->
                        controller.refreshAllSilent()
                        controller.showInfo("已保存: ${PathFormat.fileName(savedPath)} (${PathFormat.formatBytes(bytesWritten)})")
                    },
                    onSwitchToReadOnlyViewer = {
                        controller.openFileViewerDialog(dialog.targetEntry)
                    },
                    onOpenExternal = if (!dialog.backend.isPrivileged) {
                        { controller.openOpenWithDialog(dialog.targetEntry) }
                    } else {
                        null
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.ImageViewer -> {
                FluentImageViewerDialog(
                    initialEntry = dialog.targetEntry,
                    siblingImages = dialog.siblingImages,
                    backend = dialog.backend,
                    resolveOps = ::resolveOps,
                    onOpenProperties = { entry -> controller.openPropertiesDialog(entry) },
                    onOpenExternal = if (!dialog.backend.isPrivileged) {
                        { entry -> controller.openOpenWithDialog(entry) }
                    } else {
                        null
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.PdfViewer -> {
                FluentPdfViewerDialog(
                    entry = dialog.targetEntry,
                    backend = dialog.backend,
                    privilegedManager = privilegedManager,
                    remoteManager = remoteManager,
                    onOpenProperties = { entry -> controller.openPropertiesDialog(entry) },
                    onOpenExternal = if (!dialog.backend.isPrivileged) {
                        { entry -> controller.openOpenWithDialog(entry) }
                    } else {
                        null
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.FontViewer -> {
                FluentFontViewerDialog(
                    initialEntry = dialog.targetEntry,
                    siblingFonts = dialog.siblingFonts,
                    backend = dialog.backend,
                    resolveOps = ::resolveOps,
                    onOpenProperties = { entry -> controller.openPropertiesDialog(entry) },
                    onOpenExternal = if (!dialog.backend.isPrivileged) {
                        { entry -> controller.openOpenWithDialog(entry) }
                    } else {
                        null
                    },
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
            is ExplorerDialogState.ApkInstall -> {
                FluentApkInstallDialog(
                    entry = dialog.targetEntry,
                    sourceBackend = dialog.sourceBackend,
                    initialInstallBackend = dialog.installBackend,
                    privilegedState = privilegedState,
                    privilegedManager = privilegedManager,
                    resolveOps = ::resolveOps,
                    onCompletedToast = controller::showInfo,
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.OpenWith -> {
                val ruleKey = BuiltInFileRouter.fileTypeRuleKey(dialog.targetEntry.name)
                val currentSavedRule = ruleKey?.let { settings.defaultOpenRules[it] }
                FluentOpenWithDialog(
                    entry = dialog.targetEntry,
                    backend = dialog.backend,
                    isRealFileSystem = controller.repository.isRealFileSystem,
                    currentSavedRule = currentSavedRule,
                    inspectFileContent = if (controller.repository.isRealFileSystem) {
                        {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    FileContentInspector.inspectFile(
                                        path = dialog.targetEntry.path,
                                        ops = resolveOps(dialog.backend),
                                        fileNameHint = dialog.targetEntry.name,
                                    )
                                }.getOrNull()
                            }
                        }
                    } else {
                        null
                    },
                    onConfirmChoice = { target, rememberAsDefault, resolvedRuleKey ->
                        if (rememberAsDefault && resolvedRuleKey != null) {
                            onUpdateSettings { cur ->
                                cur.copy(defaultOpenRules = cur.defaultOpenRules + (resolvedRuleKey to target))
                            }
                            controller.showInfo(
                                "已将 ${BuiltInFileRouter.formatRuleKeyLabel(resolvedRuleKey)} 默认打开方式设为: ${target.displayLabel}",
                            )
                        }
                        controller.dismissDialog()
                        when (target) {
                            is DefaultOpenTarget.BuiltIn -> openBuiltInTargetWithContentCheck(
                                entry = dialog.targetEntry,
                                backend = dialog.backend,
                                pane = dialog.pane,
                                target = target.target,
                            )
                            is DefaultOpenTarget.ExternalApp -> {
                                launchExternalComponent(
                                    entry = dialog.targetEntry,
                                    target = target,
                                    ruleKey = if (rememberAsDefault) resolvedRuleKey else null,
                                    pane = dialog.pane,
                                )
                            }
                        }
                    },
                    onClearSavedRule = { keyToClear ->
                        onUpdateSettings { cur ->
                            cur.copy(defaultOpenRules = cur.defaultOpenRules - keyToClear)
                        }
                        controller.showInfo("已清除 ${BuiltInFileRouter.formatRuleKeyLabel(keyToClear)} 的默认打开方式")
                    },
                    onFallbackSystemChooser = if (!dialog.backend.isPrivileged && controller.repository.isRealFileSystem) {
                        {
                            controller.dismissDialog()
                            stageRemoteIfNeededAndOpen(dialog.targetEntry) { readyEntry ->
                                onOpenExternal(readyEntry)
                            }
                        }
                    } else {
                        null
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.OpenToolMismatch -> {
                val suggested = dialog.suggestedTarget
                FluentDialog(
                    title = "文件类型与所选内置工具不匹配",
                    onDismissRequest = controller::dismissDialog,
                    confirmLabel = if (suggested != null) "改用「${suggested.label}」打开" else "用 Hex 查看",
                    confirmVariant = FluentButtonVariant.ACCENT,
                    dismissLabel = "关闭",
                    onConfirm = {
                        controller.dismissDialog()
                        if (suggested != null) {
                            launchBuiltInTargetDirect(
                                entry = dialog.targetEntry,
                                backend = dialog.backend,
                                pane = dialog.pane,
                                target = suggested,
                                detectedArchiveFormat = dialog.inspection.detectedArchiveFormat,
                            )
                        } else {
                            controller.openHexEditorDialog(dialog.targetEntry, dialog.pane)
                        }
                    },
                ) {
                    Column(
                        modifier = Modifier.testTag("open_tool_mismatch_dialog"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BasicText(
                            text = dialog.reason,
                            style = typography.body.copy(color = colors.textPrimary),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                .background(colors.layerCard)
                                .border(
                                    FluentTokens.StrokeWidth,
                                    colors.strokeDefault,
                                    RoundedCornerShape(FluentTokens.CornerMedium),
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                BasicText(
                                    text = dialog.targetEntry.name,
                                    style = typography.bodyStrong.copy(color = colors.textPrimary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                BasicText(
                                    text = "探测类型: ${dialog.inspection.formatDetail} · ${dialog.inspection.mimeType}",
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            FluentBadge(
                                text = dialog.inspection.kind.label,
                                background = colors.accentSubtle,
                                foreground = colors.accent,
                            )
                        }
                        if (suggested != null && suggested != BuiltInOpenTarget.HEX_EDITOR) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                FluentButton(
                                    label = "改为用 Hex 编辑器查看原始字节",
                                    leadingIcon = FluentIcon.Terminal,
                                    variant = FluentButtonVariant.SUBTLE,
                                    onClick = {
                                        controller.dismissDialog()
                                        controller.openHexEditorDialog(dialog.targetEntry, dialog.pane)
                                    },
                                    modifier = Modifier.testTag("mismatch_open_hex_btn"),
                                )
                            }
                        }
                    }
                }
            }
            is ExplorerDialogState.RemoteProfileEditor -> {
                FluentRemoteProfileDialog(
                    existingProfile = dialog.existingProfile,
                    remoteManager = remoteManager,
                    onSaveAndConnect = { savedProfile ->
                        val rm = remoteManager
                        if (rm != null) {
                            val persisted = rm.saveProfile(savedProfile)
                            controller.dismissDialog()
                            controller.navigateTo(
                                persisted.rootPath,
                                pane = uiState.activePane,
                                explicitBackend = persisted.backend,
                            )
                            controller.showInfo("已保存并连接: ${persisted.displayName}")
                        } else {
                            controller.dismissDialog()
                            controller.showInfo("Mock 模式下仅预览网络配置对话框")
                        }
                    },
                    onDismiss = controller::dismissDialog,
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
                        "↑ / ↓ / ← / → / Home / End" to "键盘切换选中文件（配合 Shift 连续多选）",
                        "Enter" to "打开选中文件或进入文件夹",
                        "Ctrl+L" to "编辑地址栏路径",
                        "Ctrl+F / Ctrl+Shift+F" to "目录实时过滤 / C++ 原生递归搜索",
                        "Ctrl+T / Ctrl+W / Ctrl+Tab" to "新建 / 关闭 / 切换标签页",
                        "Ctrl+Shift+S" to "开启或关闭双栏 Split View",
                        "Ctrl+` / Ctrl+Shift+T" to "打开内置终端模拟器",
                        "Alt+← / Alt+→ / Backspace" to "后退 / 前进 / 上一级目录",
                        "Ctrl+C / X / V / A" to "复制 / 剪切 / 粘贴 / 全选",
                        "Ctrl+Z / Ctrl+Y" to "撤销 / 重做文件操作（重命名、移动、复制、新建）",
                        "Ctrl+Shift+N / F2 / Ctrl+R / Del" to "新建 / 重命名 / 批量重命名 / 删除",
                        "Alt+Enter" to "属性与权限 (chmod / chown / SELinux)",
                        "Alt+P / Alt+Shift+P" to "切换右侧预览窗格 / 详细信息窗格（互斥）",
                        "Ctrl+H / Space / F5 / F1 (Ctrl+/)" to "隐藏项 / 右侧窗格开关 / 刷新 / 快捷键说明",
                        "Ctrl+," to "打开设置",
                        "编辑器: Ctrl+S / Z / Y / F" to "保存 / 撤销 / 重做 / 查找替换",
                        "图片查看: ←/→ / +/- / 0 / R" to "切换上下张 / 缩放 / 适应 / 旋转 90°",
                        "音乐播放: Space / ←/→ / Esc" to "播放暂停 / 快退快进 5 秒 / 收起至迷你条",
                        "长按 / 鼠标拖拽条目" to "系统级拖放（文件夹 / 侧栏 / 面包屑 / 标签 / 跨应用）",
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
            ExplorerDialogState.Settings -> {
                val buildInfo = remember(capabilities) { AppBuildInfo.fromRuntime(capabilities) }
                FluentSettingsDialog(
                    settings = settings,
                    hasSavedSession = hasSavedSession,
                    buildInfo = buildInfo,
                    onUpdateSettings = onUpdateSettings,
                    onClearSavedSession = {
                        onClearSavedSession()
                        controller.showInfo("已清除保存的历史标签页会话")
                    },
                    onResetDefaults = {
                        onResetSettings()
                        controller.showInfo("已恢复默认设置")
                    },
                    onOpenExternalUrl = { url ->
                        openExternalBrowserUrl(context, url).onFailure { err ->
                            controller.showInfo(err.message ?: "无法打开外部浏览器")
                        }
                    },
                    onCopyDiagnostics = { text ->
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("FTS Files Diagnostics", text))
                        controller.showInfo("已复制版本与环境诊断信息")
                    },
                    onOpenErrorReport = {
                        val err = privilegedState.root.lastError ?: privilegedState.shizuku.lastError
                        controller.openErrorReportDialog(err)
                    },
                    onExitApp = {
                        if (jobState.hasActiveJobs) {
                            controller.openExitAppConfirmDialog()
                        } else {
                            controller.dismissDialog()
                            onRequestExitApp {
                                audioController.dispose()
                                videoController.dispose()
                                terminalManager.disposeAll()
                            }
                        }
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            ExplorerDialogState.ExitAppConfirm -> {
                FluentDialog(
                    title = "存在进行中的文件任务",
                    onDismissRequest = controller::dismissDialog,
                    confirmLabel = "取消任务并退出",
                    dismissLabel = "继续运行",
                    confirmVariant = FluentButtonVariant.DANGER,
                    onConfirm = {
                        controller.dismissDialog()
                        onRequestExitApp {
                            audioController.dispose()
                            videoController.dispose()
                            terminalManager.disposeAll()
                        }
                    },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("exit_app_confirm_dialog"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BasicText(
                            text = "当前仍有 ${jobState.activeJobs.size} 个文件任务正在执行。立即退出将取消未完成任务，并安全释放音乐播放、终端会话、远程连接与特权后端。",
                            style = typography.body.copy(color = colors.textPrimary),
                        )
                    }
                }
            }
            is ExplorerDialogState.ErrorReport -> {
                FluentErrorReportDialog(
                    capabilities = capabilities,
                    privilegedManager = privilegedManager,
                    focusError = dialog.focusError,
                    onCopyReport = { text ->
                        copyTextToSystemClipboard("FTS Files 诊断报告", text)
                    },
                    onSavedReport = { savedPath ->
                        controller.showInfo("诊断报告已保存至: $savedPath")
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            ExplorerDialogState.AppExtractor -> {
                val currentOrdinaryDir = focusedTab.path.takeIf { focusedTab.backend == AccessBackend.ORDINARY }
                FluentAppExtractorDialog(
                    currentOrdinaryDir = currentOrdinaryDir,
                    privilegedOpsProvider = {
                        when {
                            privilegedState.root.isConnected -> runCatching { resolveOps(AccessBackend.ROOT) }.getOrNull()
                            privilegedState.shizuku.isConnected -> runCatching { resolveOps(AccessBackend.SHIZUKU) }.getOrNull()
                            else -> null
                        }
                    },
                    onNavigateToOutputDir = { outDir ->
                        controller.navigateTo(outDir, explicitBackend = AccessBackend.ORDINARY)
                        controller.refreshAllSilent()
                    },
                    onCompletedToast = { msg ->
                        controller.refreshAllSilent()
                        controller.showInfo(msg)
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            ExplorerDialogState.ColumnChooser -> {
                FluentColumnChooserDialog(
                    initialConfig = settings.detailsColumns,
                    currentEntries = focusedTab.entries,
                    onApply = { updated ->
                        onUpdateSettings { it.copy(detailsColumns = updated) }
                        controller.dismissDialog()
                        controller.showInfo("已更新详细信息列配置")
                    },
                    onDismiss = controller::dismissDialog,
                )
            }
            is ExplorerDialogState.CreateShortcut -> {
                FluentCreateShortcutDialog(
                    entry = dialog.targetEntry,
                    backend = dialog.backend,
                    loadThumbnail = loadThumbnail,
                    onDismiss = controller::dismissDialog,
                    onShortcutRequested = { outcome ->
                        controller.dismissDialog()
                        if (outcome is ShortcutPinOutcome.Requested) {
                            val hint = if (outcome.showHyperOsPermissionHint) {
                                "已请求创建桌面快捷方式「${outcome.label}」（如桌面未显示，请检查系统「桌面快捷方式」权限）"
                            } else {
                                "已请求创建桌面快捷方式「${outcome.label}」"
                            }
                            controller.showInfo(hint)
                        }
                    },
                )
            }
            null -> Unit
        }

        if (audioState.isActive && audioState.isDialogExpanded) {
            FluentMusicPlayerDialog(
                state = audioState,
                onTogglePlayPause = audioController::togglePlayPause,
                onPrevious = audioController::previousTrack,
                onNext = audioController::nextTrack,
                onSeekTo = audioController::seekTo,
                onSeekRelative = audioController::seekRelative,
                onCycleRepeat = audioController::cycleRepeatMode,
                onCycleSpeed = audioController::cyclePlaybackSpeed,
                onSetRelativeVolume = { vol -> audioController.setRelativeVolume(vol, persist = false) },
                onCommitRelativeVolume = audioController::commitRelativeVolume,
                onToggleMute = audioController::toggleMute,
                onAdjustRelativeVolume = audioController::adjustRelativeVolume,
                onSetAllowConcurrentPlayback = audioController::setAllowConcurrentPlayback,
                onSelectMidiSoundFont = { path -> audioController.setMidiSoundFontPath(path, persist = true) },
                onSelectQueueIndex = audioController::playQueueIndex,
                onClearStatusNote = audioController::clearStatusNote,
                onMinimize = audioController::minimize,
                onStopAndClose = audioController::stopAndRelease,
            )
        }
        } // end Explorer BoxWithConstraints

        if (isTerminalExpanded) {
            val currentLocalDir = TerminalBackendResolver.sanitizeLocalCwd(focusedTab.path, "/storage/emulated/0")
            FluentTerminalDialog(
                manager = terminalManager,
                currentLocalWorkingDir = currentLocalDir,
                privilegedState = privilegedState,
                remoteProfiles = remoteProfiles,
                connectedRemoteIds = connectedRemoteIds,
                onCopyToClipboard = { text -> copyTextToSystemClipboard("终端输出", text) },
                onReadClipboardText = ::readTextFromSystemClipboard,
                onMinimize = terminalManager::minimize,
            )
        }

        if (videoState.isActive) {
            FluentVideoPlayerOverlay(
                state = videoState,
                hostActivity = hostActivity,
                restoreImmersiveStatusBar = settings.immersiveStatusBar,
                onAttachTexture = videoController::attachTextureView,
                onDetachTexture = videoController::detachTextureView,
                onTogglePlayPause = videoController::togglePlayPause,
                onPrevious = videoController::previousVideo,
                onNext = videoController::nextVideo,
                onSeekTo = videoController::seekTo,
                onSeekRelative = videoController::seekRelative,
                onCycleSpeed = videoController::cyclePlaybackSpeed,
                onTemporarySpeedBoost = videoController::setTemporarySpeedBoost,
                onCycleScaleMode = videoController::cycleScaleMode,
                onToggleMute = videoController::toggleMute,
                onToggleFullscreen = videoController::toggleFullscreen,
                onSelectQueueIndex = videoController::playQueueIndex,
                onClearStatusNote = videoController::clearStatusNote,
                onOpenProperties = { target ->
                    videoController.stopAndRelease()
                    controller.openPropertiesDialog(target)
                },
                onOpenExternal = if (!videoState.backend.isPrivileged && controller.repository.isRealFileSystem) {
                    { target ->
                        videoController.stopAndRelease()
                        stageRemoteIfNeededAndOpen(target) { ready -> onOpenExternal(ready) }
                    }
                } else {
                    null
                },
                onClose = videoController::stopAndRelease,
            )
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
    detailsColumnConfig: DetailsColumnConfig,
    cutPaths: Set<String> = emptySet(),
    onPointerTypeDetected: (Boolean) -> Unit,
    onFocusPane: () -> Unit,
    onSelectSingle: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectRange: (String) -> Unit,
    onSelectRangeAdditive: (String) -> Unit,
    onSwipeSelection: (paths: Set<String>, anchorPath: String?, focusedPath: String?) -> Unit,
    onFillSelectionSpan: () -> Unit,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onMarqueeSelection: (Set<String>) -> Unit,
    onClearSelection: () -> Unit,
    onOpenEntry: (FsEntry) -> Unit,
    onRequestContextMenu: (FsEntry, IntOffset) -> Unit,
    onClickSortColumn: (SortField) -> Unit,
    onUpdateDetailsColumnConfig: ((DetailsColumnConfig) -> DetailsColumnConfig) -> Unit,
    onOpenColumnChooser: () -> Unit,
    onRequestAllFilesPermission: () -> Unit,
    onConnectPrivileged: (AccessBackend) -> Unit,
    onStartEntryDrag: (FsEntry) -> Boolean,
    onStartSelectedDrag: () -> Boolean,
    onDropOnFolder: (FsEntry, DragEvent) -> Boolean,
    onDropOnArchiveFile: (FsEntry, DragEvent) -> Boolean = { _, _ -> false },
    onDropOnPane: (DragEvent) -> Boolean,
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)?,
    getCachedThumbnail: ((FsEntry, Int) -> ImageBitmap?)? = null,
    onGridColumnsChanged: (Int) -> Unit = {},
    resolveOps: (AccessBackend) -> PosixOpsAdapter = { DefaultPosixOpsAdapter() },
    onUpdateArchiveSession: ((ArchivePaneSession) -> ArchivePaneSession) -> Unit = {},
    onCloseArchiveSession: () -> Unit = {},
    onOpenArchiveSideBySide: () -> Unit = {},
    onArchiveMutated: (String) -> Unit = {},
    onArchiveExtracted: (targetDir: String, count: Int) -> Unit = { _, _ -> },
    onPreviewArchiveFile: (ArchivePaneSession, ArchiveVirtualNode, String?) -> Unit = { _, _, _ -> },
    onStartArchiveDrag: ((ArchivePaneSession, List<ArchiveVirtualNode>, String?) -> Boolean)? = null,
    clipboardCount: Int = 0,
    onCopyArchiveSelected: ((List<String>, String?) -> Unit)? = null,
    onPasteIntoArchive: (() -> Unit)? = null,
    onInfoMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var isDropTargetHovered by remember { mutableStateOf(false) }
    var dropHoverLabel by remember { mutableStateOf("") }
    var isRangeSelectMode by remember(paneId, tab.path) { mutableStateOf(false) }

    LaunchedEffect(tab.selectedPaths.isEmpty()) {
        if (tab.selectedPaths.isEmpty() && isRangeSelectMode) {
            isRangeSelectMode = false
        }
    }

    val dndTarget = remember(tab.path, tab.backend, tab.archiveSession?.archivePath, tab.archiveSession?.archiveName, onDropOnPane) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                val activeArc = tab.archiveSession
                val arcDrag = SystemDragAndDrop.peekArchiveDragPayload(event)
                if (activeArc != null) {
                    if (arcDrag != null) {
                        // Don't show drop overlay when dragging archive entries over an archive pane
                        isDropTargetHovered = false
                        return
                    }
                    val internal = SystemDragAndDrop.peekInternalDragPayload(event)
                    val selfOnly = internal != null &&
                        internal.sourceBackend == activeArc.archiveBackend &&
                        internal.paths.all { PathFormat.normalizePosixPath(it) == PathFormat.normalizePosixPath(activeArc.archivePath) }
                    isDropTargetHovered = !selfOnly
                    dropHoverLabel = "松开以添加到 ${activeArc.archiveName}"
                    return
                }
                if (arcDrag != null) {
                    isDropTargetHovered = true
                    dropHoverLabel = "松开以解压到 ${tab.title}"
                    return
                }
                val internal = SystemDragAndDrop.peekInternalDragPayload(event)
                // Don't obscure folder rows when dragging items that already live in this exact pane
                val sameFolderDrag = internal != null &&
                    internal.sourceBackend == tab.backend &&
                    SystemDragAndDrop.filterValidDropSources(internal.paths, tab.path, copyMode = false).isEmpty()
                isDropTargetHovered = !sameFolderDrag
                dropHoverLabel = "松开以拖放到 ${tab.title}"
            }

            override fun onExited(event: DragAndDropEvent) {
                isDropTargetHovered = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                isDropTargetHovered = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                isDropTargetHovered = false
                return onDropOnPane(event.toAndroidDragEvent())
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .testTag("pane_${paneId.name.lowercase()}")
            .dragAndDropTarget(
                shouldStartDragAndDrop = SystemDragAndDrop::acceptsDragEvent,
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
                        text = tab.archiveSession?.let { arc ->
                            if (arc.virtualDir.isEmpty()) "压缩包 · ${arc.archiveName}"
                            else "压缩包 · ${arc.archiveName}/${arc.virtualDir}"
                        } ?: tab.path,
                        style = typography.monoCaption.copy(color = colors.textPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (tab.archiveSession == null && tab.selectedPaths.isNotEmpty() && !tab.isReadOnlyMount) {
                        val selectedCount = tab.selectedPaths.size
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
                                .clickable { onStartSelectedDrag() }
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            BasicText(
                                text = "拖放 $selectedCount 项",
                                style = typography.micro.copy(color = colors.accent),
                            )
                        }
                    }
                    if (tab.backend != AccessBackend.ORDINARY) {
                        val (paneBadgeBg, paneBadgeFg) = when (tab.backend) {
                            AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                            AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                            AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> colors.remoteBadgeBg to colors.remoteBadgeFg
                            AccessBackend.ORDINARY -> colors.subtleHover to colors.textSecondary
                        }
                        FluentBadge(
                            text = tab.backend.badgeLabel,
                            background = paneBadgeBg,
                            foreground = paneBadgeFg,
                        )
                    }
                }
                FluentHorizontalDivider()
            }

            val activeArchive = tab.archiveSession
            if (activeArchive != null) {
                FluentArchivePane(
                    paneId = paneId,
                    session = activeArchive,
                    isDesktopInteraction = isDesktopInteraction,
                    resolveOps = resolveOps,
                    onFocusPane = onFocusPane,
                    onUpdateSession = onUpdateArchiveSession,
                    onCloseArchive = onCloseArchiveSession,
                    onOpenSideBySide = onOpenArchiveSideBySide,
                    onArchiveMutated = onArchiveMutated,
                    onExtracted = onArchiveExtracted,
                    onPreviewFile = { node, pwd -> onPreviewArchiveFile(activeArchive, node, pwd) },
                    onStartArchiveDrag = onStartArchiveDrag?.let { handler ->
                        { nodes, pwd -> handler(activeArchive, nodes, pwd) }
                    },
                    clipboardCount = clipboardCount,
                    onCopySelected = onCopyArchiveSelected,
                    onPasteIntoArchive = onPasteIntoArchive,
                    onInfoMessage = onInfoMessage,
                    modifier = Modifier.weight(1f),
                )
            } else {
                FluentFileViewport(
                    paneId = paneId,
                    tab = tab,
                    viewMode = viewMode,
                    isDesktopInteraction = isDesktopInteraction,
                    detailsColumnConfig = detailsColumnConfig,
                    cutPaths = cutPaths,
                    onPointerTypeDetected = onPointerTypeDetected,
                    onFocusPane = onFocusPane,
                    onSelectSingle = onSelectSingle,
                    onToggleSelect = onToggleSelect,
                    onSelectRange = onSelectRange,
                    onSelectRangeAdditive = onSelectRangeAdditive,
                    onSwipeSelection = onSwipeSelection,
                    onMarqueeSelection = onMarqueeSelection,
                    onClearSelection = {
                        isRangeSelectMode = false
                        onClearSelection()
                    },
                    isRangeSelectMode = isRangeSelectMode,
                    onOpenEntry = onOpenEntry,
                    onRequestContextMenu = onRequestContextMenu,
                    onClickSortColumn = onClickSortColumn,
                    onUpdateDetailsColumnConfig = onUpdateDetailsColumnConfig,
                    onOpenColumnChooser = onOpenColumnChooser,
                    onRequestAllFilesPermission = onRequestAllFilesPermission,
                    onConnectPrivileged = onConnectPrivileged,
                    onStartEntryDrag = onStartEntryDrag,
                    onDropOnFolder = onDropOnFolder,
                    onDropOnArchiveFile = onDropOnArchiveFile,
                    loadThumbnail = loadThumbnail,
                    getCachedThumbnail = getCachedThumbnail,
                    onGridColumnsChanged = onGridColumnsChanged,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (tab.archiveSession == null && tab.selectedPaths.isNotEmpty() && !isDropTargetHovered) {
            val canFillSpan = remember(tab.entries, tab.selectedPaths) {
                TouchMultiSelectLogic.canFillSelectionSpan(tab.entries, tab.selectedPaths)
            }
            FluentSelectionActionBar(
                selectedCount = tab.selectedPaths.size,
                totalCount = tab.entries.size,
                isRangeSelectMode = isRangeSelectMode,
                canFillSpan = canFillSpan,
                isDesktopInteraction = isDesktopInteraction,
                onSelectAll = {
                    onFocusPane()
                    onSelectAll()
                },
                onInvertSelection = {
                    onFocusPane()
                    onInvertSelection()
                },
                onToggleRangeSelectMode = {
                    onFocusPane()
                    isRangeSelectMode = !isRangeSelectMode
                },
                onFillSelectionSpan = {
                    onFocusPane()
                    onFillSelectionSpan()
                },
                onClearSelection = {
                    onFocusPane()
                    isRangeSelectMode = false
                    onClearSelection()
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }

        if (isDropTargetHovered) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(2.dp, colors.accent, RoundedCornerShape(FluentTokens.CornerSmall))
                    .padding(bottom = 14.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                        .background(colors.flyoutSurface)
                        .border(FluentTokens.StrokeWidth, colors.accent, RoundedCornerShape(FluentTokens.CornerLarge))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    BasicText(
                        text = dropHoverLabel.ifBlank { "松开以拖放到 ${tab.title}" },
                        style = typography.captionStrong.copy(color = colors.accent),
                    )
                }
            }
        }
    }
}

private const val REMOTE_DIRECT_STREAM_THRESHOLD_BYTES: Long = 16L * 1024L * 1024L

internal fun shouldStreamRemoteExternally(entry: FsEntry): Boolean {
    if (entry.kind != FsEntryKind.FILE) return false
    if (!PathFormat.isSmbPath(entry.path) && !PathFormat.isSftpPath(entry.path)) return false
    val category = entry.iconCategory
    if (category == FileIconCategory.VIDEO || category == FileIconCategory.AUDIO) return true
    if (entry.name.endsWith(".pdf", ignoreCase = true)) return true
    return (entry.sizeBytes ?: 0L) > REMOTE_DIRECT_STREAM_THRESHOLD_BYTES
}
