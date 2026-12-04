package io.github.eltancex.ftsfilemanager.devtools

import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DevToolsEnginesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun checksumComputesStandardRfcVectorsAndAutoDetectsExpectedHash() {
        val f = File(tempFolder.root, "abc.txt").apply { writeText("abc") }
        val res = ChecksumEngine.computeAll(f.absolutePath)

        // Standard NIST / RFC vectors for ASCII "abc"
        assertEquals("352441c2", res.crc32)
        assertEquals("900150983cd24fb0d6963f7d28e17f72", res.md5)
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", res.sha1)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", res.sha256)
        assertEquals(128, res.sha512.length)

        val sha256Match = ChecksumEngine.compareExpected("SHA-256: BA7816BF-8F01CFEA-414140DE-5DAE2223-B00361A3-96177A9C-B410FF61-F20015AD", res)
        assertEquals(ChecksumMatchStatus.MATCHED, sha256Match.status)
        assertEquals("SHA-256", sha256Match.detectedAlgorithm)

        val md5Mismatch = ChecksumEngine.compareExpected("00000000000000000000000000000000", res)
        assertEquals(ChecksumMatchStatus.MISMATCH, md5Mismatch.status)
        assertEquals("MD5", md5Mismatch.detectedAlgorithm)
    }

    @Test
    fun pagedFileReaderHandlesOffsetWindowHexDumpAndJsonPrettyPrint() {
        val binFile = File(tempFolder.root, "sample.bin").apply {
            writeBytes("0123456789ABCDEFHelloWorld!".toByteArray())
        }
        val slice = PagedFileReader.readWindow(binFile.absolutePath, offsetBytes = 16L, windowSizeBytes = 256)
        assertEquals(16L, slice.offsetBytes)
        assertEquals("HelloWorld!", String(slice.bytes))
        assertTrue(slice.hasPrev)
        assertFalse(slice.hasNext)

        val hex = PagedFileReader.formatHexDump(slice.bytes, baseOffset = 16L)
        assertTrue(hex.startsWith("00000010  48 65 6c 6c"))
        assertTrue(hex.contains("|HelloWorld!"))

        assertEquals(4096L, PagedFileReader.parseOffsetInput("0x1000"))
        assertEquals(65536L, PagedFileReader.parseOffsetInput("64k"))
        assertEquals(2L * 1024L * 1024L, PagedFileReader.parseOffsetInput("2m"))

        val pretty = PagedFileReader.prettyPrintJson("\uFEFF{\"app\":\"fts\",\"ver\":5,\"items\":[1,2]}")
        assertTrue(pretty.valid)
        assertTrue(pretty.formatted.contains("\"app\": \"fts\""))

        val badJson = PagedFileReader.prettyPrintJson("""{"broken": [1, 2}""")
        assertFalse(badJson.valid)
    }

    @Test
    fun batchRenameEngineHandlesRegexCaptureCounterAndConflictDetection() {
        fun item(name: String) = FsEntry(
            path = "/dir/$name",
            name = name,
            kind = FsEntryKind.FILE,
            sizeBytes = 100L,
            modifiedLabel = "",
            modifiedEpochMs = 0L,
            typeLabel = "文件",
            posixMode = "-rw-r--r--",
            owner = "u0_a1:u0_a1",
            selinuxContext = "",
        )

        val targets = listOf(item("IMG_2026_01.jpg"), item("IMG_2026_02.jpg"))
        val plan = BatchRenameEngine.buildPlan(
            targets = targets,
            siblingNamesInDir = setOf("IMG_2026_01.jpg", "IMG_2026_02.jpg", "keep.txt"),
            rule = BatchRenameRule(
                findPattern = "IMG_(\\d+)_(\\d+)",
                replaceWith = "photo_$1_{n:03}",
                useRegex = true,
                preserveExtension = true,
            ),
        )
        assertTrue(plan.canApply)
        assertEquals(2, plan.changedCount)
        assertEquals("photo_2026_001.jpg", plan.items[0].proposedName)
        assertEquals("photo_2026_002.jpg", plan.items[1].proposedName)

        // Conflict when renaming everything to identical name
        val dupPlan = BatchRenameEngine.buildPlan(
            targets = targets,
            siblingNamesInDir = setOf("IMG_2026_01.jpg", "IMG_2026_02.jpg"),
            rule = BatchRenameRule(findPattern = ".*", replaceWith = "same", useRegex = true),
        )
        assertFalse(dupPlan.canApply)
        assertEquals(2, dupPlan.conflictCount)
    }
}
