package io.github.eltancex.ftsfilemanager.shortcut

import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerDialogState
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V17Step2DesktopShortcutTest {

    @Test
    fun sanitizeLabelTrimsControlCharsCapsLengthAndFallsBack() {
        assertEquals("我的文档", DesktopShortcutManager.sanitizeLabel("  我的文档\r\n ", "Documents"))
        assertEquals("Documents", DesktopShortcutManager.sanitizeLabel("   \t\n ", "Documents"))
        val longName = "A".repeat(80)
        assertEquals(DesktopShortcutManager.MAX_LABEL_LENGTH, DesktopShortcutManager.sanitizeLabel(longName, "x").length)
    }

    @Test
    fun stableShortcutIdIsDeterministicAndDistinguishesKindAndBackend() {
        val id1 = DesktopShortcutManager.buildStableShortcutId("/storage/emulated/0/Download", AccessBackend.ORDINARY, isDirectory = true)
        val id2 = DesktopShortcutManager.buildStableShortcutId("/storage/emulated/0/Download/", AccessBackend.ORDINARY, isDirectory = true)
        val idFile = DesktopShortcutManager.buildStableShortcutId("/storage/emulated/0/Download", AccessBackend.ORDINARY, isDirectory = false)
        val idRoot = DesktopShortcutManager.buildStableShortcutId("/storage/emulated/0/Download", AccessBackend.ROOT, isDirectory = true)

        assertEquals(id1, id2)
        assertNotEquals(id1, idFile)
        assertNotEquals(id1, idRoot)
        assertTrue(id1.startsWith("fts_sc_dir_"))
        assertTrue(id1.length <= 48)
    }

    @Test
    fun parseLaunchRequestValidatesActionPathAndBackend() {
        assertNull(
            DesktopShortcutManager.parseLaunchRequest(
                action = "android.intent.action.VIEW",
                rawPath = "/storage/emulated/0/test.pdf",
                rawBackend = "ORDINARY",
                isDirectory = false,
                autoOpenFile = true,
            ),
        )
        assertNull(
            DesktopShortcutManager.parseLaunchRequest(
                action = DesktopShortcutManager.ACTION_OPEN_SHORTCUT,
                rawPath = "   ",
                rawBackend = "ORDINARY",
                isDirectory = false,
                autoOpenFile = true,
            ),
        )

        val dirReq = DesktopShortcutManager.parseLaunchRequest(
            action = DesktopShortcutManager.ACTION_OPEN_SHORTCUT,
            rawPath = "/storage/emulated/0/Download/",
            rawBackend = "ORDINARY",
            isDirectory = true,
            autoOpenFile = true,
        )
        assertNotNull(dirReq)
        assertEquals("/storage/emulated/0/Download", dirReq!!.path)
        assertEquals(AccessBackend.ORDINARY, dirReq.backend)
        assertTrue(dirReq.isDirectory)
        assertFalse(dirReq.autoOpenFile)

        val fileReq = DesktopShortcutManager.parseLaunchRequest(
            action = DesktopShortcutManager.ACTION_OPEN_SHORTCUT,
            rawPath = "/data/local/tmp/mountinfo.log",
            rawBackend = "ROOT",
            isDirectory = false,
            autoOpenFile = true,
        )
        assertNotNull(fileReq)
        assertEquals("/data/local/tmp/mountinfo.log", fileReq!!.path)
        assertEquals(AccessBackend.ROOT, fileReq.backend)
        assertFalse(fileReq.isDirectory)
        assertTrue(fileReq.autoOpenFile)

        val fallbackBackend = DesktopShortcutManager.parseLaunchRequest(
            action = DesktopShortcutManager.ACTION_OPEN_SHORTCUT,
            rawPath = "/storage/emulated/0/a.txt",
            rawBackend = "UNKNOWN_BACKEND",
            isDirectory = false,
            autoOpenFile = false,
        )
        assertEquals(AccessBackend.ORDINARY, fallbackBackend!!.backend)
        assertFalse(fallbackBackend.autoOpenFile)
    }

    @Test
    fun detectsXiaomiAndHyperOsDevicesAccurately() {
        assertTrue(DesktopShortcutManager.isXiaomiOrHyperOs("Xiaomi", "Xiaomi"))
        assertTrue(DesktopShortcutManager.isXiaomiOrHyperOs("Xiaomi", "Redmi"))
        assertTrue(DesktopShortcutManager.isXiaomiOrHyperOs("Xiaomi", "POCO"))
        assertFalse(DesktopShortcutManager.isXiaomiOrHyperOs("Google", "Pixel"))
        assertFalse(DesktopShortcutManager.isXiaomiOrHyperOs("samsung", "samsung"))
    }

    @Test
    fun explorerControllerOpensShortcutDialogAndTargetsDirectoriesAndHiddenFiles() {
        val controller = ExplorerController(repository = MockVfsRepository())
        val firstEntry = controller.state.focusedTab.entries.first()
        controller.selectSingle(firstEntry.path)
        controller.openCreateShortcutDialog()
        val dialog = controller.state.activeDialog
        assertTrue(dialog is ExplorerDialogState.CreateShortcut)
        assertEquals(firstEntry.path, (dialog as ExplorerDialogState.CreateShortcut).targetEntry.path)

        // Open directory shortcut
        controller.openShortcutTarget(
            path = "/storage/emulated/0/Documents/Projects",
            backend = AccessBackend.ORDINARY,
            isDirectory = true,
        )
        assertEquals("/storage/emulated/0/Documents/Projects", controller.state.activePrimaryTab.path)
        assertNull(controller.state.activeDialog)

        // Open hidden file shortcut -> auto enables showHidden and selects file
        controller.openShortcutTarget(
            path = "/storage/emulated/0/Documents/Projects/.gitignore",
            backend = AccessBackend.ORDINARY,
            isDirectory = false,
        )
        assertTrue(controller.state.activePrimaryTab.showHidden)
        assertEquals(
            setOf("/storage/emulated/0/Documents/Projects/.gitignore"),
            controller.state.activePrimaryTab.selectedPaths,
        )
    }
}
