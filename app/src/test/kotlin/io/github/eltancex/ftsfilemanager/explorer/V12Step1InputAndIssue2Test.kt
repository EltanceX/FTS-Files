package io.github.eltancex.ftsfilemanager.explorer

import android.view.KeyEvent
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerKeyCommand
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerKeyboardHandler
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.PrivilegedPathPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V12Step1InputAndIssue2Test {

    @Test
    fun issue2_sharedPrivilegedPathsRecognizeAndroidDataObbAndTmp() {
        assertTrue(PrivilegedPathPolicy.isSharedPrivilegedPath("/storage/emulated/0/Android/data"))
        assertTrue(PrivilegedPathPolicy.isSharedPrivilegedPath("/storage/emulated/0/Android/data/com.example"))
        assertTrue(PrivilegedPathPolicy.isSharedPrivilegedPath("/storage/emulated/0/Android/obb"))
        assertTrue(PrivilegedPathPolicy.isSharedPrivilegedPath("/storage/emulated/0/Android/obb/com.game"))
        assertTrue(PrivilegedPathPolicy.isSharedPrivilegedPath("/sdcard/Android/obb"))
        assertTrue(PrivilegedPathPolicy.isSharedPrivilegedPath("/data/local/tmp"))
        assertFalse(PrivilegedPathPolicy.isSharedPrivilegedPath("/storage/emulated/0/Download"))
        assertFalse(PrivilegedPathPolicy.isSharedPrivilegedPath("/data/data"))
    }

    @Test
    fun issue2_connectedRootServesAndroidDataAndObbWithoutShizuku() {
        assertEquals(
            AccessBackend.ROOT,
            PrivilegedPathPolicy.resolvePreferredDevBackend(shizukuConnected = false, rootConnected = true),
        )
        assertEquals(
            AccessBackend.ROOT,
            PrivilegedPathPolicy.resolveConnectedPrivilegedBackend(
                requested = AccessBackend.SHIZUKU,
                path = "/storage/emulated/0/Android/data",
                shizukuConnected = false,
                rootConnected = true,
            ),
        )
        assertEquals(
            AccessBackend.ROOT,
            PrivilegedPathPolicy.resolveConnectedPrivilegedBackend(
                requested = AccessBackend.ORDINARY,
                path = "/storage/emulated/0/Android/obb",
                shizukuConnected = false,
                rootConnected = true,
            ),
        )
        assertEquals(
            AccessBackend.ROOT,
            PrivilegedPathPolicy.inferBackendForPath(
                path = "/storage/emulated/0/Android/obb",
                fallback = AccessBackend.ORDINARY,
                shizukuConnected = false,
                rootConnected = true,
            ),
        )
    }

    @Test
    fun issue2_neverAutoConnectsWhenNeitherBackendConnectedAndProtectsRootOnlyPaths() {
        assertNull(
            PrivilegedPathPolicy.resolveConnectedPrivilegedBackend(
                requested = AccessBackend.SHIZUKU,
                path = "/storage/emulated/0/Android/data",
                shizukuConnected = false,
                rootConnected = false,
            ),
        )
        assertNull(
            PrivilegedPathPolicy.resolveConnectedPrivilegedBackend(
                requested = AccessBackend.ROOT,
                path = "/data/data",
                shizukuConnected = true,
                rootConnected = false,
            ),
        )
        assertEquals(
            AccessBackend.SHIZUKU,
            PrivilegedPathPolicy.resolveConnectedPrivilegedBackend(
                requested = AccessBackend.SHIZUKU,
                path = "/storage/emulated/0/Android/obb",
                shizukuConnected = true,
                rootConnected = true,
            ),
        )
    }

    @Test
    fun keyboardHandler_resolvesAllCtrlShortcutsAndBlocksRepeatSpam() {
        fun resolve(
            keyCode: Int,
            ctrl: Boolean = false,
            shift: Boolean = false,
            alt: Boolean = false,
            repeat: Int = 0,
            dialog: Boolean = false,
            editor: Boolean = false,
            editAddr: Boolean = false,
            filterFocus: Boolean = false,
            grid: Boolean = false,
            cols: Int = 4,
        ) = ExplorerKeyboardHandler.resolve(
            keyCode = keyCode,
            isCtrlPressed = ctrl,
            isShiftPressed = shift,
            isAltPressed = alt,
            repeatCount = repeat,
            hasActiveDialog = dialog,
            isTextEditorDialog = editor,
            isEditingAddress = editAddr,
            isFilterFocused = filterFocus,
            isGridView = grid,
            gridColumns = cols,
        )

        assertEquals(ExplorerKeyCommand.Copy, resolve(KeyEvent.KEYCODE_C, ctrl = true))
        assertEquals(ExplorerKeyCommand.Cut, resolve(KeyEvent.KEYCODE_X, ctrl = true))
        assertEquals(ExplorerKeyCommand.Paste, resolve(KeyEvent.KEYCODE_V, ctrl = true))
        assertEquals(ExplorerKeyCommand.SelectAll, resolve(KeyEvent.KEYCODE_A, ctrl = true))
        assertEquals(ExplorerKeyCommand.NewTab, resolve(KeyEvent.KEYCODE_T, ctrl = true))
        assertEquals(ExplorerKeyCommand.CloseTab, resolve(KeyEvent.KEYCODE_W, ctrl = true))
        assertEquals(ExplorerKeyCommand.EditAddress, resolve(KeyEvent.KEYCODE_L, ctrl = true))
        assertEquals(ExplorerKeyCommand.FocusFilter, resolve(KeyEvent.KEYCODE_F, ctrl = true))
        assertEquals(ExplorerKeyCommand.RecursiveSearch, resolve(KeyEvent.KEYCODE_F, ctrl = true, shift = true))
        assertEquals(ExplorerKeyCommand.CreateFolder, resolve(KeyEvent.KEYCODE_N, ctrl = true, shift = true))
        assertEquals(ExplorerKeyCommand.ToggleSplitView, resolve(KeyEvent.KEYCODE_S, ctrl = true, shift = true))
        assertEquals(ExplorerKeyCommand.OpenSettings, resolve(KeyEvent.KEYCODE_COMMA, ctrl = true))
        assertEquals(ExplorerKeyCommand.OpenSelectedEntry, resolve(KeyEvent.KEYCODE_ENTER))
        assertEquals(ExplorerKeyCommand.OpenProperties, resolve(KeyEvent.KEYCODE_ENTER, alt = true))
        assertEquals(ExplorerKeyCommand.Delete, resolve(KeyEvent.KEYCODE_FORWARD_DEL))
        assertEquals(ExplorerKeyCommand.GoUp, resolve(KeyEvent.KEYCODE_DEL))

        // Repeat blocked for actions, allowed for arrow navigation
        assertNull(resolve(KeyEvent.KEYCODE_T, ctrl = true, repeat = 1))
        assertEquals(
            ExplorerKeyCommand.MoveSelection(delta = 1, extendRange = false),
            resolve(KeyEvent.KEYCODE_DPAD_DOWN, repeat = 2),
        )
        assertEquals(
            ExplorerKeyCommand.MoveSelection(delta = 4, extendRange = true),
            resolve(KeyEvent.KEYCODE_DPAD_DOWN, shift = true, grid = true, cols = 4),
        )
        assertEquals(
            ExplorerKeyCommand.MoveSelection(delta = -1, extendRange = false),
            resolve(KeyEvent.KEYCODE_DPAD_LEFT, grid = true, cols = 4),
        )
    }

    @Test
    fun keyboardHandler_respectsTextInputAndDialogFocusGuards() {
        // Filter focused: never steal Ctrl+C/A/V, Backspace, Enter, arrows
        assertNull(
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_C,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = false,
                isFilterFocused = true,
                isGridView = false,
            ),
        )
        assertNull(
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_ENTER,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = true,
                isFilterFocused = false,
                isGridView = false,
            ),
        )
        assertEquals(
            ExplorerKeyCommand.ClearTextInputFocus,
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_ESCAPE,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = false,
                isFilterFocused = true,
                isGridView = false,
            ),
        )
        // Dialog open: non-editor Escape dismisses, editor Escape passes through to editor dirty guard
        assertEquals(
            ExplorerKeyCommand.DismissDialog,
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_ESCAPE,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = true,
                isTextEditorDialog = false,
                isEditingAddress = false,
                isFilterFocused = false,
                isGridView = false,
            ),
        )
        assertNull(
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_ESCAPE,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = true,
                isTextEditorDialog = true,
                isEditingAddress = false,
                isFilterFocused = false,
                isGridView = false,
            ),
        )
    }

    @Test
    fun controller_keyboardArrowNavigationShiftRangeAndEnterOpen() {
        val controller = ExplorerController(MockVfsRepository())
        val entries = controller.state.activePrimaryTab.entries
        assertTrue("Mock root should have >= 3 entries", entries.size >= 3)

        // Down from empty selection picks index 0
        assertEquals(0, controller.moveKeyboardSelection(+1))
        assertEquals(setOf(entries[0].path), controller.state.activePrimaryTab.selectedPaths)
        assertEquals(entries[0].path, controller.state.activePrimaryTab.focusedEntryPath)

        // Shift+Down extends selection to 0..1, then 0..2
        assertEquals(1, controller.moveKeyboardSelection(+1, extendRange = true))
        assertEquals(setOf(entries[0].path, entries[1].path), controller.state.activePrimaryTab.selectedPaths)
        assertEquals(2, controller.moveKeyboardSelection(+1, extendRange = true))
        assertEquals(
            setOf(entries[0].path, entries[1].path, entries[2].path),
            controller.state.activePrimaryTab.selectedPaths,
        )

        // Shift+Up contracts range back to 0..1
        assertEquals(1, controller.moveKeyboardSelection(-1, extendRange = true))
        assertEquals(setOf(entries[0].path, entries[1].path), controller.state.activePrimaryTab.selectedPaths)

        // End / Home boundaries
        assertEquals(entries.lastIndex, controller.moveKeyboardSelectionToBoundary(toEnd = true))
        assertEquals(setOf(entries.last().path), controller.state.activePrimaryTab.selectedPaths)
        assertEquals(0, controller.moveKeyboardSelectionToBoundary(toEnd = false))
        assertEquals(setOf(entries[0].path), controller.state.activePrimaryTab.selectedPaths)

        // Enter opens the selected directory
        val firstDir = entries.first { it.isDirectory }
        controller.selectSingle(firstDir.path)
        assertTrue(controller.openFocusedOrSelectedEntry())
        assertEquals(firstDir.path, controller.state.activePrimaryTab.path)
    }
}
