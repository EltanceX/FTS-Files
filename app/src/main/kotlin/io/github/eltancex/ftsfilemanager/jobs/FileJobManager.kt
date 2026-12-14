package io.github.eltancex.ftsfilemanager.jobs

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class FileJobManager(
    private val executor: LocalFileJobExecutor = LocalFileJobExecutor(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val opsResolver: ((AccessBackend, AccessBackend) -> PosixOpsAdapter)? = null,
    private val dualOpsResolver: ((AccessBackend, AccessBackend) -> Pair<PosixOpsAdapter, PosixOpsAdapter>)? = null,
    private val onForegroundNeeded: ((Boolean) -> Unit)? = null,
    private val isBackendAvailable: ((AccessBackend) -> Boolean)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val serialMutex = Mutex()
    private val seq = AtomicLong(1L)
    private val controls = ConcurrentHashMap<String, JobControlHandle>()
    private var pendingConflictDeferred: CompletableDeferred<ConflictDecision>? = null
    private val mutationListeners = ConcurrentHashMap.newKeySet<(FileJobSnapshot) -> Unit>()

    private val _uiState = MutableStateFlow(JobManagerUiState())
    val uiState: StateFlow<JobManagerUiState> = _uiState.asStateFlow()

    val undoStack: FileUndoStack = FileUndoStack()
    val undoState: StateFlow<UndoStackUiState> = undoStack.uiState
    private val defaultOrdinaryOps: PosixOpsAdapter = DefaultPosixOpsAdapter()

    fun addMutationListener(listener: (FileJobSnapshot) -> Unit) {
        mutationListeners += listener
    }

    fun removeMutationListener(listener: (FileJobSnapshot) -> Unit) {
        mutationListeners -= listener
    }

    fun enqueueCopy(
        sourcePaths: List<String>,
        targetDirPath: String,
        sourceBackend: AccessBackend = AccessBackend.ORDINARY,
        targetBackend: AccessBackend = AccessBackend.ORDINARY,
    ): String = enqueue(
        kind = FileJobKind.COPY,
        title = "复制 ${sourcePaths.size} 项 → ${PathFormat.fileName(targetDirPath)}",
        request = FileJobRequest.Copy(sourcePaths, targetDirPath, sourceBackend, targetBackend),
    )

    fun enqueueMove(
        sourcePaths: List<String>,
        targetDirPath: String,
        sourceBackend: AccessBackend = AccessBackend.ORDINARY,
        targetBackend: AccessBackend = AccessBackend.ORDINARY,
    ): String = enqueue(
        kind = FileJobKind.MOVE,
        title = "移动 ${sourcePaths.size} 项 → ${PathFormat.fileName(targetDirPath)}",
        request = FileJobRequest.Move(sourcePaths, targetDirPath, sourceBackend, targetBackend),
    )

    fun enqueueDelete(
        targetPaths: List<String>,
        parentDirPath: String?,
        backend: AccessBackend = AccessBackend.ORDINARY,
    ): String = enqueue(
        kind = FileJobKind.DELETE,
        title = "删除 ${targetPaths.size} 个项目",
        request = FileJobRequest.Delete(targetPaths, parentDirPath, backend, backend),
    )

    fun enqueueCreateDirectory(
        parentDirPath: String,
        name: String,
        backend: AccessBackend = AccessBackend.ORDINARY,
    ): String = enqueue(
        kind = FileJobKind.CREATE_DIR,
        title = "新建文件夹: $name",
        request = FileJobRequest.CreateDirectory(parentDirPath, name, backend, backend),
    )

    fun enqueueCreateFile(
        parentDirPath: String,
        name: String,
        backend: AccessBackend = AccessBackend.ORDINARY,
    ): String = enqueue(
        kind = FileJobKind.CREATE_FILE,
        title = "新建文件: $name",
        request = FileJobRequest.CreateFile(parentDirPath, name, backend, backend),
    )

    fun enqueueRename(
        sourcePath: String,
        newName: String,
        backend: AccessBackend = AccessBackend.ORDINARY,
    ): String = enqueue(
        kind = FileJobKind.RENAME,
        title = "重命名 → $newName",
        request = FileJobRequest.Rename(sourcePath, newName, PathFormat.parentPath(sourcePath), backend, backend),
    )

    fun enqueueBatchRename(
        pairs: List<Pair<String, String>>,
        parentDirPath: String,
        backend: AccessBackend = AccessBackend.ORDINARY,
    ): String = enqueue(
        kind = FileJobKind.BATCH_RENAME,
        title = "批量重命名 ${pairs.size} 项",
        request = FileJobRequest.BatchRename(pairs, parentDirPath, backend, backend),
    )

    fun resolveSingleOps(backend: AccessBackend): PosixOpsAdapter {
        if (backend == AccessBackend.ORDINARY) return defaultOrdinaryOps
        return dualOpsResolver?.invoke(backend, backend)?.first
            ?: opsResolver?.invoke(backend, backend)
            ?: defaultOrdinaryOps
    }

    fun performUndo(onComplete: (UndoExecutionOutcome) -> Unit) {
        val op = undoStack.peekUndo()
        if (op == null) {
            onComplete(UndoExecutionOutcome.Blocked("没有可撤销的文件操作"))
            return
        }
        undoStack.setBusy(true)
        scope.launch {
            val outcome = serialMutex.withLock {
                try {
                    val res = FileUndoEngine.undo(
                        op = op,
                        isBackendAvailable = { backend ->
                            backend == AccessBackend.ORDINARY || (isBackendAvailable?.invoke(backend) ?: true)
                        },
                        opsFor = ::resolveSingleOps,
                    )
                    if (res is UndoExecutionOutcome.Success) {
                        undoStack.commitUndo(res.updatedOp)
                    }
                    res
                } catch (e: Exception) {
                    UndoExecutionOutcome.Blocked("撤销失败：${e.message ?: "未知错误"}")
                } finally {
                    undoStack.setBusy(false)
                }
            }
            onComplete(outcome)
        }
    }

    fun performRedo(onComplete: (UndoExecutionOutcome) -> Unit) {
        val op = undoStack.peekRedo()
        if (op == null) {
            onComplete(UndoExecutionOutcome.Blocked("没有可重做的文件操作"))
            return
        }
        undoStack.setBusy(true)
        scope.launch {
            val outcome = serialMutex.withLock {
                try {
                    val res = FileUndoEngine.redo(
                        op = op,
                        isBackendAvailable = { backend ->
                            backend == AccessBackend.ORDINARY || (isBackendAvailable?.invoke(backend) ?: true)
                        },
                        opsFor = ::resolveSingleOps,
                    )
                    if (res is UndoExecutionOutcome.Success) {
                        undoStack.commitRedo(res.updatedOp)
                    }
                    res
                } catch (e: Exception) {
                    UndoExecutionOutcome.Blocked("重做失败：${e.message ?: "未知错误"}")
                } finally {
                    undoStack.setBusy(false)
                }
            }
            onComplete(outcome)
        }
    }

    private fun enqueue(
        kind: FileJobKind,
        title: String,
        request: FileJobRequest,
    ): String {
        val jobId = "job-${seq.getAndIncrement()}"
        val control = JobControlHandle()
        controls[jobId] = control
        val initial = FileJobSnapshot(
            id = jobId,
            kind = kind,
            title = title,
            targetDirPath = request.targetDirPath,
            status = FileJobStatus.QUEUED,
        )

        _uiState.update { state ->
            state.copy(
                jobs = (listOf(initial) + state.jobs).take(12),
                isPanelExpanded = true,
            )
        }

        val promoteToForeground = kind == FileJobKind.COPY || kind == FileJobKind.MOVE || kind == FileJobKind.DELETE
        val foregroundPromotionJob = if (promoteToForeground && onForegroundNeeded != null) {
            scope.launch {
                delay(250L)
                if (_uiState.value.hasActiveJobs) {
                    onForegroundNeeded.invoke(true)
                }
            }
        } else {
            null
        }

        scope.launch {
            serialMutex.withLock {
                try {
                    val activeExecutor = when {
                        dualOpsResolver != null &&
                            (request.sourceBackend != AccessBackend.ORDINARY || request.targetBackend != AccessBackend.ORDINARY) -> {
                            val (srcOps, dstOps) = dualOpsResolver.invoke(request.sourceBackend, request.targetBackend)
                            LocalFileJobExecutor(ops = dstOps, sourceOps = srcOps, targetOps = dstOps)
                        }
                        opsResolver != null &&
                            (request.sourceBackend != AccessBackend.ORDINARY || request.targetBackend != AccessBackend.ORDINARY) -> {
                            LocalFileJobExecutor(ops = opsResolver.invoke(request.sourceBackend, request.targetBackend))
                        }
                        else -> executor
                    }
                    val finalSnapshot = activeExecutor.execute(
                        jobId = jobId,
                        initialSnapshot = initial,
                        request = request,
                        control = control,
                        onUpdate = { snap -> updateJobSnapshot(snap) },
                        onConflict = { prompt -> awaitConflictDecision(prompt) },
                    )
                    controls.remove(jobId)
                    finalSnapshot.undoableOp?.let { op ->
                        undoStack.record(op)
                    }
                    updateJobSnapshot(finalSnapshot)
                    mutationListeners.forEach { it(finalSnapshot) }
                } catch (err: Exception) {
                    val failedSnap = initial.copy(
                        status = FileJobStatus.FAILED,
                        errorSummary = err.message ?: "特权任务初始化失败",
                        failedItems = listOf(err.message ?: "未知错误"),
                    )
                    controls.remove(jobId)
                    updateJobSnapshot(failedSnap)
                    mutationListeners.forEach { it(failedSnap) }
                } finally {
                    foregroundPromotionJob?.cancel()
                }
            }
        }
        return jobId
    }

    private suspend fun awaitConflictDecision(prompt: ConflictPrompt): ConflictDecision {
        val deferred = CompletableDeferred<ConflictDecision>()
        pendingConflictDeferred = deferred
        _uiState.update { it.copy(activeConflict = prompt) }
        return try {
            deferred.await()
        } finally {
            pendingConflictDeferred = null
            _uiState.update { it.copy(activeConflict = null) }
        }
    }

    fun resolveConflict(decision: ConflictDecision) {
        pendingConflictDeferred?.complete(decision)
    }

    fun togglePause(jobId: String) {
        val handle = controls[jobId] ?: return
        val next = !handle.paused.get()
        handle.paused.set(next)
    }

    fun cancelJob(jobId: String) {
        val handle = controls[jobId] ?: return
        handle.cancelled.set(true)
        handle.paused.set(false)
        if (_uiState.value.activeConflict?.jobId == jobId) {
            pendingConflictDeferred?.complete(ConflictDecision(ConflictAction.SKIP, applyToAll = true))
        }
    }

    fun cancelAllActive() {
        _uiState.value.activeJobs.forEach { cancelJob(it.id) }
    }

    fun dismissJob(jobId: String) {
        _uiState.update { state ->
            state.copy(jobs = state.jobs.filterNot { it.id == jobId && !it.isActive })
        }
    }

    fun clearFinishedJobs() {
        _uiState.update { state ->
            state.copy(jobs = state.jobs.filter { it.isActive })
        }
    }

    fun togglePanelExpanded() {
        _uiState.update { it.copy(isPanelExpanded = !it.isPanelExpanded) }
    }

    private fun updateJobSnapshot(snapshot: FileJobSnapshot) {
        _uiState.update { state ->
            state.copy(
                jobs = state.jobs.map { if (it.id == snapshot.id) snapshot else it },
            )
        }
    }

    companion object {
        @Volatile
        private var sharedInstance: FileJobManager? = null

        fun getShared(
            opsResolver: ((AccessBackend, AccessBackend) -> PosixOpsAdapter)? = null,
            dualOpsResolver: ((AccessBackend, AccessBackend) -> Pair<PosixOpsAdapter, PosixOpsAdapter>)? = null,
            onForegroundNeeded: ((Boolean) -> Unit)? = null,
            isBackendAvailable: ((AccessBackend) -> Boolean)? = null,
        ): FileJobManager {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: FileJobManager(
                    opsResolver = opsResolver,
                    dualOpsResolver = dualOpsResolver,
                    onForegroundNeeded = onForegroundNeeded,
                    isBackendAvailable = isBackendAvailable,
                ).also {
                    sharedInstance = it
                }
            }
        }
    }
}
