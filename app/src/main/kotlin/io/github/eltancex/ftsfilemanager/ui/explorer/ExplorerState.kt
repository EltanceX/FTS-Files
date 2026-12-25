package io.github.eltancex.ftsfilemanager.ui.explorer

import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.archive.ArchiveListing
import io.github.eltancex.ftsfilemanager.archive.ArchiveMetadataFormatter
import io.github.eltancex.ftsfilemanager.archive.ArchiveSortField
import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropRequest
import io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticErrorSnapshot
import io.github.eltancex.ftsfilemanager.dnd.SystemDragAndDrop
import io.github.eltancex.ftsfilemanager.jobs.BatchRenameRecord
import io.github.eltancex.ftsfilemanager.jobs.CopyUndoRecord
import io.github.eltancex.ftsfilemanager.jobs.FileJobManager
import io.github.eltancex.ftsfilemanager.jobs.FileJobSnapshot
import io.github.eltancex.ftsfilemanager.jobs.FileJobStatus
import io.github.eltancex.ftsfilemanager.jobs.FileUndoStack
import io.github.eltancex.ftsfilemanager.jobs.MoveUndoRecord
import io.github.eltancex.ftsfilemanager.jobs.UndoExecutionOutcome
import io.github.eltancex.ftsfilemanager.jobs.UndoStackUiState
import io.github.eltancex.ftsfilemanager.jobs.UndoableFileOp
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.ContentInspectionResult
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.remote.RemoteProfile
import io.github.eltancex.ftsfilemanager.search.CompiledQueryFilter
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.settings.ExplorerSessionSnapshot
import io.github.eltancex.ftsfilemanager.settings.SavedTabSnapshot
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.ArchiveClipboardSource
import io.github.eltancex.ftsfilemanager.vfs.ClipboardMode
import io.github.eltancex.ftsfilemanager.vfs.ClipboardState
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.NavTreeLocation
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.RightPaneMode
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.VfsListResult
import io.github.eltancex.ftsfilemanager.vfs.VfsRepository
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PaneId {
    PRIMARY,
    SECONDARY,
}

data class ArchivePaneSession(
    val archivePath: String,
    val archiveName: String,
    val archiveBackend: AccessBackend,
    val archiveFileSizeBytes: Long,
    val format: ArchiveFormat,
    val isReadOnlyMount: Boolean,
    val virtualDir: String = "",
    val listing: ArchiveListing? = null,
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val password: String? = null,
    val passwordPromptRequired: Boolean = false,
    val sortField: ArchiveSortField = ArchiveSortField.NAME,
    val sortDirection: SortDirection = SortDirection.ASC,
    val selectedVirtualPaths: Set<String> = emptySet(),
    val filterQuery: String = "",
    val reloadToken: Int = 0,
) {
    val isMutableZip: Boolean
        get() = ArchiveMetadataFormatter.isMutableZipArchive(
            archivePath = archivePath,
            format = format,
            isSplitArchive = listing?.isSplitArchive == true,
            isReadOnlyMount = isReadOnlyMount,
        )
}

data class TabState(
    val id: String,
    val title: String,
    val path: String,
    val backend: AccessBackend,
    val isReadOnlyMount: Boolean,
    val backStack: List<String> = emptyList(),
    val forwardStack: List<String> = emptyList(),
    val rawEntries: List<FsEntry> = emptyList(),
    val entries: List<FsEntry> = emptyList(),
    val selectedPaths: Set<String> = emptySet(),
    val selectionAnchorPath: String? = null,
    val focusedEntryPath: String? = null,
    val filterQuery: String = "",
    val sortField: SortField = SortField.NAME,
    val sortDirection: SortDirection = SortDirection.ASC,
    val showHidden: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val requiresAllFilesPermission: Boolean = false,
    val requiresPrivilegedBackend: AccessBackend? = null,
    val allowsRootFallback: Boolean = false,
    val totalSpaceBytes: Long = -1L,
    val availableSpaceBytes: Long = -1L,
    val archiveSession: ArchivePaneSession? = null,
) {
    val isArchiveView: Boolean get() = archiveSession != null
    val canGoBack: Boolean get() = archiveSession != null || backStack.isNotEmpty()
    val canGoForward: Boolean get() = archiveSession == null && forwardStack.isNotEmpty()
    val canGoUp: Boolean get() = archiveSession != null || PathFormat.canGoUp(path)

    val selectedEntries: List<FsEntry>
        get() = entries.filter { it.path in selectedPaths }
}

data class ColumnWidthState(
    val nameWeight: Float = 2.4f,
    val modifiedWidthDp: Float = 136f,
    val typeWidthDp: Float = 112f,
    val modeWidthDp: Float = 96f,
    val ownerWidthDp: Float = 128f,
    val sizeWidthDp: Float = 84f,
)

sealed interface ExplorerDialogState {
    data class CreateItem(val isDirectory: Boolean) : ExplorerDialogState
    data object CreateSymlink : ExplorerDialogState
    data class Rename(val targetEntry: FsEntry) : ExplorerDialogState
    data class Properties(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
        val isReadOnlyMount: Boolean,
    ) : ExplorerDialogState

    data class MultiProperties(
        val targets: List<FsEntry>,
        val parentDir: String,
        val backend: AccessBackend,
    ) : ExplorerDialogState

    data class DeleteConfirm(
        val targets: List<FsEntry>,
        val isRootContext: Boolean,
    ) : ExplorerDialogState

    data class RecursiveSearch(
        val rootPath: String,
        val backend: AccessBackend,
        val includeHidden: Boolean,
    ) : ExplorerDialogState

    data class ArchiveBrowser(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
        val isReadOnlyMount: Boolean,
    ) : ExplorerDialogState

    data class CreateArchive(
        val targets: List<FsEntry>,
        val parentDir: String,
        val backend: AccessBackend,
    ) : ExplorerDialogState

    data class ArchiveDropOptions(
        val request: ArchiveDropRequest,
    ) : ExplorerDialogState

    data class Checksum(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
    ) : ExplorerDialogState

    data class FileViewer(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
    ) : ExplorerDialogState

    data class HexEditor(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
        val isReadOnlyMount: Boolean,
        val initialOffsetBytes: Long = 0L,
    ) : ExplorerDialogState

    data class TextEditor(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
        val isReadOnlyMount: Boolean,
    ) : ExplorerDialogState

    data class ImageViewer(
        val targetEntry: FsEntry,
        val siblingImages: List<FsEntry>,
        val backend: AccessBackend,
    ) : ExplorerDialogState

    data class PdfViewer(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
    ) : ExplorerDialogState

    data class FontViewer(
        val targetEntry: FsEntry,
        val siblingFonts: List<FsEntry>,
        val backend: AccessBackend,
    ) : ExplorerDialogState

    data class BatchRename(
        val targets: List<FsEntry>,
        val siblingNames: Set<String>,
        val backend: AccessBackend,
    ) : ExplorerDialogState

    data class ApkInstall(
        val targetEntry: FsEntry,
        val sourceBackend: AccessBackend,
        val installBackend: AccessBackend,
    ) : ExplorerDialogState

    data class OpenWith(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
        val pane: PaneId,
    ) : ExplorerDialogState

    data class OpenToolMismatch(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
        val pane: PaneId,
        val attemptedTarget: BuiltInOpenTarget,
        val inspection: ContentInspectionResult,
        val reason: String,
        val suggestedTarget: BuiltInOpenTarget?,
    ) : ExplorerDialogState

    data class RemoteProfileEditor(
        val existingProfile: RemoteProfile? = null,
    ) : ExplorerDialogState

    data object ShortcutsHelp : ExplorerDialogState
    data object Settings : ExplorerDialogState
    data class ErrorReport(
        val focusError: DiagnosticErrorSnapshot? = null,
    ) : ExplorerDialogState

    data object AppExtractor : ExplorerDialogState
    data object ColumnChooser : ExplorerDialogState
    data class CreateShortcut(
        val targetEntry: FsEntry,
        val backend: AccessBackend,
    ) : ExplorerDialogState
    data object ExitAppConfirm : ExplorerDialogState
}

data class ExplorerUiState(
    val primaryTabs: List<TabState>,
    val activePrimaryTabId: String,
    val secondaryTab: TabState,
    val isSplitView: Boolean = false,
    val activePane: PaneId = PaneId.PRIMARY,
    val splitRatio: Float = 0.5f,
    val viewMode: ViewLayoutMode = ViewLayoutMode.DETAILS,
    val inputMode: InputInteractionMode = InputInteractionMode.AUTO,
    val lastDetectedPointerDesktop: Boolean = false,
    val rightPaneMode: RightPaneMode = RightPaneMode.DETAILS,
    val lastActiveRightPaneMode: RightPaneMode = RightPaneMode.DETAILS,
    val isEditingAddress: Boolean = false,
    val clipboard: ClipboardState? = null,
    val columnWidths: ColumnWidthState = ColumnWidthState(),
    val activeDialog: ExplorerDialogState? = null,
    val infoMessage: String? = null,
    val infoCanQuickUndo: Boolean = false,
) {
    val activePrimaryTab: TabState
        get() = primaryTabs.firstOrNull { it.id == activePrimaryTabId } ?: primaryTabs.first()

    val focusedTab: TabState
        get() = if (isSplitView && activePane == PaneId.SECONDARY) secondaryTab else activePrimaryTab

    val effectiveDesktopInteraction: Boolean
        get() = when (inputMode) {
            InputInteractionMode.DESKTOP -> true
            InputInteractionMode.TOUCH -> false
            InputInteractionMode.AUTO -> lastDetectedPointerDesktop
        }

    val showDetailsPane: Boolean
        get() = rightPaneMode == RightPaneMode.DETAILS

    val showPreviewPane: Boolean
        get() = rightPaneMode == RightPaneMode.PREVIEW

    val hasRightPane: Boolean
        get() = rightPaneMode != RightPaneMode.NONE
}

