package io.github.eltancex.ftsfilemanager

import io.github.eltancex.ftsfilemanager.archive.ArchiveClipboardTransfer
import io.github.eltancex.ftsfilemanager.archive.ArchiveCreateOptions
import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.archive.ZipEncryptionType
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.explorer.ArchivePaneSession
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.PaneId
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.ArchiveClipboardSource
import io.github.eltancex.ftsfilemanager.vfs.ClipboardMode
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class V18Step2ArchiveClipboardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun controllerCopySelectionInArchiveCapturesArchiveClipboardAndBlocksCut() {
        val controller = ExplorerController(repository = MockVfsRepository())
        val activeTabId = controller.uiState.value.activePrimaryTabId
        controller.updateArchiveSessionByTabId(activeTabId) {
            it
        }
        // Attach an archive session directly to the active primary tab
        val entry = io.github.eltancex.ftsfilemanager.vfs.FsEntry(
            path = "/storage/emulated/0/demo.zip",
            name = "demo.zip",
            kind = io.github.eltancex.ftsfilemanager.vfs.FsEntryKind.FILE,
            sizeBytes = 1024L,
            modifiedLabel = "2026-12-25 12:00",
            modifiedEpochMs = 1_798_171_200_000L,
            typeLabel = "ZIP 压缩包",
            posixMode = "-rw-r--r--",
            owner = "u0_a1:media_rw",
            selinuxContext = "u:object_r:fuse:s0",
        )
        controller.openArchiveInPane(
            entry = entry,
            pane = PaneId.PRIMARY,
            explicitBackend = AccessBackend.ORDINARY,
            explicitReadOnlyMount = false,
        )
        controller.updateArchiveSessionByTabId(activeTabId) { session ->
            session.copy(
                virtualDir = "docs/sub",
                selectedVirtualPaths = setOf("docs/sub/readme.md", "docs/sub/logo.png"),
                password = "secret",
            )
        }

        // Cut inside archive must be refused cleanly without polluting clipboard
        controller.cutSelection(PaneId.PRIMARY)
        assertNull(controller.uiState.value.clipboard)
        assertTrue(controller.uiState.value.infoMessage.orEmpty().contains("仅支持复制"))

        // Copy inside archive captures full ArchiveClipboardSource
        controller.copySelection(PaneId.PRIMARY)
        val clip = controller.uiState.value.clipboard
        assertNotNull(clip)
        assertEquals(ClipboardMode.COPY, clip!!.mode)
        assertTrue(clip.isArchiveSource)
        assertEquals(2, clip.itemCount)
        val arcClip = clip.archiveSource
        assertNotNull(arcClip)
        assertEquals("/storage/emulated/0/demo.zip", arcClip!!.archivePath)
        assertEquals("docs/sub", arcClip.stripBaseVirtualDir)
        assertEquals("secret", arcClip.password)
        assertEquals(listOf("docs/sub/readme.md", "docs/sub/logo.png"), arcClip.selectedVirtualPaths)
    }

    @Test
    fun pasteArchiveToDirectoryExtractsSelectedSubtreeWithStrippedPrefix() {
        val root = tempFolder.newFolder("arc_to_dir")
        val srcDir = File(root, "src").apply { mkdirs() }
        val nested = File(srcDir, "nested").apply { mkdirs() }
        File(nested, "note.txt").writeText("Hello from archive clipboard!")
        File(srcDir, "ignored.txt").writeText("Should not be extracted")

        val zipFile = File(root, "bundle.zip")
        val ops = DefaultPosixOpsAdapter()
        val engine = ArchiveEngine()
        engine.createArchive(
            sourcePaths = listOf(nested.absolutePath, File(srcDir, "ignored.txt").absolutePath),
            outputArchivePath = zipFile.absolutePath,
            format = ArchiveFormat.ZIP,
            ops = ops,
        )

        val destDir = File(root, "dest").apply { mkdirs() }
        val clipSource = ArchiveClipboardSource(
            archivePath = zipFile.absolutePath,
            archiveName = zipFile.name,
            archiveBackend = AccessBackend.ORDINARY,
            selectedVirtualPaths = listOf("nested/note.txt"),
            stripBaseVirtualDir = "nested",
        )

        val outcome = ArchiveClipboardTransfer.pasteArchiveToDirectory(
            source = clipSource,
            targetDirPath = destDir.absolutePath,
            sourceOps = ops,
            targetOps = ops,
            engine = engine,
        )

        assertEquals(1, outcome.entryCount)
        val extracted = File(destDir, "note.txt")
        assertTrue("Expected stripped file at ${extracted.absolutePath}", extracted.isFile)
        assertEquals("Hello from archive clipboard!", extracted.readText())
        assertFalse(File(destDir, "ignored.txt").exists())
        assertFalse(File(destDir, "nested").exists())
    }

    @Test
    fun pasteEncryptedArchiveToDirectoryUsesSavedPassword() {
        val root = tempFolder.newFolder("enc_arc_to_dir")
        val secretFile = File(root, "secret.txt").apply { writeText("top-secret-payload") }
        val zipFile = File(root, "locked.zip")
        val ops = DefaultPosixOpsAdapter()
        val engine = ArchiveEngine()
        engine.createArchive(
            sourcePaths = listOf(secretFile.absolutePath),
            outputArchivePath = zipFile.absolutePath,
            format = ArchiveFormat.ZIP,
            ops = ops,
            options = ArchiveCreateOptions(
                password = "pass123",
                zipEncryption = ZipEncryptionType.AES_256,
            ),
        )

        val destDir = File(root, "out").apply { mkdirs() }
        val outcome = ArchiveClipboardTransfer.pasteArchiveToDirectory(
            source = ArchiveClipboardSource(
                archivePath = zipFile.absolutePath,
                archiveName = zipFile.name,
                archiveBackend = AccessBackend.ORDINARY,
                selectedVirtualPaths = listOf("secret.txt"),
                password = "pass123",
            ),
            targetDirPath = destDir.absolutePath,
            sourceOps = ops,
            targetOps = ops,
            engine = engine,
        )

        assertEquals(1, outcome.entryCount)
        assertEquals("top-secret-payload", File(destDir, "secret.txt").readText())
    }

    @Test
    fun pasteFilesToZipAndArchiveToZipTransferCleanlyAndCleanStage() {
        val root = tempFolder.newFolder("arc_to_zip")
        val fileA = File(root, "alpha.txt").apply { writeText("alpha-data") }
        val fileB = File(root, "beta.txt").apply { writeText("beta-data") }
        val zip1 = File(root, "one.zip")
        val zip2 = File(root, "two.zip")
        val stageRoot = File(root, "stage_root")
        val ops = DefaultPosixOpsAdapter()
        val engine = ArchiveEngine()

        engine.createArchive(listOf(fileA.absolutePath), zip1.absolutePath, ArchiveFormat.ZIP, ops)
        engine.createArchive(listOf(fileB.absolutePath), zip2.absolutePath, ArchiveFormat.ZIP, ops)

        // 1. Paste host file + self-archive path into zip2 -> self-archive skipped, alpha added into "imported"
        val hostPaste = ArchiveClipboardTransfer.pasteFilesToZip(
            sourcePaths = listOf(fileA.absolutePath, zip2.absolutePath),
            targetArchivePath = zip2.absolutePath,
            targetVirtualDir = "imported",
            sourceOps = ops,
            targetArchiveOps = ops,
            engine = engine,
        )
        assertEquals(1, hostPaste.entryCount)
        val listingAfterHost = engine.listEntries(zip2.absolutePath, ops)
        assertTrue(listingAfterHost.entries.any { it.normalizedPath == "imported/alpha.txt" })

        // 2. Paste entry from zip1 into zip2/from_zip1 -> transferred cleanly & staging directory cleaned up
        val crossPaste = ArchiveClipboardTransfer.pasteArchiveToZip(
            source = ArchiveClipboardSource(
                archivePath = zip1.absolutePath,
                archiveName = zip1.name,
                archiveBackend = AccessBackend.ORDINARY,
                selectedVirtualPaths = listOf("alpha.txt"),
            ),
            targetArchivePath = zip2.absolutePath,
            targetVirtualDir = "from_zip1",
            sourceOps = ops,
            targetArchiveOps = ops,
            stagingRootDir = stageRoot,
            engine = engine,
        )
        assertEquals(1, crossPaste.entryCount)
        val listingAfterCross = engine.listEntries(zip2.absolutePath, ops)
        assertTrue(listingAfterCross.entries.any { it.normalizedPath == "from_zip1/alpha.txt" })
        assertTrue("Expected stage_root to have no leftover temp dirs", stageRoot.listFiles().orEmpty().isEmpty())
    }
}
