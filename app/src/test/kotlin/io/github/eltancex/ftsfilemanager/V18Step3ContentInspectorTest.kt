package io.github.eltancex.ftsfilemanager

import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.open.BuiltInTargetCompatibility
import io.github.eltancex.ftsfilemanager.open.DetectedContentKind
import io.github.eltancex.ftsfilemanager.open.FileContentInspector
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

class V18Step3ContentInspectorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detectsCoreBinaryAndDocumentFormatsWithoutExtension() {
        // PDF
        val pdf = FileContentInspector.inspectBytes("%PDF-1.7\n1 0 obj".toByteArray(), "no_ext_doc")
        assertEquals(DetectedContentKind.PDF, pdf.kind)
        assertEquals(BuiltInOpenTarget.PDF_VIEWER, pdf.recommendedTargets.first())

        // PNG
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D,
        )
        val png = FileContentInspector.inspectBytes(pngBytes, "avatar")
        assertEquals(DetectedContentKind.IMAGE, png.kind)
        assertEquals("image/png", png.mimeType)
        assertEquals(BuiltInOpenTarget.IMAGE_VIEWER, png.recommendedTargets.first())

        // JPEG
        val jpg = FileContentInspector.inspectBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()), "photo")
        assertEquals(DetectedContentKind.IMAGE, jpg.kind)
        assertEquals("image/jpeg", jpg.mimeType)

        // WebP
        val webp = FileContentInspector.inspectBytes("RIFF\u0020\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1), "sticker")
        assertEquals(DetectedContentKind.IMAGE, webp.kind)
        assertEquals("image/webp", webp.mimeType)

        // Fonts (OTF, WOFF, WOFF2, TTF)
        assertEquals(DetectedContentKind.FONT, FileContentInspector.inspectBytes("OTTO\u0000\u0008\u0000\u0080\u0000\u0003\u0000\u0000".toByteArray(Charsets.ISO_8859_1), "f1").kind)
        assertEquals(DetectedContentKind.FONT, FileContentInspector.inspectBytes("wOFF\u0000\u0001\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1), "f2").kind)
        assertEquals(DetectedContentKind.FONT, FileContentInspector.inspectBytes("wOF2\u0000\u0001\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1), "f3").kind)

        // MIDI (SMF & RMID)
        val midi = FileContentInspector.inspectBytes("MThd\u0000\u0000\u0000\u0006\u0000\u0001\u0000\u0002\u0001\u00E0".toByteArray(Charsets.ISO_8859_1), "song_no_ext")
        assertEquals(DetectedContentKind.MIDI, midi.kind)
        assertTrue(FileContentInspector.isMidiMagic("MThd\u0000\u0000\u0000\u0006".toByteArray(Charsets.ISO_8859_1)))
        assertTrue(FileContentInspector.isMidiMagic("RIFF\u0010\u0000\u0000\u0000RMIDdata".toByteArray(Charsets.ISO_8859_1)))

        // MPEG-TS (188-byte sync pattern)
        val tsBuf = ByteArray(188 * 3 + 10)
        tsBuf[0] = 0x47
        tsBuf[188] = 0x47
        tsBuf[376] = 0x47
        val ts = FileContentInspector.inspectBytes(tsBuf, "stream_dump")
        assertEquals(DetectedContentKind.VIDEO, ts.kind)
        assertEquals("video/mp2t", ts.mimeType)

        // FLAC & MP4 & ELF
        assertEquals(DetectedContentKind.AUDIO, FileContentInspector.inspectBytes("fLaC\u0000\u0000\u0000\u0022".toByteArray(Charsets.ISO_8859_1), "track").kind)
        assertEquals(DetectedContentKind.VIDEO, FileContentInspector.inspectBytes("\u0000\u0000\u0000\u0018ftypisom\u0000\u0000\u0002\u0000".toByteArray(Charsets.ISO_8859_1), "clip").kind)
        val elf = FileContentInspector.inspectBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0), "libfoo")
        assertEquals(DetectedContentKind.BINARY, elf.kind)
        assertTrue(elf.isReliableMagic)
    }

    @Test
    fun distinguishesExtensionlessTarGzFromSingleGzip() {
        // Build an in-memory gzipped 512-byte TAR header with "ustar" at offset 257
        val tarHeader = ByteArray(512)
        "ustar".toByteArray(Charsets.US_ASCII).copyInto(tarHeader, destinationOffset = 257)
        val tarGzBytes = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(tarHeader) }
        }.toByteArray()

        val tarGzRes = FileContentInspector.inspectBytes(tarGzBytes, "backup_no_ext")
        assertEquals(DetectedContentKind.ARCHIVE, tarGzRes.kind)
        assertEquals(ArchiveFormat.TAR_GZ, tarGzRes.detectedArchiveFormat)

        val singleGzBytes = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write("plain text inside gzip".toByteArray()) }
        }.toByteArray()
        val singleGzRes = FileContentInspector.inspectBytes(singleGzBytes, "log_blob")
        assertEquals(DetectedContentKind.ARCHIVE, singleGzRes.kind)
        assertEquals(ArchiveFormat.GZIP_SINGLE, singleGzRes.detectedArchiveFormat)
    }

    @Test
    fun compatibilityCheckRejectsMismatchWithHelpfulSuggestion() {
        val pdf = FileContentInspector.inspectBytes("%PDF-1.5\n".toByteArray(), "report")
        val imgCheck = FileContentInspector.checkTargetCompatibility(BuiltInOpenTarget.IMAGE_VIEWER, pdf)
        assertTrue(imgCheck is BuiltInTargetCompatibility.Unsupported)
        val unsupported = imgCheck as BuiltInTargetCompatibility.Unsupported
        assertEquals(BuiltInOpenTarget.PDF_VIEWER, unsupported.suggestedTarget)
        assertTrue(unsupported.reason.contains("PDF"))

        // Video opened with Audio Player (audio-only mode) must be Supported!
        val mp4 = FileContentInspector.inspectBytes("\u0000\u0000\u0000\u0018ftypisom\u0000\u0000\u0002\u0000".toByteArray(Charsets.ISO_8859_1), "mv_clip")
        assertEquals(
            BuiltInTargetCompatibility.Supported,
            FileContentInspector.checkTargetCompatibility(BuiltInOpenTarget.AUDIO_PLAYER, mp4),
        )

        // Plain text rejected by Archive Browser, suggests Text Editor
        val txt = FileContentInspector.inspectBytes("hello world\nsecond line\n".toByteArray(), "README")
        val arcCheck = FileContentInspector.checkTargetCompatibility(BuiltInOpenTarget.ARCHIVE_BROWSER, txt)
        assertTrue(arcCheck is BuiltInTargetCompatibility.Unsupported)
        assertEquals(BuiltInOpenTarget.TEXT_EDITOR, (arcCheck as BuiltInTargetCompatibility.Unsupported).suggestedTarget)

        // Universal developer tools always Supported
        assertEquals(BuiltInTargetCompatibility.Supported, FileContentInspector.checkTargetCompatibility(BuiltInOpenTarget.HEX_EDITOR, pdf))
        assertEquals(BuiltInTargetCompatibility.Supported, FileContentInspector.checkTargetCompatibility(BuiltInOpenTarget.READ_ONLY_VIEWER, pdf))
        assertEquals(BuiltInTargetCompatibility.Supported, FileContentInspector.checkTargetCompatibility(BuiltInOpenTarget.TEXT_EDITOR, txt))
    }

    @Test
    fun archiveEngineOpensAndExtractsExtensionlessZipByContent() {
        val root = tempFolder.newFolder("extless_zip")
        val src = File(root, "payload.txt").apply { writeText("Extensionless ZIP works!") }
        val tmpZip = File(root, "temp.zip")
        val ops = DefaultPosixOpsAdapter()
        val engine = ArchiveEngine()
        engine.createArchive(listOf(src.absolutePath), tmpZip.absolutePath, ArchiveFormat.ZIP, ops)

        // Rename to completely remove extension
        val extlessZip = File(root, "mystery_archive_blob")
        assertTrue(tmpZip.renameTo(extlessZip))

        val inspected = FileContentInspector.inspectFile(extlessZip.absolutePath, ops)
        assertEquals(DetectedContentKind.ARCHIVE, inspected.kind)
        assertEquals(ArchiveFormat.ZIP, inspected.detectedArchiveFormat)

        val listing = engine.listEntries(extlessZip.absolutePath, ops)
        assertEquals(ArchiveFormat.ZIP, listing.format)
        assertNotNull(listing.entries.firstOrNull { it.normalizedPath == "payload.txt" })

        val outDir = File(root, "extracted").apply { mkdirs() }
        val extracted = engine.extractArchive(extlessZip.absolutePath, outDir.absolutePath, ops = ops)
        assertEquals(1, extracted.entryCount)
        assertEquals("Extensionless ZIP works!", File(outDir, "payload.txt").readText())
    }
}
