package io.github.eltancex.ftsfilemanager.jobs

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

data class BatchRenameRecord(
    val oldPath: String,
    val newPath: String,
)

data class MoveUndoRecord(
    val srcPath: String,
    val dstPath: String,
    val srcBackend: AccessBackend,
    val dstBackend: AccessBackend,
    val isDirectory: Boolean,
)

data class CopyUndoRecord(
    val srcPath: String,
    val dstPath: String,
    val srcBackend: AccessBackend,
    val dstBackend: AccessBackend,
    val isDirectory: Boolean,
    val snapshotSizeBytes: Long?,
    val snapshotMtimeMs: Long?,
)

sealed interface UndoableFileOp {
    val summary: String
    val involvedBackends: Set<AccessBackend>

    data class Rename(
        val backend: AccessBackend,
        val oldPath: String,
        val newPath: String,
    ) : UndoableFileOp {
        override val summary: String
            get() = "重命名 ${PathFormat.fileName(oldPath)} → ${PathFormat.fileName(newPath)}"
        override val involvedBackends: Set<AccessBackend> = setOf(backend)
    }

    data class BatchRename(
        val backend: AccessBackend,
        val items: List<BatchRenameRecord>,
    ) : UndoableFileOp {
        override val summary: String
            get() = if (items.size == 1) {
                val single = items.first()
                "重命名 ${PathFormat.fileName(single.oldPath)} → ${PathFormat.fileName(single.newPath)}"
            } else {
                "批量重命名 ${items.size} 项"
            }
        override val involvedBackends: Set<AccessBackend> = setOf(backend)
    }

    data class Move(
        val items: List<MoveUndoRecord>,
    ) : UndoableFileOp {
        override val summary: String
            get() = if (items.size == 1) {
                val single = items.first()
                val dstDir = PathFormat.fileName(PathFormat.parentPath(single.dstPath)).ifBlank { "/" }
                "移动 ${PathFormat.fileName(single.srcPath)} → $dstDir"
            } else {
                val dstDir = PathFormat.fileName(PathFormat.parentPath(items.first().dstPath)).ifBlank { "/" }
                "移动 ${items.size} 项 → $dstDir"
            }
        override val involvedBackends: Set<AccessBackend>
            get() = items.flatMapTo(LinkedHashSet()) { listOf(it.srcBackend, it.dstBackend) }
    }

    data class Copy(
        val items: List<CopyUndoRecord>,
    ) : UndoableFileOp {
        override val summary: String
            get() = if (items.size == 1) {
                val single = items.first()
                "复制 ${PathFormat.fileName(single.srcPath)} → ${PathFormat.fileName(single.dstPath)}"
            } else {
                val dstDir = PathFormat.fileName(PathFormat.parentPath(items.first().dstPath)).ifBlank { "/" }
                "复制 ${items.size} 项 → $dstDir"
            }
        override val involvedBackends: Set<AccessBackend>
            get() = items.flatMapTo(LinkedHashSet()) { listOf(it.srcBackend, it.dstBackend) }
    }

    data class CreateItem(
        val backend: AccessBackend,
        val path: String,
        val isDirectory: Boolean,
    ) : UndoableFileOp {
        override val summary: String
            get() = if (isDirectory) {
                "新建文件夹 ${PathFormat.fileName(path)}"
            } else {
                "新建空文件 ${PathFormat.fileName(path)}"
            }
        override val involvedBackends: Set<AccessBackend> = setOf(backend)
    }
}

data class UndoStackUiState(
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoCount: Int = 0,
    val redoCount: Int = 0,
    val nextUndoLabel: String? = null,
    val nextRedoLabel: String? = null,
    val isBusy: Boolean = false,
)

