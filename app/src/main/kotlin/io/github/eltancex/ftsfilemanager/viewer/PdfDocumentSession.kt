package io.github.eltancex.ftsfilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.eltancex.ftsfilemanager.open.RemoteStreamProvider
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

sealed interface PdfOpenOutcome {
    data class Success(val session: PdfDocumentSession) : PdfOpenOutcome
    data class PasswordRequired(
        val supportsInAppUnlock: Boolean,
        val wrongPassword: Boolean,
    ) : PdfOpenOutcome

    data class Error(val message: String) : PdfOpenOutcome
}

data class PdfQuickMetadata(
    val pageCount: Int,
    val firstPageWidthPt: Int,
    val firstPageHeightPt: Int,
    val isPasswordProtected: Boolean = false,
) {
    fun formatSummary(): String {
        if (isPasswordProtected) {
            return "已加密 PDF（打开时需验证密码）"
        }
        val sizeText = PdfViewerMath.formatPageSizeSummary(firstPageWidthPt, firstPageHeightPt)
        return "$pageCount 页 · 首页 $sizeText"
    }

    fun formatCompactBadge(): String {
        if (isPasswordProtected) return "已加密 PDF"
        return PdfViewerMath.formatCompactPageBadge(pageCount, firstPageWidthPt, firstPageHeightPt)
    }
}

/**
 * Multi-backend, memory-bounded PDF rendering session backed by Android's native [PdfRenderer].
 *
 * - Supports Ordinary local files (`ParcelFileDescriptor.open`), Root / Shizuku zero-copy FDs
 *   (`IPrivilegedFsService.openFileRead`), SMB / SFTP zero-copy streaming (`RemoteStreamProvider`),
 *   and bounded temp-file fallback for FTP/FTPS.
 * - Strictly serializes every [PdfRenderer.openPage] / [PdfRenderer.Page.render] call on a
 *   single-threaded dispatcher because [PdfRenderer] permits only one open page at a time.
 * - Keeps rendered bitmaps within a strict 48 MiB [LruCache] budget.
 */