class ExplorerController(
    val repository: VfsRepository = MockVfsRepository(),
    private val asyncScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val jobManager: FileJobManager? = null,
    initialSession: ExplorerSessionSnapshot? = null,
    initialInputMode: InputInteractionMode = InputInteractionMode.AUTO,
) {
    private var nextTabSeq = 1
    private val loadGeneration = HashMap<String, Long>()
    private val loadedTabIds = HashSet<String>()
    private val pendingSelectPath = HashMap<String, String>()

    private val _uiState = MutableStateFlow(createInitialState(initialSession, initialInputMode))
    val uiState: StateFlow<ExplorerUiState> = _uiState.asStateFlow()

    private val localUndoStack = FileUndoStack()
    val undoState: StateFlow<UndoStackUiState>
        get() = jobManager?.undoState ?: localUndoStack.uiState

    val state: ExplorerUiState
        get() = _uiState.value

    private val jobListener: (FileJobSnapshot) -> Unit = { snap ->
        refreshAllTabsKeepingSelection()
        if (snap.status == FileJobStatus.COMPLETED) {
            showInfo("已完成: ${snap.title}", canQuickUndo = snap.undoableOp != null)
        } else if (snap.status == FileJobStatus.FAILED && snap.errorSummary != null) {
            showInfo(snap.errorSummary, canQuickUndo = snap.undoableOp != null)
        } else if (snap.status == FileJobStatus.CANCELLED) {
            showInfo("已取消: ${snap.title}")
        }
    }

    init {
        jobManager?.addMutationListener(jobListener)
        if (repository.isRealFileSystem && asyncScope != null) {
            // Cold-start optimization: load ONLY visible tab(s) immediately so hidden tabs
            // never contend for IO or trigger full-screen recompositions during initial scroll.
            val active = state.activePrimaryTab
            scheduleAsyncLoad(active.id, active.path, active.backend, keepSelection = false)
            if (state.isSplitView) {
                val sec = state.secondaryTab
                scheduleAsyncLoad(sec.id, sec.path, sec.backend, keepSelection = false)
            }
        }
    }

    fun dispose() {
        jobManager?.removeMutationListener(jobListener)
    }

    private fun setState(newState: ExplorerUiState) {
        _uiState.value = newState
    }

    private fun createInitialState(
        initialSession: ExplorerSessionSnapshot?,
        initialInputMode: InputInteractionMode,
    ): ExplorerUiState {
        if (initialSession != null && initialSession.primaryTabs.isNotEmpty()) {
            val restoredPrimary = initialSession.primaryTabs.map { saved ->
                val id = "tab-${nextTabSeq++}"
                buildTab(
                    id = id,
                    path = saved.path,
                    backend = saved.backend,
                    sortField = saved.sortField,
                    sortDirection = saved.sortDirection,
                    showHidden = saved.showHidden,
                    titleOverride = saved.title.takeIf { it.isNotBlank() },
                )
            }
            val activeIdx = initialSession.activePrimaryIndex.coerceIn(0, restoredPrimary.lastIndex)
            val secondary = initialSession.secondaryTab?.let { savedSec ->
                buildTab(
                    id = "pane-sec",
                    path = savedSec.path,
                    backend = savedSec.backend,
                    sortField = savedSec.sortField,
                    sortDirection = savedSec.sortDirection,
                    showHidden = savedSec.showHidden,
                    titleOverride = savedSec.title.takeIf { it.isNotBlank() },
                )
            } ?: run {
                val secSpec = repository.initialSecondaryTab()
                buildTab("pane-sec", secSpec.path, secSpec.backend, titleOverride = secSpec.title)
            }
            val restoredRightMode = initialSession.rightPaneMode
            val restoredLastActive = if (restoredRightMode != RightPaneMode.NONE) {
                restoredRightMode
            } else {
                RightPaneMode.DETAILS
            }
            return ExplorerUiState(
                primaryTabs = restoredPrimary,
                activePrimaryTabId = restoredPrimary[activeIdx].id,
                secondaryTab = secondary,
                isSplitView = initialSession.isSplitView,
                viewMode = initialSession.viewMode,
                inputMode = initialInputMode,
                rightPaneMode = restoredRightMode,
                lastActiveRightPaneMode = restoredLastActive,
            )
        }
        val specs = repository.initialPrimaryTabs()
        val tabs = specs.map { spec ->
            val id = "tab-${nextTabSeq++}"
            buildTab(id, spec.path, spec.backend, titleOverride = spec.title)
        }
        val secSpec = repository.initialSecondaryTab()
        val secondary = buildTab("pane-sec", secSpec.path, secSpec.backend, titleOverride = secSpec.title)
        return ExplorerUiState(
            primaryTabs = tabs,
            activePrimaryTabId = tabs.first().id,
            secondaryTab = secondary,
            inputMode = initialInputMode,
        )
    }

    fun exportSessionSnapshot(): ExplorerSessionSnapshot {
        val current = state
        val activeIndex = current.primaryTabs
            .indexOfFirst { it.id == current.activePrimaryTabId }
            .coerceAtLeast(0)
        return ExplorerSessionSnapshot(
            primaryTabs = current.primaryTabs.map { tab ->
                SavedTabSnapshot(
                    path = tab.path,
                    title = tab.title,
                    backend = tab.backend,
                    showHidden = tab.showHidden,
                    sortField = tab.sortField,
                    sortDirection = tab.sortDirection,
                )
            },
            activePrimaryIndex = activeIndex,
            secondaryTab = SavedTabSnapshot(
                path = current.secondaryTab.path,
                title = current.secondaryTab.title,
                backend = current.secondaryTab.backend,
                showHidden = current.secondaryTab.showHidden,
                sortField = current.secondaryTab.sortField,
                sortDirection = current.secondaryTab.sortDirection,
            ),
            isSplitView = current.isSplitView,
            viewMode = current.viewMode,
            rightPaneMode = current.rightPaneMode,
        )
    }

    fun openSettingsDialog() {
        setState(state.copy(activeDialog = ExplorerDialogState.Settings))
    }

    fun openApkInstallDialog(
        entry: FsEntry,
        installBackend: AccessBackend,
        pane: PaneId = state.activePane,
    ) {
        if (entry.isDirectory) return
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.ApkInstall(
                    targetEntry = entry,
                    sourceBackend = tab.backend,
                    installBackend = installBackend,
                ),
            ),
        )
    }

    private fun buildTab(
        id: String,
        path: String,
        backend: AccessBackend,
        backStack: List<String> = emptyList(),
        forwardStack: List<String> = emptyList(),
        filterQuery: String = "",
        sortField: SortField = SortField.NAME,
        sortDirection: SortDirection = SortDirection.ASC,
        showHidden: Boolean = false,
        titleOverride: String? = null,
    ): TabState {
        val norm = PathFormat.normalizePosixPath(path)
        val title = titleOverride ?: tabTitleForPath(norm)
        if (repository.isRealFileSystem && asyncScope != null) {
            return TabState(
                id = id,
                title = title,
                path = norm,
                backend = backend,
                isReadOnlyMount = false,
                backStack = backStack,
                forwardStack = forwardStack,
                rawEntries = emptyList(),
                entries = emptyList(),
                filterQuery = filterQuery,
                sortField = sortField,
                sortDirection = sortDirection,
                showHidden = showHidden,
                isLoading = true,
            )
        }
        val listed = repository.listDirectory(norm, backend)
        return applyListResult(
            TabState(
                id = id,
                title = title,
                path = norm,
                backend = backend,
                isReadOnlyMount = listed.isReadOnlyMount,
                backStack = backStack,
                forwardStack = forwardStack,
                filterQuery = filterQuery,
                sortField = sortField,
                sortDirection = sortDirection,
                showHidden = showHidden,
            ),
            listed,
            keepSelection = false,
        )
    }

    private fun applyListResult(
        tab: TabState,
        listed: VfsListResult,
        keepSelection: Boolean,
        preSortedVisible: List<FsEntry>? = null,
    ): TabState {
        val visible = preSortedVisible ?: applyFilterAndSort(
            listed.entries,
            tab.filterQuery,
            tab.sortField,
            tab.sortDirection,
            tab.showHidden,
        )
        val validPaths = visible.mapTo(HashSet()) { it.path }
        val pendingTarget = pendingSelectPath.remove(tab.id)?.takeIf { it in validPaths }
        return tab.copy(
            backend = listed.effectiveBackend ?: tab.backend,
            rawEntries = listed.entries,
            entries = visible,
            isReadOnlyMount = listed.isReadOnlyMount,
            totalSpaceBytes = listed.totalSpaceBytes,
            availableSpaceBytes = listed.availableSpaceBytes,
            isLoading = false,
            errorMessage = listed.errorMessage,
            requiresAllFilesPermission = listed.requiresAllFilesPermission,
            requiresPrivilegedBackend = listed.requiresPrivilegedBackend,
            allowsRootFallback = listed.allowsRootFallback,
            selectedPaths = when {
                pendingTarget != null -> setOf(pendingTarget)
                keepSelection -> tab.selectedPaths.filterTo(LinkedHashSet()) { it in validPaths }
                else -> emptySet()
            },
            selectionAnchorPath = when {
                pendingTarget != null -> pendingTarget
                keepSelection -> tab.selectionAnchorPath?.takeIf { it in validPaths }
                else -> null
            },
            focusedEntryPath = when {
                pendingTarget != null -> pendingTarget
                keepSelection -> tab.focusedEntryPath?.takeIf { it in validPaths }
                else -> null
            },
        )
    }

    private fun scheduleAsyncLoad(tabId: String, path: String, backend: AccessBackend, keepSelection: Boolean) {
        val scope = asyncScope ?: return
        loadedTabIds.add(tabId)
        val gen = (loadGeneration[tabId] ?: 0L) + 1L
        loadGeneration[tabId] = gen
        val snapshotTab = if (state.secondaryTab.id == tabId) {
            state.secondaryTab
        } else {
            state.primaryTabs.firstOrNull { it.id == tabId }
        }
        val filterQuery = snapshotTab?.filterQuery.orEmpty()
        val sortField = snapshotTab?.sortField ?: SortField.NAME
        val sortDirection = snapshotTab?.sortDirection ?: SortDirection.ASC
        val showHidden = snapshotTab?.showHidden ?: false

        scope.launch {
            val (result, preSorted) = withContext(ioDispatcher) {
                val listed = repository.listDirectory(path, backend)
                // Run filtering & natural sorting on IO/background thread so main thread stays 0ms!
                val sorted = applyFilterAndSort(
                    entries = listed.entries,
                    filterQuery = filterQuery,
                    sortField = sortField,
                    sortDirection = sortDirection,
                    showHidden = showHidden,
                )
                listed to sorted
            }
            if (loadGeneration[tabId] != gen) return@launch
            updateTabById(tabId) { current ->
                if (current.path != PathFormat.normalizePosixPath(path) || current.backend != backend) {
                    current
                } else {
                    val reusableSorted = if (
                        current.filterQuery == filterQuery &&
                        current.sortField == sortField &&
                        current.sortDirection == sortDirection &&
                        current.showHidden == showHidden
                    ) {
                        preSorted
                    } else {
                        null
                    }
                    applyListResult(current, result, keepSelection, preSortedVisible = reusableSorted)
                }
            }
        }
    }

    private fun tabTitleForPath(path: String): String = when (path) {
        "/storage/emulated/0" -> "内部存储"
        "/" -> "/ (rootfs)"
        else -> PathFormat.fileName(path)
    }

    private fun inferBackendForPath(path: String, fallback: AccessBackend): AccessBackend =
        repository.inferBackendForPath(path, fallback)

    private fun applyFilterAndSort(
        entries: List<FsEntry>,
        filterQuery: String,
        sortField: SortField,
        sortDirection: SortDirection,
        showHidden: Boolean,
    ): List<FsEntry> {
        val compiled = CompiledQueryFilter.compile(filterQuery)
        val filtered = entries.filter { entry ->
            (showHidden || !entry.isHidden) && compiled.matches(entry)
        }
        val comparator = Comparator<FsEntry> { a, b ->
            if (a.isDirectory != b.isDirectory) {
                return@Comparator if (a.isDirectory) -1 else 1
            }
            val primary = when (sortField) {
                SortField.NAME -> PathFormat.naturalCompare(a.name, b.name)
                SortField.MODIFIED -> a.modifiedEpochMs.compareTo(b.modifiedEpochMs)
                SortField.TYPE -> PathFormat.naturalCompare(a.typeLabel, b.typeLabel)
                SortField.MODE -> a.posixMode.compareTo(b.posixMode)
                SortField.SIZE -> (a.sizeBytes ?: -1L).compareTo(b.sizeBytes ?: -1L)
                SortField.OWNER -> PathFormat.naturalCompare(a.owner, b.owner)
                SortField.EXTENSION -> PathFormat.naturalCompare(a.extensionLower, b.extensionLower)
            }
            val directed = if (sortDirection == SortDirection.ASC) primary else -primary
            if (directed != 0) directed else PathFormat.naturalCompare(a.name, b.name)
        }
        return filtered.sortedWith(comparator)
    }

    private fun updateTabById(tabId: String, transform: (TabState) -> TabState) {
        val cur = state
        if (cur.secondaryTab.id == tabId) {
            setState(cur.copy(secondaryTab = transform(cur.secondaryTab)))
        } else {
            setState(
                cur.copy(
                    primaryTabs = cur.primaryTabs.map { tab ->
                        if (tab.id == tabId) transform(tab) else tab
                    },
                ),
            )
        }
    }

    private fun updatePaneTab(pane: PaneId, transform: (TabState) -> TabState) {
        val cur = state
        if (pane == PaneId.SECONDARY && cur.isSplitView) {
            setState(cur.copy(secondaryTab = transform(cur.secondaryTab)))
        } else {
            val activeId = cur.activePrimaryTabId
            setState(
                cur.copy(
                    primaryTabs = cur.primaryTabs.map { tab ->
                        if (tab.id == activeId) transform(tab) else tab
                    },
                ),
            )
        }
    }

    private fun refreshAllTabsKeepingSelection() {
        if (repository.isRealFileSystem && asyncScope != null) {
            val active = state.activePrimaryTab
            scheduleAsyncLoad(active.id, active.path, active.backend, keepSelection = true)
            if (state.isSplitView) {
                val sec = state.secondaryTab
                scheduleAsyncLoad(sec.id, sec.path, sec.backend, keepSelection = true)
            }
            // Mark background tabs dirty so switching to them later loads fresh data without janking now
            loadedTabIds.retainAll(
                buildSet {
                    add(active.id)
                    if (state.isSplitView) add(state.secondaryTab.id)
                },
            )
            return
        }
        val cur = state
        setState(
            cur.copy(
                primaryTabs = cur.primaryTabs.map { tab ->
                    applyListResult(tab, repository.listDirectory(tab.path, tab.backend), keepSelection = true)
                },
                secondaryTab = applyListResult(
                    cur.secondaryTab,
                    repository.listDirectory(cur.secondaryTab.path, cur.secondaryTab.backend),
                    keepSelection = true,
                ),
            ),
        )
    }

    fun refreshAllSilent() {
        refreshAllTabsKeepingSelection()
    }

    fun focusPane(pane: PaneId) {
        if (state.activePane != pane) {
            setState(state.copy(activePane = pane, isEditingAddress = false))
        }
    }

    fun selectTab(tabId: String) {
        val target = state.primaryTabs.firstOrNull { it.id == tabId } ?: return
        setState(
            state.copy(
                activePrimaryTabId = tabId,
                activePane = PaneId.PRIMARY,
                isEditingAddress = false,
            ),
        )
        if (repository.isRealFileSystem && asyncScope != null && tabId !in loadedTabIds) {
            scheduleAsyncLoad(target.id, target.path, target.backend, keepSelection = true)
        }
    }

    fun addTab(path: String = "/storage/emulated/0", backend: AccessBackend = AccessBackend.ORDINARY) {
        val id = "tab-${nextTabSeq++}"
        val newTab = buildTab(id, path, backend)
        setState(
            state.copy(
                primaryTabs = state.primaryTabs + newTab,
                activePrimaryTabId = id,
                activePane = PaneId.PRIMARY,
                isEditingAddress = false,
            ),
        )
        if (repository.isRealFileSystem && asyncScope != null) {
            scheduleAsyncLoad(id, newTab.path, newTab.backend, keepSelection = false)
        }
    }

    fun cycleNextTab() {
        val tabs = state.primaryTabs
        if (tabs.size <= 1) return
        val idx = tabs.indexOfFirst { it.id == state.activePrimaryTabId }
        val next = tabs[(idx + 1) % tabs.size]
        selectTab(next.id)
    }

    fun closeTab(tabId: String) {
        val tabs = state.primaryTabs
        if (tabs.size <= 1) return
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx < 0) return
        val remaining = tabs.filterNot { it.id == tabId }
        val nextActiveId = if (state.activePrimaryTabId == tabId) {
            remaining[idx.coerceAtMost(remaining.lastIndex)].id
        } else {
            state.activePrimaryTabId
        }
        setState(
            state.copy(
                primaryTabs = remaining,
                activePrimaryTabId = nextActiveId,
                isEditingAddress = false,
            ),
        )
    }

    fun reorderPrimaryTab(fromIndex: Int, toIndex: Int) {
        val tabs = state.primaryTabs
        if (fromIndex !in tabs.indices || toIndex !in tabs.indices || fromIndex == toIndex) return
        val reordered = io.github.eltancex.ftsfilemanager.ui.fluent2.TabReorderLogic.moveItem(
            items = tabs,
            fromIndex = fromIndex,
            toIndex = toIndex,
        )
        if (reordered === tabs) return
        setState(state.copy(primaryTabs = reordered))
    }

    fun toggleSplitView() {
        val enabling = !state.isSplitView
        setState(
            state.copy(
                isSplitView = enabling,
                activePane = if (enabling) state.activePane else PaneId.PRIMARY,
            ),
        )
        if (enabling && repository.isRealFileSystem && asyncScope != null && state.secondaryTab.id !in loadedTabIds) {
            val sec = state.secondaryTab
            scheduleAsyncLoad(sec.id, sec.path, sec.backend, keepSelection = false)
        }
    }

    fun updateSplitRatio(deltaFraction: Float) {
        setState(state.copy(splitRatio = (state.splitRatio + deltaFraction).coerceIn(0.28f, 0.72f)))
    }

    fun navigateTo(rawPath: String, pane: PaneId = state.activePane, explicitBackend: AccessBackend? = null) {
        val norm = PathFormat.normalizePosixPath(rawPath)
        if (!repository.isRealFileSystem && !repository.isDirectory(norm, explicitBackend ?: AccessBackend.ORDINARY)) {
            showInfo("路径不存在或不是目录: $norm")
            return
        }
        var targetTabId: String? = null
        var resolvedBackend = explicitBackend ?: AccessBackend.ORDINARY
        updatePaneTab(pane) { tab ->
            targetTabId = tab.id
            val backend = explicitBackend ?: inferBackendForPath(norm, tab.backend)
            resolvedBackend = backend
            if (tab.archiveSession == null && tab.path == norm && tab.backend == backend && !tab.isLoading && tab.errorMessage == null) {
                tab
            } else if (tab.archiveSession != null && tab.path == norm && tab.backend == backend) {
                tab.copy(archiveSession = null, filterQuery = "")
            } else {
                buildTab(
                    id = tab.id,
                    path = norm,
                    backend = backend,
                    backStack = if (tab.path != norm) tab.backStack + tab.path else tab.backStack,
                    forwardStack = emptyList(),
                    filterQuery = "",
                    sortField = tab.sortField,
                    sortDirection = tab.sortDirection,
                    showHidden = tab.showHidden,
                )
            }
        }
        setState(state.copy(activePane = pane, isEditingAddress = false))
        val tabId = targetTabId
        if (repository.isRealFileSystem && asyncScope != null && tabId != null) {
            scheduleAsyncLoad(tabId, norm, resolvedBackend, keepSelection = false)
        }
    }

    fun navigateToLocation(loc: NavTreeLocation) {
        navigateTo(loc.path, pane = state.activePane, explicitBackend = loc.backend)
    }

    fun openEntry(
        entry: FsEntry,
        pane: PaneId = state.activePane,
        onExternalOpen: ((FsEntry) -> Unit)? = null,
        settings: AppSettings = AppSettings(),
        onExternalComponentOpen: ((FsEntry, DefaultOpenTarget.ExternalApp, String?, PaneId) -> Unit)? = null,
        onOpenAudioPlayer: ((FsEntry, List<FsEntry>, AccessBackend, String) -> Unit)? = null,
        onOpenVideoPlayer: ((FsEntry, List<FsEntry>, AccessBackend, String) -> Unit)? = null,
        useBuiltInOpenWithChooser: Boolean = false,
    ) {
        if (entry.isDirectory) {
            navigateTo(entry.path, pane = pane)
        } else if (entry.symlinkTarget != null) {
            val resolved = repository.resolveSymlinkTarget(entry)
            if (resolved != null && repository.isDirectory(resolved)) {
                navigateTo(resolved, pane = pane)
            } else {
                selectSingle(entry.path, pane)
                showInfo("符号链接指向: ${entry.symlinkTarget}")
            }
        } else {
            selectSingle(entry.path, pane)
            if (!repository.isRealFileSystem) {
                ensureRightPaneVisible()
                showInfo("预览文件: ${entry.name}")
                return
            }
            val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
            val decision = BuiltInFileRouter.resolveDefaultOpen(
                entry = entry,
                backend = tab.backend,
                settings = settings,
                isRealFileSystem = true,
            )
            when (decision.action) {
                FileOpenAction.ARCHIVE_BROWSER -> openArchiveInPane(entry, pane = pane, inNewTab = false)
                FileOpenAction.TEXT_EDITOR -> openTextEditorDialog(entry, pane)
                FileOpenAction.IMAGE_VIEWER -> openImageViewerDialog(entry, pane)
                FileOpenAction.PDF_VIEWER -> openPdfViewerDialog(entry, pane)
                FileOpenAction.FONT_VIEWER -> openFontViewerDialog(entry, pane)
                FileOpenAction.AUDIO_PLAYER -> {
                    if (onOpenAudioPlayer != null) {
                        onOpenAudioPlayer(entry, tab.entries, tab.backend, tab.path)
                    } else {
                        openFileViewerDialog(entry, pane)
                    }
                }
                FileOpenAction.VIDEO_PLAYER -> {
                    if (onOpenVideoPlayer != null) {
                        onOpenVideoPlayer(entry, tab.entries, tab.backend, tab.path)
                    } else {
                        openFileViewerDialog(entry, pane)
                    }
                }
                FileOpenAction.READ_ONLY_VIEWER -> openFileViewerDialog(entry, pane)
                FileOpenAction.HEX_EDITOR -> openHexEditorDialog(entry, pane)
                FileOpenAction.PRIVILEGED_APK_INSTALL -> openApkInstallDialog(entry, tab.backend, pane)
                FileOpenAction.EXTERNAL_COMPONENT -> {
                    val target = decision.externalTarget
                    when {
                        target != null && onExternalComponentOpen != null ->
                            onExternalComponentOpen(entry, target, decision.matchedRuleKey, pane)
                        useBuiltInOpenWithChooser -> openOpenWithDialog(entry, pane)
                        onExternalOpen != null -> onExternalOpen(entry)
                        else -> {
                            ensureRightPaneVisible()
                            showInfo("预览文件: ${entry.name}")
                        }
                    }
                }
                FileOpenAction.EXTERNAL -> {
                    when {
                        useBuiltInOpenWithChooser -> openOpenWithDialog(entry, pane)
                        onExternalOpen != null -> onExternalOpen(entry)
                        else -> {
                            ensureRightPaneVisible()
                            showInfo("预览文件: ${entry.name}")
                        }
                    }
                }
            }
            decision.notice?.let(::showInfo)
        }
    }

    fun goBack(pane: PaneId = state.activePane) {
        val currentTab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val arc = currentTab.archiveSession
        if (arc != null) {
            if (arc.virtualDir.isNotEmpty()) {
                val parentVirtual = arc.virtualDir.substringBeforeLast('/', "")
                updateArchiveSession(pane) { it.copy(virtualDir = parentVirtual, selectedVirtualPaths = emptySet()) }
            } else {
                closeArchiveSession(pane)
            }
            return
        }
        var targetTabId: String? = null
        var targetPath: String? = null
        var targetBackend = AccessBackend.ORDINARY
        updatePaneTab(pane) { tab ->
            val prev = tab.backStack.lastOrNull() ?: return@updatePaneTab tab
            targetTabId = tab.id
            targetPath = prev
            targetBackend = inferBackendForPath(prev, tab.backend)
            buildTab(
                id = tab.id,
                path = prev,
                backend = targetBackend,
                backStack = tab.backStack.dropLast(1),
                forwardStack = listOf(tab.path) + tab.forwardStack,
                filterQuery = "",
                sortField = tab.sortField,
                sortDirection = tab.sortDirection,
                showHidden = tab.showHidden,
            )
        }
        val tabId = targetTabId
        val path = targetPath
        if (repository.isRealFileSystem && asyncScope != null && tabId != null && path != null) {
            scheduleAsyncLoad(tabId, path, targetBackend, keepSelection = false)
        }
    }

    fun goForward(pane: PaneId = state.activePane) {
        var targetTabId: String? = null
        var targetPath: String? = null
        var targetBackend = AccessBackend.ORDINARY
        updatePaneTab(pane) { tab ->
            val next = tab.forwardStack.firstOrNull() ?: return@updatePaneTab tab
            targetTabId = tab.id
            targetPath = next
            targetBackend = inferBackendForPath(next, tab.backend)
            buildTab(
                id = tab.id,
                path = next,
                backend = targetBackend,
                backStack = tab.backStack + tab.path,
                forwardStack = tab.forwardStack.drop(1),
                filterQuery = "",
                sortField = tab.sortField,
                sortDirection = tab.sortDirection,
                showHidden = tab.showHidden,
            )
        }
        val tabId = targetTabId
        val path = targetPath
        if (repository.isRealFileSystem && asyncScope != null && tabId != null && path != null) {
            scheduleAsyncLoad(tabId, path, targetBackend, keepSelection = false)
        }
    }

    fun goUp(pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val arc = tab.archiveSession
        if (arc != null) {
            if (arc.virtualDir.isNotEmpty()) {
                val parentVirtual = arc.virtualDir.substringBeforeLast('/', "")
                updateArchiveSession(pane) { it.copy(virtualDir = parentVirtual, selectedVirtualPaths = emptySet()) }
            } else {
                closeArchiveSession(pane)
            }
            return
        }
        if (!tab.canGoUp) return
        navigateTo(PathFormat.parentPath(tab.path), pane = pane)
    }

    fun refresh() {
        val focusedArc = state.focusedTab.archiveSession
        if (focusedArc != null) {
            updateArchiveSession(state.activePane) { it.copy(reloadToken = it.reloadToken + 1) }
            refreshAllTabsKeepingSelection()
            showInfo("已刷新归档内容")
            return
        }
        refreshAllTabsKeepingSelection()
        showInfo("已刷新当前目录")
    }

    fun setFilterQuery(query: String, pane: PaneId = state.activePane) {
        updatePaneTab(pane) { tab ->
            val arc = tab.archiveSession
            if (arc != null) {
                tab.copy(
                    filterQuery = query,
                    archiveSession = arc.copy(filterQuery = query),
                )
            } else {
                val entries = applyFilterAndSort(
                    tab.rawEntries,
                    query,
                    tab.sortField,
                    tab.sortDirection,
                    tab.showHidden,
                )
                tab.copy(filterQuery = query, entries = entries)
            }
        }
    }

    fun setSortField(field: SortField, pane: PaneId = state.activePane) {
        updatePaneTab(pane) { tab ->
            val nextDir = if (tab.sortField == field) {
                if (tab.sortDirection == SortDirection.ASC) SortDirection.DESC else SortDirection.ASC
            } else {
                SortDirection.ASC
            }
            val entries = applyFilterAndSort(
                tab.rawEntries,
                tab.filterQuery,
                field,
                nextDir,
                tab.showHidden,
            )
            tab.copy(sortField = field, sortDirection = nextDir, entries = entries)
        }
    }

    fun toggleSortDirection(pane: PaneId = state.activePane) {
        updatePaneTab(pane) { tab ->
            val nextDir = if (tab.sortDirection == SortDirection.ASC) SortDirection.DESC else SortDirection.ASC
            val entries = applyFilterAndSort(
                tab.rawEntries,
                tab.filterQuery,
                tab.sortField,
                nextDir,
                tab.showHidden,
            )
            tab.copy(sortDirection = nextDir, entries = entries)
        }
    }

    fun toggleHidden(pane: PaneId = state.activePane) {
        updatePaneTab(pane) { tab ->
            val nextHidden = !tab.showHidden
            val entries = applyFilterAndSort(
                tab.rawEntries,
                tab.filterQuery,
                tab.sortField,
                tab.sortDirection,
                nextHidden,
            )
            tab.copy(showHidden = nextHidden, entries = entries)
        }
    }

    fun setViewMode(mode: ViewLayoutMode) {
        setState(state.copy(viewMode = mode))
    }

    fun cycleInputMode(): InputInteractionMode {
        val modes = InputInteractionMode.entries
        val next = modes[(modes.indexOf(state.inputMode) + 1) % modes.size]
        setState(state.copy(inputMode = next))
        showInfo("交互模式已切换为: ${next.label}（已保存）")
        return next
    }

    fun setInputMode(mode: InputInteractionMode) {
        if (state.inputMode != mode) {
            setState(state.copy(inputMode = mode))
        }
    }

    fun openErrorReportDialog(focusError: DiagnosticErrorSnapshot? = null) {
        setState(state.copy(activeDialog = ExplorerDialogState.ErrorReport(focusError)))
    }

    fun openAppExtractorDialog() {
        setState(state.copy(activeDialog = ExplorerDialogState.AppExtractor))
    }

    fun openColumnChooserDialog() {
        setState(state.copy(activeDialog = ExplorerDialogState.ColumnChooser))
    }

    fun reportPointerDesktop(isDesktopPointer: Boolean) {
        if (state.lastDetectedPointerDesktop != isDesktopPointer) {
            setState(state.copy(lastDetectedPointerDesktop = isDesktopPointer))
        }
    }

    private fun ensureRightPaneVisible() {
        val cur = state
        if (cur.rightPaneMode == RightPaneMode.NONE) {
            val target = if (cur.lastActiveRightPaneMode != RightPaneMode.NONE) {
                cur.lastActiveRightPaneMode
            } else {
                RightPaneMode.DETAILS
            }
            setState(cur.copy(rightPaneMode = target, lastActiveRightPaneMode = target))
        }
    }

    fun setRightPaneMode(mode: RightPaneMode) {
        val cur = state
        val nextLast = if (mode != RightPaneMode.NONE) mode else cur.lastActiveRightPaneMode
        setState(cur.copy(rightPaneMode = mode, lastActiveRightPaneMode = nextLast))
    }

    fun toggleRightPane() {
        val cur = state
        if (cur.rightPaneMode != RightPaneMode.NONE) {
            setState(cur.copy(rightPaneMode = RightPaneMode.NONE, lastActiveRightPaneMode = cur.rightPaneMode))
        } else {
            val restored = if (cur.lastActiveRightPaneMode != RightPaneMode.NONE) {
                cur.lastActiveRightPaneMode
            } else {
                RightPaneMode.DETAILS
            }
            setState(cur.copy(rightPaneMode = restored, lastActiveRightPaneMode = restored))
        }
    }

    fun toggleDetailsPane() {
        val cur = state
        if (cur.rightPaneMode == RightPaneMode.DETAILS) {
            setState(cur.copy(rightPaneMode = RightPaneMode.NONE, lastActiveRightPaneMode = RightPaneMode.DETAILS))
        } else {
            setState(cur.copy(rightPaneMode = RightPaneMode.DETAILS, lastActiveRightPaneMode = RightPaneMode.DETAILS))
        }
    }

    fun togglePreviewPane() {
        val cur = state
        if (cur.rightPaneMode == RightPaneMode.PREVIEW) {
            setState(cur.copy(rightPaneMode = RightPaneMode.NONE, lastActiveRightPaneMode = RightPaneMode.PREVIEW))
        } else {
            setState(cur.copy(rightPaneMode = RightPaneMode.PREVIEW, lastActiveRightPaneMode = RightPaneMode.PREVIEW))
        }
    }

    fun setEditingAddress(editing: Boolean) {
        setState(state.copy(isEditingAddress = editing))
    }

    fun selectSingle(path: String, pane: PaneId = state.activePane) {
        setState(state.copy(activePane = pane))
        updatePaneTab(pane) { tab ->
            tab.copy(selectedPaths = setOf(path), selectionAnchorPath = path, focusedEntryPath = path)
        }
    }

    fun toggleSelection(path: String, pane: PaneId = state.activePane) {
        setState(state.copy(activePane = pane))
        updatePaneTab(pane) { tab ->
            val next = tab.selectedPaths.toMutableSet()
            if (!next.add(path)) next.remove(path)
            tab.copy(selectedPaths = next, selectionAnchorPath = path, focusedEntryPath = path)
        }
    }

    fun selectRange(targetPath: String, pane: PaneId = state.activePane) {
        setState(state.copy(activePane = pane))
        updatePaneTab(pane) { tab ->
            val anchor = tab.selectionAnchorPath ?: return@updatePaneTab tab.copy(
                selectedPaths = setOf(targetPath),
                selectionAnchorPath = targetPath,
                focusedEntryPath = targetPath,
            )
            val anchorIdx = tab.entries.indexOfFirst { it.path == anchor }
            val targetIdx = tab.entries.indexOfFirst { it.path == targetPath }
            if (anchorIdx < 0 || targetIdx < 0) {
                tab.copy(selectedPaths = setOf(targetPath), selectionAnchorPath = targetPath, focusedEntryPath = targetPath)
            } else {
                val range = minOf(anchorIdx, targetIdx)..maxOf(anchorIdx, targetIdx)
                val selected = range.mapTo(LinkedHashSet()) { tab.entries[it].path }
                tab.copy(selectedPaths = selected, focusedEntryPath = targetPath)
            }
        }
    }

    fun selectRangeAdditive(targetPath: String, pane: PaneId = state.activePane) {
        setState(state.copy(activePane = pane))
        updatePaneTab(pane) { tab ->
            val selected = TouchMultiSelectLogic.computeInclusiveRangeFromAnchor(
                entries = tab.entries,
                existingSelection = tab.selectedPaths,
                anchorPath = tab.selectionAnchorPath,
                targetPath = targetPath,
                additive = true,
            )
            tab.copy(
                selectedPaths = selected,
                selectionAnchorPath = targetPath,
                focusedEntryPath = targetPath,
            )
        }
    }

    fun fillSelectionSpan(pane: PaneId = state.activePane) {
        setState(state.copy(activePane = pane))
        updatePaneTab(pane) { tab ->
            if (!TouchMultiSelectLogic.canFillSelectionSpan(tab.entries, tab.selectedPaths)) {
                return@updatePaneTab tab
            }
            val filled = TouchMultiSelectLogic.computeRangeFillPaths(tab.entries, tab.selectedPaths)
            tab.copy(
                selectedPaths = filled,
                selectionAnchorPath = filled.firstOrNull() ?: tab.selectionAnchorPath,
                focusedEntryPath = filled.lastOrNull() ?: tab.focusedEntryPath,
            )
        }
    }

    fun setSwipeSelection(
        paths: Set<String>,
        anchorPath: String?,
        focusedPath: String?,
        pane: PaneId = state.activePane,
    ) {
        setState(state.copy(activePane = pane))
        updatePaneTab(pane) { tab ->
            tab.copy(
                selectedPaths = paths,
                selectionAnchorPath = anchorPath ?: paths.firstOrNull(),
                focusedEntryPath = focusedPath ?: paths.lastOrNull(),
            )
        }
    }

    fun setMarqueeSelection(paths: Set<String>, pane: PaneId = state.activePane) {
        setState(state.copy(activePane = pane))
        updatePaneTab(pane) { tab ->
            tab.copy(
                selectedPaths = paths,
                selectionAnchorPath = paths.firstOrNull() ?: tab.selectionAnchorPath,
                focusedEntryPath = paths.lastOrNull() ?: tab.focusedEntryPath,
            )
        }
    }

    fun clearSelection(pane: PaneId = state.activePane) {
        updatePaneTab(pane) { tab ->
            val arc = tab.archiveSession
            if (arc != null) {
                tab.copy(archiveSession = arc.copy(selectedVirtualPaths = emptySet()))
            } else {
                tab.copy(selectedPaths = emptySet(), selectionAnchorPath = null, focusedEntryPath = null)
            }
        }
    }

    fun moveKeyboardSelection(
        delta: Int,
        extendRange: Boolean = false,
        pane: PaneId = state.activePane,
    ): Int {
        var resolvedIndex = -1
        updatePaneTab(pane) { tab ->
            val entries = tab.entries
            if (entries.isEmpty()) return@updatePaneTab tab
            val curIdx = tab.focusedEntryPath?.let { fp -> entries.indexOfFirst { it.path == fp } }
                ?.takeIf { it >= 0 }
                ?: tab.selectionAnchorPath?.let { ap -> entries.indexOfFirst { it.path == ap } }
                    ?.takeIf { it >= 0 }
                ?: entries.indexOfFirst { it.path in tab.selectedPaths }.takeIf { it >= 0 }
                ?: -1

            val nextIdx = if (curIdx < 0) {
                if (delta >= 0) 0 else entries.lastIndex
            } else {
                (curIdx + delta).coerceIn(0, entries.lastIndex)
            }
            resolvedIndex = nextIdx
            val nextPath = entries[nextIdx].path
            if (!extendRange) {
                tab.copy(
                    selectedPaths = setOf(nextPath),
                    selectionAnchorPath = nextPath,
                    focusedEntryPath = nextPath,
                )
            } else {
                val anchorIdx = tab.selectionAnchorPath?.let { ap -> entries.indexOfFirst { it.path == ap } }
                    ?.takeIf { it >= 0 }
                    ?: if (curIdx >= 0) curIdx else nextIdx
                val anchorPath = entries[anchorIdx].path
                val range = minOf(anchorIdx, nextIdx)..maxOf(anchorIdx, nextIdx)
                val selected = range.mapTo(LinkedHashSet()) { entries[it].path }
                tab.copy(
                    selectedPaths = selected,
                    selectionAnchorPath = anchorPath,
                    focusedEntryPath = nextPath,
                )
            }
        }
        return resolvedIndex
    }

    fun moveKeyboardSelectionToBoundary(
        toEnd: Boolean,
        extendRange: Boolean = false,
        pane: PaneId = state.activePane,
    ): Int {
        var resolvedIndex = -1
        updatePaneTab(pane) { tab ->
            val entries = tab.entries
            if (entries.isEmpty()) return@updatePaneTab tab
            val nextIdx = if (toEnd) entries.lastIndex else 0
            resolvedIndex = nextIdx
            val nextPath = entries[nextIdx].path
            if (!extendRange) {
                tab.copy(
                    selectedPaths = setOf(nextPath),
                    selectionAnchorPath = nextPath,
                    focusedEntryPath = nextPath,
                )
            } else {
                val anchorIdx = tab.selectionAnchorPath?.let { ap -> entries.indexOfFirst { it.path == ap } }
                    ?.takeIf { it >= 0 }
                    ?: tab.focusedEntryPath?.let { fp -> entries.indexOfFirst { it.path == fp } }
                        ?.takeIf { it >= 0 }
                    ?: 0
                val anchorPath = entries[anchorIdx].path
                val range = minOf(anchorIdx, nextIdx)..maxOf(anchorIdx, nextIdx)
                val selected = range.mapTo(LinkedHashSet()) { entries[it].path }
                tab.copy(
                    selectedPaths = selected,
                    selectionAnchorPath = anchorPath,
                    focusedEntryPath = nextPath,
                )
            }
        }
        return resolvedIndex
    }

    fun openFocusedOrSelectedEntry(
        pane: PaneId = state.activePane,
        onExternalOpen: ((FsEntry) -> Unit)? = null,
        settings: AppSettings = AppSettings(),
        onExternalComponentOpen: ((FsEntry, DefaultOpenTarget.ExternalApp, String?, PaneId) -> Unit)? = null,
        useBuiltInOpenWithChooser: Boolean = false,
    ): Boolean {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = tab.focusedEntryPath?.let { fp ->
            tab.entries.firstOrNull { it.path == fp && it.path in tab.selectedPaths }
        } ?: tab.selectedEntries.singleOrNull()
            ?: tab.selectedEntries.firstOrNull()
            ?: return false
        openEntry(
            entry = target,
            pane = pane,
            onExternalOpen = onExternalOpen,
            settings = settings,
            onExternalComponentOpen = onExternalComponentOpen,
            useBuiltInOpenWithChooser = useBuiltInOpenWithChooser,
        )
        return true
    }

    fun selectAll(pane: PaneId = state.activePane) {
        updatePaneTab(pane) { tab ->
            val arc = tab.archiveSession
            if (arc != null) {
                val listed = arc.listing ?: return@updatePaneTab tab
                val engine = ArchiveEngine()
                val visible = engine.sortVirtualNodes(
                    nodes = engine.listVirtualDirectory(listed.entries, arc.virtualDir),
                    sortField = arc.sortField,
                    sortDirection = arc.sortDirection,
                    filterQuery = arc.filterQuery,
                )
                tab.copy(archiveSession = arc.copy(selectedVirtualPaths = visible.mapTo(LinkedHashSet()) { it.virtualPath }))
            } else {
                val all = tab.entries.mapTo(LinkedHashSet()) { it.path }
                tab.copy(selectedPaths = all, selectionAnchorPath = tab.entries.firstOrNull()?.path)
            }
        }
    }

    fun invertSelection(pane: PaneId = state.activePane) {
        updatePaneTab(pane) { tab ->
            val arc = tab.archiveSession
            if (arc != null) {
                val listed = arc.listing ?: return@updatePaneTab tab
                val engine = ArchiveEngine()
                val visible = engine.sortVirtualNodes(
                    nodes = engine.listVirtualDirectory(listed.entries, arc.virtualDir),
                    sortField = arc.sortField,
                    sortDirection = arc.sortDirection,
                    filterQuery = arc.filterQuery,
                )
                val inverted = visible.mapNotNullTo(LinkedHashSet()) { node ->
                    node.virtualPath.takeIf { it !in arc.selectedVirtualPaths }
                }
                tab.copy(archiveSession = arc.copy(selectedVirtualPaths = inverted))
            } else {
                val inverted = tab.entries.mapNotNullTo(LinkedHashSet()) { entry ->
                    entry.path.takeIf { it !in tab.selectedPaths }
                }
                tab.copy(selectedPaths = inverted)
            }
        }
    }

    fun copySelection(pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val arc = tab.archiveSession
        if (arc != null) {
            copyArchiveSelection(pane = pane, passwordOverride = arc.password)
            return
        }
        if (tab.selectedPaths.isEmpty()) return
        setState(
            state.copy(
                clipboard = ClipboardState(
                    mode = ClipboardMode.COPY,
                    sourceBackend = tab.backend,
                    sourcePaths = tab.selectedPaths.toList(),
                ),
            ),
        )
        showInfo("已复制 ${tab.selectedPaths.size} 个项目")
    }

    fun copyArchiveSelection(
        pane: PaneId = state.activePane,
        virtualPathsOverride: Collection<String>? = null,
        passwordOverride: String? = null,
    ) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val arc = tab.archiveSession ?: return
        val targets = (virtualPathsOverride ?: arc.selectedVirtualPaths)
            .map { it.trim('/') }
            .filter { it.isNotEmpty() }
            .distinct()
        if (targets.isEmpty()) return
        val effectivePwd = passwordOverride?.ifEmpty { null } ?: arc.password?.ifEmpty { null }
        setState(
            state.copy(
                clipboard = ClipboardState(
                    mode = ClipboardMode.COPY,
                    sourceBackend = arc.archiveBackend,
                    sourcePaths = emptyList(),
                    archiveSource = ArchiveClipboardSource(
                        archivePath = arc.archivePath,
                        archiveName = arc.archiveName,
                        archiveBackend = arc.archiveBackend,
                        selectedVirtualPaths = targets,
                        stripBaseVirtualDir = arc.virtualDir.takeIf { it.isNotEmpty() },
                        password = effectivePwd,
                    ),
                ),
            ),
        )
        showInfo("已从 ${arc.archiveName} 复制 ${targets.size} 个项目")
    }

    fun cutSelection(pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        if (tab.archiveSession != null) {
            if (tab.archiveSession.selectedVirtualPaths.isNotEmpty()) {
                showInfo("压缩包内条目仅支持复制，不支持剪切")
            }
            return
        }
        if (tab.selectedPaths.isEmpty()) return
        if (!repository.supportsWriteMutations) {
            showInfo("Phase 2 为只读浏览模式，剪切/移动任务将在 Phase 3 接入")
            return
        }
        if (tab.isReadOnlyMount) {
            showInfo("只读挂载不可剪切: ${tab.path}")
            return
        }
        setState(
            state.copy(
                clipboard = ClipboardState(
                    mode = ClipboardMode.CUT,
                    sourceBackend = tab.backend,
                    sourcePaths = tab.selectedPaths.toList(),
                ),
            ),
        )
        showInfo("已剪切 ${tab.selectedPaths.size} 个项目")
    }

    fun clearCutClipboard() {
        val clip = state.clipboard ?: return
        if (clip.mode == ClipboardMode.CUT) {
            setState(state.copy(clipboard = null))
        }
    }

    fun pasteClipboard(pane: PaneId = state.activePane) {
        val clip = state.clipboard ?: return
        if (clip.isArchiveSource) {
            showInfo("请使用归档粘贴处理器将压缩包内容解压到目标目录")
            return
        }
        if (!repository.supportsWriteMutations) {
            showInfo("当前后端不支持写入操作")
            return
        }
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        if (tab.isReadOnlyMount) {
            showInfo("目标目录为只读挂载: ${tab.path}")
            return
        }
        if (repository.isRealFileSystem && jobManager != null) {
            if (clip.mode == ClipboardMode.CUT) {
                setState(state.copy(clipboard = null))
                jobManager.enqueueMove(clip.sourcePaths, tab.path, clip.sourceBackend, tab.backend)
            } else {
                jobManager.enqueueCopy(clip.sourcePaths, tab.path, clip.sourceBackend, tab.backend)
            }
            return
        }
        val result = repository.paste(
            sourcePaths = clip.sourcePaths,
            targetDirPath = tab.path,
            move = clip.mode == ClipboardMode.CUT,
        )
        result.fold(
            onSuccess = { created ->
                if (clip.mode == ClipboardMode.CUT) {
                    setState(state.copy(clipboard = null))
                }
                val canUndo = if (created.size == clip.sourcePaths.size && created.isNotEmpty()) {
                    if (clip.mode == ClipboardMode.CUT) {
                        localUndoStack.record(
                            UndoableFileOp.Move(
                                items = clip.sourcePaths.zip(created).map { (src, dst) ->
                                    MoveUndoRecord(
                                        srcPath = PathFormat.normalizePosixPath(src),
                                        dstPath = PathFormat.normalizePosixPath(dst),
                                        srcBackend = clip.sourceBackend,
                                        dstBackend = tab.backend,
                                        isDirectory = false,
                                    )
                                },
                            ),
                        )
                    } else {
                        localUndoStack.record(
                            UndoableFileOp.Copy(
                                items = clip.sourcePaths.zip(created).map { (src, dst) ->
                                    CopyUndoRecord(
                                        srcPath = PathFormat.normalizePosixPath(src),
                                        dstPath = PathFormat.normalizePosixPath(dst),
                                        srcBackend = clip.sourceBackend,
                                        dstBackend = tab.backend,
                                        isDirectory = false,
                                        snapshotSizeBytes = null,
                                        snapshotMtimeMs = null,
                                    )
                                },
                            ),
                        )
                    }
                    true
                } else {
                    false
                }
                refreshAllTabsKeepingSelection()
                updatePaneTab(pane) { updated ->
                    updated.copy(
                        selectedPaths = created.toSet(),
                        selectionAnchorPath = created.firstOrNull(),
                    )
                }
                val verb = if (clip.mode == ClipboardMode.CUT) "移动" else "粘贴"
                showInfo("已$verb ${created.size} 个项目到 ${tab.title}", canQuickUndo = canUndo)
            },
            onFailure = { err ->
                showInfo(err.message ?: "粘贴失败")
            },
        )
    }

    fun dropPathsIntoPane(sourcePaths: List<String>, targetPane: PaneId, copyMode: Boolean) {
        if (sourcePaths.isEmpty()) return
        val sourcePane = if (targetPane == PaneId.PRIMARY) PaneId.SECONDARY else PaneId.PRIMARY
        val sourceTab = if (sourcePane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val tab = if (targetPane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        dropPathsIntoDirectory(
            sourcePaths = sourcePaths,
            sourceBackend = sourceTab.backend,
            targetDirPath = tab.path,
            targetBackend = tab.backend,
            targetLabel = tab.title,
            forceCopy = copyMode,
        )
    }

    fun dropPathsIntoDirectory(
        sourcePaths: List<String>,
        sourceBackend: AccessBackend,
        targetDirPath: String,
        targetBackend: AccessBackend,
        targetLabel: String? = null,
        forceCopy: Boolean = false,
    ) {
        if (sourcePaths.isEmpty()) return
        if (!repository.supportsWriteMutations) {
            showInfo("当前后端不支持拖放写入")
            return
        }
        val normTarget = PathFormat.normalizePosixPath(targetDirPath)
        if (repository.isReadOnlyPath(normTarget, targetBackend)) {
            showInfo("目标目录为只读挂载: $normTarget")
            return
        }
        val copyMode = forceCopy || (sourceBackend != targetBackend)
        val validSources = SystemDragAndDrop.filterValidDropSources(
            sourcePaths = sourcePaths,
            targetDirPath = normTarget,
            copyMode = copyMode,
        )
        if (validSources.isEmpty()) {
            showInfo("拖放目标与源目录相同或为源目录子目录，已忽略")
            return
        }
        val displayTarget = targetLabel ?: PathFormat.fileName(normTarget).ifBlank { normTarget }
        if (repository.isRealFileSystem && jobManager != null) {
            if (copyMode) {
                jobManager.enqueueCopy(validSources, normTarget, sourceBackend, targetBackend)
            } else {
                jobManager.enqueueMove(validSources, normTarget, sourceBackend, targetBackend)
            }
            val verb = if (copyMode) "复制" else "移动"
            showInfo("已提交拖放$verb (${validSources.size} 项) → $displayTarget")
        } else {
            repository.paste(validSources, normTarget, move = !copyMode).fold(
                onSuccess = { created ->
                    val canUndo = if (created.size == validSources.size && created.isNotEmpty()) {
                        if (!copyMode) {
                            localUndoStack.record(
                                UndoableFileOp.Move(
                                    items = validSources.zip(created).map { (src, dst) ->
                                        MoveUndoRecord(
                                            srcPath = PathFormat.normalizePosixPath(src),
                                            dstPath = PathFormat.normalizePosixPath(dst),
                                            srcBackend = sourceBackend,
                                            dstBackend = targetBackend,
                                            isDirectory = false,
                                        )
                                    },
                                ),
                            )
                        } else {
                            localUndoStack.record(
                                UndoableFileOp.Copy(
                                    items = validSources.zip(created).map { (src, dst) ->
                                        CopyUndoRecord(
                                            srcPath = PathFormat.normalizePosixPath(src),
                                            dstPath = PathFormat.normalizePosixPath(dst),
                                            srcBackend = sourceBackend,
                                            dstBackend = targetBackend,
                                            isDirectory = false,
                                            snapshotSizeBytes = null,
                                            snapshotMtimeMs = null,
                                        )
                                    },
                                ),
                            )
                        }
                        true
                    } else {
                        false
                    }
                    refreshAllTabsKeepingSelection()
                    val verb = if (copyMode) "复制" else "移动"
                    showInfo("已拖放$verb ${created.size} 个项目到 $displayTarget", canQuickUndo = canUndo)
                },
                onFailure = { err -> showInfo(err.message ?: "拖放失败") },
            )
        }
    }

    fun openCreateSymlinkDialog() {
        if (!repository.supportsWriteMutations) {
            showInfo("当前后端不支持创建符号链接")
            return
        }
        if (state.focusedTab.isReadOnlyMount) {
            showInfo("只读挂载不可创建符号链接")
            return
        }
        setState(state.copy(activeDialog = ExplorerDialogState.CreateSymlink))
    }

    fun confirmCreateSymlink(linkName: String, targetPath: String) {
        val tab = state.focusedTab
        setState(state.copy(activeDialog = null))
        val scope = asyncScope
        if (repository.isRealFileSystem && scope != null) {
            scope.launch {
                val res = withContext(ioDispatcher) {
                    repository.createSymlink(tab.path, linkName, targetPath, tab.backend)
                }
                res.fold(
                    onSuccess = {
                        refreshAllTabsKeepingSelection()
                        showInfo("已创建符号链接: $linkName → $targetPath")
                    },
                    onFailure = { err -> showInfo(err.message ?: "创建符号链接失败") },
                )
            }
        } else {
            repository.createSymlink(tab.path, linkName, targetPath, tab.backend).fold(
                onSuccess = {
                    refreshAllTabsKeepingSelection()
                    showInfo("已创建符号链接: $linkName → $targetPath")
                },
                onFailure = { err -> showInfo(err.message ?: "创建符号链接失败") },
            )
        }
    }

    fun openPropertiesDialog(entry: FsEntry? = null) {
        val tab = state.focusedTab
        val selected = tab.selectedEntries
        if (entry != null) {
            if (selected.size > 1 && entry.path in tab.selectedPaths) {
                setState(
                    state.copy(
                        activeDialog = ExplorerDialogState.MultiProperties(
                            targets = selected,
                            parentDir = tab.path,
                            backend = tab.backend,
                        ),
                    ),
                )
            } else {
                setState(
                    state.copy(
                        activeDialog = ExplorerDialogState.Properties(
                            targetEntry = entry,
                            backend = tab.backend,
                            isReadOnlyMount = tab.isReadOnlyMount,
                        ),
                    ),
                )
            }
            return
        }
        when (selected.size) {
            0 -> return
            1 -> setState(
                state.copy(
                    activeDialog = ExplorerDialogState.Properties(
                        targetEntry = selected.first(),
                        backend = tab.backend,
                        isReadOnlyMount = tab.isReadOnlyMount,
                    ),
                ),
            )
            else -> setState(
                state.copy(
                    activeDialog = ExplorerDialogState.MultiProperties(
                        targets = selected,
                        parentDir = tab.path,
                        backend = tab.backend,
                    ),
                ),
            )
        }
    }

    fun confirmApplyAttributes(
        path: String,
        backend: AccessBackend,
        chmodMode: Int?,
        chownUid: Int?,
        chownGid: Int?,
        selinuxContext: String?,
    ) {
        setState(state.copy(activeDialog = null))
        val scope = asyncScope
        if (repository.isRealFileSystem && scope != null) {
            scope.launch {
                val res = withContext(ioDispatcher) {
                    repository.applyAttributes(path, backend, chmodMode, chownUid, chownGid, selinuxContext)
                }
                res.fold(
                    onSuccess = {
                        refreshAllTabsKeepingSelection()
                        showInfo("已更新属性: ${PathFormat.fileName(path)}")
                    },
                    onFailure = { err -> showInfo(err.message ?: "属性修改失败") },
                )
            }
        } else {
            repository.applyAttributes(path, backend, chmodMode, chownUid, chownGid, selinuxContext).fold(
                onSuccess = {
                    refreshAllTabsKeepingSelection()
                    showInfo("已更新属性: ${PathFormat.fileName(path)}")
                },
                onFailure = { err -> showInfo(err.message ?: "属性修改失败") },
            )
        }
    }

    fun openCreateDialog(isDirectory: Boolean) {
        if (!repository.supportsWriteMutations) {
            showInfo("当前后端不支持新建项目")
            return
        }
        if (state.focusedTab.isReadOnlyMount) {
            showInfo("只读挂载不可新建项目")
            return
        }
        setState(state.copy(activeDialog = ExplorerDialogState.CreateItem(isDirectory)))
    }

    fun confirmCreateItem(name: String, isDirectory: Boolean) {
        val tab = state.focusedTab
        if (repository.isRealFileSystem && jobManager != null) {
            setState(state.copy(activeDialog = null))
            if (isDirectory) jobManager.enqueueCreateDirectory(tab.path, name, tab.backend)
            else jobManager.enqueueCreateFile(tab.path, name, tab.backend)
            return
        }
        val result = if (isDirectory) {
            repository.createDirectory(tab.path, name)
        } else {
            repository.createFile(tab.path, name)
        }
        result.fold(
            onSuccess = { entry ->
                localUndoStack.record(
                    UndoableFileOp.CreateItem(
                        backend = tab.backend,
                        path = entry.path,
                        isDirectory = isDirectory,
                    ),
                )
                setState(state.copy(activeDialog = null))
                refreshAllTabsKeepingSelection()
                selectSingle(entry.path, state.activePane)
                showInfo("已新建: ${entry.name}", canQuickUndo = true)
            },
            onFailure = { err ->
                showInfo(err.message ?: "新建失败")
            },
        )
    }

    fun openRenameDialog(entry: FsEntry? = null) {
        if (!repository.supportsWriteMutations) {
            showInfo("当前后端不支持重命名")
            return
        }
        val tab = state.focusedTab
        if (tab.isReadOnlyMount) {
            showInfo("只读挂载不可重命名")
            return
        }
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        setState(state.copy(activeDialog = ExplorerDialogState.Rename(target)))
    }

    fun confirmRename(targetPath: String, newName: String) {
        if (repository.isRealFileSystem && jobManager != null) {
            setState(state.copy(activeDialog = null))
            jobManager.enqueueRename(targetPath, newName, state.focusedTab.backend)
            return
        }
        repository.rename(targetPath, newName).fold(
            onSuccess = { renamed ->
                val normOld = PathFormat.normalizePosixPath(targetPath)
                if (normOld != renamed.path) {
                    localUndoStack.record(
                        UndoableFileOp.Rename(
                            backend = state.focusedTab.backend,
                            oldPath = normOld,
                            newPath = renamed.path,
                        ),
                    )
                }
                setState(state.copy(activeDialog = null))
                refreshAllTabsKeepingSelection()
                selectSingle(renamed.path, state.activePane)
                showInfo("已重命名为: ${renamed.name}", canQuickUndo = normOld != renamed.path)
            },
            onFailure = { err ->
                showInfo(err.message ?: "重命名失败")
            },
        )
    }

    fun openDeleteDialog(entries: List<FsEntry>? = null) {
        if (!repository.supportsWriteMutations) {
            showInfo("当前后端不支持删除")
            return
        }
        val tab = state.focusedTab
        if (tab.isReadOnlyMount) {
            showInfo("只读挂载不可删除")
            return
        }
        val targets = entries ?: tab.selectedEntries
        if (targets.isEmpty()) return
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.DeleteConfirm(
                    targets = targets,
                    isRootContext = tab.backend == AccessBackend.ROOT,
                ),
            ),
        )
    }

    fun confirmDelete(targets: List<FsEntry>) {
        if (repository.isRealFileSystem && jobManager != null) {
            setState(state.copy(activeDialog = null))
            jobManager.enqueueDelete(targets.map { it.path }, state.focusedTab.path, state.focusedTab.backend)
            return
        }
        repository.delete(targets.map { it.path }).fold(
            onSuccess = { removed ->
                setState(state.copy(activeDialog = null))
                refreshAllTabsKeepingSelection()
                showInfo("已删除 $removed 个项目")
            },
            onFailure = { err ->
                setState(state.copy(activeDialog = null))
                showInfo(err.message ?: "删除失败")
            },
        )
    }

    fun openAddRemoteDialog() {
        setState(state.copy(activeDialog = ExplorerDialogState.RemoteProfileEditor(existingProfile = null)))
    }

    fun openEditRemoteDialog(profile: RemoteProfile) {
        setState(state.copy(activeDialog = ExplorerDialogState.RemoteProfileEditor(existingProfile = profile)))
    }

    fun openShortcutsDialog() {
        setState(state.copy(activeDialog = ExplorerDialogState.ShortcutsHelp))
    }

    fun openRecursiveSearchDialog() {
        val tab = state.focusedTab
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.RecursiveSearch(
                    rootPath = tab.path,
                    backend = tab.backend,
                    includeHidden = tab.showHidden,
                ),
            ),
        )
    }

    fun navigateToSearchResult(entry: FsEntry) {
        val tab = state.focusedTab
        setState(state.copy(activeDialog = null))
        val targetDir = if (entry.isDirectory) entry.path else PathFormat.parentPath(entry.path)
        if (!entry.isDirectory) {
            pendingSelectPath[tab.id] = entry.path
        }
        // Auto-enable hidden files if target is hidden
        if (entry.isHidden && !tab.showHidden) {
            toggleHidden(state.activePane)
        }
        navigateTo(targetDir, pane = state.activePane, explicitBackend = tab.backend)
        if (!repository.isRealFileSystem && !entry.isDirectory) {
            selectSingle(entry.path, state.activePane)
        }
        showInfo("已定位: ${entry.path}")
    }

    fun openShortcutTarget(
        path: String,
        backend: AccessBackend,
        isDirectory: Boolean,
    ) {
        val norm = PathFormat.normalizePosixPath(path)
        val tab = state.activePrimaryTab
        setState(state.copy(activePane = PaneId.PRIMARY, activeDialog = null))
        val targetDir = if (isDirectory) norm else PathFormat.parentPath(norm)
        val fileName = PathFormat.fileName(norm)
        if (!isDirectory) {
            pendingSelectPath[tab.id] = norm
            if (fileName.startsWith(".") && !tab.showHidden) {
                toggleHidden(PaneId.PRIMARY)
            }
        }
        if (tab.path == targetDir && tab.backend == backend && !tab.isLoading) {
            if (!isDirectory && tab.entries.any { it.path == norm }) {
                selectSingle(norm, PaneId.PRIMARY)
            } else {
                refresh()
            }
        } else {
            navigateTo(targetDir, pane = PaneId.PRIMARY, explicitBackend = backend)
            if (!repository.isRealFileSystem && !isDirectory) {
                selectSingle(norm, PaneId.PRIMARY)
            }
        }
    }

    fun openCreateShortcutDialog(entry: FsEntry? = null, pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = entry ?: tab.selectedEntries.singleOrNull()
        if (target == null) {
            showInfo("请先选择单个文件或文件夹以创建桌面快捷方式")
            return
        }
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.CreateShortcut(
                    targetEntry = target,
                    backend = tab.backend,
                ),
            ),
        )
    }

    fun openArchiveInPane(
        entry: FsEntry,
        pane: PaneId = state.activePane,
        inNewTab: Boolean = false,
        explicitBackend: AccessBackend? = null,
        explicitReadOnlyMount: Boolean? = null,
        explicitFormat: ArchiveFormat? = null,
    ) {
        val format = explicitFormat ?: ArchiveFormat.detect(entry.name)
        if (entry.isDirectory || format == null) {
            showInfo("当前项目不是支持的归档格式 (.zip/.7z/.apk/.tar.*)")
            return
        }
        val sourceTab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val backend = explicitBackend ?: sourceTab.backend
        val isReadOnly = explicitReadOnlyMount ?: (sourceTab.isReadOnlyMount || entry.isReadOnlyMount)
        val normArchivePath = PathFormat.normalizePosixPath(entry.path)
        val parentDir = PathFormat.parentPath(normArchivePath)
        val session = ArchivePaneSession(
            archivePath = normArchivePath,
            archiveName = entry.name,
            archiveBackend = backend,
            archiveFileSizeBytes = entry.sizeBytes ?: -1L,
            format = format,
            isReadOnlyMount = isReadOnly,
        )
        if (inNewTab) {
            val id = "tab-${nextTabSeq++}"
            val newTab = buildTab(id, parentDir, backend).copy(
                archiveSession = session,
                filterQuery = "",
            )
            setState(
                state.copy(
                    primaryTabs = state.primaryTabs + newTab,
                    activePrimaryTabId = id,
                    activePane = PaneId.PRIMARY,
                    isEditingAddress = false,
                ),
            )
            if (repository.isRealFileSystem && asyncScope != null) {
                scheduleAsyncLoad(id, parentDir, backend, keepSelection = false)
            }
        } else {
            updatePaneTab(pane) { tab ->
                tab.copy(
                    archiveSession = session,
                    filterQuery = "",
                )
            }
            setState(state.copy(activePane = pane, isEditingAddress = false))
        }
    }

    fun openArchiveInSplitView(entry: FsEntry, sourcePane: PaneId = state.activePane) {
        val format = ArchiveFormat.detect(entry.name)
        if (entry.isDirectory || format == null) {
            showInfo("当前项目不是支持的归档格式")
            return
        }
        val srcTab = if (sourcePane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val targetPane = if (sourcePane == PaneId.PRIMARY) PaneId.SECONDARY else PaneId.PRIMARY
        val normArchivePath = PathFormat.normalizePosixPath(entry.path)
        val parentDir = PathFormat.parentPath(normArchivePath)
        val session = ArchivePaneSession(
            archivePath = normArchivePath,
            archiveName = entry.name,
            archiveBackend = srcTab.backend,
            archiveFileSizeBytes = entry.sizeBytes ?: -1L,
            format = format,
            isReadOnlyMount = srcTab.isReadOnlyMount || entry.isReadOnlyMount,
        )
        if (targetPane == PaneId.SECONDARY) {
            val nextSecondary = buildTab(
                id = state.secondaryTab.id,
                path = parentDir,
                backend = srcTab.backend,
                sortField = state.secondaryTab.sortField,
                sortDirection = state.secondaryTab.sortDirection,
                showHidden = state.secondaryTab.showHidden,
            ).copy(archiveSession = session)
            setState(
                state.copy(
                    secondaryTab = nextSecondary,
                    isSplitView = true,
                    activePane = PaneId.SECONDARY,
                    isEditingAddress = false,
                ),
            )
            if (repository.isRealFileSystem && asyncScope != null) {
                scheduleAsyncLoad(nextSecondary.id, parentDir, srcTab.backend, keepSelection = false)
            }
        } else {
            setState(state.copy(isSplitView = true, activePane = PaneId.PRIMARY, isEditingAddress = false))
            updatePaneTab(PaneId.PRIMARY) { tab -> tab.copy(archiveSession = session, filterQuery = "") }
        }
    }

    fun openArchiveSideBySide(pane: PaneId = state.activePane) {
        val currentTab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val arc = currentTab.archiveSession ?: return
        val parentDir = PathFormat.parentPath(arc.archivePath)
        val oppositePane = if (pane == PaneId.PRIMARY) PaneId.SECONDARY else PaneId.PRIMARY
        if (!state.isSplitView) {
            val nextSecondary = buildTab(
                id = state.secondaryTab.id,
                path = parentDir,
                backend = arc.archiveBackend,
                sortField = state.secondaryTab.sortField,
                sortDirection = state.secondaryTab.sortDirection,
                showHidden = state.secondaryTab.showHidden,
            ).copy(archiveSession = null)
            setState(
                state.copy(
                    secondaryTab = nextSecondary,
                    isSplitView = true,
                    activePane = pane,
                    isEditingAddress = false,
                ),
            )
            if (repository.isRealFileSystem && asyncScope != null) {
                scheduleAsyncLoad(nextSecondary.id, parentDir, arc.archiveBackend, keepSelection = false)
            }
        } else {
            // Already in split view: ensure opposite pane shows parent folder (exiting any archive there)
            navigateTo(parentDir, pane = oppositePane, explicitBackend = arc.archiveBackend)
            focusPane(pane)
        }
    }

    fun closeArchiveSession(pane: PaneId = state.activePane) {
        updatePaneTab(pane) { tab ->
            tab.copy(archiveSession = null, filterQuery = "")
        }
        refreshAllTabsKeepingSelection()
    }

    fun updateArchiveSession(
        pane: PaneId = state.activePane,
        transform: (ArchivePaneSession) -> ArchivePaneSession,
    ) {
        updatePaneTab(pane) { tab ->
            val cur = tab.archiveSession ?: return@updatePaneTab tab
            tab.copy(archiveSession = transform(cur))
        }
    }

    fun updateArchiveSessionByTabId(
        tabId: String,
        transform: (ArchivePaneSession) -> ArchivePaneSession,
    ) {
        updateTabById(tabId) { tab ->
            val cur = tab.archiveSession ?: return@updateTabById tab
            tab.copy(archiveSession = transform(cur))
        }
    }

    fun openArchiveDropOptionsDialog(request: ArchiveDropRequest) {
        setState(state.copy(activeDialog = ExplorerDialogState.ArchiveDropOptions(request)))
    }

    fun reloadMatchingArchiveSessions(archivePath: String) {
        val norm = PathFormat.normalizePosixPath(archivePath)
        val cur = state
        setState(
            cur.copy(
                primaryTabs = cur.primaryTabs.map { tab ->
                    val arc = tab.archiveSession
                    if (arc != null && PathFormat.normalizePosixPath(arc.archivePath) == norm) {
                        tab.copy(archiveSession = arc.copy(reloadToken = arc.reloadToken + 1))
                    } else {
                        tab
                    }
                },
                secondaryTab = cur.secondaryTab.let { sec ->
                    val arc = sec.archiveSession
                    if (arc != null && PathFormat.normalizePosixPath(arc.archivePath) == norm) {
                        sec.copy(archiveSession = arc.copy(reloadToken = arc.reloadToken + 1))
                    } else {
                        sec
                    }
                },
            ),
        )
    }

    fun openArchiveBrowserDialog(entry: FsEntry? = null, pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        openArchiveInPane(target, pane = pane, inNewTab = false)
    }

    /**
     * Opens a temporary local file extracted from inside an archive for read-only built-in preview.
     * Always binds [AccessBackend.ORDINARY] and `isReadOnlyMount = true` so previewing entries inside
     * Root/Shizuku/Remote archives reads cleanly from cacheDir without mutating the temp copy.
     */
    fun openExtractedPreviewEntry(
        localEntry: FsEntry,
        action: FileOpenAction,
        pane: PaneId = state.activePane,
    ) {
        when (action) {
            FileOpenAction.IMAGE_VIEWER -> setState(
                state.copy(
                    activeDialog = ExplorerDialogState.ImageViewer(
                        targetEntry = localEntry,
                        siblingImages = listOf(localEntry),
                        backend = AccessBackend.ORDINARY,
                    ),
                ),
            )
            FileOpenAction.PDF_VIEWER -> setState(
                state.copy(
                    activeDialog = ExplorerDialogState.PdfViewer(
                        targetEntry = localEntry,
                        backend = AccessBackend.ORDINARY,
                    ),
                ),
            )
            FileOpenAction.FONT_VIEWER -> setState(
                state.copy(
                    activeDialog = ExplorerDialogState.FontViewer(
                        targetEntry = localEntry,
                        siblingFonts = listOf(localEntry),
                        backend = AccessBackend.ORDINARY,
                    ),
                ),
            )
            FileOpenAction.TEXT_EDITOR -> setState(
                state.copy(
                    activeDialog = ExplorerDialogState.TextEditor(
                        targetEntry = localEntry,
                        backend = AccessBackend.ORDINARY,
                        isReadOnlyMount = true,
                    ),
                ),
            )
            FileOpenAction.HEX_EDITOR -> setState(
                state.copy(
                    activeDialog = ExplorerDialogState.HexEditor(
                        targetEntry = localEntry,
                        backend = AccessBackend.ORDINARY,
                        isReadOnlyMount = true,
                    ),
                ),
            )
            FileOpenAction.ARCHIVE_BROWSER -> openArchiveInPane(
                entry = localEntry,
                pane = pane,
                inNewTab = false,
                explicitBackend = AccessBackend.ORDINARY,
                explicitReadOnlyMount = true,
            )
            else -> setState(
                state.copy(
                    activeDialog = ExplorerDialogState.FileViewer(
                        targetEntry = localEntry,
                        backend = AccessBackend.ORDINARY,
                    ),
                ),
            )
        }
    }

    fun openCreateArchiveDialog(entries: List<FsEntry>? = null) {
        val tab = state.focusedTab
        if (!repository.supportsWriteMutations || tab.isReadOnlyMount) {
            showInfo("当前目录只读或不支持写入，无法打包压缩")
            return
        }
        val targets = entries ?: tab.selectedEntries
        if (targets.isEmpty()) {
            showInfo("请先选择要打包的文件或文件夹")
            return
        }
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.CreateArchive(
                    targets = targets,
                    parentDir = tab.path,
                    backend = tab.backend,
                ),
            ),
        )
    }

    fun openChecksumDialog(entry: FsEntry? = null) {
        val tab = state.focusedTab
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        if (target.isDirectory) {
            showInfo("校验和仅支持单个文件")
            return
        }
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.Checksum(
                    targetEntry = target,
                    backend = tab.backend,
                ),
            ),
        )
    }

    fun openToolMismatchDialog(
        entry: FsEntry,
        backend: AccessBackend,
        pane: PaneId,
        attemptedTarget: BuiltInOpenTarget,
        inspection: ContentInspectionResult,
        reason: String,
        suggestedTarget: BuiltInOpenTarget?,
    ) {
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.OpenToolMismatch(
                    targetEntry = entry,
                    backend = backend,
                    pane = pane,
                    attemptedTarget = attemptedTarget,
                    inspection = inspection,
                    reason = reason,
                    suggestedTarget = suggestedTarget,
                ),
            ),
        )
    }

    fun openOpenWithDialog(entry: FsEntry? = null, pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        if (target.isDirectory) {
            showInfo("打开方式仅支持单个文件")
            return
        }
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.OpenWith(
                    targetEntry = target,
                    backend = tab.backend,
                    pane = pane,
                ),
            ),
        )
    }

    fun openFileViewerDialog(entry: FsEntry? = null, pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        if (target.isDirectory) {
            showInfo("内置查看器仅支持文件")
            return
        }
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.FileViewer(
                    targetEntry = target,
                    backend = tab.backend,
                ),
            ),
        )
    }

    fun openHexEditorDialog(
        entry: FsEntry? = null,
        pane: PaneId = state.activePane,
        initialOffsetBytes: Long = 0L,
    ) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        if (target.isDirectory) {
            showInfo("内置 Hex 编辑器仅支持文件")
            return
        }
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.HexEditor(
                    targetEntry = target,
                    backend = tab.backend,
                    isReadOnlyMount = tab.isReadOnlyMount || !repository.supportsWriteMutations,
                    initialOffsetBytes = initialOffsetBytes.coerceAtLeast(0L),
                ),
            ),
        )
    }

    fun openTextEditorDialog(entry: FsEntry? = null, pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        if (target.isDirectory) {
            showInfo("内置文本编辑器仅支持文件")
            return
        }
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.TextEditor(
                    targetEntry = target,
                    backend = tab.backend,
                    isReadOnlyMount = tab.isReadOnlyMount || !repository.supportsWriteMutations,
                ),
            ),
        )
    }

    fun openImageViewerDialog(entry: FsEntry? = null, pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        if (target.isDirectory) {
            showInfo("内置图片查看器仅支持图像文件")
            return
        }
        val siblings = tab.entries.filter { !it.isDirectory && BuiltInFileRouter.isImageFileName(it.name) }
        val gallery = if (siblings.any { it.path == target.path }) siblings else listOf(target)
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.ImageViewer(
                    targetEntry = target,
                    siblingImages = gallery,
                    backend = tab.backend,
                ),
            ),
        )
    }

    fun openPdfViewerDialog(entry: FsEntry? = null, pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        if (target.isDirectory) {
            showInfo("内置 PDF 查看器仅支持 PDF 文档")
            return
        }
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.PdfViewer(
                    targetEntry = target,
                    backend = tab.backend,
                ),
            ),
        )
    }

    fun openFontViewerDialog(entry: FsEntry? = null, pane: PaneId = state.activePane) {
        val tab = if (pane == PaneId.SECONDARY && state.isSplitView) state.secondaryTab else state.activePrimaryTab
        val target = entry ?: tab.selectedEntries.singleOrNull() ?: return
        if (target.isDirectory) {
            showInfo("内置字体查看器仅支持字体文件")
            return
        }
        val siblings = tab.entries.filter { !it.isDirectory && BuiltInFileRouter.isFontFileName(it.name) }
        val gallery = if (siblings.any { it.path == target.path }) siblings else listOf(target)
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.FontViewer(
                    targetEntry = target,
                    siblingFonts = gallery,
                    backend = tab.backend,
                ),
            ),
        )
    }

    fun openBatchRenameDialog(entries: List<FsEntry>? = null) {
        val tab = state.focusedTab
        if (!repository.supportsWriteMutations || tab.isReadOnlyMount) {
            showInfo("当前目录只读或不支持重命名")
            return
        }
        val targets = entries ?: tab.selectedEntries
        if (targets.isEmpty()) {
            showInfo("请先选择要批量重命名的项目")
            return
        }
        val siblingNames = tab.rawEntries.mapTo(HashSet()) { it.name }
        setState(
            state.copy(
                activeDialog = ExplorerDialogState.BatchRename(
                    targets = targets,
                    siblingNames = siblingNames,
                    backend = tab.backend,
                ),
            ),
        )
    }

    fun confirmBatchRename(pairs: List<Pair<String, String>>) {
        val tab = state.focusedTab
        setState(state.copy(activeDialog = null))
        if (pairs.isEmpty()) return
        if (repository.isRealFileSystem && jobManager != null) {
            jobManager.enqueueBatchRename(pairs, tab.path, tab.backend)
            return
        }
        val records = mutableListOf<BatchRenameRecord>()
        pairs.forEach { (oldPath, newName) ->
            val normOld = PathFormat.normalizePosixPath(oldPath)
            repository.rename(normOld, newName).onSuccess { renamed ->
                if (normOld != renamed.path) {
                    records += BatchRenameRecord(normOld, renamed.path)
                }
            }
        }
        if (records.isNotEmpty()) {
            localUndoStack.record(UndoableFileOp.BatchRename(tab.backend, records))
        }
        refreshAllTabsKeepingSelection()
        showInfo("已完成批量重命名 (${records.size} / ${pairs.size} 项)", canQuickUndo = records.isNotEmpty())
    }

    fun undoLastFileOp() {
        if (repository.isRealFileSystem && jobManager != null) {
            jobManager.performUndo { outcome ->
                refreshAllTabsKeepingSelection()
                when (outcome) {
                    is UndoExecutionOutcome.Success -> showInfo(outcome.message, canQuickUndo = false)
                    is UndoExecutionOutcome.Blocked -> showInfo(outcome.reason, canQuickUndo = false)
                }
            }
            return
        }
        val op = localUndoStack.peekUndo()
        if (op == null) {
            showInfo("没有可撤销的文件操作")
            return
        }
        val outcome = executeMockUndo(op)
        if (outcome is UndoExecutionOutcome.Success) {
            localUndoStack.commitUndo(outcome.updatedOp)
            refreshAllTabsKeepingSelection()
            showInfo(outcome.message, canQuickUndo = false)
        } else if (outcome is UndoExecutionOutcome.Blocked) {
            showInfo(outcome.reason, canQuickUndo = false)
        }
    }

    fun redoLastFileOp() {
        if (repository.isRealFileSystem && jobManager != null) {
            jobManager.performRedo { outcome ->
                refreshAllTabsKeepingSelection()
                when (outcome) {
                    is UndoExecutionOutcome.Success -> showInfo(outcome.message, canQuickUndo = false)
                    is UndoExecutionOutcome.Blocked -> showInfo(outcome.reason, canQuickUndo = false)
                }
            }
            return
        }
        val op = localUndoStack.peekRedo()
        if (op == null) {
            showInfo("没有可重做的文件操作")
            return
        }
        val outcome = executeMockRedo(op)
        if (outcome is UndoExecutionOutcome.Success) {
            localUndoStack.commitRedo(outcome.updatedOp)
            refreshAllTabsKeepingSelection()
            showInfo(outcome.message, canQuickUndo = false)
        } else if (outcome is UndoExecutionOutcome.Blocked) {
            showInfo(outcome.reason, canQuickUndo = false)
        }
    }

    private fun executeMockUndo(op: UndoableFileOp): UndoExecutionOutcome = when (op) {
        is UndoableFileOp.Rename -> {
            repository.rename(op.newPath, PathFormat.fileName(op.oldPath)).fold(
                onSuccess = { UndoExecutionOutcome.Success("已撤销：${op.summary}", op) },
                onFailure = { UndoExecutionOutcome.Blocked(it.message ?: "撤销重命名失败") },
            )
        }
        is UndoableFileOp.BatchRename -> {
            for (item in op.items.asReversed()) {
                val res = repository.rename(item.newPath, PathFormat.fileName(item.oldPath))
                if (res.isFailure) return UndoExecutionOutcome.Blocked(res.exceptionOrNull()?.message ?: "撤销批量重命名失败")
            }
            UndoExecutionOutcome.Success("已撤销：${op.summary}", op)
        }
        is UndoableFileOp.Move -> {
            for (item in op.items.asReversed()) {
                val res = repository.paste(listOf(item.dstPath), PathFormat.parentPath(item.srcPath), move = true)
                if (res.isFailure) return UndoExecutionOutcome.Blocked(res.exceptionOrNull()?.message ?: "撤销移动失败")
            }
            UndoExecutionOutcome.Success("已撤销：${op.summary}", op)
        }
        is UndoableFileOp.Copy -> {
            repository.delete(op.items.map { it.dstPath }).fold(
                onSuccess = { UndoExecutionOutcome.Success("已撤销：${op.summary}", op) },
                onFailure = { UndoExecutionOutcome.Blocked(it.message ?: "撤销复制失败") },
            )
        }
        is UndoableFileOp.CreateItem -> {
            repository.delete(listOf(op.path)).fold(
                onSuccess = { UndoExecutionOutcome.Success("已撤销：${op.summary}", op) },
                onFailure = { UndoExecutionOutcome.Blocked(it.message ?: "撤销新建失败") },
            )
        }
    }

    private fun executeMockRedo(op: UndoableFileOp): UndoExecutionOutcome = when (op) {
        is UndoableFileOp.Rename -> {
            repository.rename(op.oldPath, PathFormat.fileName(op.newPath)).fold(
                onSuccess = { UndoExecutionOutcome.Success("已重做：${op.summary}", op) },
                onFailure = { UndoExecutionOutcome.Blocked(it.message ?: "重做重命名失败") },
            )
        }
        is UndoableFileOp.BatchRename -> {
            for (item in op.items) {
                val res = repository.rename(item.oldPath, PathFormat.fileName(item.newPath))
                if (res.isFailure) return UndoExecutionOutcome.Blocked(res.exceptionOrNull()?.message ?: "重做批量重命名失败")
            }
            UndoExecutionOutcome.Success("已重做：${op.summary}", op)
        }
        is UndoableFileOp.Move -> {
            for (item in op.items) {
                val res = repository.paste(listOf(item.srcPath), PathFormat.parentPath(item.dstPath), move = true)
                if (res.isFailure) return UndoExecutionOutcome.Blocked(res.exceptionOrNull()?.message ?: "重做移动失败")
            }
            UndoExecutionOutcome.Success("已重做：${op.summary}", op)
        }
        is UndoableFileOp.Copy -> {
            for (item in op.items) {
                val res = repository.paste(listOf(item.srcPath), PathFormat.parentPath(item.dstPath), move = false)
                if (res.isFailure) return UndoExecutionOutcome.Blocked(res.exceptionOrNull()?.message ?: "重做复制失败")
            }
            UndoExecutionOutcome.Success("已重做：${op.summary}", op)
        }
        is UndoableFileOp.CreateItem -> {
            val parent = PathFormat.parentPath(op.path)
            val name = PathFormat.fileName(op.path)
            val res = if (op.isDirectory) repository.createDirectory(parent, name) else repository.createFile(parent, name)
            res.fold(
                onSuccess = { UndoExecutionOutcome.Success("已重做：${op.summary}", op) },
                onFailure = { UndoExecutionOutcome.Blocked(it.message ?: "重做新建失败") },
            )
        }
    }

    fun openExitAppConfirmDialog() {
        setState(state.copy(activeDialog = ExplorerDialogState.ExitAppConfirm))
    }

    fun dismissDialog() {
        setState(state.copy(activeDialog = null))
    }

    fun resizeColumn(columnKey: String, deltaDp: Float) {
        val cur = state.columnWidths
        setState(
            state.copy(
                columnWidths = when (columnKey) {
                    "modified" -> cur.copy(modifiedWidthDp = (cur.modifiedWidthDp + deltaDp).coerceIn(96f, 220f))
                    "type" -> cur.copy(typeWidthDp = (cur.typeWidthDp + deltaDp).coerceIn(76f, 180f))
                    "mode" -> cur.copy(modeWidthDp = (cur.modeWidthDp + deltaDp).coerceIn(76f, 148f))
                    "owner" -> cur.copy(ownerWidthDp = (cur.ownerWidthDp + deltaDp).coerceIn(88f, 200f))
                    "size" -> cur.copy(sizeWidthDp = (cur.sizeWidthDp + deltaDp).coerceIn(64f, 140f))
                    else -> cur
                },
            ),
        )
    }

    fun showInfo(message: String, canQuickUndo: Boolean = false) {
        setState(state.copy(infoMessage = message, infoCanQuickUndo = canQuickUndo))
    }

    fun dismissInfo() {
        setState(state.copy(infoMessage = null, infoCanQuickUndo = false))
    }
}

internal fun resolveCutPathsForBackend(
    clipboard: ClipboardState?,
    backend: AccessBackend,
): Set<String> {
    if (clipboard == null || clipboard.mode != ClipboardMode.CUT || clipboard.sourceBackend != backend) {
        return emptySet()
    }
    return clipboard.sourcePaths.toSet()
}