class FileUndoStack(
    private val maxHistory: Int = 50,
) {
    private val lock = Any()
    private val undoList = ArrayDeque<UndoableFileOp>()
    private val redoList = ArrayDeque<UndoableFileOp>()
    private var busy = false

    private val _uiState = MutableStateFlow(UndoStackUiState())
    val uiState: StateFlow<UndoStackUiState> = _uiState.asStateFlow()

    fun record(op: UndoableFileOp) {
        synchronized(lock) {
            undoList.addLast(op)
            while (undoList.size > maxHistory) {
                undoList.removeFirst()
            }
            redoList.clear()
            publishLocked()
        }
    }

    fun peekUndo(): UndoableFileOp? = synchronized(lock) { undoList.lastOrNull() }

    fun peekRedo(): UndoableFileOp? = synchronized(lock) { redoList.lastOrNull() }

    fun setBusy(isBusy: Boolean) {
        synchronized(lock) {
            if (busy == isBusy) return
            busy = isBusy
            publishLocked()
        }
    }

    fun commitUndo(updatedOp: UndoableFileOp? = null) {
        synchronized(lock) {
            val popped = undoList.removeLastOrNull() ?: return
            redoList.addLast(updatedOp ?: popped)
            while (redoList.size > maxHistory) {
                redoList.removeFirst()
            }
            publishLocked()
        }
    }

    fun commitRedo(updatedOp: UndoableFileOp? = null) {
        synchronized(lock) {
            val popped = redoList.removeLastOrNull() ?: return
            undoList.addLast(updatedOp ?: popped)
            while (undoList.size > maxHistory) {
                undoList.removeFirst()
            }
            publishLocked()
        }
    }

    fun clear() {
        synchronized(lock) {
            undoList.clear()
            redoList.clear()
            busy = false
            publishLocked()
        }
    }

    private fun publishLocked() {
        _uiState.value = UndoStackUiState(
            canUndo = undoList.isNotEmpty() && !busy,
            canRedo = redoList.isNotEmpty() && !busy,
            undoCount = undoList.size,
            redoCount = redoList.size,
            nextUndoLabel = undoList.lastOrNull()?.summary,
            nextRedoLabel = redoList.lastOrNull()?.summary,
            isBusy = busy,
        )
    }
}

sealed interface UndoExecutionOutcome {
    data class Success(
        val message: String,
        val updatedOp: UndoableFileOp,
        val affectedPaths: List<String> = emptyList(),
    ) : UndoExecutionOutcome

    data class Blocked(
        val reason: String,
    ) : UndoExecutionOutcome
}

object FileUndoEngine {
    private const val STREAM_BUFFER_BYTES = 256 * 1024

    fun undo(
        op: UndoableFileOp,
        isBackendAvailable: (AccessBackend) -> Boolean,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        checkBackends(op.involvedBackends, isBackendAvailable)?.let { return it }
        return when (op) {
            is UndoableFileOp.Rename -> undoRename(op, opsFor)
            is UndoableFileOp.BatchRename -> undoBatchRename(op, opsFor)
            is UndoableFileOp.Move -> undoMove(op, opsFor)
            is UndoableFileOp.Copy -> undoCopy(op, opsFor)
            is UndoableFileOp.CreateItem -> undoCreateItem(op, opsFor)
        }
    }

    fun redo(
        op: UndoableFileOp,
        isBackendAvailable: (AccessBackend) -> Boolean,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        checkBackends(op.involvedBackends, isBackendAvailable)?.let { return it }
        return when (op) {
            is UndoableFileOp.Rename -> redoRename(op, opsFor)
            is UndoableFileOp.BatchRename -> redoBatchRename(op, opsFor)
            is UndoableFileOp.Move -> redoMove(op, opsFor)
            is UndoableFileOp.Copy -> redoCopy(op, opsFor)
            is UndoableFileOp.CreateItem -> redoCreateItem(op, opsFor)
        }
    }

    private fun checkBackends(
        backends: Set<AccessBackend>,
        isBackendAvailable: (AccessBackend) -> Boolean,
    ): UndoExecutionOutcome.Blocked? {
        for (backend in backends) {
            if (!isBackendAvailable(backend)) {
                return UndoExecutionOutcome.Blocked(
                    "操作涉及「${backend.displayLabel}」，请先显式重新连接该后端后再撤销/重做",
                )
            }
        }
        return null
    }

    private fun undoRename(
        op: UndoableFileOp.Rename,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        val ops = opsFor(op.backend)
        if (!ops.existsNoFollow(op.newPath)) {
            return UndoExecutionOutcome.Blocked("无法撤销：目标「${PathFormat.fileName(op.newPath)}」已不存在")
        }
        if (ops.existsNoFollow(op.oldPath)) {
            return UndoExecutionOutcome.Blocked("无法撤销：原位置「${PathFormat.fileName(op.oldPath)}」已被其他文件占用")
        }
        val rc = ops.rename(op.newPath, op.oldPath, replaceExisting = false)
        if (rc != 0) {
            return UndoExecutionOutcome.Blocked("撤销重命名失败 (errno=$rc)")
        }
        return UndoExecutionOutcome.Success(
            message = "已撤销：${op.summary}",
            updatedOp = op,
            affectedPaths = listOf(op.oldPath),
        )
    }

