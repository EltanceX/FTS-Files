package io.github.eltancex.ftsfilemanager.player

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.BufferedRemoteRandomAccessReader
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-backend [DataSource.Factory] for AndroidX Media3 ExoPlayer.
 *
 * - [AccessBackend.ORDINARY]: direct [RandomAccessFile] seekable reads.
 * - [AccessBackend.ROOT] / [AccessBackend.SHIZUKU]: zero-copy [ParcelFileDescriptor] via
 *   privileged AIDL service (`openFileRead`), never leaking privileged URIs externally.
 * - [AccessBackend.SMB] / [AccessBackend.SFTP]: direct zero-copy random-access streaming over
 *   a shared [BufferedRemoteRandomAccessReader] (8 × 1 MiB LRU block cache) so multi-GB videos
 *   start and seek instantaneously with 0 bytes copied to local disk.
 * - [AccessBackend.FTP] / [AccessBackend.FTPS]: bounded app-private temp cache fallback
 *   (capped at 256 MiB, cleaned immediately on close).
 */
@OptIn(UnstableApi::class)
class VfsMediaDataSourceFactory(
    context: Context,
    val path: String,
    val backend: AccessBackend,
    val displayName: String,
    val sizeHintBytes: Long?,
    private val privilegedManager: PrivilegedBackendManager?,
    private val remoteManager: RemoteConnectionManager?,
    private val resolveOps: (AccessBackend) -> PosixOpsAdapter,
) : DataSource.Factory, Closeable {

    private val appContext = context.applicationContext
    private val lock = Any()
    private val closed = AtomicBoolean(false)
    private val bytesReadCounter = AtomicLong(0L)

    @Volatile
    private var sharedRemoteReader: BufferedRemoteRandomAccessReader? = null

    @Volatile
    private var ftpTempFile: File? = null

    val isRemoteRandomAccess: Boolean
        get() = backend == AccessBackend.SMB ||
            backend == AccessBackend.SFTP ||
            path.startsWith("smb://", ignoreCase = true) ||
            path.startsWith("sftp://", ignoreCase = true)

    val totalBytesRead: Long
        get() = bytesReadCounter.get()

    override fun createDataSource(): DataSource {
        return VfsMediaDataSource(
            factory = this,
            onBytesRead = { count -> bytesReadCounter.addAndGet(count.toLong()) },
        )
    }

    @Throws(IOException::class)
    internal fun getOrOpenSharedRemoteReader(): BufferedRemoteRandomAccessReader {
        sharedRemoteReader?.let { return it }
        synchronized(lock) {
            if (closed.get()) throw IOException("视频流会话已关闭")
            sharedRemoteReader?.let { return it }
            val rm = remoteManager ?: RemoteConnectionManager.getShared(appContext)
            val source = rm.openRandomAccess(path)
                ?: throw IOException("当前远程协议不支持随机流式读取: $path")
            val reader = BufferedRemoteRandomAccessReader(
                source = source,
                blockSize = REMOTE_VIDEO_BLOCK_SIZE,
                maxCachedBlocks = REMOTE_VIDEO_CACHED_BLOCKS,
            )
            sharedRemoteReader = reader
            return reader
        }
    }

    @Throws(IOException::class)
    internal fun getOrStageFtpTempFile(): File {
        ftpTempFile?.takeIf { it.isFile }?.let { return it }
        synchronized(lock) {
            if (closed.get()) throw IOException("视频流会话已关闭")
            ftpTempFile?.takeIf { it.isFile }?.let { return it }
            val knownSize = sizeHintBytes ?: -1L
            if (knownSize > MAX_FTP_VIDEO_CACHE_BYTES) {
                throw IOException("FTP/FTPS 不支持原生随机流式读取且文件超过 256 MiB 缓存上限，请先下载到本地播放")
            }
            val cacheDir = File(appContext.cacheDir, REMOTE_VIDEO_CACHE_DIR).apply { mkdirs() }
            cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
            val safeExt = displayName.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.ifEmpty { "mp4" }
            val tempFile = File(cacheDir, "ftp_video_${System.nanoTime()}.$safeExt")
            val ops = resolveOps(backend)
            var copied = 0L
            try {
                ops.openInputStream(path).use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            if (closed.get()) throw IOException("视频加载已取消")
                            val n = input.read(buf)
                            if (n <= 0) break
                            copied += n.toLong()
                            if (copied > MAX_FTP_VIDEO_CACHE_BYTES) {
                                throw IOException("FTP/FTPS 视频流超过 256 MiB 缓存上限，已中止")
                            }
                            output.write(buf, 0, n)
                        }
                        output.flush()
                    }
                }
            } catch (err: Throwable) {
                runCatching { tempFile.delete() }
                if (err is IOException) throw err
                throw IOException("缓存 FTP/FTPS 视频失败: ${err.message ?: err.javaClass.simpleName}", err)
            }
            ftpTempFile = tempFile
            return tempFile
        }
    }

    @Throws(IOException::class)
    internal fun openPrivilegedPfd(): ParcelFileDescriptor {
        if (closed.get()) throw IOException("视频流会话已关闭")
        val service = privilegedManager?.serviceFor(backend)
            ?: throw IOException("${backend.displayLabel} 尚未连接，请先授权连接后再播放")
        return service.openFileRead(path)
            ?: throw IOException("无法经 ${backend.badgeLabel} 通道打开视频文件")
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(lock) {
            val reader = sharedRemoteReader
            sharedRemoteReader = null
            runCatching { reader?.close() }

            val tmp = ftpTempFile
            ftpTempFile = null
            if (tmp != null && tmp.exists()) {
                runCatching { tmp.delete() }
            }
        }
    }

    companion object {
        // 8 × 1 MiB = 8 MiB block cache: covers MP4 ftyp/moov + smooth high-bitrate sequential streaming
        const val REMOTE_VIDEO_BLOCK_SIZE: Int = 1024 * 1024
        const val REMOTE_VIDEO_CACHED_BLOCKS: Int = 8
        const val MAX_FTP_VIDEO_CACHE_BYTES: Long = 256L * 1024L * 1024L
        const val REMOTE_VIDEO_CACHE_DIR: String = "fts_video_cache"

        fun buildVirtualUri(path: String, backend: AccessBackend, displayName: String = "video.mp4"): Uri =
            Uri.Builder()
                .scheme("fts-vfs")
                .authority(backend.name.lowercase())
                .appendPath(displayName.ifBlank { "video.mp4" })
                .appendQueryParameter("path", path)
                .build()

        fun cleanAllFtpVideoCache(context: Context) {
            val cacheDir = File(context.applicationContext.cacheDir, REMOTE_VIDEO_CACHE_DIR)
            if (cacheDir.isDirectory) {
                cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
            }
        }
    }
}

