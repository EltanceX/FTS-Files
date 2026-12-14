package io.github.eltancex.ftsfilemanager.jobs

import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class JobControlHandle {
    val paused = AtomicBoolean(false)
    val cancelled = AtomicBoolean(false)

    suspend fun checkpoint(onStatusPauseChange: (Boolean) -> Unit) {
        if (cancelled.get()) throw CancellationException("Job cancelled")
        if (paused.get()) {
            onStatusPauseChange(true)
            while (paused.get() && !cancelled.get()) {
                delay(60L)
            }
            if (cancelled.get()) throw CancellationException("Job cancelled")
            onStatusPauseChange(false)
        }
    }
}

interface PosixOpsAdapter {
    fun existsNoFollow(path: String): Boolean
    fun isDirectoryNoFollow(path: String): Boolean
    fun isSymlink(path: String): Boolean
    fun readSymlinkTarget(path: String): String?
    fun fileSizeNoFollow(path: String): Long?
    fun lastModifiedMsNoFollow(path: String): Long? = null
    fun listChildren(dirPath: String): List<String>
    fun createDirectory(path: String): Int
    fun createEmptyFile(path: String): Int
    fun rename(srcPath: String, dstPath: String, replaceExisting: Boolean): Int
    fun unlinkSingle(path: String): Int
    fun createSymlink(target: String, linkPath: String): Int
    fun copyTimestamps(srcPath: String, dstPath: String)
    fun sameDevice(pathA: String, pathB: String): Boolean
    fun openInputStream(path: String): InputStream
    fun openOutputStream(path: String): OutputStream

    /**
     * Applies contiguous in-place byte patches without changing file length.
     * Local and Root/Shizuku adapters perform true seek/pwrite in-place overwrites
     * preserving inode, POSIX mode, UID:GID, and SELinux context.
     * Fallback stages via a bounded temporary file so remote/virtual backends remain OOM-safe.
     */
    fun writeInPlacePatches(path: String, runs: List<Pair<Long, ByteArray>>) {
        if (runs.isEmpty()) return
        val tmp = File.createTempFile("fts-hex-patch-", ".tmp")
        try {
            openInputStream(path).use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
            val fileLen = tmp.length()
            RandomAccessFile(tmp, "rw").use { raf ->
                for ((offset, data) in runs) {
                    if (offset < 0L || offset + data.size.toLong() > fileLen) {
                        throw IOException("原地补丁偏移越界: offset=$offset, len=${data.size}, fileSize=$fileLen")
                    }
                    raf.seek(offset)
                    raf.write(data)
                }
                raf.fd.sync()
            }
            FileInputStream(tmp).use { input ->
                openOutputStream(path).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    out.flush()
                    runCatching { (out as? FileOutputStream)?.fd?.sync() }
                }
            }
        } finally {
            runCatching { tmp.delete() }
        }
    }
}

class DefaultPosixOpsAdapter : PosixOpsAdapter {
    private val useNative: Boolean get() = NativePosixFs.isNativeLoaded
    private val isWindowsHost: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    private fun toHostFilePath(posixPath: String): String {
        if (isWindowsHost && posixPath.length >= 3 && posixPath[0] == '/' && posixPath[2] == ':') {
            return posixPath.substring(1)
        }
        return posixPath
    }

    private fun toHostPath(posixPath: String): Path = Paths.get(toHostFilePath(posixPath))

    override fun existsNoFollow(path: String): Boolean =
        Files.exists(toHostPath(path), LinkOption.NOFOLLOW_LINKS)

    override fun isDirectoryNoFollow(path: String): Boolean =
        Files.isDirectory(toHostPath(path), LinkOption.NOFOLLOW_LINKS)

    override fun isSymlink(path: String): Boolean =
        Files.isSymbolicLink(toHostPath(path))

    override fun readSymlinkTarget(path: String): String? =
        runCatching { Files.readSymbolicLink(toHostPath(path)).toString() }.getOrNull()

