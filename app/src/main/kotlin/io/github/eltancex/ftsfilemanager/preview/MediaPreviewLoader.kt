package io.github.eltancex.ftsfilemanager.preview

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.media.ThumbnailUtils
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.player.VideoMetadataProbe
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.viewer.PdfDocumentSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

class MediaPreviewLoader(
    private val context: Context,
) {
    private val cache = object : LruCache<String, ImageBitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            val bytes = value.width.toLong() * value.height.toLong() * 4L
            return (bytes / 1024L).toInt().coerceAtLeast(1)
        }
    }

    // Cap concurrent heavy image/video/APK thumbnail decodes so fast fling never saturates CPU cores
    private val decodeSemaphore = Semaphore(permits = 2)

    private fun cacheKey(entry: FsEntry, targetPx: Int, backend: AccessBackend = AccessBackend.ORDINARY): String =
        "${backend.name}:${entry.path}:${entry.modifiedEpochMs}:$targetPx"

    fun getCachedThumbnail(entry: FsEntry, targetPx: Int): ImageBitmap? {
        if (!entry.supportsThumbnail) return null
        return cache.get(cacheKey(entry, targetPx))
    }

    suspend fun loadThumbnail(entry: FsEntry, targetPx: Int): ImageBitmap? {
        if (!entry.supportsThumbnail) return null
        val key = cacheKey(entry, targetPx)
        cache.get(key)?.let { return it }

        val decoded = decodeSemaphore.withPermit {
            cache.get(key)?.let { return it }
            withContext(Dispatchers.IO) {
                runCatching {
                    when (entry.extensionLower) {
                        "png", "jpg", "jpeg", "webp", "gif", "bmp" -> decodeImageSampled(entry.path, targetPx)
                        "mp4", "mkv", "mov", "webm", "m4v", "avi", "3gp", "3gpp", "ts", "m2ts", "flv", "wmv" ->
                            decodeVideoThumb(entry.path, targetPx)
                        "apk" -> decodeApkIcon(entry.path, targetPx)
                        "pdf" -> {
                            val size = entry.sizeBytes ?: 0L
                            if (size in 1L..MAX_LIST_PDF_THUMB_BYTES) {
                                PdfDocumentSession.renderFirstPageThumbnail(
                                    context = context,
                                    path = entry.path,
                                    backend = AccessBackend.ORDINARY,
                                    targetMaxSidePx = targetPx,
                                )
                            } else {
                                null
                            }
                        }
                        else -> null
                    }
                }.getOrNull()
            }
        } ?: return null

        val imageBitmap = decoded.asImageBitmap()
        cache.put(key, imageBitmap)
        return imageBitmap
    }

    /**
     * Multi-backend details-pane preview loader: supports hi-res PDF page-1 preview & video cover
     * frames across Ordinary, Root/Shizuku, and SMB/SFTP streaming paths, as well as ordinary
     * image/APK previews.
     */
    suspend fun loadDetailsPreview(
        entry: FsEntry,
        backend: AccessBackend,
        targetPx: Int,
        privilegedManager: PrivilegedBackendManager? = null,
        remoteManager: RemoteConnectionManager? = null,
    ): ImageBitmap? {
        if (!entry.supportsThumbnail) return null
        val isPdf = entry.extensionLower == "pdf"
        val isVideo = BuiltInFileRouter.isVideoFileName(entry.name)
        if (!isPdf && !isVideo) {
            return if (backend == AccessBackend.ORDINARY) loadThumbnail(entry, targetPx) else null
        }
        val key = cacheKey(entry, targetPx, backend)
        cache.get(key)?.let { return it }

        val decoded = decodeSemaphore.withPermit {
            cache.get(key)?.let { return it }
            withContext(Dispatchers.IO) {
                if (isPdf) {
                    PdfDocumentSession.renderFirstPageThumbnail(
                        context = context,
                        path = entry.path,
                        backend = backend,
                        targetMaxSidePx = targetPx,
                        privilegedManager = privilegedManager,
                        remoteManager = remoteManager,
                    )
                } else {
                    VideoMetadataProbe.extractCoverFrame(
                        context = context,
                        path = entry.path,
                        backend = backend,
                        targetMaxWidthPx = targetPx,
                        privilegedManager = privilegedManager,
                        remoteManager = remoteManager,
                    )
                }
            }
        } ?: return null

        val imageBitmap = decoded.asImageBitmap()
        cache.put(key, imageBitmap)
        return imageBitmap
    }

    companion object {
        private const val MAX_LIST_PDF_THUMB_BYTES = 80L * 1024L * 1024L
    }

    private fun decodeImageSampled(path: String, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > targetPx * 2 && bounds.outHeight / sample > targetPx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeFile(path, opts)
    }

    private fun decodeVideoThumb(path: String, targetPx: Int): Bitmap? {
        val file = File(path)
        if (!file.canRead()) return null
        return ThumbnailUtils.createVideoThumbnail(file, Size(targetPx, targetPx), null)
    }

    @Suppress("DEPRECATION")
    private fun decodeApkIcon(path: String, targetPx: Int): Bitmap? {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(0))
        } else {
            pm.getPackageArchiveInfo(path, 0)
        } ?: return null
        val appInfo = info.applicationInfo ?: return null
        appInfo.sourceDir = path
        appInfo.publicSourceDir = path
        val drawable = appInfo.loadIcon(pm) ?: return null
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val size = targetPx.coerceIn(48, 192)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }
}
