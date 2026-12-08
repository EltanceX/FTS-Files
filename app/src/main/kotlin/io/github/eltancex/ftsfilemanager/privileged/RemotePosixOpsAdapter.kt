package io.github.eltancex.ftsfilemanager.privileged

import android.os.ParcelFileDescriptor
import io.github.eltancex.ftsfilemanager.ipc.IPrivilegedFsService
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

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

    override fun openOutputStream(path: String): FileOutputStream {
        val pfd = runCatching { service.openFileWrite(path, true) }.getOrElse {
            throw IOException("无法在特权后端打开写入流: $path", it)
        }
        return ParcelFileDescriptor.AutoCloseOutputStream(pfd)
    }
}

/**
 * Selects Ordinary, Shizuku, or Root PosixOpsAdapter on demand for a FileJobRequest.
 * When either source or destination requires Root/Shizuku, routes cleanly through that privileged service
 * (which also has read/write visibility across ordinary paths on the same device).
 */
class BackendAwareOpsProvider(
    private val privilegedManager: PrivilegedBackendManager,
    private val ordinaryAdapter: PosixOpsAdapter = DefaultPosixOpsAdapter(),
) {
    fun resolveAdapter(sourceBackend: AccessBackend, targetBackend: AccessBackend): PosixOpsAdapter {
        val effective = when {
            sourceBackend == AccessBackend.ROOT || targetBackend == AccessBackend.ROOT -> AccessBackend.ROOT
            sourceBackend == AccessBackend.SHIZUKU || targetBackend == AccessBackend.SHIZUKU -> AccessBackend.SHIZUKU
            else -> AccessBackend.ORDINARY
        }
        if (effective == AccessBackend.ORDINARY) return ordinaryAdapter
        val service = privilegedManager.serviceFor(effective)
            ?: if (effective == AccessBackend.SHIZUKU) {
                privilegedManager.serviceFor(AccessBackend.ROOT)
            } else {
                null
            }
            ?: throw IOException("请先连接 ${effective.displayLabel} 后再执行特权文件操作")
        return RemotePosixOpsAdapter(privilegedManager, service)
    }
}