    private fun redoRename(
        op: UndoableFileOp.Rename,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        val ops = opsFor(op.backend)
        if (!ops.existsNoFollow(op.oldPath)) {
            return UndoExecutionOutcome.Blocked("无法重做：源文件「${PathFormat.fileName(op.oldPath)}」已不存在")
        }
        if (ops.existsNoFollow(op.newPath)) {
            return UndoExecutionOutcome.Blocked("无法重做：目标位置「${PathFormat.fileName(op.newPath)}」已被占用")
        }
        val rc = ops.rename(op.oldPath, op.newPath, replaceExisting = false)
        if (rc != 0) {
            return UndoExecutionOutcome.Blocked("重做重命名失败 (errno=$rc)")
        }
        return UndoExecutionOutcome.Success(
            message = "已重做：${op.summary}",
            updatedOp = op,
            affectedPaths = listOf(op.newPath),
        )
    }

    private fun undoBatchRename(
        op: UndoableFileOp.BatchRename,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        val ops = opsFor(op.backend)
        val steps = op.items.asReversed().map { it.newPath to it.oldPath }
        return applyBatchRenameSteps(ops, steps)?.let { UndoExecutionOutcome.Blocked(it) }
            ?: UndoExecutionOutcome.Success(
                message = "已撤销：${op.summary}",
                updatedOp = op,
                affectedPaths = op.items.map { it.oldPath },
            )
    }

    private fun redoBatchRename(
        op: UndoableFileOp.BatchRename,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        val ops = opsFor(op.backend)
        val steps = op.items.map { it.oldPath to it.newPath }
        return applyBatchRenameSteps(ops, steps)?.let { UndoExecutionOutcome.Blocked(it) }
            ?: UndoExecutionOutcome.Success(
                message = "已重做：${op.summary}",
                updatedOp = op,
                affectedPaths = op.items.map { it.newPath },
            )
    }

    /**
     * Validates and applies a multi-item rename transaction using a two-phase temp hop when any
     * destination collides with another source in the same batch (e.g., swaps or chain renames).
     */
    private fun applyBatchRenameSteps(
        ops: PosixOpsAdapter,
        steps: List<Pair<String, String>>,
    ): String? {
        if (steps.isEmpty()) return "批量重命名记录为空"
        val sourceSet = steps.map { it.first }.toSet()
        for ((src, dst) in steps) {
            if (!ops.existsNoFollow(src)) {
                return "无法执行：项「${PathFormat.fileName(src)}」已不存在"
            }
            if (dst != src && dst !in sourceSet && ops.existsNoFollow(dst)) {
                return "无法执行：目标「${PathFormat.fileName(dst)}」已被外部文件占用"
            }
        }
        val needsTwoPhase = steps.any { (src, dst) -> dst != src && dst in sourceSet }
        if (!needsTwoPhase) {
            val done = mutableListOf<Pair<String, String>>()
            for ((src, dst) in steps) {
                if (src == dst) continue
                val rc = ops.rename(src, dst, replaceExisting = false)
                if (rc != 0) {
                    done.asReversed().forEach { (s, d) -> ops.rename(d, s, replaceExisting = false) }
                    return "批量重命名执行失败：${PathFormat.fileName(src)} (errno=$rc)"
                }
                done += src to dst
            }
            return null
        }

        // Two-phase rename via unique temporary siblings so swaps/chains never collide
        val tempHops = mutableListOf<Triple<String, String, String>>()
        for ((src, dst) in steps) {
            if (src == dst) continue
            val parent = PathFormat.parentPath(src)
            val tmp = PathFormat.childPath(parent, ".fts-undo-${UUID.randomUUID().toString().take(8)}-${PathFormat.fileName(src)}")
            val rc = ops.rename(src, tmp, replaceExisting = false)
            if (rc != 0) {
                tempHops.asReversed().forEach { (origSrc, tmpPath, _) -> ops.rename(tmpPath, origSrc, replaceExisting = false) }
                return "批量重命名准备阶段失败：${PathFormat.fileName(src)} (errno=$rc)"
            }
            tempHops += Triple(src, tmp, dst)
        }
        val committed = mutableListOf<Triple<String, String, String>>()
        for (hop in tempHops) {
            val (_, tmp, dst) = hop
            val rc = ops.rename(tmp, dst, replaceExisting = false)
            if (rc != 0) {
                // Roll back committed hops to temp and all temps back to original sources
                committed.asReversed().forEach { (_, t, d) -> ops.rename(d, t, replaceExisting = false) }
                tempHops.asReversed().forEach { (origSrc, t, _) -> ops.rename(t, origSrc, replaceExisting = false) }
                return "批量重命名提交阶段失败：${PathFormat.fileName(dst)} (errno=$rc)"
            }
            committed += hop
        }
        return null
    }

