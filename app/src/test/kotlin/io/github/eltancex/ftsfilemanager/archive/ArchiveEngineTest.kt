package io.github.eltancex.ftsfilemanager.archive

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveEngineTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun zipAndTarGzPackListAndExtractRoundTripWithUtf8AndLongPaths() {
        val engine = ArchiveEngine()
        val srcRoot = tempFolder.newFolder("src-tree")
        val nested = File(srcRoot, "docs/中文目录/" + "a".repeat(95)).apply { mkdirs() }
        val file1 = File(srcRoot, "hello.txt").apply { writeText("Hello FTS File Manager!") }
        val file2 = File(nested, "报告_测试.bin").apply {
            writeBytes(ByteArray(12_345) { ((it * 17) and 0xFF).toByte() })
        }

        // 1. ZIP pack + virtual browse + extract
        val zipFile = File(tempFolder.root, "bundle.zip")
        val zipPackRes = engine.createArchive(
            sourcePaths = listOf(srcRoot.absolutePath),
            outputArchivePath = zipFile.absolutePath,
            format = ArchiveFormat.ZIP,
        )
        assertTrue(zipFile.isFile && zipFile.length() > 0L)
        assertTrue(zipPackRes.entryCount >= 2)

        val zipListing = engine.listEntries(zipFile.absolutePath)
        assertEquals(ArchiveFormat.ZIP, zipListing.format)
        val rootNodes = engine.listVirtualDirectory(zipListing.entries, "")
        assertEquals(1, rootNodes.size)
        assertEquals("src-tree", rootNodes[0].name)
        assertTrue(rootNodes[0].isDirectory)

        val zipOut = tempFolder.newFolder("zip-out")
        engine.extractArchive(zipFile.absolutePath, zipOut.absolutePath)
        assertEquals(file1.readText(), File(zipOut, "src-tree/hello.txt").readText())
        assertArrayEquals(file2.readBytes(), File(zipOut, "src-tree/docs/中文目录/${"a".repeat(95)}/报告_测试.bin").readBytes())

        // 2. TAR.GZ pack (exercises PAX extended headers for UTF-8 + >100 byte path) + extract
        val tgzFile = File(tempFolder.root, "bundle.tar.gz")
        engine.createArchive(
            sourcePaths = listOf(srcRoot.absolutePath),
            outputArchivePath = tgzFile.absolutePath,
            format = ArchiveFormat.TAR_GZ,
        )
        assertTrue(tgzFile.isFile && tgzFile.length() > 0L)

        val tgzListing = engine.listEntries(tgzFile.absolutePath)
        assertEquals(ArchiveFormat.TAR_GZ, tgzListing.format)
        assertTrue(tgzListing.entries.any { it.normalizedPath.endsWith("报告_测试.bin") })

        val tgzOut = tempFolder.newFolder("tgz-out")
        engine.extractArchive(tgzFile.absolutePath, tgzOut.absolutePath)
        assertEquals(file1.readText(), File(tgzOut, "src-tree/hello.txt").readText())
        assertArrayEquals(file2.readBytes(), File(tgzOut, "src-tree/docs/中文目录/${"a".repeat(95)}/报告_测试.bin").readBytes())
    }

    @Test
    fun rejectsZipSlipPathTraversalEntries() {
        val engine = ArchiveEngine()
        val evilZip = File(tempFolder.root, "evil.zip")
        ZipOutputStream(FileOutputStream(evilZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../../escaped.txt"))
            zos.write("malicious".toByteArray())
            zos.closeEntry()
        }

        val outDir = tempFolder.newFolder("safe-out")
        try {
            engine.extractArchive(evilZip.absolutePath, outDir.absolutePath)
            fail("Expected SecurityException for Zip-Slip traversal entry")
        } catch (expected: SecurityException) {
            assertTrue(expected.message.orEmpty().contains("Zip-Slip"))
        }
    }

    @Test
    fun extractsSingleGzipFileCleanly() {
        val engine = ArchiveEngine()
        val gzFile = File(tempFolder.root, "kernel.log.gz")
        GZIPOutputStream(FileOutputStream(gzFile)).use { it.write("dmesg line 1\ndmesg line 2".toByteArray()) }

        val outDir = tempFolder.newFolder("gz-out")
        val res = engine.extractArchive(gzFile.absolutePath, outDir.absolutePath)
        assertEquals(1, res.entryCount)
        assertEquals("dmesg line 1\ndmesg line 2", File(outDir, "kernel.log").readText())
    }
}
