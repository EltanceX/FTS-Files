package io.github.eltancex.ftsfilemanager.remote

import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.InputStream
import java.io.OutputStream

/**
 * Adapts [RemoteConnectionManager] (SMB2/3 & SFTP) to [PosixOpsAdapter], enabling
 * cross-backend copy/move/drag, built-in text editing, image viewing, checksums,
 * archive browsing, and folder size measurement over network shares.
 */
class RemoteNetworkOpsAdapter(
    private val connectionManager: RemoteConnectionManager,
) : PosixOpsAdapter {
    private fun driverFor(path: String): RemoteVfsDriver =
        connectionManager.getOrConnectDriverForPath(path)

    override fun existsNoFollow(path: String): Boolean =
        runCatching { driverFor(path).stat(path).exists }.getOrDefault(false)

    override fun isDirectoryNoFollow(path: String): Boolean =
        runCatching { driverFor(path).stat(path).isDirectory }.getOrDefault(false)

    override fun isSymlink(path: String): Boolean =
        runCatching { driverFor(path).stat(path).isSymlink }.getOrDefault(false)

    override fun readSymlinkTarget(path: String): String? =
        runCatching { driverFor(path).readSymlinkTarget(path) }.getOrNull()

    override fun fileSizeNoFollow(path: String): Long? =
        runCatching {
            val s = driverFor(path).stat(path)
            if (s.exists && !s.isDirectory) s.sizeBytes else null
        }.getOrNull()

    override fun listChildren(dirPath: String): List<String> =
        driverFor(dirPath).listChildPaths(dirPath)

    override fun createDirectory(path: String): Int =
        driverFor(path).createDirectory(path)

    override fun createEmptyFile(path: String): Int =
        driverFor(path).createEmptyFile(path)

    override fun rename(srcPath: String, dstPath: String, replaceExisting: Boolean): Int =
        driverFor(srcPath).rename(srcPath, dstPath, replaceExisting)

    override fun unlinkSingle(path: String): Int =
        driverFor(path).unlinkSingle(path)

    override fun createSymlink(target: String, linkPath: String): Int = 95 // EOPNOTSUPP

    override fun copyTimestamps(srcPath: String, dstPath: String) {
        runCatching {
            val srcId = PathFormat.remoteProfileId(srcPath)
            val dstId = PathFormat.remoteProfileId(dstPath)
            if (srcId != null && dstId != null) {
                val mtime = driverFor(srcPath).stat(srcPath).modifiedEpochMs
                if (mtime > 0L) driverFor(dstPath).setLastModified(dstPath, mtime)
            }
        }
    }

    override fun sameDevice(pathA: String, pathB: String): Boolean {
        val parsedA = ParsedRemotePath.parse(pathA) ?: return false
        val parsedB = ParsedRemotePath.parse(pathB) ?: return false
        return when {
            parsedA is ParsedRemotePath.Smb && parsedB is ParsedRemotePath.Smb ->
                parsedA.profileId == parsedB.profileId && parsedA.shareName.equals(parsedB.shareName, ignoreCase = true)
            parsedA is ParsedRemotePath.Sftp && parsedB is ParsedRemotePath.Sftp ->
                parsedA.profileId == parsedB.profileId
            else -> false
        }
    }

    override fun openInputStream(path: String): InputStream =
        driverFor(path).openInputStream(path)

    override fun openOutputStream(path: String): OutputStream =
        driverFor(path).openOutputStream(path)
}
