package io.github.eltancex.ftsfilemanager.preview

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

data class ExifTransform(
    val rotationDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
)

data class DecodedImageAsset(
    val bitmap: ImageBitmap,
    val originalWidth: Int,
    val originalHeight: Int,
    val decodedWidth: Int,
    val decodedHeight: Int,
    val sampleSize: Int,
    val fileBytes: Long,
    val mimeType: String,
    val exifSummary: String? = null,
)

sealed interface ImageDecodeOutcome {
    data class Success(val asset: DecodedImageAsset) : ImageDecodeOutcome
    data class TooLarge(val actualBytes: Long, val maxBytes: Long) : ImageDecodeOutcome
    data class Error(val message: String) : ImageDecodeOutcome
}

/**
 * OOM-safe image decoder working across Ordinary, Shizuku, and Root backends via PosixOpsAdapter.
 * Reads bounds first (inJustDecodeBounds), applies power-of-2 inSampleSize to stay well inside
 * GPU texture limits, and honors EXIF orientation metadata.
 */
object ImageDecodeHelper {
    const val DEFAULT_MAX_EDGE_PX = 3072
    const val HARD_MEMORY_CAP_BYTES = 128L * 1024L * 1024L // Hard safety ceiling even when setting is Unlimited

    fun computeInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        maxEdgePx: Int = DEFAULT_MAX_EDGE_PX,
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || maxEdgePx <= 0) return 1
        var sample = 1
        var curW = srcWidth
        var curH = srcHeight
        while (curW > maxEdgePx || curH > maxEdgePx) {
            sample *= 2
            curW = srcWidth / sample
            curH = srcHeight / sample
            if (sample >= 64) break
        }
        return sample
    }

    fun exifOrientationTransform(orientation: Int): ExifTransform = when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> ExifTransform(0f, flipHorizontal = true)
        ExifInterface.ORIENTATION_ROTATE_180 -> ExifTransform(180f, flipHorizontal = false)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> ExifTransform(180f, flipHorizontal = true)
        ExifInterface.ORIENTATION_TRANSPOSE -> ExifTransform(90f, flipHorizontal = true)
        ExifInterface.ORIENTATION_ROTATE_90 -> ExifTransform(90f, flipHorizontal = false)
        ExifInterface.ORIENTATION_TRANSVERSE -> ExifTransform(270f, flipHorizontal = true)
        ExifInterface.ORIENTATION_ROTATE_270 -> ExifTransform(270f, flipHorizontal = false)
        else -> ExifTransform(0f, flipHorizontal = false)
    }

    fun decode(
        path: String,
        maxBytes: Long = HARD_MEMORY_CAP_BYTES,
        maxEdgePx: Int = DEFAULT_MAX_EDGE_PX,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
    ): ImageDecodeOutcome {
        val effectiveCap = maxBytes.coerceIn(64L * 1024L, HARD_MEMORY_CAP_BYTES)
        val statSize = ops.fileSizeNoFollow(path)
        if (statSize != null && statSize > effectiveCap) {
            return ImageDecodeOutcome.TooLarge(actualBytes = statSize, maxBytes = effectiveCap)
        }

        val rawBytes = try {
            readCappedBytes(path, effectiveCap, ops)
                ?: return ImageDecodeOutcome.TooLarge(actualBytes = effectiveCap + 1L, maxBytes = effectiveCap)
        } catch (err: Exception) {
            return ImageDecodeOutcome.Error(err.message ?: "读取图像数据失败")
        }

        if (rawBytes.isEmpty()) {
            return ImageDecodeOutcome.Error("图像文件为空")
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return ImageDecodeOutcome.Error("无法解码图像格式（可能已损坏或设备不支持该编码）")
        }

        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decodedRaw = try {
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
        } catch (_: OutOfMemoryError) {
            // Emergency retry with doubled sample size before giving up
            val fallbackOpts = BitmapFactory.Options().apply {
                inSampleSize = (sampleSize * 2).coerceAtMost(64)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            runCatching { BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, fallbackOpts) }.getOrNull()
        } ?: return ImageDecodeOutcome.Error("图像解码失败或内存不足")

        val (transform, exifSummary) = readExifMetadata(rawBytes)
        val finalBitmap = applyExifTransform(decodedRaw, transform)
        val swappedDims = transform.rotationDegrees == 90f || transform.rotationDegrees == 270f
        val origW = if (swappedDims) bounds.outHeight else bounds.outWidth
        val origH = if (swappedDims) bounds.outWidth else bounds.outHeight

        return ImageDecodeOutcome.Success(
            DecodedImageAsset(
                bitmap = finalBitmap.asImageBitmap(),
                originalWidth = origW,
                originalHeight = origH,
                decodedWidth = finalBitmap.width,
                decodedHeight = finalBitmap.height,
                sampleSize = sampleSize,
                fileBytes = rawBytes.size.toLong(),
                mimeType = bounds.outMimeType ?: "image/*",
                exifSummary = exifSummary,
            ),
        )
    }

    private fun readExifMetadata(bytes: ByteArray): Pair<ExifTransform, String?> {
        return runCatching {
            val exif = ExifInterface(ByteArrayInputStream(bytes))
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
            val parts = mutableListOf<String>()
            exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                parts += it
            }
            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                parts += it
            }
            exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                parts += "f/$it"
            }
            val summary = parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
            exifOrientationTransform(orientation) to summary
        }.getOrElse {
            ExifTransform() to null
        }
    }

    private fun applyExifTransform(src: Bitmap, transform: ExifTransform): Bitmap {
        if (transform.rotationDegrees == 0f && !transform.flipHorizontal) return src
        val matrix = Matrix()
        if (transform.flipHorizontal) {
            matrix.postScale(-1f, 1f)
        }
        if (transform.rotationDegrees != 0f) {
            matrix.postRotate(transform.rotationDegrees)
        }
        return runCatching {
            val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            if (rotated !== src) src.recycle()
            rotated
        }.getOrDefault(src)
    }

    private fun readCappedBytes(path: String, maxBytes: Long, ops: PosixOpsAdapter): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0L
        ops.openInputStream(path).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }
}
