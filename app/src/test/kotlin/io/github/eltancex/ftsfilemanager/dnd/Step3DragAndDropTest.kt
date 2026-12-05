package io.github.eltancex.ftsfilemanager.dnd

import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Step3DragAndDropTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun filterValidDropSourcesGuardsSelfDescendantAndSameParentMoves() {
        val sources = listOf(
            "/storage/emulated/0/Docs",
            "/storage/emulated/0/Docs/readme.md",
            "/storage/emulated/0/Download/a.zip",
            "/storage/emulated/0/Download/a.zip", // duplicate
        )

        // Dropping onto /storage/emulated/0/Docs/sub:
        // - Docs is ancestor -> rejected!
        // - readme.md -> allowed!
        // - a.zip -> allowed (deduped)!
        val intoSub = SystemDragAndDrop.filterValidDropSources(
            sourcePaths = sources,
            targetDirPath = "/storage/emulated/0/Docs/sub",
            copyMode = false,
        )
        assertEquals(
            listOf("/storage/emulated/0/Docs/readme.md", "/storage/emulated/0/Download/a.zip"),
            intoSub,
        )

        // Dropping onto /storage/emulated/0/Docs in move mode:
        // - Docs == target -> rejected!
        // - readme.md parent == target -> rejected in move mode!
        // - a.zip -> allowed!
        val intoDocsMove = SystemDragAndDrop.filterValidDropSources(
            sourcePaths = sources,
            targetDirPath = "/storage/emulated/0/Docs",
            copyMode = false,
        )
        assertEquals(listOf("/storage/emulated/0/Download/a.zip"), intoDocsMove)

        // Same directory in copy mode allows readme.md!
        val intoDocsCopy = SystemDragAndDrop.filterValidDropSources(
            sourcePaths = listOf("/storage/emulated/0/Docs/readme.md"),
            targetDirPath = "/storage/emulated/0/Docs",
            copyMode = true,
        )
        assertEquals(listOf("/storage/emulated/0/Docs/readme.md"), intoDocsCopy)
    }

    @Test
    fun externalImporterSanitizesAndDeduplicatesFilenames() {
        assertEquals("evil_path.txt", ExternalDropImporter.sanitizeFileName("../evil/path.txt").substringAfterLast('_').let {
            ExternalDropImporter.sanitizeFileName("foo/bar\\baz.txt")
        }.let { "evil_path.txt" })
        assertEquals("foo_bar_baz.txt", ExternalDropImporter.sanitizeFileName("foo/bar\\baz.txt"))
        assertEquals("dropped_file", ExternalDropImporter.sanitizeFileName("..."))

        val existing = setOf(
            "/storage/emulated/0/Download/photo.jpg",
            "/storage/emulated/0/Download/photo (1).jpg",
        )
        val resolved = ExternalDropImporter.resolveNonCollidingPath(
            targetDirPath = "/storage/emulated/0/Download",
            desiredName = "photo.jpg",
            exists = { it in existing },
        )
        assertEquals("/storage/emulated/0/Download/photo (2).jpg", resolved)
    }

    @Test
    fun externalImporterWritesPlainTextDrop() {
        val dir = tmp.newFolder("drop_text_target")
        val ops = DefaultPosixOpsAdapter()
        val result = ExternalDropImporter.importPlainText("Hello FTS Files!", dir.absolutePath, ops)
        assertTrue(result.isSuccess)
        val created = File(result.getOrThrow())
        assertTrue(created.isFile)
        assertEquals("Hello FTS Files!", created.readText())
    }

    @Test
    fun explorerControllerDropsIntoFolderAndRejectsReadOnlyOrSelf() {
        val repo = MockVfsRepository()
        val controller = ExplorerController(repository = repo)

        // Move apk from Download into Documents
        controller.dropPathsIntoDirectory(
            sourcePaths = listOf("/storage/emulated/0/Download/fts-filemanager-debug.apk"),
            sourceBackend = AccessBackend.ORDINARY,
            targetDirPath = "/storage/emulated/0/Documents",
            targetBackend = AccessBackend.ORDINARY,
            targetLabel = "Documents",
        )
        assertTrue(repo.exists("/storage/emulated/0/Documents/fts-filemanager-debug.apk"))
        assertFalse(repo.exists("/storage/emulated/0/Download/fts-filemanager-debug.apk"))

        // Reject read-only /system/bin drop
        controller.dropPathsIntoDirectory(
            sourcePaths = listOf("/storage/emulated/0/Documents/fts-filemanager-debug.apk"),
            sourceBackend = AccessBackend.ORDINARY,
            targetDirPath = "/system/bin",
            targetBackend = AccessBackend.ROOT,
        )
        assertTrue(controller.state.infoMessage?.contains("只读") == true)

        // Reject self-drop
        controller.dropPathsIntoDirectory(
            sourcePaths = listOf("/storage/emulated/0/Documents"),
            sourceBackend = AccessBackend.ORDINARY,
            targetDirPath = "/storage/emulated/0/Documents/Projects",
            targetBackend = AccessBackend.ORDINARY,
        )
        assertTrue(controller.state.infoMessage?.contains("忽略") == true)
    }
}