    private fun undoMove(
        op: UndoableFileOp.Move,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        // Pre-validate every item before touching disk
        for (item in op.items) {
            val dstOps = opsFor(item.dstBackend)
            val srcOps = opsFor(item.srcBackend)
            if (!dstOps.existsNoFollow(item.dstPath)) {
                return UndoExecutionOutcome.Blocked("无法撤销移动：「${PathFormat.fileName(item.dstPath)}」已不存在")
            }
            if (srcOps.existsNoFollow(item.srcPath)) {
                return UndoExecutionOutcome.Blocked("无法撤销移动：原路径「${PathFormat.fileName(item.srcPath)}」已被新文件占用")
            }
            val origParent = PathFormat.parentPath(item.srcPath)
            if (!srcOps.existsNoFollow(origParent) || !srcOps.isDirectoryNoFollow(origParent)) {
                return UndoExecutionOutcome.Blocked("无法撤销移动：原目录「$origParent」已不存在")
            }
        }
        for (item in op.items.asReversed()) {
            val fromOps = opsFor(item.dstBackend)
            val toOps = opsFor(item.srcBackend)
            try {
                moveSingleNoReplace(fromOps, toOps, item.dstPath, item.srcPath)
            } catch (e: Exception) {
                return UndoExecutionOutcome.Blocked("撤销移动失败：${e.message ?: "未知错误"}")
            }
        }
        return UndoExecutionOutcome.Success(
            message = "已撤销：${op.summary}",
            updatedOp = op,
            affectedPaths = op.items.map { it.srcPath },
        )
    }

    private fun redoMove(
        op: UndoableFileOp.Move,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        for (item in op.items) {
            val srcOps = opsFor(item.srcBackend)
            val dstOps = opsFor(item.dstBackend)
            if (!srcOps.existsNoFollow(item.srcPath)) {
                return UndoExecutionOutcome.Blocked("无法重做移动：「${PathFormat.fileName(item.srcPath)}」已不存在")
            }
            if (dstOps.existsNoFollow(item.dstPath)) {
                return UndoExecutionOutcome.Blocked("无法重做移动：目标「${PathFormat.fileName(item.dstPath)}」已被占用")
            }
            val dstParent = PathFormat.parentPath(item.dstPath)
            if (!dstOps.existsNoFollow(dstParent) || !dstOps.isDirectoryNoFollow(dstParent)) {
                return UndoExecutionOutcome.Blocked("无法重做移动：目标目录「$dstParent」已不存在")
            }
        }
        for (item in op.items) {
            val fromOps = opsFor(item.srcBackend)
            val toOps = opsFor(item.dstBackend)
            try {
                moveSingleNoReplace(fromOps, toOps, item.srcPath, item.dstPath)
            } catch (e: Exception) {
                return UndoExecutionOutcome.Blocked("重做移动失败：${e.message ?: "未知错误"}")
            }
        }
        return UndoExecutionOutcome.Success(
            message = "已重做：${op.summary}",
            updatedOp = op,
            affectedPaths = op.items.map { it.dstPath },
        )
    }

    private fun undoCopy(
        op: UndoableFileOp.Copy,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        // Strict safety guard: never delete a copied file if the user modified it after copying
        for (item in op.items) {
            val dstOps = opsFor(item.dstBackend)
            if (!dstOps.existsNoFollow(item.dstPath)) {
                return UndoExecutionOutcome.Blocked("无法撤销复制：副本「${PathFormat.fileName(item.dstPath)}」已不存在")
            }
            if (!item.isDirectory && !dstOps.isSymlink(item.dstPath)) {
                if (dstOps.isDirectoryNoFollow(item.dstPath)) {
                    return UndoExecutionOutcome.Blocked("无法撤销复制：副本「${PathFormat.fileName(item.dstPath)}」类型已变化")
                }
                val curSize = dstOps.fileSizeNoFollow(item.dstPath)
                if (item.snapshotSizeBytes != null && curSize != null && curSize != item.snapshotSizeBytes) {
                    return UndoExecutionOutcome.Blocked("副本「${PathFormat.fileName(item.dstPath)}」大小已变化，已中止撤销以防数据丢失")
                }
                val curMtime = dstOps.lastModifiedMsNoFollow(item.dstPath)
                if (item.snapshotMtimeMs != null && curMtime != null && curMtime != item.snapshotMtimeMs) {
                    return UndoExecutionOutcome.Blocked("副本「${PathFormat.fileName(item.dstPath)}」已被修改，已中止撤销以防数据丢失")
                }
            }
        }
        for (item in op.items.asReversed()) {
            val dstOps = opsFor(item.dstBackend)
            try {
                deleteRecursiveStrict(dstOps, item.dstPath)
            } catch (e: Exception) {
                return UndoExecutionOutcome.Blocked("撤销复制失败：${e.message ?: "无法移除副本"}")
            }
        }
        return UndoExecutionOutcome.Success(
            message = "已撤销：${op.summary}",
            updatedOp = op,
            affectedPaths = op.items.map { PathFormat.parentPath(it.dstPath) },
        )
    }

