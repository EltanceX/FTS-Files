package io.github.eltancex.ftsfilemanager.vfs

import android.os.ParcelFileDescriptor
import io.github.eltancex.ftsfilemanager.nativebridge.NativeFolderSizeFrame
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.InputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

data class FolderSizeSnapshot(
    val logicalBytes: Long = 0L,
    val allocatedBytes: Long = 0L,
    val fileCount: Long = 0L,
    val dirCount: Long = 0L,
    val symlinkCount: Long = 0L,
    val errorCount: Long = 0L,
    val isCompleted: Boolean = false,
    val isCancelled: Boolean = false,
    val errnoCode: Int = 0,
    val errorMessage: String? = null,
    val elapsedMs: Long = 0L,
)

/**
 * Streaming recursive folder size calculator backed by:
 * 1) C++20 `openat`/`fstatat(AT_SYMLINK_NOFOLLOW)` with hard-link dedup & bind-mount loop guard
 *    streaming 64-byte `FTS3` progress frames over an OS pipe (`Ordinary`, `Root`, `Shizuku`).
 * 2) Pure Kotlin fallback for `MockVfsRepository` and host JVM unit tests.
 */
class FolderSizeEngine(
    private val repository: VfsRepository,
    private val privilegedManager: PrivilegedBackendManager? = null,
) {
    companion object {
        private val measureIdGen = AtomicLong(1L)
        private val localPipeExecutor = Executors.newCachedThreadPool()
    }

    fun measureEntries(
        entries: List<FsEntry>,
        backend: AccessBackend,
    ): Flow<FolderSizeSnapshot> = flow {
        val startedNs = System.nanoTime()
        if (entries.isEmpty()) {
            emit(FolderSizeSnapshot(isCompleted = true, elapsedMs = 0L))
            return@flow
        }

        if (entries.size == 1 && entries[0].isDirectory) {
            measureDirectory(entries[0].path, backend).collect { snap ->
                emit(snap)
            }
            return@flow
        }

        var accLogical = 0L
        var accAllocated = 0L
        var accFiles = 0L
        var accDirs = 0L
        var accSymlinks = 0L
        var accErrors = 0L
        val dirs = ArrayList<FsEntry>()

        for (entry in entries) {
            when (entry.kind) {
                FsEntryKind.DIRECTORY -> {
                    dirs.add(entry)
                    accDirs++
                }
                FsEntryKind.SYMLINK -> {
                    accSymlinks++
                    val sz = (entry.sizeBytes ?: 0L).coerceAtLeast(0L)
                    accLogical += sz
                    accAllocated += align4k(sz)
                }
                else -> {
                    accFiles++
                    val sz = (entry.sizeBytes ?: 0L).coerceAtLeast(0L)
                    accLogical += sz
                    accAllocated += align4k(sz)
                }
            }
        }

        if (dirs.isEmpty()) {
            emit(
                FolderSizeSnapshot(
                    logicalBytes = accLogical,
                    allocatedBytes = accAllocated,
                    fileCount = accFiles,
                    dirCount = 0L,
                    symlinkCount = accSymlinks,
                    errorCount = 0L,
                    isCompleted = true,
                    elapsedMs = elapsedMillisSince(startedNs),
                ),
            )
            return@flow
        }

        emit(
            FolderSizeSnapshot(
                logicalBytes = accLogical,
                allocatedBytes = accAllocated,
                fileCount = accFiles,
                dirCount = accDirs,
                symlinkCount = accSymlinks,
                errorCount = 0L,
                isCompleted = false,
                elapsedMs = elapsedMillisSince(startedNs),
            ),
        )

        for (dir in dirs) {
            currentCoroutineContext().ensureActive()
            var lastDirSnap: FolderSizeSnapshot? = null
            var disconnectedError: String? = null
            measureDirectory(dir.path, backend).collect { snap ->
                lastDirSnap = snap
                if (snap.errorMessage != null && backend.isPrivileged && privilegedManager?.serviceFor(backend) == null) {
                    disconnectedError = snap.errorMessage
                    return@collect
                }
                val dirErrors = snap.errorCount + if (snap.errorMessage != null && snap.errorCount == 0L) 1L else 0L
                emit(
                    FolderSizeSnapshot(
                        logicalBytes = accLogical + snap.logicalBytes,
                        allocatedBytes = accAllocated + snap.allocatedBytes,
                        fileCount = accFiles + snap.fileCount,
                        dirCount = accDirs + snap.dirCount,
                        symlinkCount = accSymlinks + snap.symlinkCount,
                        errorCount = accErrors + dirErrors,
                        isCompleted = false,
                        elapsedMs = elapsedMillisSince(startedNs),
                    ),
                )
            }
            if (disconnectedError != null) {
                emit(
                    FolderSizeSnapshot(
                        logicalBytes = accLogical,
                        allocatedBytes = accAllocated,
                        fileCount = accFiles,
                        dirCount = accDirs,
                        symlinkCount = accSymlinks,
                        errorCount = accErrors,
                        isCompleted = true,
                        errorMessage = disconnectedError,
                        elapsedMs = elapsedMillisSince(startedNs),
                    ),
                )
                return@flow
            }
            val done = lastDirSnap
            if (done != null) {
                accLogical += done.logicalBytes
                accAllocated += done.allocatedBytes
                accFiles += done.fileCount
                accDirs += done.dirCount
                accSymlinks += done.symlinkCount
                accErrors += done.errorCount + if (done.errorMessage != null && done.errorCount == 0L) 1L else 0L
            }
        }

        emit(
            FolderSizeSnapshot(
                logicalBytes = accLogical,
                allocatedBytes = accAllocated,
                fileCount = accFiles,
                dirCount = accDirs,
                symlinkCount = accSymlinks,
                errorCount = accErrors,
                isCompleted = true,
                elapsedMs = elapsedMillisSince(startedNs),
            ),
        )
    }.flowOn(Dispatchers.IO)

    fun measureDirectory(path: String, backend: AccessBackend): Flow<FolderSizeSnapshot> = flow {
        val norm = PathFormat.normalizePosixPath(path)
        val startedNs = System.nanoTime()

        if (!repository.isRealFileSystem || backend.isRemote) {
            emit(measureViaRepository(norm, backend, startedNs))
            return@flow
        }

        if (backend != AccessBackend.ORDINARY) {
            val service = privilegedManager?.serviceFor(backend)
            if (service == null) {
                val hint = if (backend == AccessBackend.ROOT) {
                    "尚未连接 Root 服务，请先在顶栏或侧栏连接 Root 后再统计目录大小。"
                } else {
                    "尚未连接 Shizuku 服务，请先连接 Shizuku 后再统计目录大小。"
                }
                emit(
                    FolderSizeSnapshot(
                        isCompleted = true,
                        errorMessage = hint,
                        elapsedMs = elapsedMillisSince(startedNs),
                    ),
                )
                return@flow
            }

            val measureId = measureIdGen.getAndIncrement()
            val pipe = ParcelFileDescriptor.createPipe()
            val readEnd = pipe[0]
            val writeEnd = pipe[1]
            try {
                service.measureDirectoryToPipe(norm, measureId, writeEnd)
                runCatching { writeEnd.close() }
                readFts3Pipe(readEnd, startedNs) { snap -> emit(snap) }
            } catch (err: kotlinx.coroutines.CancellationException) {
                runCatching { service.cancelMeasureDirectory(measureId) }
                throw err
            } catch (err: Throwable) {
                emit(
                    FolderSizeSnapshot(
                        isCompleted = true,
                        errorMessage = "特权统计失败: ${err.message ?: err.javaClass.simpleName}",
                        elapsedMs = elapsedMillisSince(startedNs),
                    ),
                )
            } finally {
                runCatching { service.cancelMeasureDirectory(measureId) }
                runCatching { readEnd.close() }
                runCatching { writeEnd.close() }
            }
            return@flow
        }

        if (NativePosixFs.isNativeLoaded) {
            val measureId = measureIdGen.getAndIncrement()
            val pipe = ParcelFileDescriptor.createPipe()
            val readEnd = pipe[0]
            val writeEnd = pipe[1]
            localPipeExecutor.execute {
                try {
                    writeEnd.use { pfd ->
                        NativePosixFs.measureDirectoryToFd(norm, measureId, pfd.fd)
                    }
                } catch (_: Throwable) {
                    runCatching { writeEnd.close() }
                }
            }
            try {
                readFts3Pipe(readEnd, startedNs) { snap -> emit(snap) }
            } catch (err: kotlinx.coroutines.CancellationException) {
                NativePosixFs.cancelMeasureDirectory(measureId)
                throw err
            } finally {
                NativePosixFs.cancelMeasureDirectory(measureId)
                runCatching { readEnd.close() }
            }
        } else {
            emit(measureJvmDirectory(path, startedNs))
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun readFts3Pipe(
        readEnd: ParcelFileDescriptor,
        startedNs: Long,
        onFrame: suspend (FolderSizeSnapshot) -> Unit,
    ) {
        val buf = ByteArray(NativePosixFs.FTS3_FRAME_BYTES)
        var lastSnap: FolderSizeSnapshot? = null
        ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!readFully(input, buf)) break
                val frame = NativePosixFs.decodeFts3Frame(buf) ?: break
                val snap = frame.toSnapshot(elapsedMillisSince(startedNs))
                lastSnap = snap
                onFrame(snap)
                if (snap.isCompleted) return
            }
        }
        val prev = lastSnap
        if (prev == null) {
            onFrame(
                FolderSizeSnapshot(
                    isCompleted = true,
                    errorMessage = "未收到统计结果",
                    elapsedMs = elapsedMillisSince(startedNs),
                ),
            )
        } else if (!prev.isCompleted) {
            onFrame(prev.copy(isCompleted = true, elapsedMs = elapsedMillisSince(startedNs)))
        }
    }

    private fun readFully(input: InputStream, dest: ByteArray): Boolean {
        var offset = 0
        while (offset < dest.size) {
            val n = input.read(dest, offset, dest.size - offset)
            if (n < 0) return false
            offset += n
        }
        return true
    }

    private fun NativeFolderSizeFrame.toSnapshot(elapsedMs: Long): FolderSizeSnapshot = FolderSizeSnapshot(
        logicalBytes = logicalBytes,
        allocatedBytes = allocatedBytes,
        fileCount = fileCount,
        dirCount = dirCount,
        symlinkCount = symlinkCount,
        errorCount = errorCount,
        isCompleted = isDone,
        isCancelled = isCancelled,
        errnoCode = errnoCode,
        errorMessage = if (hasError && errnoCode != 0) "无法访问目录 (errno=$errnoCode)" else null,
        elapsedMs = elapsedMs,
    )

    private suspend fun measureViaRepository(
        rootPath: String,
        backend: AccessBackend,
        startedNs: Long,
    ): FolderSizeSnapshot {
        val queue = ArrayDeque<String>()
        queue.add(rootPath)
        var logical = 0L
        var files = 0L
        var dirs = 0L
        var symlinks = 0L
        var errors = 0L
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val cur = queue.removeFirst()
            val listed = repository.listDirectory(cur, backend)
            if (listed.errorMessage != null && listed.entries.isEmpty()) {
                errors++
                continue
            }
            listed.entries.forEach { entry ->
                when (entry.kind) {
                    FsEntryKind.DIRECTORY -> {
                        dirs++
                        queue.add(entry.path)
                    }
                    FsEntryKind.SYMLINK -> {
                        symlinks++
                        logical += entry.sizeBytes ?: 0L
                    }
                    else -> {
                        files++
                        logical += entry.sizeBytes ?: 0L
                    }
                }
            }
        }
        val allocated = if (logical == 0L) 0L else ((logical + 4095L) / 4096L) * 4096L
        return FolderSizeSnapshot(
            logicalBytes = logical,
            allocatedBytes = allocated,
            fileCount = files,
            dirCount = dirs,
            symlinkCount = symlinks,
            errorCount = errors,
            isCompleted = true,
            elapsedMs = elapsedMillisSince(startedNs),
        )
    }

    private fun measureJvmDirectory(rootPath: String, startedNs: Long): FolderSizeSnapshot {
        val rootFile = File(rootPath)
        if (!rootFile.exists()) {
            return FolderSizeSnapshot(
                isCompleted = true,
                errnoCode = 2,
                errorMessage = "目录不存在: $rootPath",
                elapsedMs = elapsedMillisSince(startedNs),
            )
        }
        var logical = 0L
        var allocated = 0L
        var files = 0L
        var dirs = 0L
        var symlinks = 0L
        var errors = 0L
        val rootNio = rootFile.toPath()
        Files.walkFileTree(
            rootNio,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (dir != rootNio) dirs++
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isSymbolicLink) {
                        symlinks++
                    } else {
                        files++
                    }
                    val size = attrs.size().coerceAtLeast(0L)
                    logical += size
                    allocated += if (size == 0L) 0L else ((size + 4095L) / 4096L) * 4096L
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult {
                    errors++
                    return FileVisitResult.CONTINUE
                }
            },
        )
        return FolderSizeSnapshot(
            logicalBytes = logical,
            allocatedBytes = allocated,
            fileCount = files,
            dirCount = dirs,
            symlinkCount = symlinks,
            errorCount = errors,
            isCompleted = true,
            elapsedMs = elapsedMillisSince(startedNs),
        )
    }

    private fun align4k(sizeBytes: Long): Long =
        if (sizeBytes <= 0L) 0L else ((sizeBytes + 4095L) / 4096L) * 4096L

    private fun elapsedMillisSince(startedNs: Long): Long =
        ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
}
