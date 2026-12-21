package io.github.eltancex.ftsfilemanager.archive

import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.PaneId
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Random

class V17Step4ArchivePaneEngineTest {

    private val engine = ArchiveEngine()

    private fun createTempSandbox(): File =
        Files.createTempDirectory("fts_v17_step4_").toFile()

    @Test
    fun addEntriesToZipAddsFilesSubfoldersAndReplacesDuplicatesAtomically() {
        val sandbox = createTempSandbox()
        try {
            val srcInit = File(sandbox, "init").apply { mkdirs() }
            File(srcInit, "readme.txt").writeText("version-1")
            File(srcInit, "keep.bin").writeBytes(ByteArray(4096) { (it % 251).toByte() })

            val zipFile = File(sandbox, "project.zip")
            engine.createArchive(
                sourcePaths = listOf(File(srcInit, "readme.txt").absolutePath, File(srcInit, "keep.bin").absolutePath),
                outputArchivePath = zipFile.absolutePath,
                format = ArchiveFormat.ZIP,
            )

            // Prepare new folder + updated readme + nested asset
            val extraDir = File(sandbox, "docs").apply { mkdirs() }
            File(extraDir, "sub").mkdirs()
            File(extraDir, "sub/guide.md").writeText("# Guide v1.7")
            val updatedReadme = File(sandbox, "readme.txt").apply { writeText("version-2-updated") }
            val iconFile = File(sandbox, "logo.png").apply { writeBytes(ByteArray(1024) { 0x42 }) }

            // 1. Add folder + duplicate-name replacement to archive root
            val addRootRes = engine.addEntriesToZip(
                archivePath = zipFile.absolutePath,
                sourcePaths = listOf(extraDir.absolutePath, updatedReadme.absolutePath),
                targetVirtualDir = "",
            )
            assertFalse(addRootRes.cancelled)
            assertTrue(addRootRes.entryCount >= 3)

            // 2. Add single file into virtual subdirectory assets/icons
            val addSubRes = engine.addEntriesToZip(
                archivePath = zipFile.absolutePath,
                sourcePaths = listOf(iconFile.absolutePath),
                targetVirtualDir = "assets/icons",
            )
            assertFalse(addSubRes.cancelled)
            assertEquals(1, addSubRes.entryCount)

            val listing = engine.listEntries(zipFile.absolutePath)
            val entryPaths = listing.entries.filter { !it.isDirectory }.map { it.normalizedPath }
            assertEquals(1, entryPaths.count { it == "readme.txt" })
            assertTrue("keep.bin" in entryPaths)
            assertTrue("docs/sub/guide.md" in entryPaths)
            assertTrue("assets/icons/logo.png" in entryPaths)

            // Verify contents + integrity
            val report = engine.testArchiveIntegrity(zipFile.absolutePath)
            assertTrue(report.summary, report.ok)

            val extracted = File(sandbox, "extracted")
            engine.extractArchive(zipFile.absolutePath, extracted.absolutePath)
            assertEquals("version-2-updated", File(extracted, "readme.txt").readText())
            assertEquals("# Guide v1.7", File(extracted, "docs/sub/guide.md").readText())
            assertEquals(1024L, File(extracted, "assets/icons/logo.png").length())
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun deleteEntriesFromZipRemovesSingleFileAndDirectorySubtreeAtomically() {
        val sandbox = createTempSandbox()
        try {
            val root = File(sandbox, "src").apply { mkdirs() }
            File(root, "keep.txt").writeText("must survive")
            File(root, "remove_me.txt").writeText("bye")
            File(root, "docs/deep").mkdirs()
            File(root, "docs/a.md").writeText("a")
            File(root, "docs/deep/b.md").writeText("b")

            val zipFile = File(sandbox, "bundle.zip")
            engine.createArchive(
                sourcePaths = listOf(
                    File(root, "keep.txt").absolutePath,
                    File(root, "remove_me.txt").absolutePath,
                    File(root, "docs").absolutePath,
                ),
                outputArchivePath = zipFile.absolutePath,
                format = ArchiveFormat.ZIP,
            )

            val delRes = engine.deleteEntriesFromZip(
                archivePath = zipFile.absolutePath,
                virtualPaths = setOf("remove_me.txt", "docs"),
            )
            assertFalse(delRes.cancelled)
            assertTrue(delRes.entryCount >= 3)

            val after = engine.listEntries(zipFile.absolutePath)
            val remainingFiles = after.entries.filter { !it.isDirectory }.map { it.normalizedPath }
            assertEquals(listOf("keep.txt"), remainingFiles)

            val report = engine.testArchiveIntegrity(zipFile.absolutePath)
            assertTrue(report.summary, report.ok)

            val previewOut = File(sandbox, "keep_preview.txt")
            engine.extractSingleFileToHost(zipFile.absolutePath, "keep.txt", previewOut)
            assertEquals("must survive", previewOut.readText())
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun mutationsRejectNonZipAndSplitArchivesLeavingOriginalUntouched() {
        val sandbox = createTempSandbox()
        try {
            val payload = File(sandbox, "blob.bin").apply {
                writeBytes(ByteArray(140 * 1024).also { Random(99L).nextBytes(it) })
            }
            val extra = File(sandbox, "extra.txt").apply { writeText("extra") }

            // 1. Metadata guard checks
            assertTrue(ArchiveMetadataFormatter.isMutableZipArchive("/a/test.zip", ArchiveFormat.ZIP, false, false))
            assertFalse(ArchiveMetadataFormatter.isMutableZipArchive("/a/app.apk", ArchiveFormat.ZIP, false, false))
            assertFalse(ArchiveMetadataFormatter.isMutableZipArchive("/a/test.zip", ArchiveFormat.ZIP, true, false))
            assertFalse(ArchiveMetadataFormatter.isMutableZipArchive("/a/test.zip", ArchiveFormat.ZIP, false, true))
            assertFalse(ArchiveMetadataFormatter.isMutableZipArchive("/a/test.7z", ArchiveFormat.SEVEN_Z, false, false))
            assertFalse(ArchiveMetadataFormatter.isMutableZipArchive("/a/test.tar.gz", ArchiveFormat.TAR_GZ, false, false))

            // 2. 7Z rejected cleanly
            val sevenZ = File(sandbox, "ro.7z")
            engine.createArchive(listOf(payload.absolutePath), sevenZ.absolutePath, ArchiveFormat.SEVEN_Z)
            val sevenZBytesBefore = sevenZ.readBytes()
            try {
                engine.addEntriesToZip(sevenZ.absolutePath, listOf(extra.absolutePath))
                fail("7Z should reject addEntriesToZip")
            } catch (_: IOException) {
                // expected
            }
            assertArrayEquals(sevenZBytesBefore, sevenZ.readBytes())

            // 3. Split ZIP rejected cleanly
            val splitDir = File(sandbox, "split").apply { mkdirs() }
            val splitZip = File(splitDir, "parts.zip")
            engine.createArchive(
                sourcePaths = listOf(payload.absolutePath),
                outputArchivePath = splitZip.absolutePath,
                format = ArchiveFormat.ZIP,
                options = ArchiveCreateOptions(
                    compressionLevel = ArchiveCompressionLevel.STORE,
                    splitSizeBytes = ArchiveCreateOptions.MIN_ZIP_SPLIT_BYTES,
                ),
            )
            val splitBytesBefore = splitZip.readBytes()
            try {
                engine.addEntriesToZip(splitZip.absolutePath, listOf(extra.absolutePath))
                fail("Split ZIP should reject addEntriesToZip")
            } catch (_: IOException) {
                // expected
            }
            try {
                engine.deleteEntriesFromZip(splitZip.absolutePath, setOf("blob.bin"))
                fail("Split ZIP should reject deleteEntriesFromZip")
            } catch (_: IOException) {
                // expected
            }
            assertArrayEquals(splitBytesBefore, splitZip.readBytes())
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun testArchiveIntegrityValidatesEncryptedZip7zTarGzAndDetectsCorruption() {
        val sandbox = createTempSandbox()
        try {
            val fileA = File(sandbox, "sample.txt").apply {
                writeText("FTS File Manager integrity test payload ".repeat(120))
            }

            // 1. Encrypted AES-256 ZIP
            val encZip = File(sandbox, "secret.zip")
            engine.createArchive(
                sourcePaths = listOf(fileA.absolutePath),
                outputArchivePath = encZip.absolutePath,
                format = ArchiveFormat.ZIP,
                options = ArchiveCreateOptions(
                    compressionLevel = ArchiveCompressionLevel.NORMAL,
                    password = "TestSecret#2026",
                    zipEncryption = ZipEncryptionType.AES_256,
                ),
            )
            try {
                engine.testArchiveIntegrity(encZip.absolutePath, password = null)
                fail("Missing password should throw ArchivePasswordRequiredException")
            } catch (_: ArchivePasswordRequiredException) {
                // expected
            }
            try {
                engine.testArchiveIntegrity(encZip.absolutePath, password = "wrong")
                fail("Wrong password should throw ArchivePasswordRequiredException")
            } catch (e: ArchivePasswordRequiredException) {
                assertTrue(e.wrongPassword)
            }
            val okZip = engine.testArchiveIntegrity(encZip.absolutePath, password = "TestSecret#2026")
            assertTrue(okZip.ok)
            assertEquals(1, okZip.testedEntries)
            assertEquals(fileA.length(), okZip.totalBytesVerified)

            // 2. 7Z & TAR.GZ integrity
            val sevenZ = File(sandbox, "ok.7z")
            engine.createArchive(listOf(fileA.absolutePath), sevenZ.absolutePath, ArchiveFormat.SEVEN_Z)
            val ok7z = engine.testArchiveIntegrity(sevenZ.absolutePath)
            assertTrue(ok7z.ok)
            assertEquals(fileA.length(), ok7z.totalBytesVerified)

            val tgz = File(sandbox, "ok.tar.gz")
            engine.createArchive(listOf(fileA.absolutePath), tgz.absolutePath, ArchiveFormat.TAR_GZ)
            val okTgz = engine.testArchiveIntegrity(tgz.absolutePath)
            assertTrue(okTgz.ok)
            assertEquals(fileA.length(), okTgz.totalBytesVerified)

            // 3. Corrupted plain ZIP detected
            val badZip = File(sandbox, "corrupt.zip")
            engine.createArchive(listOf(fileA.absolutePath), badZip.absolutePath, ArchiveFormat.ZIP)
            val bytes = badZip.readBytes()
            // Flip bytes inside compressed stream (leaving local/central headers intact enough to read)
            val mid = bytes.size / 3
            bytes[mid] = (bytes[mid].toInt() xor 0xFF).toByte()
            bytes[mid + 1] = (bytes[mid + 1].toInt() xor 0xAA).toByte()
            badZip.writeBytes(bytes)

            val corruptReport = engine.testArchiveIntegrity(badZip.absolutePath)
            assertFalse("Corrupted ZIP must fail integrity test", corruptReport.ok)
            assertTrue(corruptReport.failedEntries.isNotEmpty())
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun extractArchiveStripsBaseVirtualDirAndExtractsSingleFileForPreview() {
        val sandbox = createTempSandbox()
        try {
            val nested = File(sandbox, "pack/docs/sub").apply { mkdirs() }
            File(nested, "guide.txt").writeText("hello stripped path")
            File(nested, "nested_dir").mkdirs()
            File(nested, "nested_dir/item.json").writeText("""{"ok":true}""")

            val zipFile = File(sandbox, "nested.zip")
            engine.createArchive(listOf(File(sandbox, "pack/docs").absolutePath), zipFile.absolutePath, ArchiveFormat.ZIP)

            val strippedOut = File(sandbox, "stripped_out")
            val res = engine.extractArchive(
                archivePath = zipFile.absolutePath,
                targetDirPath = strippedOut.absolutePath,
                selectedPrefixes = setOf("docs/sub/guide.txt", "docs/sub/nested_dir"),
                stripBaseVirtualDir = "docs/sub",
            )
            assertFalse(res.cancelled)
            assertEquals("hello stripped path", File(strippedOut, "guide.txt").readText())
            assertEquals("""{"ok":true}""", File(strippedOut, "nested_dir/item.json").readText())
            assertFalse(File(strippedOut, "docs").exists())

            val previewFile = File(sandbox, "preview/item.json")
            val written = engine.extractSingleFileToHost(
                archivePath = zipFile.absolutePath,
                virtualPath = "docs/sub/nested_dir/item.json",
                targetHostFile = previewFile,
            )
            assertEquals("""{"ok":true}""", previewFile.readText())
            assertEquals(previewFile.length(), written)
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun sortVirtualNodesAndMetadataFormatterWorkAcrossAllColumns() {
        val nodes = listOf(
            ArchiveVirtualNode("z_folder", "z_folder", isDirectory = true, sizeBytes = 500, compressedBytes = 300, modifiedEpochMs = 1_700_000_000_000L, childCount = 2),
            ArchiveVirtualNode("a_folder", "a_folder", isDirectory = true, sizeBytes = 100, compressedBytes = 100, modifiedEpochMs = 1_710_000_000_000L, childCount = 1),
            ArchiveVirtualNode("photo10.png", "photo10.png", isDirectory = false, sizeBytes = 1000, compressedBytes = 900, modifiedEpochMs = 1_720_000_000_000L),
            ArchiveVirtualNode("photo2.png", "photo2.png", isDirectory = false, sizeBytes = 2000, compressedBytes = 400, modifiedEpochMs = 1_705_000_000_000L),
            ArchiveVirtualNode("song.mid", "song.mid", isDirectory = false, sizeBytes = 500, compressedBytes = 250, modifiedEpochMs = 1_730_000_000_000L),
        )

        // Natural name order keeps folders first
        val byName = engine.sortVirtualNodes(nodes, ArchiveSortField.NAME, SortDirection.ASC)
        assertEquals(listOf("a_folder", "z_folder", "photo2.png", "photo10.png", "song.mid"), byName.map { it.name })

        // Original size DESC keeps folders first (sorted DESC among themselves), then files DESC
        val byOrigDesc = engine.sortVirtualNodes(nodes, ArchiveSortField.UNCOMPRESSED_SIZE, SortDirection.DESC)
        assertEquals(listOf("z_folder", "a_folder", "photo2.png", "photo10.png", "song.mid"), byOrigDesc.map { it.name })

        // Ratio DESC: photo2 (80%) > song (50%) > photo10 (10%)
        val byRatioDesc = engine.sortVirtualNodes(nodes, ArchiveSortField.RATIO, SortDirection.DESC)
        assertEquals(listOf("z_folder", "a_folder", "photo2.png", "song.mid", "photo10.png"), byRatioDesc.map { it.name })

        // Filter query
        val filtered = engine.sortVirtualNodes(nodes, ArchiveSortField.NAME, SortDirection.ASC, filterQuery = "mid")
        assertEquals(listOf("song.mid"), filtered.map { it.name })

        // Metadata formatter checks
        assertEquals(FileIconCategory.IMAGE, ArchiveMetadataFormatter.inferIconCategory("pic.png", false))
        assertEquals(FileIconCategory.AUDIO, ArchiveMetadataFormatter.inferIconCategory("song.mid", false))
        assertEquals(FileIconCategory.PDF, ArchiveMetadataFormatter.inferIconCategory("doc.pdf", false))
        assertEquals("PNG 文件", ArchiveMetadataFormatter.inferTypeLabel("pic.png", false))
        assertEquals("MIDI 音频", ArchiveMetadataFormatter.inferTypeLabel("song.mid", false))
        assertEquals("文件夹", ArchiveMetadataFormatter.inferTypeLabel("any", true))
        assertEquals("80%", ArchiveMetadataFormatter.formatCompressionRatio(2000L, 400L))
        assertEquals("—", ArchiveMetadataFormatter.formatCompressionRatio(2000L, -1L))
    }

    @Test
    fun explorerControllerArchivePaneSessionLifecycleAndSideBySide() {
        val controller = ExplorerController(repository = MockVfsRepository())
        val zipEntry = FsEntry(
            path = "/storage/emulated/0/Download/demo.zip",
            name = "demo.zip",
            kind = FsEntryKind.FILE,
            sizeBytes = 2048L,
            modifiedLabel = "2026-12-21 10:00",
            modifiedEpochMs = 1_766_282_400_000L,
            typeLabel = "ZIP 压缩包",
            posixMode = "-rw-rw----",
            owner = "u0_a120",
            selinuxContext = "",
        )

        // Open in current tab
        controller.openArchiveInPane(zipEntry, pane = PaneId.PRIMARY, inNewTab = false)
        val tab1 = controller.state.activePrimaryTab
        assertNotNull(tab1.archiveSession)
        assertEquals("demo.zip", tab1.archiveSession?.archiveName)
        assertTrue(tab1.canGoUp)
        assertTrue(tab1.canGoBack)

        // Enter nested virtual dir, then goUp steps back to archive root, then goUp exits archive
        controller.updateArchiveSession(PaneId.PRIMARY) { it.copy(virtualDir = "docs/sub") }
        assertEquals("docs/sub", controller.state.activePrimaryTab.archiveSession?.virtualDir)
        controller.goUp(PaneId.PRIMARY)
        assertEquals("docs", controller.state.activePrimaryTab.archiveSession?.virtualDir)
        controller.goBack(PaneId.PRIMARY)
        assertEquals("", controller.state.activePrimaryTab.archiveSession?.virtualDir)

        // Open side-by-side split view from archive pane
        controller.openArchiveSideBySide(PaneId.PRIMARY)
        assertTrue(controller.state.isSplitView)
        assertNotNull(controller.state.activePrimaryTab.archiveSession)
        assertNull(controller.state.secondaryTab.archiveSession)
        assertEquals("/storage/emulated/0/Download", controller.state.secondaryTab.path)

        // Exit archive view
        controller.goUp(PaneId.PRIMARY)
        assertNull(controller.state.activePrimaryTab.archiveSession)

        // Open in new tab
        val tabCountBefore = controller.state.primaryTabs.size
        controller.openArchiveInPane(zipEntry, inNewTab = true)
        assertEquals(tabCountBefore + 1, controller.state.primaryTabs.size)
        assertEquals("demo.zip", controller.state.activePrimaryTab.archiveSession?.archiveName)
    }
}
