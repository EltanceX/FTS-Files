package io.github.eltancex.ftsfilemanager.shortcut

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import kotlin.math.min

/**
 * Renders crisp `192×192` Android Adaptive Icon bitmaps (`IconCompat.createWithAdaptiveBitmap`)
 * matching FTS Files' Win11 Fluent 2 visual language.
 *
 * All critical iconography stays strictly inside Android's central `66%` adaptive safe zone
 * (`[0.18..0.82]`) so circular, squircle, and rounded-square launcher masks never clip artwork.
 */
object DesktopShortcutIconRenderer {
    const val ICON_SIZE_PX = 192

    fun renderAdaptiveShortcutIcon(
        entry: FsEntry,
        backend: AccessBackend,
        thumbnailBitmap: Bitmap? = null,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(ICON_SIZE_PX, ICON_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val w = ICON_SIZE_PX.toFloat()
        val h = ICON_SIZE_PX.toFloat()

        val palette = paletteFor(entry.iconCategory)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                w,
                h,
                palette.bgTop,
                palette.bgBottom,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        if (thumbnailBitmap != null && !thumbnailBitmap.isRecycled && entry.iconCategory == FileIconCategory.IMAGE) {
            drawFramedThumbnail(canvas, w, h, thumbnailBitmap, palette.accent)
        } else {
            drawCategoryGlyph(canvas, w, h, entry.iconCategory, palette)
        }

        // Subtle backend indicator pill in bottom-right of safe zone for privileged / remote shortcuts
        if (backend != AccessBackend.ORDINARY) {
            drawBackendBadge(canvas, w, h, backend)
        }
        return bmp
    }

    private data class IconPalette(
        val bgTop: Int,
        val bgBottom: Int,
        val accent: Int,
        val badgeText: String?,
    )

    private fun paletteFor(category: FileIconCategory): IconPalette = when (category) {
        FileIconCategory.FOLDER -> IconPalette(0xFFFFF8E6.toInt(), 0xFFFFEDC2.toInt(), 0xFFD9941A.toInt(), null)
        FileIconCategory.PDF -> IconPalette(0xFFFFF1F0.toInt(), 0xFFFFDFDC.toInt(), 0xFFD13438.toInt(), "PDF")
        FileIconCategory.AUDIO -> IconPalette(0xFFF6F0FF.toInt(), 0xFFE9DBFF.toInt(), 0xFF7B42BC.toInt(), "♪")
        FileIconCategory.VIDEO -> IconPalette(0xFFEFF6FF.toInt(), 0xFFD8EAFF.toInt(), 0xFF0067C0.toInt(), "▶")
        FileIconCategory.IMAGE -> IconPalette(0xFFEEFAF3.toInt(), 0xFFD4F2E0.toInt(), 0xFF107C41.toInt(), null)
        FileIconCategory.ARCHIVE -> IconPalette(0xFFF5F0FF.toInt(), 0xFFE6DCFF.toInt(), 0xFF6B3FA0.toInt(), "ZIP")
        FileIconCategory.APK -> IconPalette(0xFFEDF9F8.toInt(), 0xFFD1F0ED.toInt(), 0xFF0B827C.toInt(), "APK")
        FileIconCategory.CODE -> IconPalette(0xFFEFF6FF.toInt(), 0xFFD8E8FF.toInt(), 0xFF005A9E.toInt(), "</>")
        FileIconCategory.SYMLINK -> IconPalette(0xFFF2F6FA.toInt(), 0xFFDCE6F0.toInt(), 0xFF3E6B94.toInt(), "↗")
        FileIconCategory.DOCUMENT -> IconPalette(0xFFF2F7FF.toInt(), 0xFFDDEAFF.toInt(), 0xFF0067C0.toInt(), "DOC")
        FileIconCategory.FONT -> IconPalette(0xFFEEF2FF.toInt(), 0xFFE0E7FF.toInt(), 0xFF4F46E5.toInt(), "Aa")
        FileIconCategory.BINARY -> IconPalette(0xFFF3F4F6.toInt(), 0xFFE2E5EA.toInt(), 0xFF525A66.toInt(), "BIN")
    }

    private fun drawFramedThumbnail(
        canvas: Canvas,
        w: Float,
        h: Float,
        thumb: Bitmap,
        accentColor: Int,
    ) {
        val inset = w * 0.21f
        val rect = RectF(inset, inset, w - inset, h - inset)
        val radius = w * 0.08f
        val clipPath = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clipPath)
        val side = min(thumb.width, thumb.height)
        val srcLeft = (thumb.width - side) / 2
        val srcTop = (thumb.height - side) / 2
        val srcRect = Rect(srcLeft, srcTop, srcLeft + side, srcTop + side)
        canvas.drawBitmap(thumb, srcRect, rect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.restore()

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.STROKE
            strokeWidth = w * 0.025f
        }
        canvas.drawRoundRect(rect, radius, radius, border)
    }

