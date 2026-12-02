package io.github.eltancex.ftsfilemanager.ui.explorer

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplorerControllerTest {
    @Test
    fun multiTabLifecycleAddCycleAndClose() {
        val controller = ExplorerController()
        assertEquals(3, controller.state.primaryTabs.size)

        controller.addTab("/storage/emulated/0/Documents", AccessBackend.ORDINARY)
        assertEquals(4, controller.state.primaryTabs.size)
        assertEquals("/storage/emulated/0/Documents", controller.state.activePrimaryTab.path)

        val addedId = controller.state.activePrimaryTabId
        controller.cycleNextTab()
        assertEquals("tab-1", controller.state.activePrimaryTabId)

        controller.closeTab(addedId)
        assertEquals(3, controller.state.primaryTabs.size)
        assertFalse(controller.state.primaryTabs.any { it.id == addedId })
    }

    @Test
    fun navigationHistoryBackForwardAndUpWorkDeterministically() {
        val controller = ExplorerController()
        assertEquals("/storage/emulated/0", controller.state.focusedTab.path)

        controller.navigateTo("/storage/emulated/0/Documents")
        controller.navigateTo("/storage/emulated/0/Documents/Projects")
        assertTrue(controller.state.focusedTab.canGoBack)
        assertFalse(controller.state.focusedTab.canGoForward)

        controller.goBack()
        assertEquals("/storage/emulated/0/Documents", controller.state.focusedTab.path)
        assertTrue(controller.state.focusedTab.canGoForward)

        controller.goForward()
        assertEquals("/storage/emulated/0/Documents/Projects", controller.state.focusedTab.path)

        controller.goUp()
        assertEquals("/storage/emulated/0/Documents", controller.state.focusedTab.path)
    }

    @Test
    fun naturalSortGroupsFoldersFirstAndRespectsHiddenToggle() {
        val controller = ExplorerController()
        val initialNames = controller.state.focusedTab.entries.map { it.name }
        assertFalse(".nomedia should be hidden by default", ".nomedia" in initialNames)

        val idx2 = initialNames.indexOf("snapshot-2.json")
        val idx10 = initialNames.indexOf("snapshot-10.json")
        assertTrue("snapshot-2 should appear before snapshot-10", idx2 in 0 until idx10)
        assertTrue("first entry should be a directory", controller.state.focusedTab.entries.first().isDirectory)

        controller.toggleHidden()
        assertTrue(".nomedia" in controller.state.focusedTab.entries.map { it.name })

        controller.setSortField(SortField.SIZE)
        assertEquals(SortField.SIZE, controller.state.focusedTab.sortField)
        assertEquals(SortDirection.ASC, controller.state.focusedTab.sortDirection)
        controller.setSortField(SortField.SIZE)
        assertEquals(SortDirection.DESC, controller.state.focusedTab.sortDirection)
    }

    @Test
    fun selectionRangeMarqueeAndInvertWork() {
        val controller = ExplorerController()
        val entries = controller.state.focusedTab.entries
        assertTrue(entries.size >= 4)

        controller.selectSingle(entries[0].path)
        controller.selectRange(entries[2].path)
        assertEquals(setOf(entries[0].path, entries[1].path, entries[2].path), controller.state.focusedTab.selectedPaths)

        controller.invertSelection()
        assertEquals(entries.size - 3, controller.state.focusedTab.selectedPaths.size)
        assertFalse(entries[0].path in controller.state.focusedTab.selectedPaths)

        controller.setMarqueeSelection(setOf(entries[1].path, entries[3].path))
        assertEquals(setOf(entries[1].path, entries[3].path), controller.state.focusedTab.selectedPaths)
    }

    @Test
    fun splitPaneCopyAndCutPasteAcrossPanesAndUniqueConflictSuffix() {
        val mockRepo = io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository()
        val controller = ExplorerController(repository = mockRepo)
        controller.toggleSplitView()
        assertTrue(controller.state.isSplitView)

        // Primary is /storage/emulated/0, Secondary is /storage/emulated/0/Documents/Projects
        controller.selectSingle("/storage/emulated/0/v1-design.md", PaneId.PRIMARY)
        controller.copySelection(PaneId.PRIMARY)
        assertNotNull(controller.state.clipboard)

        // Paste into secondary pane twice -> second paste gets unique (1) suffix
        controller.focusPane(PaneId.SECONDARY)
        controller.pasteClipboard(PaneId.SECONDARY)
        assertTrue(mockRepo.exists("/storage/emulated/0/Documents/Projects/v1-design.md"))

        controller.pasteClipboard(PaneId.SECONDARY)
        assertTrue(mockRepo.exists("/storage/emulated/0/Documents/Projects/v1-design (1).md"))

        // Cut the duplicated file back into Download
        controller.selectSingle("/storage/emulated/0/Documents/Projects/v1-design (1).md", PaneId.SECONDARY)
        controller.cutSelection(PaneId.SECONDARY)
        controller.navigateTo("/storage/emulated/0/Download", PaneId.PRIMARY)
        controller.pasteClipboard(PaneId.PRIMARY)
        assertTrue(mockRepo.exists("/storage/emulated/0/Download/v1-design (1).md"))
        assertFalse(mockRepo.exists("/storage/emulated/0/Documents/Projects/v1-design (1).md"))
        assertNull(controller.state.clipboard)
    }

    @Test
    fun createRenameDeleteAndReadOnlyGuardrails() {
        val mockRepo = io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository()
        val controller = ExplorerController(repository = mockRepo)
        controller.confirmCreateItem("phase1-demo", isDirectory = true)
        assertTrue(mockRepo.exists("/storage/emulated/0/phase1-demo"))

        controller.confirmRename("/storage/emulated/0/phase1-demo", "phase1-renamed")
        assertTrue(mockRepo.exists("/storage/emulated/0/phase1-renamed"))
        assertFalse(mockRepo.exists("/storage/emulated/0/phase1-demo"))

        val target = mockRepo.stat("/storage/emulated/0/phase1-renamed")!!
        controller.confirmDelete(listOf(target))
        assertFalse(mockRepo.exists("/storage/emulated/0/phase1-renamed"))

        // Navigate to read-only /system/bin and ensure write dialogs are blocked
        controller.navigateTo("/system/bin", explicitBackend = AccessBackend.ROOT)
        assertTrue(controller.state.focusedTab.isReadOnlyMount)
        controller.openCreateDialog(isDirectory = true)
        assertNull(controller.state.activeDialog)
    }

    @Test
    fun inputModeAndViewModeAndColumnResizeClamp() {
        val controller = ExplorerController()
        assertEquals(InputInteractionMode.AUTO, controller.state.inputMode)
        assertFalse(controller.state.effectiveDesktopInteraction)

        controller.reportPointerDesktop(true)
        assertTrue(controller.state.effectiveDesktopInteraction)

        controller.cycleInputMode()
        assertEquals(InputInteractionMode.DESKTOP, controller.state.inputMode)
        controller.cycleInputMode()
        assertEquals(InputInteractionMode.TOUCH, controller.state.inputMode)
        assertFalse(controller.state.effectiveDesktopInteraction)

        controller.setViewMode(ViewLayoutMode.GRID)
        assertEquals(ViewLayoutMode.GRID, controller.state.viewMode)

        controller.resizeColumn("size", 500f)
        assertEquals(140f, controller.state.columnWidths.sizeWidthDp, 0.01f)
        controller.resizeColumn("size", -500f)
        assertEquals(64f, controller.state.columnWidths.sizeWidthDp, 0.01f)
    }
}