    private fun redoCopy(
        op: UndoableFileOp.Copy,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        for (item in op.items) {
            val srcOps = opsFor(item.srcBackend)
            val dstOps = opsFor(item.dstBackend)
            if (!srcOps.existsNoFollow(item.srcPath)) {
                return UndoExecutionOutcome.Blocked("无法重做复制：源文件「${PathFormat.fileName(item.srcPath)}」已不存在")
            }
            if (dstOps.existsNoFollow(item.dstPath)) {
                return UndoExecutionOutcome.Blocked("无法重做复制：目标「${PathFormat.fileName(item.dstPath)}」已被占用")
            }
            val dstParent = PathFormat.parentPath(item.dstPath)
            if (!dstOps.existsNoFollow(dstParent) || !dstOps.isDirectoryNoFollow(dstParent)) {
                return UndoExecutionOutcome.Blocked("无法重做复制：目标目录「$dstParent」已不存在")
            }
        }
        val refreshedItems = mutableListOf<CopyUndoRecord>()
        for (item in op.items) {
            val srcOps = opsFor(item.srcBackend)
            val dstOps = opsFor(item.dstBackend)
            try {
                copySingleNoReplace(srcOps, dstOps, item.srcPath, item.dstPath)
                val isDir = dstOps.isDirectoryNoFollow(item.dstPath)
                refreshedItems += item.copy(
                    isDirectory = isDir,
                    snapshotSizeBytes = if (isDir) null else dstOps.fileSizeNoFollow(item.dstPath),
                    snapshotMtimeMs = dstOps.lastModifiedMsNoFollow(item.dstPath),
                )
            } catch (e: Exception) {
                return UndoExecutionOutcome.Blocked("重做复制失败：${e.message ?: "未知错误"}")
            }
        }
        return UndoExecutionOutcome.Success(
            message = "已重做：${op.summary}",
            updatedOp = UndoableFileOp.Copy(refreshedItems),
            affectedPaths = refreshedItems.map { it.dstPath },
        )
    }

    private fun undoCreateItem(
        op: UndoableFileOp.CreateItem,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        val ops = opsFor(op.backend)
        if (!ops.existsNoFollow(op.path)) {
            return UndoExecutionOutcome.Blocked("无法撤销新建：「${PathFormat.fileName(op.path)}」已不存在")
        }
        if (op.isDirectory) {
            if (!ops.isDirectoryNoFollow(op.path)) {
                return UndoExecutionOutcome.Blocked("无法撤销新建：「${PathFormat.fileName(op.path)}」已不再是文件夹")
            }
            val children = runCatching { ops.listChildren(op.path) }.getOrNull()
                ?: return UndoExecutionOutcome.Blocked("无法检查文件夹「${PathFormat.fileName(op.path)}」内容")
            if (children.isNotEmpty()) {
                return UndoExecutionOutcome.Blocked("文件夹「${PathFormat.fileName(op.path)}」非空，已中止撤销以防删除新增内容")
            }
        } else {
            if (ops.isDirectoryNoFollow(op.path)) {
                return UndoExecutionOutcome.Blocked("无法撤销新建：「${PathFormat.fileName(op.path)}」类型已变化")
            }
            val size = ops.fileSizeNoFollow(op.path)
            if (size == null || size > 0L) {
                return UndoExecutionOutcome.Blocked("文件「${PathFormat.fileName(op.path)}」已写入内容，已中止撤销以防数据丢失")
            }
        }
        val rc = ops.unlinkSingle(op.path)
        if (rc != 0) {
            return UndoExecutionOutcome.Blocked("撤销新建失败 (errno=$rc)")
        }
        return UndoExecutionOutcome.Success(
            message = "已撤销：${op.summary}",
            updatedOp = op,
            affectedPaths = listOf(PathFormat.parentPath(op.path)),
        )
    }

