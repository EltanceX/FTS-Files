package io.github.eltancex.ftsfilemanager.ui.explorer

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.ClipboardMode
import io.github.eltancex.ftsfilemanager.vfs.ClipboardState
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V15Step1UiPolishAndCutGhostTest {

    @Test
    fun resolveCutPathsOnlyMatchesCutModeAndSameBackend() {
        val cutOrdinary = ClipboardState(
            mode = ClipboardMode.CUT,
            sourceBackend = AccessBackend.ORDINARY,
            sourcePaths = listOf("/storage/emulated/0/a.txt", "/storage/emulated/0/dir"),
        )
        assertEquals(
            setOf("/storage/emulated/0/a.txt", "/storage/emulated/0/dir"),
            resolveCutPathsForBackend(cutOrdinary, AccessBackend.ORDINARY),
        )
        assertTrue(resolveCutPathsForBackend(cutOrdinary, AccessBackend.ROOT).isEmpty())
        assertTrue(resolveCutPathsForBackend(cutOrdinary, AccessBackend.SMB).isEmpty())

        val copyOrdinary = cutOrdinary.copy(mode = ClipboardMode.COPY)
        assertTrue(resolveCutPathsForBackend(copyOrdinary, AccessBackend.ORDINARY).isEmpty())
        assertTrue(resolveCutPathsForBackend(null, AccessBackend.ORDINARY).isEmpty())
    }

    @Test
    fun clearCutClipboardClearsCutStateWithoutClearingCopyState() {
        val controller = ExplorerController(MockVfsRepository())
        val firstEntry = controller.state.activePrimaryTab.entries.first()
        controller.selectSingle(firstEntry.path)

        controller.cutSelection()
        assertEquals(ClipboardMode.CUT, controller.state.clipboard?.mode)
        assertEquals(
            setOf(firstEntry.path),
            resolveCutPathsForBackend(controller.state.clipboard, controller.state.activePrimaryTab.backend),
        )

        // Pressing Esc / cancelling cut clears the cut clipboard
        controller.clearCutClipboard()
        assertNull(controller.state.clipboard)

        // Copy state must not be cleared by clearCutClipboard()
        controller.selectSingle(firstEntry.path)
        controller.copySelection()
        assertEquals(ClipboardMode.COPY, controller.state.clipboard?.mode)
        controller.clearCutClipboard()
        assertEquals(ClipboardMode.COPY, controller.state.clipboard?.mode)
    }

    @Test
    fun copySelectionReplacesCutGhostingImmediately() {
        val controller = ExplorerController(MockVfsRepository())
        val firstEntry = controller.state.activePrimaryTab.entries.first()
        controller.selectSingle(firstEntry.path)

        controller.cutSelection()
        assertEquals(1, resolveCutPathsForBackend(controller.state.clipboard, AccessBackend.ORDINARY).size)

        controller.copySelection()
        assertTrue(resolveCutPathsForBackend(controller.state.clipboard, AccessBackend.ORDINARY).isEmpty())
    }
}