    private fun drawCategoryGlyph(
        canvas: Canvas,
        w: Float,
        h: Float,
        category: FileIconCategory,
        palette: IconPalette,
    ) {
        if (category == FileIconCategory.FOLDER) {
            val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFD9941A.toInt()
                style = Paint.Style.FILL
            }
            val backPath = Path().apply {
                moveTo(w * 0.22f, h * 0.30f)
                lineTo(w * 0.45f, h * 0.30f)
                lineTo(w * 0.52f, h * 0.38f)
                lineTo(w * 0.78f, h * 0.38f)
                lineTo(w * 0.78f, h * 0.72f)
                lineTo(w * 0.22f, h * 0.72f)
                close()
            }
            canvas.drawPath(backPath, backPaint)

            val frontPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    w * 0.22f,
                    h * 0.40f,
                    w * 0.22f,
                    h * 0.74f,
                    0xFFFFCC4D.toInt(),
                    0xFFF0A622.toInt(),
                    Shader.TileMode.CLAMP,
                )
            }
            val frontRect = RectF(w * 0.22f, h * 0.41f, w * 0.78f, h * 0.73f)
            canvas.drawRoundRect(frontRect, w * 0.045f, w * 0.045f, frontPaint)
            return
        }

        // Crisp folded document sheet inside adaptive safe zone
        val sheetFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        val sheetStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            style = Paint.Style.STROKE
            strokeWidth = w * 0.032f
            strokeJoin = Paint.Join.ROUND
        }
        val sheetPath = Path().apply {
            moveTo(w * 0.28f, h * 0.22f)
            lineTo(w * 0.58f, h * 0.22f)
            lineTo(w * 0.72f, h * 0.36f)
            lineTo(w * 0.72f, h * 0.78f)
            lineTo(w * 0.28f, h * 0.78f)
            close()
        }
        canvas.drawPath(sheetPath, sheetFill)
        canvas.drawPath(sheetPath, sheetStroke)

        val foldPath = Path().apply {
            moveTo(w * 0.58f, h * 0.22f)
            lineTo(w * 0.58f, h * 0.36f)
            lineTo(w * 0.72f, h * 0.36f)
        }
        canvas.drawPath(foldPath, sheetStroke)

        val ribbonRect = RectF(w * 0.22f, h * 0.46f, w * 0.78f, h * 0.67f)
        val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(ribbonRect, w * 0.055f, w * 0.055f, ribbonPaint)

        val label = palette.badgeText ?: if (category == FileIconCategory.IMAGE) "IMG" else "FILE"
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = if (label.length <= 2) w * 0.14f else w * 0.115f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val fm = textPaint.fontMetrics
        val baseline = ribbonRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, ribbonRect.centerX(), baseline, textPaint)
    }

    private fun drawBackendBadge(
        canvas: Canvas,
        w: Float,
        h: Float,
        backend: AccessBackend,
    ) {
        val (bg, text) = when {
            backend == AccessBackend.ROOT -> 0xFFC42B1C.toInt() to "#"
            backend == AccessBackend.SHIZUKU -> 0xFF8764B8.toInt() to "S"
            backend.isRemote -> 0xFF0078D4.toInt() to "N"
            else -> return
        }
        val cx = w * 0.72f
        val cy = h * 0.73f
        val r = w * 0.095f
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg }
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = w * 0.105f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawCircle(cx, cy, r + w * 0.018f, halo)
        canvas.drawCircle(cx, cy, r, circle)
        val fm = txt.fontMetrics
        canvas.drawText(text, cx, cy - (fm.ascent + fm.descent) / 2f, txt)
    }
}
