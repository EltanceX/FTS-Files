package io.github.eltancex.ftsfilemanager.remote

import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.VfsListResult
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RemoteStat(
    val exists: Boolean,
    val isDirectory: Boolean = false,
    val isSymlink: Boolean = false,
    val sizeBytes: Long? = null,
    val modifiedEpochMs: Long = 0L,
    val posixMode: String = "",
    val owner: String = "",
    val isReadOnly: Boolean = false,
)

interface RemoteVfsDriver : Closeable {
    val profile: RemoteProfile

    fun isConnected(): Boolean
    fun listDirectory(remotePath: String): VfsListResult
    fun stat(remotePath: String): RemoteStat
    fun readSymlinkTarget(remotePath: String): String?
    fun listChildPaths(remotePath: String): List<String>
    fun createDirectory(remotePath: String): Int
    fun createEmptyFile(remotePath: String): Int
    fun rename(srcPath: String, dstPath: String, replaceExisting: Boolean): Int
    fun unlinkSingle(remotePath: String): Int
    fun openInputStream(remotePath: String): InputStream
    fun openOutputStream(remotePath: String): OutputStream
    fun openRandomAccess(remotePath: String): RemoteRandomAccessSource? = null
    fun readBoundedPreview(remotePath: String, maxBytes: Int): String?
    fun setLastModified(remotePath: String, epochMs: Long)
}

internal object RemoteFormatters {
    private val dateFormatHolder = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    }

    fun formatEpochMs(epochMs: Long): String {
        if (epochMs <= 0L) return "—"
        return dateFormatHolder.get()?.format(Date(epochMs)) ?: "—"
    }

    fun typeLabelFor(name: String, kind: FsEntryKind): String = when (kind) {
        FsEntryKind.DIRECTORY -> "文件夹"
        FsEntryKind.SYMLINK -> "符号链接"
        FsEntryKind.OTHER -> "特殊项"
        FsEntryKind.FILE -> {
            val ext = name.substringAfterLast('.', "").uppercase(Locale.ROOT)
            if (ext.isEmpty() || ext == name.uppercase(Locale.ROOT)) "文件" else "$ext 文件"
        }
    }

    fun formatUnixMode(permissions: Int, kind: FsEntryKind): String {
        val prefix = when (kind) {
            FsEntryKind.DIRECTORY -> 'd'
            FsEntryKind.SYMLINK -> 'l'
            FsEntryKind.FILE -> '-'
            FsEntryKind.OTHER -> '?'
        }
        val chars = CharArray(10)
        chars[0] = prefix
        chars[1] = if (permissions and 0b100_000_000 != 0) 'r' else '-'
        chars[2] = if (permissions and 0b010_000_000 != 0) 'w' else '-'
        chars[3] = if (permissions and 0b001_000_000 != 0) 'x' else '-'
        chars[4] = if (permissions and 0b000_100_000 != 0) 'r' else '-'
        chars[5] = if (permissions and 0b000_010_000 != 0) 'w' else '-'
        chars[6] = if (permissions and 0b000_001_000 != 0) 'x' else '-'
        chars[7] = if (permissions and 0b000_000_100 != 0) 'r' else '-'
        chars[8] = if (permissions and 0b000_000_010 != 0) 'w' else '-'
        chars[9] = if (permissions and 0b000_000_001 != 0) 'x' else '-'
        return String(chars)
    }
}
