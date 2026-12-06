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
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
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

    private fun cacheKey(entry: FsEntry, targetPx: Int): String =
        "${entry.path}:${entry.modifiedEpochMs}:$targetPx"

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
                        "mp4", "mkv", "mov", "webm" -> decodeVideoThumb(entry.path, targetPx)
                        "apk" -> decodeApkIcon(entry.path, targetPx)
                        else -> null
                    }
                }.getOrNull()
            }
        } ?: return null

        val imageBitmap = decoded.asImageBitmap()
        cache.put(key, imageBitmap)
        return imageBitmap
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
