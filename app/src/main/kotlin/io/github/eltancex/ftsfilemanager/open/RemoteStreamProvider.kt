package io.github.eltancex.ftsfilemanager.open

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import io.github.eltancex.ftsfilemanager.remote.BufferedRemoteRandomAccessReader
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

/**
 * Read-only random-access streaming [ContentProvider] for remote SMB/SFTP files.
 *
 * Uses Android's native [StorageManager.openProxyFileDescriptor] (`ProxyFileDescriptorCallback`)
 * backed by [BufferedRemoteRandomAccessReader] so external players (VLC, MX Player, mpv, system
 * video/audio/PDF apps) and in-app [android.graphics.pdf.PdfRenderer] can stream and seek multi-GB
 * remote files directly with zero local disk copy and zero listening HTTP sockets.
 */
class RemoteStreamProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? =
        resolveEntry(uri)?.mimeType

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val entry = resolveEntry(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { idx ->
            when (cols[idx]) {
                OpenableColumns.DISPLAY_NAME -> entry.displayName
                OpenableColumns.SIZE -> entry.sizeBytes.takeIf { it >= 0L }
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (!mode.startsWith("r") || mode.contains("w") || mode.contains("t")) {
            throw FileNotFoundException("远程流仅支持只读打开")
        }
        val ctx = context?.applicationContext
            ?: throw FileNotFoundException("RemoteStreamProvider 上下文不可用")
        val entry = resolveEntry(uri)
            ?: throw FileNotFoundException("远程流授权已过期，请回到 FTS Files 重新打开")

        return openProxyDescriptor(ctx, entry.remotePath)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private data class StreamEntry(
        val remotePath: String,
        val displayName: String,
        val sizeBytes: Long,
        val mimeType: String,
        val expiresAtMs: Long,
    )

    companion object {
        private const val LIFETIME_MS = 24 * 60 * 60 * 1000L
        private const val MAX_ACTIVE_TOKENS = 64

        private val activeStreams = LinkedHashMap<String, StreamEntry>()
        private val proxyThreadLock = Any()

        @Volatile
        private var proxyHandler: Handler? = null

        private fun getProxyHandler(): Handler {
            proxyHandler?.let { return it }
            return synchronized(proxyThreadLock) {
                proxyHandler ?: HandlerThread("fts-remote-stream-proxy").apply {
                    isDaemon = true
                    start()
                }.let { thread ->
                    Handler(thread.looper).also { proxyHandler = it }
                }
            }
        }

        @Synchronized
        private fun pruneExpiredLocked() {
            val now = SystemClock.elapsedRealtime()
            activeStreams.values.removeAll { it.expiresAtMs <= now }
        }

        @Synchronized
        internal fun issue(
            context: Context,
            remotePath: String,
            displayName: String,
            sizeBytes: Long,
            mimeOverride: String? = null,
        ): Pair<Uri, String> {
            pruneExpiredLocked()
            val token = UUID.randomUUID().toString()
            val cleanName = displayName.ifBlank { "remote_file" }
                .replace('/', '_')
                .replace('\\', '_')
            val mime = mimeOverride?.takeIf { it.isNotBlank() }
                ?: SelectedDocumentsProvider.mime(cleanName)
            while (activeStreams.size >= MAX_ACTIVE_TOKENS) {
                val oldest = activeStreams.keys.firstOrNull() ?: break
                activeStreams.remove(oldest)
            }
            activeStreams[token] = StreamEntry(
                remotePath = remotePath,
                displayName = cleanName,
                sizeBytes = sizeBytes,
                mimeType = mime,
                expiresAtMs = SystemClock.elapsedRealtime() + LIFETIME_MS,
            )
            val uri = Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.remote-stream")
                .appendPath("stream")
                .appendPath(token)
                .appendPath(cleanName)
                .build()
            return uri to mime
        }

        @Synchronized
        private fun resolveEntry(uri: Uri): StreamEntry? {
            pruneExpiredLocked()
            val segments = uri.pathSegments
            if (segments.size < 2 || segments[0] != "stream") return null
            val token = segments[1]
            return activeStreams[token]
        }

        /**
         * Opens a seekable read-only [ParcelFileDescriptor] backed directly by a remote SMB/SFTP
         * [BufferedRemoteRandomAccessReader] (usable both by external apps via [openFile] and by
         * in-process APIs such as [android.graphics.pdf.PdfRenderer]).
         */
        @Throws(FileNotFoundException::class)
        internal fun openProxyDescriptor(
            context: Context,
            remotePath: String,
            remoteManager: RemoteConnectionManager = RemoteConnectionManager.getShared(context),
        ): ParcelFileDescriptor {
            val storageManager = context.getSystemService(StorageManager::class.java)
                ?: throw FileNotFoundException("系统 StorageManager 不可用")
            val source = try {
                remoteManager.openRandomAccess(remotePath)
                    ?: throw FileNotFoundException("当前远程协议不支持随机流式读取: $remotePath")
            } catch (err: FileNotFoundException) {
                throw err
            } catch (err: Exception) {
                throw FileNotFoundException("无法打开远程流: ${err.message ?: err.javaClass.simpleName}").apply {
                    initCause(err)
                }
            }
            val reader = BufferedRemoteRandomAccessReader(source)
            val callback = object : ProxyFileDescriptorCallback() {
                override fun onGetSize(): Long = reader.sizeBytes

                override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                    return try {
                        reader.readAt(offset, data, 0, size)
                    } catch (err: IOException) {
                        throw ErrnoException("onRead", OsConstants.EIO, err)
                    }
                }

                override fun onRelease() {
                    reader.close()
                }
            }
            return try {
                storageManager.openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_ONLY,
                    callback,
                    getProxyHandler(),
                )
            } catch (err: Exception) {
                reader.close()
                throw FileNotFoundException("创建远程流代理描述符失败: ${err.message ?: err.javaClass.simpleName}").apply {
                    initCause(err)
                }
            }
        }
    }
}
