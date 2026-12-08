package io.github.eltancex.ftsfilemanager.editor

import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.preview.ImageDecodeHelper
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class Step4EditorAndImageRouterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fakeFile(name: String, sizeBytes: Long): FsEntry = FsEntry(
        path = "/storage/emulated/0/$name",
        name = name,
        kind = FsEntryKind.FILE,
        sizeBytes = sizeBytes,
        modifiedEpochMs = 1_700_000_000_000L,
        modifiedLabel = "2026-12-06 08:30",
        typeLabel = "文件",
        posixMode = "-rw-r--r--",
        owner = "10234:10234",
        selinuxContext = "u:object_r:fuse:s0",
    )

    @Test
    fun fileClassifierDetectsTextAndImagesAccurately(): Unit {
        assertTrue(BuiltInFileRouter.isTextEditableFileName("notes.txt"))
        assertTrue(BuiltInFileRouter.isTextEditableFileName("MainActivity.kt"))
        assertTrue(BuiltInFileRouter.isTextEditableFileName("config.json"))
        assertTrue(BuiltInFileRouter.isTextEditableFileName("Makefile"))
        assertTrue(BuiltInFileRouter.isTextEditableFileName(".bashrc"))
        assertTrue(BuiltInFileRouter.isTextEditableFileName("build.prop"))
        assertFalse(BuiltInFileRouter.isTextEditableFileName("video.mp4"))
        assertFalse(BuiltInFileRouter.isTextEditableFileName("app-release.apk"))

        assertTrue(BuiltInFileRouter.isImageFileName("photo.JPG"))
        assertTrue(BuiltInFileRouter.isImageFileName("screenshot.png"))
        assertTrue(BuiltInFileRouter.isImageFileName("banner.webp"))
        assertTrue(BuiltInFileRouter.isImageFileName("camera.heic"))
        assertFalse(BuiltInFileRouter.isImageFileName("notes.txt"))
    }

    @Test
    fun routerHonorsSettingsTogglesSizeCapsAndPrivilegedBoundaries(): Unit {
        val defaultSettings = AppSettings()

        // Text under 2 MiB -> built-in editor
        val smallTxt = BuiltInFileRouter.resolveDefaultOpen(
            entry = fakeFile("README.md", 16 * 1024L),
            backend = AccessBackend.ORDINARY,
            settings = defaultSettings,
        )
        assertEquals(FileOpenAction.TEXT_EDITOR, smallTxt.action)
        assertNull(smallTxt.notice)

        // Text over 2 MiB -> fallback to paged read-only viewer
        val bigLog = BuiltInFileRouter.resolveDefaultOpen(
            entry = fakeFile("app.log", 5L * 1024L * 1024L),
            backend = AccessBackend.ORDINARY,
            settings = defaultSettings,
        )
        assertEquals(FileOpenAction.READ_ONLY_VIEWER, bigLog.action)
        assertNotNull(bigLog.notice)

        // Built-in text editor disabled -> external on Ordinary, viewer on Root
        val disabledTextSettings = defaultSettings.copy(openTextWithBuiltInEditor = false)
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(fakeFile("a.txt", 128L), AccessBackend.ORDINARY, disabledTextSettings).action,
        )
        assertEquals(
            FileOpenAction.READ_ONLY_VIEWER,
            BuiltInFileRouter.resolveDefaultOpen(fakeFile("hosts", 128L), AccessBackend.ROOT, disabledTextSettings).action,
        )

        // Image under 20 MiB -> built-in image viewer
        val normalPng = BuiltInFileRouter.resolveDefaultOpen(
            entry = fakeFile("shot.png", 3L * 1024L * 1024L),
            backend = AccessBackend.ORDINARY,
            settings = defaultSettings,
        )
        assertEquals(FileOpenAction.IMAGE_VIEWER, normalPng.action)

        // Image over 20 MiB -> external on Ordinary, safe built-in preview on Root (never leak Root URI!)
        val hugeJpgOrdinary = BuiltInFileRouter.resolveDefaultOpen(
            entry = fakeFile("raw.jpg", 35L * 1024L * 1024L),
            backend = AccessBackend.ORDINARY,
            settings = defaultSettings,
        )
        assertEquals(FileOpenAction.EXTERNAL, hugeJpgOrdinary.action)
        assertNotNull(hugeJpgOrdinary.notice)

        val hugeJpgRoot = BuiltInFileRouter.resolveDefaultOpen(
            entry = fakeFile("raw.jpg", 35L * 1024L * 1024L),
            backend = AccessBackend.ROOT,
            settings = defaultSettings,
        )
        assertEquals(FileOpenAction.IMAGE_VIEWER, hugeJpgRoot.action)
        assertNotNull(hugeJpgRoot.notice)

        // Built-in image viewer disabled -> external on Ordinary
        val disabledImageSettings = defaultSettings.copy(openImagesWithBuiltInViewer = false)
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(fakeFile("pic.png", 1024L), AccessBackend.ORDINARY, disabledImageSettings).action,
        )

        // Archives and APKs keep expected routing
        assertEquals(
            FileOpenAction.ARCHIVE_BROWSER,
            BuiltInFileRouter.resolveDefaultOpen(fakeFile("bundle.zip", 1024L), AccessBackend.ORDINARY, defaultSettings).action,
        )
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(fakeFile("app.apk", 1024L), AccessBackend.ORDINARY, defaultSettings).action,
        )
        assertEquals(
            FileOpenAction.PRIVILEGED_APK_INSTALL,
            BuiltInFileRouter.resolveDefaultOpen(fakeFile("app.apk", 1024L), AccessBackend.ROOT, defaultSettings).action,
        )
        assertEquals(
            FileOpenAction.READ_ONLY_VIEWER,
            BuiltInFileRouter.resolveDefaultOpen(fakeFile("dump.bin", 1024L), AccessBackend.ROOT, defaultSettings).action,
        )
    }

    @Test
    fun textDocumentStorePreservesUtf8BomAndCrlfLineEndings(): Unit {
        val file = File(tempFolder.root, "win_config.ini")
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val body = "[core]\r\nmode=fast\r\n".toByteArray(StandardCharsets.UTF_8)
        file.writeBytes(bom + body)

        val loaded = TextDocumentStore.load(file.absolutePath, maxBytes = 1024L * 1024L)
        assertTrue(loaded is TextLoadOutcome.Success)
        val doc = (loaded as TextLoadOutcome.Success).document
        assertTrue(doc.hasUtf8Bom)
        assertEquals(LineEnding.CRLF, doc.lineEnding)
        assertEquals("[core]\nmode=fast\n", doc.text)

        val updatedText = doc.text.replace("fast", "turbo")
        val saveRes = TextDocumentStore.saveInPlace(
            path = file.absolutePath,
            text = updatedText,
            hasUtf8Bom = doc.hasUtf8Bom,
            lineEnding = doc.lineEnding,
        )
        assertTrue(saveRes.isSuccess)

        val savedBytes = file.readBytes()
        assertArrayEquals(
            bom + "[core]\r\nmode=turbo\r\n".toByteArray(StandardCharsets.UTF_8),
            savedBytes,
        )
    }

    @Test
    fun textDocumentStoreRejectsBinaryAndOversizedFiles(): Unit {
        val binFile = File(tempFolder.root, "fake.txt")
        binFile.writeBytes(byteArrayOf(0x48, 0x65, 0x00, 0x6C, 0x6F))
        val binOutcome = TextDocumentStore.load(binFile.absolutePath, maxBytes = 64 * 1024L)
        assertTrue(binOutcome is TextLoadOutcome.BinaryDetected)

        val bigFile = File(tempFolder.root, "large.log")
        bigFile.writeBytes(ByteArray(4096) { 'A'.code.toByte() })
        val bigOutcome = TextDocumentStore.load(bigFile.absolutePath, maxBytes = 1024L)
        assertTrue(bigOutcome is TextLoadOutcome.TooLarge)
    }

    @Test
    fun undoStackSearchReplaceAndCursorCoordsWorkAccurately(): Unit {
        val stack = TextUndoStack("v1", maxHistory = 3)
        stack.record("v2")
        stack.record("v3")
        stack.record("v4")
        stack.record("v5")
        assertTrue(stack.canUndo)
        assertEquals("v4", stack.undo())
        assertEquals("v3", stack.undo())
        assertEquals("v2", stack.undo())
        assertNull(stack.undo()) // bounded to 3 steps
        assertEquals("v3", stack.redo())

        val sample = "alpha Beta ALPHA\ngamma alpha"
        val matches = TextDocumentStore.findAllMatches(sample, "alpha", ignoreCase = true)
        assertEquals(3, matches.size)
        val (replaced, count) = TextDocumentStore.replaceAll(sample, "alpha", "OMEGA", ignoreCase = true)
        assertEquals(3, count)
        assertEquals("OMEGA Beta OMEGA\ngamma OMEGA", replaced)

        assertEquals(1 to 1, TextDocumentStore.cursorLineAndColumn("abc\ndef", 0))
        assertEquals(1 to 4, TextDocumentStore.cursorLineAndColumn("abc\ndef", 3))
        assertEquals(2 to 1, TextDocumentStore.cursorLineAndColumn("abc\ndef", 4))
        assertEquals(2 to 3, TextDocumentStore.cursorLineAndColumn("abc\ndef", 6))

        // Coalescing burst typing + memory budget check
        val coalescing = TextUndoStack("init", maxHistory = 20, maxTotalChars = 100, coalesceWindowMs = 500L)
        coalescing.record("init1", nowMs = 1_000L)
        coalescing.record("init12", nowMs = 1_100L)
        coalescing.record("init123", nowMs = 1_200L)
        assertEquals("init", coalescing.undo())
        assertNull(coalescing.undo())
    }

    @Test
    fun longSingleLineXmlSkipsHeavySyntaxAndPrettyPrintsCleanly(): Unit {
        val minifiedXml = buildString {
            append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>")
            append("<hierarchy rotation=\"1\">")
            repeat(120) { idx ->
                append("<node index=\"$idx\" text=\"item-$idx\" bounds=\"[0,0][100,40]\"/>")
            }
            append("</hierarchy>")
        }
        val metrics = TextDocumentStore.computeMetrics(minifiedXml)
        assertEquals(1, metrics.lineCount)
        assertTrue(metrics.maxLineLength > TextSyntaxHighlighter.MAX_SINGLE_LINE_FOR_SYNTAX)

        assertEquals(
            SyntaxSkipReason.LONG_SINGLE_LINE,
            TextSyntaxHighlighter.evaluateSkipReason("word-window.xml", minifiedXml.length, metrics.maxLineLength),
        )
        assertTrue(
            TextSyntaxHighlighter.computeSpans(
                text = minifiedXml,
                fileName = "word-window.xml",
                palette = SyntaxColorInts.forTheme(isDark = false),
                maxLineLength = metrics.maxLineLength,
            ).isEmpty(),
        )

        val formatted = TextDocumentStore.prettyPrintXml(minifiedXml)
        val formattedMetrics = TextDocumentStore.computeMetrics(formatted)
        assertTrue("Formatted XML should split into >100 lines", formattedMetrics.lineCount > 100)
        assertTrue("Formatted XML lines should be short", formattedMetrics.maxLineLength < 200)
        assertEquals(
            SyntaxSkipReason.NONE,
            TextSyntaxHighlighter.evaluateSkipReason("word-window.xml", formatted.length, formattedMetrics.maxLineLength),
        )
        val spans = TextSyntaxHighlighter.computeSpans(
            text = formatted,
            fileName = "word-window.xml",
            palette = SyntaxColorInts.forTheme(isDark = false),
            maxLineLength = formattedMetrics.maxLineLength,
            maxSpans = 200,
        )
        assertTrue(spans.isNotEmpty())
        assertTrue("Span count must respect cap", spans.size <= 200)
    }

    @Test
    fun imageDecodeHelperComputesSafePowerOfTwoSampleSizes(): Unit {
        assertEquals(1, ImageDecodeHelper.computeInSampleSize(1920, 1080, maxEdgePx = 3072))
        assertEquals(2, ImageDecodeHelper.computeInSampleSize(4000, 3000, maxEdgePx = 3072))
        assertEquals(4, ImageDecodeHelper.computeInSampleSize(10000, 8000, maxEdgePx = 3072))
        assertEquals(1, ImageDecodeHelper.computeInSampleSize(0, 0, maxEdgePx = 3072))
    }
}