@OptIn(UnstableApi::class)
private class VfsMediaDataSource(
    private val factory: VfsMediaDataSourceFactory,
    private val onBytesRead: (Int) -> Unit,
) : BaseDataSource(/* isNetwork = */ factory.backend.isRemote) {

    private var currentUri: Uri? = null
    private var opened = false
    private var currentPosition = 0L
    private var bytesRemaining = 0L

    private var raf: RandomAccessFile? = null
    private var pfd: ParcelFileDescriptor? = null
    private var pfdStream: FileInputStream? = null
    private var pfdChannel: FileChannel? = null
    private var remoteReader: BufferedRemoteRandomAccessReader? = null

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        transferInitializing(dataSpec)

        val totalSize: Long = try {
            when {
                factory.backend == AccessBackend.ORDINARY -> {
                    val file = File(factory.path)
                    if (!file.isFile || !file.canRead()) {
                        throw IOException("无法读取本地视频文件: ${factory.path}")
                    }
                    val openedRaf = RandomAccessFile(file, "r")
                    raf = openedRaf
                    openedRaf.length()
                }
                factory.backend.isPrivileged -> {
                    val openedPfd = factory.openPrivilegedPfd()
                    pfd = openedPfd
                    val fis = FileInputStream(openedPfd.fileDescriptor)
                    pfdStream = fis
                    val ch = fis.channel
                    pfdChannel = ch
                    ch.size().takeIf { it >= 0L } ?: (factory.sizeHintBytes ?: 0L)
                }
                factory.isRemoteRandomAccess -> {
                    val reader = factory.getOrOpenSharedRemoteReader()
                    remoteReader = reader
                    reader.sizeBytes
                }
                else -> {
                    val staged = factory.getOrStageFtpTempFile()
                    val openedRaf = RandomAccessFile(staged, "r")
                    raf = openedRaf
                    openedRaf.length()
                }
            }
        } catch (err: Throwable) {
            closeInternalHandles()
            if (err is IOException) throw err
            throw IOException("打开视频数据源失败: ${err.message ?: err.javaClass.simpleName}", err)
        }

        val startPos = dataSpec.position.coerceAtLeast(0L)
        if (startPos > totalSize) {
            closeInternalHandles()
            throw IOException("请求的偏移位置超出视频长度 ($startPos > $totalSize)")
        }

        currentPosition = startPos
        val available = (totalSize - startPos).coerceAtLeast(0L)
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            minOf(available, dataSpec.length.coerceAtLeast(0L))
        } else {
            available
        }

        raf?.seek(currentPosition)
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT

        val toRead = minOf(length.toLong(), bytesRemaining).toInt()
        val readCount: Int = when {
            raf != null -> {
                val n = raf!!.read(buffer, offset, toRead)
                if (n < 0) return C.RESULT_END_OF_INPUT
                n
            }
            pfdChannel != null -> {
                val bb = ByteBuffer.wrap(buffer, offset, toRead)
                val n = pfdChannel!!.read(bb, currentPosition)
                if (n <= 0) return C.RESULT_END_OF_INPUT
                n
            }
            remoteReader != null -> {
                val n = remoteReader!!.readAt(currentPosition, buffer, offset, toRead)
                if (n <= 0) return C.RESULT_END_OF_INPUT
                n
            }
            else -> return C.RESULT_END_OF_INPUT
        }

        currentPosition += readCount.toLong()
        bytesRemaining -= readCount.toLong()
        onBytesRead(readCount)
        bytesTransferred(readCount)
        return readCount
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        closeInternalHandles()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeInternalHandles() {
        // Note: shared remoteReader is owned & closed by VfsMediaDataSourceFactory so ExoPlayer
        // seeks reuse the open SMB/SFTP handle and 8 MiB block cache without re-handshaking.
        remoteReader = null

        val r = raf
        raf = null
        runCatching { r?.close() }

        pfdChannel = null
        val fis = pfdStream
        pfdStream = null
        runCatching { fis?.close() }

        val fd = pfd
        pfd = null
        runCatching { fd?.close() }
    }
}
