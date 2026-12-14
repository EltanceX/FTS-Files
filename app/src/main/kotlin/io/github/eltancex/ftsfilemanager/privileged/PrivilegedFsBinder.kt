package io.github.eltancex.ftsfilemanager.privileged

import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import io.github.eltancex.ftsfilemanager.ipc.IPrivilegedFsService
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.nativebridge.NativePtyBridge
import io.github.eltancex.ftsfilemanager.nativebridge.SpawnedPtyHandle
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

open class PrivilegedFsBinder(
    private val expectedCallerUid: Int? = null,
    private val requireRootUid: Boolean = false,
    private val onDestroyRequested: (() -> Unit)? = null,
) : IPrivilegedFsService.Stub() {
    private val pipeExecutor = Executors.newCachedThreadPool()
    private val activePtys = ConcurrentHashMap<Long, SpawnedPtyHandle>()

    private fun authorize() {
        if (requireRootUid) {
            check(Os.getuid() == 0 && Os.geteuid() == 0) { "Root 服务未以 uid=0 运行" }
        }
        val expected = expectedCallerUid
        if (expected != null && Binder.getCallingUid() != expected) {
            throw SecurityException("Unexpected privileged IPC caller UID: ${Binder.getCallingUid()}")
        }
    }

    private fun readMountInfoRawSafe(): String {
        val nativeRaw = NativePosixFs.readMountInfoRaw()
        if (nativeRaw.isNotEmpty()) return nativeRaw
        return runCatching {
            File("/proc/self/mountinfo").readText(Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun countMountInfoRawBytesSafe(): Long = runCatching {
        File("/proc/self/mountinfo").inputStream().use { input ->
            val buf = ByteArray(8 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
            }
            total
        }
    }.getOrDefault(-1L)

    override fun inspect(): Bundle {
        authorize()
        val mntNs = runCatching { Os.readlink("/proc/self/ns/mnt") }.getOrDefault("unknown")
        val selinux = runCatching {
            File("/proc/self/attr/current").readText().trim().trimEnd('\u0000')
        }.getOrDefault("unknown")
        val nativeLoaded = NativePosixFs.isNativeLoaded
        val nativeLoadError = NativePosixFs.nativeLoadError
        val rawMountBytes = countMountInfoRawBytesSafe()
        return Bundle().apply {
            putInt("uid", Os.getuid())
            putInt("euid", Os.geteuid())
            putInt("pid", Process.myPid())
            putString("namespace", mntNs)
            putString("selinux", selinux)
            putBoolean("nativeLoaded", nativeLoaded)
            if (!nativeLoadError.isNullOrBlank()) {
                putString("nativeLoadError", nativeLoadError.take(512))
            }
            putLong("mountInfoRawBytes", rawMountBytes)
            putBoolean("is64Bit", Process.is64Bit())
        }
    }

    override fun readMountInfoToPipe(writePipe: ParcelFileDescriptor) {
        authorize()
        pipeExecutor.execute {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(writePipe).use { out ->
                    val filtered = MountInfoParser.filterRawMountInfoLines(readMountInfoRawSafe())
                    if (filtered.isNotEmpty()) {
                        out.write(filtered.toByteArray(Charsets.UTF_8))
                    }
                    out.flush()
                }
            }.onFailure {
                runCatching { writePipe.close() }
            }
        }
    }

    override fun listDirectoryToPipe(path: String, maxEntries: Int, writePipe: ParcelFileDescriptor) {
        authorize()
        // Stream FTS1 binary packet asynchronously on worker thread so large directories never hit Binder 1MB limit
        pipeExecutor.execute {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(writePipe).use { out ->
                    val packed = NativePosixFs.listDirectoryPackedRaw(path, maxEntries)
                    if (packed != null && packed.isNotEmpty()) {
                        out.write(packed)
                    }
                    out.flush()
                }
            }.onFailure {
                runCatching { writePipe.close() }
            }
        }
    }

    override fun statMountAndSpace(path: String): LongArray {
        authorize()
        val info = NativePosixFs.statMountAndSpace(path)
        return longArrayOf(
            info.errnoCode.toLong(),
            if (info.isReadOnly) 1L else 0L,
            info.totalBytes,
            info.availableBytes,
        )
    }

    override fun statBrief(path: String): LongArray {
        authorize()
        return NativePosixFs.statBriefRaw(path) ?: longArrayOf(-1L, 3L, 0L, 0L, 0L, -1L, -1L)
    }

    override fun readSymlinkTarget(path: String): String? {
        authorize()
        return NativePosixFs.readSymlinkTarget(path)
    }

    override fun readSelinuxContext(path: String): String? {
        authorize()
        return NativePosixFs.readSelinuxContext(path)
    }

    override fun readBoundedPreview(path: String, maxBytes: Int): String? {
        authorize()
        return NativePosixFs.readBoundedTextPreview(path, maxBytes)
    }

    override fun openFileRead(path: String): ParcelFileDescriptor {
        authorize()
        val file = File(path)
        return runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrElse { err ->
            throw IllegalStateException("无法打开读取文件 $path: ${err.message}")
        }
    }

    override fun openFileWrite(path: String, truncate: Boolean): ParcelFileDescriptor {
        authorize()
        val file = File(path)
        val flags = ParcelFileDescriptor.MODE_WRITE_ONLY or
            ParcelFileDescriptor.MODE_CREATE or
            if (truncate) ParcelFileDescriptor.MODE_TRUNCATE else 0
        return runCatching {
            ParcelFileDescriptor.open(file, flags)
        }.getOrElse { err ->
            throw IllegalStateException("无法打开写入文件 $path: ${err.message}")
        }
    }

    override fun openFileReadWrite(path: String): ParcelFileDescriptor {
        authorize()
        val file = File(path)
        return runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
        }.getOrElse { err ->
            throw IllegalStateException("无法打开原地读写文件 $path: ${err.message}")
        }
    }

    override fun createDirectory(path: String, mode: Int): Int {
        authorize()
        return NativePosixFs.createDirectory(path, mode)
    }

    override fun createEmptyFile(path: String, mode: Int): Int {
        authorize()
        return NativePosixFs.createEmptyFile(path, mode)
    }

    override fun renameEntry(srcPath: String, dstPath: String, replaceExisting: Boolean): Int {
        authorize()
        return NativePosixFs.renameEntry(srcPath, dstPath, replaceExisting)
    }

    override fun unlinkSingleEntry(path: String): Int {
        authorize()
        return NativePosixFs.unlinkSingleEntry(path)
    }

    override fun createSymlink(target: String, linkPath: String): Int {
        authorize()
        return NativePosixFs.createSymlink(target, linkPath)
    }

    override fun copyTimestamps(srcPath: String, dstPath: String): Int {
        authorize()
        return NativePosixFs.copyTimestamps(srcPath, dstPath)
    }

    override fun chmodEntry(path: String, mode: Int): Int {
        authorize()
        return NativePosixFs.chmodEntry(path, mode)
    }

    override fun chownEntry(path: String, uid: Int, gid: Int): Int {
        authorize()
        return NativePosixFs.chownEntry(path, uid, gid)
    }

    override fun setSelinuxContext(path: String, context: String): Int {
        authorize()
        return NativePosixFs.setSelinuxContext(path, context)
    }

    override fun searchDirectoryToPipe(
        rootPath: String,
        query: String,
        matchMode: Int,
        caseSensitive: Boolean,
        includeHidden: Boolean,
        kindFilter: Int,
        minSizeBytes: Long,
        maxSizeBytes: Long,
        maxDepth: Int,
        maxResults: Int,
        searchId: Long,
        writePipe: ParcelFileDescriptor,
    ) {
        authorize()
        pipeExecutor.execute {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(writePipe).use { out ->
                    val packed = NativePosixFs.searchDirectoryPackedRaw(
                        rootPath = rootPath,
                        query = query,
                        matchMode = matchMode,
                        caseSensitive = caseSensitive,
                        includeHidden = includeHidden,
                        kindFilter = kindFilter,
                        minSizeBytes = minSizeBytes,
                        maxSizeBytes = maxSizeBytes,
                        maxDepth = maxDepth,
                        maxResults = maxResults,
                        searchId = searchId,
                    )
                    if (packed != null && packed.isNotEmpty()) {
                        out.write(packed)
                    }
                    out.flush()
                }
            }.onFailure {
                runCatching { writePipe.close() }
            }
        }
    }

    override fun cancelNativeSearch(searchId: Long) {
        authorize()
        NativePosixFs.cancelNativeSearch(searchId)
    }

    override fun measureDirectoryToPipe(path: String, measureId: Long, writePipe: ParcelFileDescriptor) {
        authorize()
        pipeExecutor.execute {
            try {
                writePipe.use { pfd ->
                    NativePosixFs.measureDirectoryToFd(path, measureId, pfd.fd)
                }
            } catch (_: Throwable) {
                runCatching { writePipe.close() }
            }
        }
    }

    override fun cancelMeasureDirectory(measureId: Long) {
        authorize()
        NativePosixFs.cancelMeasureDirectory(measureId)
    }

    override fun installApkToPipe(
        apkPath: String,
        replaceExisting: Boolean,
        allowTest: Boolean,
        allowDowngrade: Boolean,
        grantPermissions: Boolean,
        writePipe: ParcelFileDescriptor,
    ) {
        authorize()
        val options = ApkInstallOptions(
            replaceExisting = replaceExisting,
            allowTest = allowTest,
            allowDowngrade = allowDowngrade,
            grantPermissions = grantPermissions,
        )
        pipeExecutor.execute {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writePipe).use { out ->
                    PrivilegedApkInstaller.executeInPrivilegedProcess(
                        apkPath = apkPath,
                        options = options,
                        pipeOutput = out,
                    )
                }
            } catch (_: Throwable) {
                runCatching { writePipe.close() }
            }
        }
    }

    override fun openPtySession(sessionId: Long, cwd: String, cols: Int, rows: Int): ParcelFileDescriptor {
        authorize()
        val handle = NativePtyBridge.spawnPty(
            cwd = cwd.ifBlank { "/" },
            shellPath = "/system/bin/sh",
            termEnv = "xterm-256color",
            cols = cols,
            rows = rows,
        ).getOrElse { err ->
            throw IllegalStateException(err.message ?: "无法创建特权 PTY 会话")
        }
        activePtys.put(sessionId, handle)?.let { previous ->
            runCatching { previous.masterPfd.close() }
            runCatching { NativePtyBridge.terminateProcess(previous.childPid) }
        }
        return try {
            ParcelFileDescriptor.dup(handle.masterPfd.fileDescriptor)
        } catch (err: Throwable) {
            activePtys.remove(sessionId)
            runCatching { handle.masterPfd.close() }
            runCatching { NativePtyBridge.terminateProcess(handle.childPid) }
            throw IllegalStateException("复制特权 PTY 描述符失败: ${err.message}")
        }
    }

    override fun resizePtySession(sessionId: Long, cols: Int, rows: Int): Int {
        authorize()
        val handle = activePtys[sessionId] ?: return -1
        return NativePtyBridge.resizePty(handle.masterPfd.fd, cols, rows)
    }

    override fun closePtySession(sessionId: Long) {
        authorize()
        val handle = activePtys.remove(sessionId) ?: return
        runCatching { handle.masterPfd.close() }
        runCatching { NativePtyBridge.terminateProcess(handle.childPid) }
    }

    override fun destroy() {
        authorize()
        val remaining = activePtys.values.toList()
        activePtys.clear()
        remaining.forEach { handle ->
            runCatching { handle.masterPfd.close() }
            runCatching { NativePtyBridge.terminateProcess(handle.childPid) }
        }
        pipeExecutor.shutdown()
        onDestroyRequested?.invoke()
    }
}
