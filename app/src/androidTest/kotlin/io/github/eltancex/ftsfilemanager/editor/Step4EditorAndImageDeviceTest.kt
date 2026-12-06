package io.github.eltancex.ftsfilemanager.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.preview.ImageDecodeHelper
import io.github.eltancex.ftsfilemanager.preview.ImageDecodeOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class Step4EditorAndImageDeviceTest {
    @Test
    fun inPlaceTextSavePreservesInodeAndPosixPermissionsOnDevice(): Unit {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "step4_editor_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val file = File(dir, "config.prop")
            file.writeText("debug=false\nlevel=info\n")
            Os.chmod(file.absolutePath, 0b110_100_000) // 0640

            val beforeStat = Os.lstat(file.absolutePath)
            val beforeMode = beforeStat.st_mode and 0b111_111_111
            assertEquals(0b110_100_000, beforeMode)

            val loaded = TextDocumentStore.load(file.absolutePath, maxBytes = 1024L * 1024L)
            assertTrue(loaded is TextLoadOutcome.Success)
            val doc = (loaded as TextLoadOutcome.Success).document
            assertEquals(LineEnding.LF, doc.lineEnding)

            val updated = doc.text.replace("debug=false", "debug=true")
            val saveResult = TextDocumentStore.saveInPlace(
                path = file.absolutePath,
                text = updated,
                hasUtf8Bom = doc.hasUtf8Bom,
                lineEnding = doc.lineEnding,
            )
            assertTrue("Save failed: ${saveResult.exceptionOrNull()}", saveResult.isSuccess)

            val afterStat = Os.lstat(file.absolutePath)
            val afterMode = afterStat.st_mode and 0b111_111_111
            assertEquals("In-place FD overwrite must preserve inode", beforeStat.st_ino, afterStat.st_ino)
            assertEquals("In-place FD overwrite must preserve POSIX mode 0640", beforeMode, afterMode)
            assertEquals("debug=true\nlevel=info\n", file.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun imageDecodeHelperDownsamplesSafelyAndHonorsExifOrientation(): Unit {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "step4_image_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            // 1. PNG downsampling test (640x480 with maxEdgePx=320 -> sampleSize=2 -> 320x240)
            val pngFile = File(dir, "sample.png")
            val pngBmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            val c1 = Canvas(pngBmp)
            c1.drawColor(Color.rgb(0x00, 0x67, 0xC0))
            c1.drawCircle(320f, 240f, 120f, Paint().apply { color = Color.WHITE })
            FileOutputStream(pngFile).use { pngBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            pngBmp.recycle()

            val pngOutcome = ImageDecodeHelper.decode(
                path = pngFile.absolutePath,
                maxEdgePx = 320,
            )
            assertTrue("PNG decode failed: $pngOutcome", pngOutcome is ImageDecodeOutcome.Success)
            val pngAsset = (pngOutcome as ImageDecodeOutcome.Success).asset
            assertEquals(640, pngAsset.originalWidth)
            assertEquals(480, pngAsset.originalHeight)
            assertEquals(2, pngAsset.sampleSize)
            assertEquals(320, pngAsset.decodedWidth)
            assertEquals(240, pngAsset.decodedHeight)
            assertEquals("image/png", pngAsset.mimeType)

            // 2. JPEG EXIF 90-degree orientation test (400x200 landscape + ROTATE_90 -> 200x400 portrait)
            val jpgFile = File(dir, "rotated.jpg")
            val jpgBmp = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
            Canvas(jpgBmp).drawColor(Color.rgb(0x10, 0x7C, 0x10))
            FileOutputStream(jpgFile).use { jpgBmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            jpgBmp.recycle()

            val exif = ExifInterface(jpgFile.absolutePath)
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            exif.saveAttributes()

            val jpgOutcome = ImageDecodeHelper.decode(
                path = jpgFile.absolutePath,
                maxEdgePx = 2048,
            )
            assertTrue("JPEG decode failed: $jpgOutcome", jpgOutcome is ImageDecodeOutcome.Success)
            val jpgAsset = (jpgOutcome as ImageDecodeOutcome.Success).asset
            assertEquals(200, jpgAsset.originalWidth)
            assertEquals(400, jpgAsset.originalHeight)
            assertEquals(200, jpgAsset.decodedWidth)
            assertEquals(400, jpgAsset.decodedHeight)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun largeMinifiedXmlLoadsFastSkipsHeavySyntaxAndFormatsCleanlyOnDevice(): Unit {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "step4_xml_perf_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val xmlFile = File(dir, "word-window.xml")
            val content = buildString {
                append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>")
                append("<hierarchy rotation=\"1\">")
                repeat(200) { idx ->
                    append("<node index=\"$idx\" text=\"sample-$idx\" class=\"android.view.View\" bounds=\"[0,0][100,40]\"/>")
                }
                append("</hierarchy>")
            }
            xmlFile.writeText(content)

            val startNs = System.nanoTime()
            val loaded = TextDocumentStore.load(xmlFile.absolutePath, maxBytes = 2L * 1024L * 1024L)
            val loadMs = (System.nanoTime() - startNs) / 1_000_000L
            assertTrue(loaded is TextLoadOutcome.Success)
            val doc = (loaded as TextLoadOutcome.Success).document
            assertTrue("Expected fast load (<250ms), got ${loadMs}ms", loadMs < 250L)
            assertEquals(1, doc.lineCount)
            assertTrue(doc.maxLineLength > TextSyntaxHighlighter.MAX_SINGLE_LINE_FOR_SYNTAX)
            assertEquals(
                SyntaxSkipReason.LONG_SINGLE_LINE,
                TextSyntaxHighlighter.evaluateSkipReason(xmlFile.name, doc.text.length, doc.maxLineLength),
            )

            val fmtStartNs = System.nanoTime()
            val formatted = TextDocumentStore.prettyPrintXml(doc.text)
            val fmtMs = (System.nanoTime() - fmtStartNs) / 1_000_000L
            val metrics = TextDocumentStore.computeMetrics(formatted)
            assertTrue("Expected fast XML formatting (<250ms), got ${fmtMs}ms", fmtMs < 250L)
            assertTrue(metrics.lineCount >= 200)
            assertTrue(metrics.maxLineLength < 256)
        } finally {
            dir.deleteRecursively()
        }
    }
}
