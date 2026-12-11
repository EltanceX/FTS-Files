package io.github.eltancex.ftsfilemanager.privileged

import android.os.ParcelFileDescriptor
import android.system.Os
import io.github.eltancex.ftsfilemanager.ipc.IPrivilegedFsService
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.remote.RemoteNetworkOpsAdapter
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Runs LocalFileJobExecutor operations over an IPrivilegedFsService Binder (Root or Shizuku)
 * using zero-copy ParcelFileDescriptor streams for reading/writing file bytes.
 */
class RemotePosixOpsAdapter(
    private val manager: PrivilegedBackendManager,
    private val service: IPrivilegedFsService,
) : PosixOpsAdapter {
    private fun brief(path: String): LongArray =
        runCatching { service.statBrief(path) }.getOrElse { longArrayOf(-1L, 3L, 0L, 0L, 0L, -1L, -1L) }

    override fun existsNoFollow(path: String): Boolean = brief(path)[0] == 0L

    override fun isDirectoryNoFollow(path: String): Boolean {
        val b = brief(path)
        return b[0] == 0L && b[1] == 0L
    }

    override fun isSymlink(path: String): Boolean {
        val b = brief(path)
        return b[0] == 0L && b[1] == 2L
    }

    override fun readSymlinkTarget(path: String): String? =
        runCatching { service.readSymlinkTarget(path) }.getOrNull()

    override fun fileSizeNoFollow(path: String): Long? {
        val b = brief(path)
        if (b[0] != 0L || b[1] == 0L) return null
        return b[5].takeIf { it >= 0L }
    }

    override fun listChildren(dirPath: String): List<String> {
        val listed = manager.listDirectoryViaService(service, dirPath, isReadOnlyMount = false)
        return listed.entries.map { it.path }
    }

    override fun createDirectory(path: String): Int =
        runCatching { service.createDirectory(path, 0b111_111_101) }.getOrDefault(5)

    override fun createEmptyFile(path: String): Int =
        runCatching { service.createEmptyFile(path, 0b110_110_100) }.getOrDefault(5)

    override fun rename(srcPath: String, dstPath: String, replaceExisting: Boolean): Int =
        runCatching { service.renameEntry(srcPath, dstPath, replaceExisting) }.getOrDefault(5)

    override fun unlinkSingle(path: String): Int =
        runCatching { service.unlinkSingleEntry(path) }.getOrDefault(5)

    override fun createSymlink(target: String, linkPath: String): Int =
        runCatching { service.createSymlink(target, linkPath) }.getOrDefault(5)

    override fun copyTimestamps(srcPath: String, dstPath: String) {
        runCatching { service.copyTimestamps(srcPath, dstPath) }
    }

    override fun sameDevice(pathA: String, pathB: String): Boolean {
        val devA = brief(pathA)[6]
        val devB = brief(pathB)[6]
        return devA >= 0L && devA == devB
    }

    override fun openInputStream(path: String): InputStream {
        val pfd = runCatching { service.openFileRead(path) }.getOrElse {
            throw IOException("无法在特权后端打开读取流: $path", it)
        }
        return ParcelFileDescriptor.AutoCloseInputStream(pfd)
    }

    override fun openOutputStream(path: String): OutputStream {
        val pfd = runCatching { service.openFileWrite(path, true) }.getOrElse {
            throw IOException("无法在特权后端打开写入流: $path", it)
        }
        return ParcelFileDescriptor.AutoCloseOutputStream(pfd)
    }

    override fun writeInPlacePatches(path: String, runs: List<Pair<Long, ByteArray>>) {
        if (runs.isEmpty()) return
        val pfd = runCatching { service.openFileReadWrite(path) }.getOrElse {
            throw IOException("无法在特权后端打开原地读写 FD: $path", it)
        }
        pfd.use { parcelFd ->
            val fd = parcelFd.fileDescriptor
            val fileLen = runCatching { Os.fstat(fd).st_size }.getOrElse { err ->
                throw IOException("无法获取特权文件长度: $path", err)
            }
            for ((offset, data) in runs) {
                if (offset < 0L || offset + data.size.toLong() > fileLen) {
                    throw IOException("原地补丁偏移越界: offset=$offset, len=${data.size}, fileSize=$fileLen")
                }
            }
            for ((offset, data) in runs) {
                var written = 0
                while (written < data.size) {
                    val n = try {
                        Os.pwrite(fd, data, written, data.size - written, offset + written.toLong())
                    } catch (err: Exception) {
                        throw IOException("特权原地写入失败 (offset=${offset + written}): ${err.message}", err)
                    }
                    if (n <= 0) {
                        throw IOException("特权原地写入提前终止 (offset=${offset + written})")
                    }
                    written += n
                }
            }
            runCatching { fd.sync() }
        }
    }
}

/**
 * Selects Ordinary, Shizuku, Root, SMB, or SFTP PosixOpsAdapter on demand for FileJobRequest
 * and developer tools. Supports dual-adapter cross-backend transfers (Local <-> SMB <-> SFTP <-> Root).
 */
class BackendAwareOpsProvider(
    private val privilegedManager: PrivilegedBackendManager,
    private val remoteManager: RemoteConnectionManager? = null,
    private val ordinaryAdapter: PosixOpsAdapter = DefaultPosixOpsAdapter(),
) {
    private val remoteAdapter: PosixOpsAdapter? =
        remoteManager?.let { RemoteNetworkOpsAdapter(it) }

    fun resolveSingleAdapter(backend: AccessBackend): PosixOpsAdapter {
        if (backend.isRemote) {
            return remoteAdapter ?: throw IOException("网络驱动器服务未初始化")
        }
        if (backend == AccessBackend.ORDINARY) return ordinaryAdapter
        val service = privilegedManager.serviceFor(backend)
            ?: if (backend == AccessBackend.SHIZUKU) {
                privilegedManager.serviceFor(AccessBackend.ROOT)
            } else {
                null
            }
            ?: throw IOException("请先连接 ${backend.displayLabel} 后再执行特权文件操作")
        return RemotePosixOpsAdapter(privilegedManager, service)
    }

    fun resolvePair(
        sourceBackend: AccessBackend,
        targetBackend: AccessBackend,
    ): Pair<PosixOpsAdapter, PosixOpsAdapter> {
        if (sourceBackend.isRemote || targetBackend.isRemote) {
            val srcOps = resolveSingleAdapter(sourceBackend)
            val dstOps = if (targetBackend == sourceBackend) srcOps else resolveSingleAdapter(targetBackend)
            return srcOps to dstOps
        }
        val unified = resolveAdapter(sourceBackend, targetBackend)
        return unified to unified
    }

    fun resolveAdapter(sourceBackend: AccessBackend, targetBackend: AccessBackend): PosixOpsAdapter {
        if (sourceBackend.isRemote) return resolveSingleAdapter(sourceBackend)
        if (targetBackend.isRemote) return resolveSingleAdapter(targetBackend)
        val effective = when {
            sourceBackend == AccessBackend.ROOT || targetBackend == AccessBackend.ROOT -> AccessBackend.ROOT
            sourceBackend == AccessBackend.SHIZUKU || targetBackend == AccessBackend.SHIZUKU -> AccessBackend.SHIZUKU
            else -> AccessBackend.ORDINARY
        }
        return resolveSingleAdapter(effective)
    }
}