    override fun fileSizeNoFollow(path: String): Long? {
        val p = toHostPath(path)
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS) || Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
            return null
        }
        return runCatching { Files.size(p) }.getOrNull()
    }

    override fun lastModifiedMsNoFollow(path: String): Long? {
        val p = toHostPath(path)
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return null
        return runCatching { Files.getLastModifiedTime(p, LinkOption.NOFOLLOW_LINKS).toMillis() }.getOrNull()
    }

    override fun listChildren(dirPath: String): List<String> {
        val children = mutableListOf<String>()
        Files.newDirectoryStream(toHostPath(dirPath)).use { stream ->
            for (child in stream) {
                val raw = child.toAbsolutePath().toString().replace('\\', '/')
                children += PathFormat.normalizePosixPath(raw)
            }
        }
        return children
    }

    override fun createDirectory(path: String): Int {
        if (useNative) return NativePosixFs.createDirectory(path)
        return try {
            Files.createDirectory(toHostPath(path))
            0
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            17 // EEXIST
        } catch (_: IOException) {
            5 // EIO
        }
    }

    override fun createEmptyFile(path: String): Int {
        if (useNative) return NativePosixFs.createEmptyFile(path)
        return try {
            Files.createFile(toHostPath(path))
            0
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            17
        } catch (_: IOException) {
            5
        }
    }

    override fun rename(srcPath: String, dstPath: String, replaceExisting: Boolean): Int {
        if (useNative) return NativePosixFs.renameEntry(srcPath, dstPath, replaceExisting)
        return try {
            val src = toHostPath(srcPath)
            val dst = toHostPath(dstPath)
            if (!replaceExisting && Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) return 17
            if (replaceExisting) {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING)
            } else {
                Files.move(src, dst)
            }
            0
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            17
        } catch (_: IOException) {
            18 // EXDEV / fallback to streaming copy
        }
    }

    override fun unlinkSingle(path: String): Int {
        if (useNative) return NativePosixFs.unlinkSingleEntry(path)
        return try {
            Files.delete(toHostPath(path))
            0
        } catch (_: IOException) {
            5
        }
    }

    override fun createSymlink(target: String, linkPath: String): Int {
        if (useNative) return NativePosixFs.createSymlink(target, linkPath)
        return try {
            Files.createSymbolicLink(toHostPath(linkPath), toHostPath(target))
            0
        } catch (_: IOException) {
            5
        }
    }

    override fun copyTimestamps(srcPath: String, dstPath: String) {
        if (useNative) {
            NativePosixFs.copyTimestamps(srcPath, dstPath)
            return
        }
        runCatching {
            val mtime = Files.getLastModifiedTime(toHostPath(srcPath), LinkOption.NOFOLLOW_LINKS)
            Files.setLastModifiedTime(toHostPath(dstPath), mtime)
        }
    }

    override fun sameDevice(pathA: String, pathB: String): Boolean {
        if (useNative) {
            val devA = NativePosixFs.statDeviceId(pathA)
            val devB = NativePosixFs.statDeviceId(pathB)
            return devA >= 0L && devA == devB
        }
        return runCatching {
            Files.getFileStore(toHostPath(pathA)) == Files.getFileStore(toHostPath(pathB))
        }.getOrDefault(true)
    }

    override fun openInputStream(path: String): InputStream =
        FileInputStream(File(toHostFilePath(path)))

    override fun openOutputStream(path: String): OutputStream =
        FileOutputStream(File(toHostFilePath(path)))

    override fun writeInPlacePatches(path: String, runs: List<Pair<Long, ByteArray>>) {
        if (runs.isEmpty()) return
        val file = File(toHostFilePath(path))
        if (!file.exists() || !file.isFile) {
            throw IOException("目标文件不存在或不是常规文件: $path")
        }
        RandomAccessFile(file, "rw").use { raf ->
            val fileLen = raf.length()
            for ((offset, data) in runs) {
                if (offset < 0L || offset + data.size.toLong() > fileLen) {
                    throw IOException("原地补丁偏移越界: offset=$offset, len=${data.size}, fileSize=$fileLen")
                }
            }
            for ((offset, data) in runs) {
                raf.seek(offset)
                raf.write(data)
            }
            raf.fd.sync()
        }
    }
}