class PdfDocumentSession private constructor(
    private val renderer: PdfRenderer,
    private val descriptor: ParcelFileDescriptor,
    private val tempFileToDelete: File?,
    val pageCount: Int,
    initialMetrics: Map<Int, PdfPageMetrics>,
    val defaultAspectRatio: Float,
    val firstPageMetrics: PdfPageMetrics?,
    val isStreamingRemote: Boolean,
    private val renderExecutor: ExecutorService,
) : Closeable {

    private val renderDispatcher = renderExecutor.asCoroutineDispatcher()
    private val metricsByPage = ConcurrentHashMap<Int, PdfPageMetrics>(initialMetrics)
    private val bestKeyByPage = ConcurrentHashMap<Int, PdfPageKey>()
    private val closed = AtomicBoolean(false)

    private val bitmapCache = object : LruCache<PdfPageKey, ImageBitmap>(BITMAP_CACHE_MAX_KB) {
        override fun sizeOf(key: PdfPageKey, value: ImageBitmap): Int {
            val bytes = value.width.toLong() * value.height.toLong() * 4L
            return (bytes / 1024L).toInt().coerceAtLeast(1)
        }
    }

    fun getPageMetrics(pageIndex: Int): PdfPageMetrics? = metricsByPage[pageIndex]

    fun getPageAspectRatio(pageIndex: Int): Float =
        metricsByPage[pageIndex]?.aspectRatio ?: defaultAspectRatio

    /**
     * Returns an exact cached bitmap for [pageIndex] at the target size if present.
     */
    fun getExactCachedPage(pageIndex: Int, viewportWidthPx: Int, zoomScale: Float): ImageBitmap? {
        if (closed.get()) return null
        val metrics = metricsByPage[pageIndex] ?: firstPageMetrics
        if (metrics != null) {
            val (w, h) = PdfViewerMath.computeRenderDimensions(
                pageWidthPt = metrics.widthPt,
                pageHeightPt = metrics.heightPt,
                viewportWidthPx = viewportWidthPx,
                zoomScale = zoomScale,
            )
            bitmapCache.get(PdfPageKey(pageIndex, w, h))?.let { return it }
        }
        return null
    }

    /**
     * Returns the most recently rendered cached bitmap for [pageIndex] at any resolution,
     * keeping the page crisp with zero white flicker while a higher-zoom tile renders.
     */
    fun getBestCachedPage(pageIndex: Int): ImageBitmap? {
        if (closed.get()) return null
        val key = bestKeyByPage[pageIndex] ?: return null
        return bitmapCache.get(key)
    }

    suspend fun renderPage(
        pageIndex: Int,
        viewportWidthPx: Int,
        zoomScale: Float,
    ): ImageBitmap? {
        if (closed.get() || pageIndex !in 0 until pageCount) return null
        val quantizedZoom = PdfViewerMath.quantizeZoomBucket(zoomScale)
        getExactCachedPage(pageIndex, viewportWidthPx, quantizedZoom)?.let { return it }

        return runCatching {
            withContext(renderDispatcher) {
                if (closed.get() || pageIndex !in 0 until pageCount) return@withContext null
                runCatching {
                    renderer.openPage(pageIndex).use { page ->
                        val metrics = PdfPageMetrics(page.width, page.height)
                        metricsByPage[pageIndex] = metrics
                        val (targetW, targetH) = PdfViewerMath.computeRenderDimensions(
                            pageWidthPt = page.width,
                            pageHeightPt = page.height,
                            viewportWidthPx = viewportWidthPx,
                            zoomScale = quantizedZoom,
                        )
                        val key = PdfPageKey(pageIndex, targetW, targetH)
                        bitmapCache.get(key)?.let { existing ->
                            bestKeyByPage[pageIndex] = key
                            return@use existing
                        }
                        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val imageBitmap = bitmap.asImageBitmap()
                        bitmapCache.put(key, imageBitmap)
                        val prevKey = bestKeyByPage[pageIndex]
                        if (prevKey == null || bitmapCache.get(prevKey) == null || targetW >= prevKey.renderWidthPx) {
                            bestKeyByPage[pageIndex] = key
                        }
                        imageBitmap
                    }
                }.getOrNull()
            }
        }.getOrNull()
    }

    /**
     * Non-blocking, thread-safe teardown: marks the session closed immediately and schedules
     * [PdfRenderer.close] + FD close on the exact same single thread that renders pages,
     * eliminating any race with in-flight [PdfRenderer.openPage] calls.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        bitmapCache.evictAll()
        bestKeyByPage.clear()
        runCatching {
            renderExecutor.execute {
                runCatching { renderer.close() }
                runCatching { descriptor.close() }
                tempFileToDelete?.let { f -> runCatching { f.delete() } }
            }
        }.onFailure {
            runCatching { renderer.close() }
            runCatching { descriptor.close() }
            tempFileToDelete?.let { f -> runCatching { f.delete() } }
        }
        runCatching { renderExecutor.shutdown() }
    }

    companion object {
        private const val BITMAP_CACHE_MAX_KB = 48 * 1024 // 48 MiB cap
        private const val PREFETCH_METRICS_PAGE_CAP = 120
        private const val MAX_FTP_STAGE_BYTES = 128L * 1024L * 1024L

        fun supportsPasswordUnlock(): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

        suspend fun open(
            context: Context,
            path: String,
            backend: AccessBackend,
            privilegedManager: PrivilegedBackendManager? = null,
            remoteManager: RemoteConnectionManager? = null,
            password: String? = null,
        ): PdfOpenOutcome {
            val serialExecutor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "fts-pdf-renderer").apply { isDaemon = true }
            }
            val serialDispatcher = serialExecutor.asCoroutineDispatcher()
            val outcome = withContext(serialDispatcher) {
                val opened = openSeekableDescriptor(
                    context = context,
                    path = path,
                    backend = backend,
                    privilegedManager = privilegedManager,
                    remoteManager = remoteManager,
                )
                val desc = opened.descriptor ?: return@withContext PdfOpenOutcome.Error(
                    opened.errorMessage ?: "无法打开 PDF 文件",
                )

                try {
                    val renderer = createPdfRenderer(desc, password)
                    val count = renderer.pageCount
                    if (count <= 0) {
                        runCatching { renderer.close() }
                        runCatching { desc.close() }
                        opened.tempFile?.let { runCatching { it.delete() } }
                        return@withContext PdfOpenOutcome.Error("PDF 文档不包含任何可显示页面")
                    }

                    val initialMetrics = LinkedHashMap<Int, PdfPageMetrics>()
                    val prefetchCount = count.coerceAtMost(PREFETCH_METRICS_PAGE_CAP)
                    for (idx in 0 until prefetchCount) {
                        runCatching {
                            renderer.openPage(idx).use { page ->
                                initialMetrics[idx] = PdfPageMetrics(page.width, page.height)
                            }
                        }
                    }
                    val firstMetrics = initialMetrics[0]
                    val defaultAspect = firstMetrics?.aspectRatio ?: PdfViewerMath.DEFAULT_ASPECT_RATIO

                    PdfOpenOutcome.Success(
                        PdfDocumentSession(
                            renderer = renderer,
                            descriptor = desc,
                            tempFileToDelete = opened.tempFile,
                            pageCount = count,
                            initialMetrics = initialMetrics,
                            defaultAspectRatio = defaultAspect,
                            firstPageMetrics = firstMetrics,
                            isStreamingRemote = opened.isStreamingRemote,
                            renderExecutor = serialExecutor,
                        ),
                    )
                } catch (_: SecurityException) {
                    runCatching { desc.close() }
                    opened.tempFile?.let { runCatching { it.delete() } }
                    PdfOpenOutcome.PasswordRequired(
                        supportsInAppUnlock = supportsPasswordUnlock(),
                        wrongPassword = !password.isNullOrEmpty(),
                    )
                } catch (err: Exception) {
                    runCatching { desc.close() }
                    opened.tempFile?.let { runCatching { it.delete() } }
                    PdfOpenOutcome.Error("无法解析 PDF：${err.message ?: err.javaClass.simpleName}")
                }
            }
            if (outcome !is PdfOpenOutcome.Success) {
                runCatching { serialExecutor.shutdown() }
            }
            return outcome
        }

        /**
         * Fast metadata probe (page count & first page dimensions) used by the right-hand
         * details pane. Never throws; returns null if unreadable or unsupported.
         */
        fun probeQuickMetadata(
            context: Context,
            path: String,
            backend: AccessBackend,
            privilegedManager: PrivilegedBackendManager? = null,
            remoteManager: RemoteConnectionManager? = null,
        ): PdfQuickMetadata? {
            // Avoid downloading entire FTP files just for details pane metadata
            if (backend == AccessBackend.FTP || backend == AccessBackend.FTPS ||
                PathFormat.isFtpPath(path) || PathFormat.isFtpsPath(path)
            ) {
                return null
            }
            val opened = openSeekableDescriptor(
                context = context,
                path = path,
                backend = backend,
                privilegedManager = privilegedManager,
                remoteManager = remoteManager,
            )
            val desc = opened.descriptor ?: return null
            return try {
                PdfRenderer(desc).use { renderer ->
                    val count = renderer.pageCount
                    if (count <= 0) return null
                    val first = renderer.openPage(0).use { p -> p.width to p.height }
                    PdfQuickMetadata(
                        pageCount = count,
                        firstPageWidthPt = first.first,
                        firstPageHeightPt = first.second,
                    )
                }
            } catch (_: SecurityException) {
                PdfQuickMetadata(
                    pageCount = 0,
                    firstPageWidthPt = 0,
                    firstPageHeightPt = 0,
                    isPasswordProtected = true,
                )
            } catch (_: Exception) {
                null
            } finally {
                runCatching { desc.close() }
                opened.tempFile?.let { runCatching { it.delete() } }
            }
        }

        /**
         * Renders page 0 as a bounded thumbnail bitmap (white paper background) for the
         * details pane or file grid. Works across local, privileged (Root/Shizuku), and
         * SMB/SFTP random-access streaming paths.
         */
        fun renderFirstPageThumbnail(
            context: Context,
            path: String,
            backend: AccessBackend,
            targetMaxSidePx: Int,
            privilegedManager: PrivilegedBackendManager? = null,
            remoteManager: RemoteConnectionManager? = null,
        ): Bitmap? {
            if (backend == AccessBackend.FTP || backend == AccessBackend.FTPS ||
                PathFormat.isFtpPath(path) || PathFormat.isFtpsPath(path)
            ) {
                return null
            }
            val opened = openSeekableDescriptor(
                context = context,
                path = path,
                backend = backend,
                privilegedManager = privilegedManager,
                remoteManager = remoteManager,
            )
            val desc = opened.descriptor ?: return null
            return try {
                PdfRenderer(desc).use { renderer ->
                    if (renderer.pageCount <= 0) return null
                    renderer.openPage(0).use { page ->
                        val maxSide = targetMaxSidePx.coerceIn(64, 720)
                        val w = page.width.coerceAtLeast(1)
                        val h = page.height.coerceAtLeast(1)
                        val scale = maxSide.toFloat() / maxOf(w, h).toFloat()
                        val outW = (w * scale).toInt().coerceIn(32, maxSide)
                        val outH = (h * scale).toInt().coerceIn(32, maxSide)
                        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { desc.close() }
                opened.tempFile?.let { runCatching { it.delete() } }
            }
        }

        private fun createPdfRenderer(
            pfd: ParcelFileDescriptor,
            password: String?,
        ): PdfRenderer {
            return if (!password.isNullOrEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                createPdfRendererApi35(pfd, password)
            } else {
                PdfRenderer(pfd)
            }
        }

        @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
        private fun createPdfRendererApi35(
            pfd: ParcelFileDescriptor,
            password: String,
        ): PdfRenderer {
            val params = LoadParams.Builder()
                .setPassword(password)
                .build()
            return PdfRenderer(pfd, params)
        }

        private data class OpenedDescriptor(
            val descriptor: ParcelFileDescriptor? = null,
            val tempFile: File? = null,
            val isStreamingRemote: Boolean = false,
            val errorMessage: String? = null,
        )

        private fun openSeekableDescriptor(
            context: Context,
            path: String,
            backend: AccessBackend,
            privilegedManager: PrivilegedBackendManager?,
            remoteManager: RemoteConnectionManager?,
        ): OpenedDescriptor {
            val isRemote = backend.isRemote || PathFormat.isRemotePath(path)
            if (isRemote) {
                val rm = remoteManager ?: RemoteConnectionManager.getShared(context)
                val isRandomAccess = PathFormat.isSmbPath(path) || PathFormat.isSftpPath(path) ||
                    backend == AccessBackend.SMB || backend == AccessBackend.SFTP
                if (isRandomAccess) {
                    return try {
                        val pfd = RemoteStreamProvider.openProxyDescriptor(context, path, rm)
                        OpenedDescriptor(descriptor = pfd, isStreamingRemote = true)
                    } catch (err: Exception) {
                        OpenedDescriptor(errorMessage = "无法流式打开远程 PDF：${err.message ?: err.javaClass.simpleName}")
                    }
                }
                // FTP/FTPS fallback: bounded temp staging file, cleaned on session close
                return stageFtpPdfToTemp(context, path, rm)
            }

            if (backend.isPrivileged) {
                val pm = privilegedManager ?: PrivilegedBackendManager.getShared(context)
                val service = pm.serviceFor(backend)
                    ?: return OpenedDescriptor(errorMessage = "尚未连接 ${backend.displayLabel} 服务，无法读取特权目录 PDF")
                return try {
                    val pfd = service.openFileRead(path)
                        ?: return OpenedDescriptor(errorMessage = "特权服务无法打开文件描述符：$path")
                    OpenedDescriptor(descriptor = pfd)
                } catch (err: Exception) {
                    OpenedDescriptor(errorMessage = "特权读取 PDF 失败：${err.message ?: err.javaClass.simpleName}")
                }
            }

            val file = File(path)
            if (!file.exists()) {
                return OpenedDescriptor(errorMessage = "文件不存在：$path")
            }
            if (!file.canRead()) {
                return OpenedDescriptor(errorMessage = "当前权限无法读取：$path")
            }
            return try {
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                OpenedDescriptor(descriptor = pfd)
            } catch (err: Exception) {
                OpenedDescriptor(errorMessage = "打开本地 PDF 失败：${err.message ?: err.javaClass.simpleName}")
            }
        }

        private fun stageFtpPdfToTemp(
            context: Context,
            remotePath: String,
            remoteManager: RemoteConnectionManager,
        ): OpenedDescriptor {
            val cacheDir = File(context.cacheDir, "pdf_remote_cache").apply { mkdirs() }
            val tempFile = File(cacheDir, "pdf_${UUID.randomUUID()}.pdf")
            return try {
                val driver = remoteManager.getOrConnectDriverForPath(remotePath)
                var copied = 0L
                driver.openInputStream(remotePath).use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            copied += n
                            if (copied > MAX_FTP_STAGE_BYTES) {
                                throw IOException("FTP/FTPS PDF 超过 128 MiB 临时缓存上限")
                            }
                            output.write(buf, 0, n)
                        }
                    }
                }
                val pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
                OpenedDescriptor(descriptor = pfd, tempFile = tempFile)
            } catch (err: Exception) {
                runCatching { tempFile.delete() }
                OpenedDescriptor(errorMessage = "无法缓存 FTP PDF：${err.message ?: err.javaClass.simpleName}")
            }
        }
    }
}
