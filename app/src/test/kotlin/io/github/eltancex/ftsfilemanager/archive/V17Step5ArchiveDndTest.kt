package io.github.eltancex.ftsfilemanager.archive

import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropAction
import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropOptionsLogic
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerDialogState
import io.github.eltancex.ftsfilemanager.ui.explorer.PaneId
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V17Step5ArchiveDndTest {

    @Test
    fun buildRequestFiltersSelfDropAndDetectsDroppedArchive() {
        // Dropping ONLY the archive itself returns null
        val selfOnly = ArchiveDropOptionsLogic.buildRequest(
            targetArchivePath = "/storage/emulated/0/Download/demo.zip",
            targetArchiveName = "demo.zip",
            targetArchiveBackend = AccessBackend.ORDINARY,
            targetVirtualDir = "",
            targetPane = PaneId.PRIMARY,
            targetIsMutableZip = true,
            targetIsReadOnlyMount = false,
            targetExistingPassword = null,
            rawSourcePaths = listOf("/storage/emulated/0/Download/demo.zip"),
            sourceBackend = AccessBackend.ORDINARY,
        )
        assertNull("Dropping a zip onto itself must be ignored", selfOnly)

        // Dropping mixed files including another archive filters out self and detects the archive
        val mixed = ArchiveDropOptionsLogic.buildRequest(
            targetArchivePath = "/storage/emulated/0/Download/demo.zip",
            targetArchiveName = "demo.zip",
            targetArchiveBackend = AccessBackend.ORDINARY,
            targetVirtualDir = "/docs/sub/",
            targetPane = PaneId.PRIMARY,
            targetIsMutableZip = true,
            targetIsReadOnlyMount = false,
            targetExistingPassword = "pw",
            rawSourcePaths = listOf(
                "/storage/emulated/0/Download/demo.zip",
                "/storage/emulated/0/Download/photo.png",
                "/storage/emulated/0/Download/other.7z",
            ),
            sourceBackend = AccessBackend.ORDINARY,
        )
        assertNotNull(mixed)
        assertEquals(
            listOf("/storage/emulated/0/Download/photo.png", "/storage/emulated/0/Download/other.7z"),
            mixed!!.sourcePaths,
        )
        assertEquals("docs/sub", mixed.targetVirtualDir)
        assertEquals("/storage/emulated/0/Download/other.7z", mixed.droppedFirstSupportedArchivePath)
        assertEquals(ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE, ArchiveDropOptionsLogic.resolveDefaultAction(mixed))
    }

    @Test
    fun resolveDefaultActionFallsBackCleanlyForReadOnlyArchive() {
        val readOnlyWithDroppedArc = ArchiveDropOptionsLogic.buildRequest(
            targetArchivePath = "/storage/emulated/0/Download/archive.7z",
            targetArchiveName = "archive.7z",
            targetArchiveBackend = AccessBackend.ORDINARY,
            targetVirtualDir = "",
            targetPane = PaneId.PRIMARY,
            targetIsMutableZip = false,
            targetIsReadOnlyMount = false,
            targetExistingPassword = null,
            rawSourcePaths = listOf("/storage/emulated/0/Download/another.zip"),
            sourceBackend = AccessBackend.ORDINARY,
        )!!
        assertEquals(ArchiveDropAction.OPEN_ARCHIVE, ArchiveDropOptionsLogic.resolveDefaultAction(readOnlyWithDroppedArc))

        val readOnlyWithNormalFile = ArchiveDropOptionsLogic.buildRequest(
            targetArchivePath = "/storage/emulated/0/Download/archive.7z",
            targetArchiveName = "archive.7z",
            targetArchiveBackend = AccessBackend.ORDINARY,
            targetVirtualDir = "",
            targetPane = PaneId.PRIMARY,
            targetIsMutableZip = false,
            targetIsReadOnlyMount = false,
            targetExistingPassword = null,
            rawSourcePaths = listOf("/storage/emulated/0/Download/readme.txt"),
            sourceBackend = AccessBackend.ORDINARY,
        )!!
        assertEquals(ArchiveDropAction.CREATE_NEW_ARCHIVE, ArchiveDropOptionsLogic.resolveDefaultAction(readOnlyWithNormalFile))
    }

    @Test
    fun validateChecksPasswordMatchNewNameAndReadOnlyConstraints() {
        val req = ArchiveDropOptionsLogic.buildRequest(
            targetArchivePath = "/storage/emulated/0/Download/demo.zip",
            targetArchiveName = "demo.zip",
            targetArchiveBackend = AccessBackend.ORDINARY,
            targetVirtualDir = "",
            targetPane = PaneId.PRIMARY,
            targetIsMutableZip = true,
            targetIsReadOnlyMount = false,
            targetExistingPassword = null,
            rawSourcePaths = listOf("/storage/emulated/0/Download/pic.png"),
            sourceBackend = AccessBackend.ORDINARY,
        )!!

        // Default add without password -> valid
        assertNull(
            ArchiveDropOptionsLogic.validate(req, ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE, "", false, "", ""),
        )
        // Password enabled but empty -> invalid
        assertNotNull(
            ArchiveDropOptionsLogic.validate(req, ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE, "", true, "", ""),
        )
        // Password mismatch -> invalid
        assertNotNull(
            ArchiveDropOptionsLogic.validate(req, ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE, "", true, "abc", "xyz"),
        )
        // Password match -> valid
        assertNull(
            ArchiveDropOptionsLogic.validate(req, ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE, "", true, "abc", "abc"),
        )
        // Open archive disabled when no archive in sources
        assertNotNull(
            ArchiveDropOptionsLogic.validate(req, ArchiveDropAction.OPEN_ARCHIVE, "", false, "", ""),
        )
        // Create new archive with invalid slash in name
        assertNotNull(
            ArchiveDropOptionsLogic.validate(req, ArchiveDropAction.CREATE_NEW_ARCHIVE, "bad/name.zip", false, "", ""),
        )
        // Create new archive with valid name
        assertNull(
            ArchiveDropOptionsLogic.validate(req, ArchiveDropAction.CREATE_NEW_ARCHIVE, "my_pack", false, "", ""),
        )
    }

    @Test
    fun defaultNewArchiveNameAndNormalization() {
        assertEquals("photo.zip", ArchiveDropOptionsLogic.defaultNewArchiveName(listOf("/storage/emulated/0/DCIM/photo.png")))
        assertEquals("DCIM_2.zip", ArchiveDropOptionsLogic.defaultNewArchiveName(listOf("/storage/emulated/0/DCIM/a.png", "/storage/emulated/0/DCIM/b.png")))
        assertEquals("custom.zip", ArchiveDropOptionsLogic.normalizeZipFileName("custom"))
        assertEquals("custom.ZIP", ArchiveDropOptionsLogic.normalizeZipFileName("custom.ZIP"))
    }

    @Test
    fun explorerControllerReloadsMatchingArchiveSessionsAndOpensDropOptionsDialog() {
        val controller = ExplorerController(repository = MockVfsRepository())
        val zipEntry = FsEntry(
            path = "/storage/emulated/0/Download/demo.zip",
            name = "demo.zip",
            kind = FsEntryKind.FILE,
            sizeBytes = 1024L,
            modifiedLabel = "2026-12-21 10:30",
            modifiedEpochMs = 1_766_284_200_000L,
            typeLabel = "ZIP 压缩包",
            posixMode = "-rw-rw----",
            owner = "u0_a120",
            selinuxContext = "",
        )
        controller.openArchiveInPane(zipEntry, pane = PaneId.PRIMARY)
        val initialToken = controller.state.activePrimaryTab.archiveSession!!.reloadToken

        controller.reloadMatchingArchiveSessions("/storage/emulated/0/Download/demo.zip")
        assertEquals(initialToken + 1, controller.state.activePrimaryTab.archiveSession!!.reloadToken)

        val req = ArchiveDropOptionsLogic.buildRequest(
            targetArchivePath = zipEntry.path,
            targetArchiveName = zipEntry.name,
            targetArchiveBackend = AccessBackend.ORDINARY,
            targetVirtualDir = "",
            targetPane = PaneId.PRIMARY,
            targetIsMutableZip = true,
            targetIsReadOnlyMount = false,
            targetExistingPassword = null,
            rawSourcePaths = listOf("/storage/emulated/0/Download/a.txt"),
            sourceBackend = AccessBackend.ORDINARY,
        )!!
        controller.openArchiveDropOptionsDialog(req)
        assertTrue(controller.state.activeDialog is ExplorerDialogState.ArchiveDropOptions)
        controller.dismissDialog()
        assertNull(controller.state.activeDialog)
    }
}