    private fun redoCreateItem(
        op: UndoableFileOp.CreateItem,
        opsFor: (AccessBackend) -> PosixOpsAdapter,
    ): UndoExecutionOutcome {
        val ops = opsFor(op.backend)
        val parent = PathFormat.parentPath(op.path)
        if (!ops.existsNoFollow(parent) || !ops.isDirectoryNoFollow(parent)) {
            return UndoExecutionOutcome.Blocked("无法重做新建：父目录「$parent」已不存在")
        }
        if (ops.existsNoFollow(op.path)) {
            return UndoExecutionOutcome.Blocked("无法重做新建：目标「${PathFormat.fileName(op.path)}」已存在")
        }
        val rc = if (op.isDirectory) ops.createDirectory(op.path) else ops.createEmptyFile(op.path)
        if (rc != 0) {
            return UndoExecutionOutcome.Blocked("重做新建失败 (errno=$rc)")
        }
        return UndoExecutionOutcome.Success(
            message = "已重做：${op.summary}",
            updatedOp = op,
            affectedPaths = listOf(op.path),
        )
    }

    private fun moveSingleNoReplace(
        fromOps: PosixOpsAdapter,
        toOps: PosixOpsAdapter,
        fromPath: String,
        toPath: String,
    ) {
        val toParent = PathFormat.parentPath(toPath)
        if (fromOps === toOps && fromOps.sameDevice(fromPath, toParent)) {
            val rc = toOps.rename(fromPath, toPath, replaceExisting = false)
            if (rc == 0) return
        }
        copySingleNoReplace(fromOps, toOps, fromPath, toPath)
        deleteRecursiveStrict(fromOps, fromPath)
    }

    private fun copySingleNoReplace(
        fromOps: PosixOpsAdapter,
        toOps: PosixOpsAdapter,
        fromPath: String,
        toPath: String,
    ) {
        if (fromOps.isSymlink(fromPath)) {
            val target = fromOps.readSymlinkTarget(fromPath)
                ?: throw IOException("无法读取符号链接目标: $fromPath")
            val rc = toOps.createSymlink(target, toPath)
            if (rc != 0) throw IOException("创建符号链接失败 (errno=$rc)")
            return
        }
        if (fromOps.isDirectoryNoFollow(fromPath)) {
            val mkErr = toOps.createDirectory(toPath)
            if (mkErr != 0) throw IOException("创建目录失败: $toPath (errno=$mkErr)")
            val children = fromOps.listChildren(fromPath)
            for (child in children) {
                val childName = PathFormat.fileName(child)
                copySingleNoReplace(fromOps, toOps, child, PathFormat.childPath(toPath, childName))
            }
            if (fromOps === toOps) {
                toOps.copyTimestamps(fromPath, toPath)
            }
            return
        }
        val parent = PathFormat.parentPath(toPath)
        val fileName = PathFormat.fileName(toPath)
        val tempPath = PathFormat.childPath(parent, ".fts-undo-part-${UUID.randomUUID().toString().take(8)}-$fileName")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var ok = false
        try {
            fromOps.openInputStream(fromPath).use { input ->
                toOps.openOutputStream(tempPath).use { output ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        output.write(buffer, 0, n)
                    }
                    output.flush()
                    runCatching { (output as? FileOutputStream)?.fd?.sync() }
                }
            }
            val rc = toOps.rename(tempPath, toPath, replaceExisting = false)
            if (rc != 0) throw IOException("落盘失败: $toPath (errno=$rc)")
            if (fromOps === toOps) {
                toOps.copyTimestamps(fromPath, toPath)
            }
            ok = true
        } finally {
            if (!ok && toOps.existsNoFollow(tempPath)) {
                toOps.unlinkSingle(tempPath)
            }
        }
    }

    private fun deleteRecursiveStrict(ops: PosixOpsAdapter, path: String) {
        if (!ops.existsNoFollow(path)) return
        if (!ops.isSymlink(path) && ops.isDirectoryNoFollow(path)) {
            for (child in ops.listChildren(path)) {
                deleteRecursiveStrict(ops, child)
            }
        }
        val rc = ops.unlinkSingle(path)
        if (rc != 0) throw IOException("删除失败: ${PathFormat.fileName(path)} (errno=$rc)")
    }
}