class LocalFileJobExecutor(
    private val ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
    private val sourceOps: PosixOpsAdapter = ops,
    private val targetOps: PosixOpsAdapter = ops,
    private val chunkSizeBytes: Int = 256 * 1024,
    private val progressEmitIntervalMs: Long = 80L,
) {
    private data class ProgressTracker(
        var completedItems: Int = 0,
        var totalItems: Int = 0,
        var completedBytes: Long = 0L,
        var totalBytes: Long = 0L,
        var lastEmitTimeMs: Long = 0L,
        var lastSpeedSampleMs: Long = System.currentTimeMillis(),
        var lastSpeedBytes: Long = 0L,
        var bytesPerSecond: Long = 0L,
        val failedItems: MutableList<String> = mutableListOf(),
        val createdPaths: MutableList<String> = mutableListOf(),
        val moveUndoRecords: MutableList<MoveUndoRecord> = mutableListOf(),
        val copyUndoRecords: MutableList<CopyUndoRecord> = mutableListOf(),
        val batchRenameRecords: MutableList<BatchRenameRecord> = mutableListOf(),
        var recordedUndoOp: UndoableFileOp? = null,
    )

    suspend fun execute(
        jobId: String,
        initialSnapshot: FileJobSnapshot,
        request: FileJobRequest,
        control: JobControlHandle,
        onUpdate: (FileJobSnapshot) -> Unit,
        onConflict: suspend (ConflictPrompt) -> ConflictDecision,
    ): FileJobSnapshot {
        val tracker = ProgressTracker()
        var current = initialSnapshot.copy(status = FileJobStatus.RUNNING)
        var rememberedConflict: ConflictAction? = null

        fun emit(force: Boolean = false, itemName: String? = null, statusOverride: FileJobStatus? = null) {
            val now = System.currentTimeMillis()
            val dt = now - tracker.lastSpeedSampleMs
            if (dt >= 250L) {
                val deltaBytes = (tracker.completedBytes - tracker.lastSpeedBytes).coerceAtLeast(0L)
                val instant = (deltaBytes * 1000L) / dt
                tracker.bytesPerSecond = if (tracker.bytesPerSecond == 0L) {
                    instant
                } else {
                    (tracker.bytesPerSecond * 6 + instant * 4) / 10
                }
                tracker.lastSpeedSampleMs = now
                tracker.lastSpeedBytes = tracker.completedBytes
            }
            if (force || statusOverride != null || now - tracker.lastEmitTimeMs >= progressEmitIntervalMs) {
                tracker.lastEmitTimeMs = now
                current = current.copy(
                    status = statusOverride ?: current.status,
                    currentItemName = itemName ?: current.currentItemName,
                    completedItems = tracker.completedItems,
                    totalItems = tracker.totalItems,
                    completedBytes = tracker.completedBytes,
                    totalBytes = tracker.totalBytes,
                    bytesPerSecond = if (statusOverride == FileJobStatus.PAUSED) 0L else tracker.bytesPerSecond,
                    failedItems = tracker.failedItems.toList(),
                    createdPaths = tracker.createdPaths.toList(),
                )
                onUpdate(current)
            }
        }

        suspend fun checkPauseCancel() {
            control.checkpoint { paused ->
                emit(force = true, statusOverride = if (paused) FileJobStatus.PAUSED else FileJobStatus.RUNNING)
            }
        }

        suspend fun resolveConflict(sourcePath: String, targetPath: String): ConflictAction {
            rememberedConflict?.let { return it }
            emit(force = true, statusOverride = FileJobStatus.WAITING_CONFLICT)
            val prompt = ConflictPrompt(
                jobId = jobId,
                sourcePath = sourcePath,
                targetPath = targetPath,
                sourceSizeBytes = sourceOps.fileSizeNoFollow(sourcePath),
                targetSizeBytes = targetOps.fileSizeNoFollow(targetPath),
                sourceIsDirectory = sourceOps.isDirectoryNoFollow(sourcePath),
                targetIsDirectory = targetOps.isDirectoryNoFollow(targetPath),
            )
            val decision = onConflict(prompt)
            if (decision.applyToAll) {
                rememberedConflict = decision.action
            }
            emit(force = true, statusOverride = FileJobStatus.RUNNING)
            return decision.action
        }

        fun uniquePathFor(targetDir: String, originalName: String): String {
            val dot = originalName.lastIndexOf('.')
            val base = if (dot > 0) originalName.substring(0, dot) else originalName
            val ext = if (dot > 0) originalName.substring(dot) else ""
            var idx = 1
            while (true) {
                val candidate = PathFormat.childPath(targetDir, "$base ($idx)$ext")
                if (!targetOps.existsNoFollow(candidate)) return candidate
                idx++
            }
        }

        fun preScanStats(paths: List<String>, scanOps: PosixOpsAdapter = sourceOps) {
            val stack = ArrayDeque(paths)
            while (stack.isNotEmpty()) {
                val p = stack.removeLast()
                if (!scanOps.existsNoFollow(p)) continue
                tracker.totalItems++
                if (scanOps.isSymlink(p)) continue
                if (scanOps.isDirectoryNoFollow(p)) {
                    runCatching { scanOps.listChildren(p) }.getOrDefault(emptyList()).forEach { stack.addLast(it) }
                } else {
                    tracker.totalBytes += scanOps.fileSizeNoFollow(p) ?: 0L
                }
            }
        }

        suspend fun streamCopyFile(srcPath: String, dstPath: String, replaceExisting: Boolean) {
            val parentDir = PathFormat.parentPath(dstPath)
            val fileName = PathFormat.fileName(dstPath)
            val tempPath = PathFormat.childPath(parentDir, ".fts-part-${UUID.randomUUID().toString().take(8)}-$fileName")
            val buffer = ByteArray(chunkSizeBytes)
            var succeeded = false
            try {
                sourceOps.openInputStream(srcPath).use { input ->
                    targetOps.openOutputStream(tempPath).use { output ->
                        while (true) {
                            checkPauseCancel()
                            val n = input.read(buffer)
                            if (n <= 0) break
                            output.write(buffer, 0, n)
                            tracker.completedBytes += n
                            emit(itemName = fileName)
                        }
                        output.flush()
                        runCatching { (output as? FileOutputStream)?.fd?.sync() }
                    }
                }
                var renameErr = targetOps.rename(tempPath, dstPath, replaceExisting = replaceExisting)
                if (renameErr != 0 && replaceExisting && targetOps.existsNoFollow(dstPath)) {
                    targetOps.unlinkSingle(dstPath)
                    renameErr = targetOps.rename(tempPath, dstPath, replaceExisting = true)
                }
                if (renameErr != 0) {
                    throw IOException("无法落盘目标文件: $dstPath (errno=$renameErr)")
                }
                if (sourceOps === targetOps) {
                    targetOps.copyTimestamps(srcPath, dstPath)
                }
                succeeded = true
            } finally {
                if (!succeeded && targetOps.existsNoFollow(tempPath)) {
                    targetOps.unlinkSingle(tempPath)
                }
            }
        }

        suspend fun copyOrMoveRecursive(
            srcPath: String,
            targetDir: String,
            move: Boolean,
            isTopLevel: Boolean = true,
        ) {
            checkPauseCancel()
            val normSrc = PathFormat.normalizePosixPath(srcPath)
            val normTargetDir = PathFormat.normalizePosixPath(targetDir)
            val name = PathFormat.fileName(normSrc)
            emit(itemName = name)

            if (!sourceOps.existsNoFollow(normSrc)) {
                tracker.failedItems += "$name (源文件不存在)"
                return
            }
            if (normTargetDir == normSrc || normTargetDir.startsWith("$normSrc/")) {
                tracker.failedItems += "$name (不能操作到自身子目录中)"
                return
            }

            var dstPath = PathFormat.childPath(normTargetDir, name)
            var replaceExisting = false

            // Same path copy defaults to KEEP_BOTH (Win11 Explorer "Copy & Paste in same folder" behavior)
            if (dstPath == normSrc && sourceOps === targetOps) {
                if (move) {
                    tracker.completedItems++
                    emit(force = true)
                    return
                }
                dstPath = uniquePathFor(normTargetDir, name)
            } else if (targetOps.existsNoFollow(dstPath)) {
                when (resolveConflict(normSrc, dstPath)) {
                    ConflictAction.SKIP -> {
                        tracker.completedItems++
                        emit(force = true)
                        return
                    }
                    ConflictAction.KEEP_BOTH -> {
                        dstPath = uniquePathFor(normTargetDir, name)
                    }
                    ConflictAction.REPLACE -> {
                        replaceExisting = true
                    }
                }
            }

            val srcWasDir = sourceOps.isDirectoryNoFollow(normSrc) && !sourceOps.isSymlink(normSrc)
            val failuresBeforeTop = tracker.failedItems.size

            fun recordTopLevelTransferIfSafe(actualDst: String, isDir: Boolean) {
                if (!isTopLevel || replaceExisting || tracker.failedItems.size != failuresBeforeTop) return
                if (move) {
                    if (actualDst != normSrc || request.sourceBackend != request.targetBackend) {
                        tracker.moveUndoRecords += MoveUndoRecord(
                            srcPath = normSrc,
                            dstPath = actualDst,
                            srcBackend = request.sourceBackend,
                            dstBackend = request.targetBackend,
                            isDirectory = isDir,
                        )
                    }
                } else {
                    tracker.copyUndoRecords += CopyUndoRecord(
                        srcPath = normSrc,
                        dstPath = actualDst,
                        srcBackend = request.sourceBackend,
                        dstBackend = request.targetBackend,
                        isDirectory = isDir,
                        snapshotSizeBytes = if (isDir) null else targetOps.fileSizeNoFollow(actualDst),
                        snapshotMtimeMs = targetOps.lastModifiedMsNoFollow(actualDst),
                    )
                }
            }

            // Fast path: atomic same-volume move when source & target share the same backend ops
            if (move && sourceOps === targetOps && sourceOps.sameDevice(normSrc, normTargetDir)) {
                val dstIsExistingDir = replaceExisting && targetOps.isDirectoryNoFollow(dstPath)
                if (!dstIsExistingDir) {
                    if (replaceExisting && targetOps.existsNoFollow(dstPath)) {
                        if (targetOps.isDirectoryNoFollow(dstPath)) {
                            deleteRecursive(targetOps, dstPath, checkPause = { checkPauseCancel() }, onItemDone = {})
                        } else {
                            targetOps.unlinkSingle(dstPath)
                        }
                    }
                    val rc = targetOps.rename(normSrc, dstPath, replaceExisting = replaceExisting)
                    if (rc == 0) {
                        tracker.createdPaths += dstPath
                        tracker.completedItems++
                        tracker.completedBytes += targetOps.fileSizeNoFollow(dstPath) ?: 0L
                        recordTopLevelTransferIfSafe(dstPath, srcWasDir)
                        emit(force = true)
                        return
                    }
                }
            }

            // Symlink preservation (never follow!)
            if (sourceOps.isSymlink(normSrc)) {
                val linkTarget = sourceOps.readSymlinkTarget(normSrc)
                    ?: throw IOException("无法读取符号链接目标: $normSrc")
                if (replaceExisting && targetOps.existsNoFollow(dstPath)) {
                    targetOps.unlinkSingle(dstPath)
                }
                val rc = targetOps.createSymlink(linkTarget, dstPath)
                if (rc != 0) throw IOException("无法创建符号链接: $dstPath (errno=$rc)")
                if (move) sourceOps.unlinkSingle(normSrc)
                tracker.createdPaths += dstPath
                tracker.completedItems++
                recordTopLevelTransferIfSafe(dstPath, isDir = false)
                emit(force = true)
                return
            }

            // Directory copy / merge
            if (sourceOps.isDirectoryNoFollow(normSrc)) {
                val existedBeforeDir = targetOps.existsNoFollow(dstPath)
                if (!existedBeforeDir) {
                    val mkErr = targetOps.createDirectory(dstPath)
                    if (mkErr != 0) throw IOException("无法创建目录: $dstPath (errno=$mkErr)")
                } else if (!targetOps.isDirectoryNoFollow(dstPath)) {
                    targetOps.unlinkSingle(dstPath)
                    val mkErr = targetOps.createDirectory(dstPath)
                    if (mkErr != 0) throw IOException("无法替换文件为目录: $dstPath (errno=$mkErr)")
                }
                tracker.createdPaths += dstPath
                tracker.completedItems++
                emit()

                val children = sourceOps.listChildren(normSrc)
                for (child in children) {
                    copyOrMoveRecursive(child, dstPath, move, isTopLevel = false)
                }
                if (sourceOps === targetOps) {
                    targetOps.copyTimestamps(normSrc, dstPath)
                }
                var sourceDirRemoved = false
                if (move) {
                    // Only remove source directory if all children moved out cleanly
                    val remaining = runCatching { sourceOps.listChildren(normSrc) }.getOrDefault(emptyList())
                    if (remaining.isEmpty()) {
                        sourceDirRemoved = sourceOps.unlinkSingle(normSrc) == 0
                    }
                }
                if (!existedBeforeDir && (!move || sourceDirRemoved)) {
                    recordTopLevelTransferIfSafe(dstPath, isDir = true)
                }
                return
            }

            // Regular file streaming copy
            streamCopyFile(normSrc, dstPath, replaceExisting = replaceExisting)
            var sourceUnlinked = true
            if (move) {
                val unlinkErr = sourceOps.unlinkSingle(normSrc)
                if (unlinkErr != 0) {
                    sourceUnlinked = false
                    tracker.failedItems += "$name (已复制但无法删除源文件 errno=$unlinkErr)"
                }
            }
            tracker.createdPaths += dstPath
            tracker.completedItems++
            if (!move || sourceUnlinked) {
                recordTopLevelTransferIfSafe(dstPath, isDir = false)
            }
            emit(force = true)
        }

        return try {
            emit(force = true, statusOverride = FileJobStatus.RUNNING)
            when (request) {
                is FileJobRequest.CreateDirectory -> {
                    tracker.totalItems = 1
                    val clean = request.name.trim()
                    require(clean.isNotEmpty() && '/' !in clean) { "无效文件夹名称" }
                    val dst = PathFormat.childPath(request.targetDirPath, clean)
                    val rc = targetOps.createDirectory(dst)
                    if (rc != 0) throw IOException("新建文件夹失败: $clean (errno=$rc)")
                    tracker.createdPaths += dst
                    tracker.completedItems = 1
                    tracker.recordedUndoOp = UndoableFileOp.CreateItem(
                        backend = request.targetBackend,
                        path = dst,
                        isDirectory = true,
                    )
                }
                is FileJobRequest.CreateFile -> {
                    tracker.totalItems = 1
                    val clean = request.name.trim()
                    require(clean.isNotEmpty() && '/' !in clean) { "无效文件名称" }
                    val dst = PathFormat.childPath(request.targetDirPath, clean)
                    val rc = targetOps.createEmptyFile(dst)
                    if (rc != 0) throw IOException("新建文件失败: $clean (errno=$rc)")
                    tracker.createdPaths += dst
                    tracker.completedItems = 1
                    tracker.recordedUndoOp = UndoableFileOp.CreateItem(
                        backend = request.targetBackend,
                        path = dst,
                        isDirectory = false,
                    )
                }
                is FileJobRequest.Rename -> {
                    tracker.totalItems = 1
                    val clean = request.newName.trim()
                    require(clean.isNotEmpty() && '/' !in clean) { "无效名称" }
                    val normSrc = PathFormat.normalizePosixPath(request.sourcePath)
                    val parent = PathFormat.parentPath(normSrc)
                    val dst = PathFormat.childPath(parent, clean)
                    val rc = targetOps.rename(normSrc, dst, replaceExisting = false)
                    if (rc != 0) throw IOException("重命名失败: $clean (errno=$rc)")
                    tracker.createdPaths += dst
                    tracker.completedItems = 1
                    if (normSrc != dst) {
                        tracker.recordedUndoOp = UndoableFileOp.Rename(
                            backend = request.targetBackend,
                            oldPath = normSrc,
                            newPath = dst,
                        )
                    }
                }
                is FileJobRequest.BatchRename -> {
                    val normalizedSteps = request.pairs.mapNotNull { (rawSrc, rawName) ->
                        val clean = rawName.trim()
                        if (clean.isEmpty() || '/' in clean) return@mapNotNull null
                        val normSrc = PathFormat.normalizePosixPath(rawSrc)
                        val dst = PathFormat.childPath(PathFormat.parentPath(normSrc), clean)
                        if (normSrc == dst) null else (normSrc to dst)
                    }
                    tracker.totalItems = normalizedSteps.size
                    emit(force = true)
                    val sourceSet = normalizedSteps.map { it.first }.toSet()
                    val needsTwoPhase = normalizedSteps.any { (_, dst) -> dst in sourceSet }
                    if (!needsTwoPhase) {
                        for ((normSrc, dst) in normalizedSteps) {
                            checkPauseCancel()
                            val dstName = PathFormat.fileName(dst)
                            emit(itemName = dstName)
                            val rc = targetOps.rename(normSrc, dst, replaceExisting = false)
                            if (rc != 0) {
                                tracker.failedItems += "$dstName (errno=$rc)"
                            } else {
                                tracker.createdPaths += dst
                                tracker.batchRenameRecords += BatchRenameRecord(normSrc, dst)
                                tracker.completedItems++
                                emit()
                            }
                        }
                    } else {
                        val tempHops = mutableListOf<Triple<String, String, String>>()
                        for ((normSrc, dst) in normalizedSteps) {
                            checkPauseCancel()
                            val parent = PathFormat.parentPath(normSrc)
                            val tmp = PathFormat.childPath(parent, ".fts-ren-${UUID.randomUUID().toString().take(8)}-${PathFormat.fileName(normSrc)}")
                            val rc = targetOps.rename(normSrc, tmp, replaceExisting = false)
                            if (rc != 0) {
                                tracker.failedItems += "${PathFormat.fileName(normSrc)} (errno=$rc)"
                            } else {
                                tempHops += Triple(normSrc, tmp, dst)
                            }
                        }
                        for ((normSrc, tmp, dst) in tempHops) {
                            checkPauseCancel()
                            val dstName = PathFormat.fileName(dst)
                            emit(itemName = dstName)
                            val rc = targetOps.rename(tmp, dst, replaceExisting = false)
                            if (rc != 0) {
                                targetOps.rename(tmp, normSrc, replaceExisting = false)
                                tracker.failedItems += "$dstName (errno=$rc)"
                            } else {
                                tracker.createdPaths += dst
                                tracker.batchRenameRecords += BatchRenameRecord(normSrc, dst)
                                tracker.completedItems++
                                emit()
                            }
                        }
                    }
                    if (tracker.batchRenameRecords.isNotEmpty()) {
                        tracker.recordedUndoOp = UndoableFileOp.BatchRename(
                            backend = request.targetBackend,
                            items = tracker.batchRenameRecords.toList(),
                        )
                    }
                }
                is FileJobRequest.Delete -> {
                    preScanStats(request.targetPaths, targetOps)
                    emit(force = true)
                    for (path in request.targetPaths) {
                        checkPauseCancel()
                        deleteRecursive(
                            deleteOps = targetOps,
                            path = path,
                            checkPause = { checkPauseCancel() },
                            onItemDone = { itemName ->
                                tracker.completedItems++
                                emit(itemName = itemName)
                            },
                            onError = { errText -> tracker.failedItems += errText },
                        )
                    }
                }
                is FileJobRequest.Copy -> {
                    preScanStats(request.sourcePaths)
                    emit(force = true)
                    for (src in request.sourcePaths) {
                        copyOrMoveRecursive(src, request.targetDirPath, move = false, isTopLevel = true)
                    }
                    if (tracker.copyUndoRecords.isNotEmpty()) {
                        tracker.recordedUndoOp = UndoableFileOp.Copy(tracker.copyUndoRecords.toList())
                    }
                }
                is FileJobRequest.Move -> {
                    preScanStats(request.sourcePaths)
                    emit(force = true)
                    for (src in request.sourcePaths) {
                        copyOrMoveRecursive(src, request.targetDirPath, move = true, isTopLevel = true)
                    }
                    if (tracker.moveUndoRecords.isNotEmpty()) {
                        tracker.recordedUndoOp = UndoableFileOp.Move(tracker.moveUndoRecords.toList())
                    }
                }
            }

            val finalStatus = if (tracker.failedItems.isEmpty()) FileJobStatus.COMPLETED else FileJobStatus.FAILED
            val errorText = if (tracker.failedItems.isNotEmpty()) {
                "有 ${tracker.failedItems.size} 项未完成：${tracker.failedItems.first()}"
            } else {
                null
            }
            current.copy(
                status = finalStatus,
                completedItems = tracker.completedItems,
                totalItems = tracker.totalItems.coerceAtLeast(tracker.completedItems),
                completedBytes = tracker.completedBytes,
                totalBytes = tracker.totalBytes.coerceAtLeast(tracker.completedBytes),
                bytesPerSecond = 0L,
                failedItems = tracker.failedItems.toList(),
                errorSummary = errorText,
                createdPaths = tracker.createdPaths.toList(),
                undoableOp = tracker.recordedUndoOp,
            ).also(onUpdate)
        } catch (_: CancellationException) {
            current.copy(
                status = FileJobStatus.CANCELLED,
                completedItems = tracker.completedItems,
                completedBytes = tracker.completedBytes,
                bytesPerSecond = 0L,
                errorSummary = "任务已取消（源文件已保留）",
                failedItems = tracker.failedItems.toList(),
                createdPaths = tracker.createdPaths.toList(),
            ).also(onUpdate)
        } catch (err: Exception) {
            current.copy(
                status = FileJobStatus.FAILED,
                completedItems = tracker.completedItems,
                completedBytes = tracker.completedBytes,
                bytesPerSecond = 0L,
                errorSummary = err.message ?: "文件操作失败",
                failedItems = (tracker.failedItems + (err.message ?: "未知错误")).distinct(),
                createdPaths = tracker.createdPaths.toList(),
            ).also(onUpdate)
        }
    }

    private suspend fun deleteRecursive(
        deleteOps: PosixOpsAdapter,
        path: String,
        checkPause: suspend () -> Unit,
        onItemDone: (String) -> Unit,
        onError: (String) -> Unit = {},
    ) {
        checkPause()
        val norm = PathFormat.normalizePosixPath(path)
        val name = PathFormat.fileName(norm)
        if (!deleteOps.existsNoFollow(norm)) return

        // CRITICAL: Never descend into a symlinked directory when deleting!
        if (deleteOps.isSymlink(norm)) {
            val rc = deleteOps.unlinkSingle(norm)
            if (rc != 0) onError("$name (errno=$rc)")
            onItemDone(name)
            return
        }

        if (deleteOps.isDirectoryNoFollow(norm)) {
            val children = runCatching { deleteOps.listChildren(norm) }.getOrElse {
                onError("$name (无法列举子项)")
                emptyList()
            }
            for (child in children) {
                deleteRecursive(deleteOps, child, checkPause, onItemDone, onError)
            }
        }
        val rc = deleteOps.unlinkSingle(norm)
        if (rc != 0) onError("$name (errno=$rc)")
        onItemDone(name)
    }
}
