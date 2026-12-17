package io.github.eltancex.ftsfilemanager.ui.explorer

import android.view.KeyEvent

sealed interface ExplorerKeyCommand {
    data object CreateFolder : ExplorerKeyCommand
    data object ToggleSplitView : ExplorerKeyCommand
    data object RecursiveSearch : ExplorerKeyCommand
    data object BatchRename : ExplorerKeyCommand
    data object EditAddress : ExplorerKeyCommand
    data object FocusFilter : ExplorerKeyCommand
    data object NewTab : ExplorerKeyCommand
    data object CloseTab : ExplorerKeyCommand
    data object CycleTab : ExplorerKeyCommand
    data object SelectAll : ExplorerKeyCommand
    data object Copy : ExplorerKeyCommand
    data object Cut : ExplorerKeyCommand
    data object Paste : ExplorerKeyCommand
    data object Undo : ExplorerKeyCommand
    data object Redo : ExplorerKeyCommand
    data object ToggleHidden : ExplorerKeyCommand
    data object OpenSettings : ExplorerKeyCommand
    data object OpenTerminal : ExplorerKeyCommand
    data object GoBack : ExplorerKeyCommand
    data object GoForward : ExplorerKeyCommand
    data object ToggleDetailsPane : ExplorerKeyCommand
    data object TogglePreviewPane : ExplorerKeyCommand
    data object ToggleRightPane : ExplorerKeyCommand
    data object OpenProperties : ExplorerKeyCommand
    data object Rename : ExplorerKeyCommand
    data object Refresh : ExplorerKeyCommand
    data object ShowShortcuts : ExplorerKeyCommand
    data object Delete : ExplorerKeyCommand
    data object GoUp : ExplorerKeyCommand
    data object ClearSelectionOrDismiss : ExplorerKeyCommand
    data object DismissDialog : ExplorerKeyCommand
    data object ClearTextInputFocus : ExplorerKeyCommand
    data class MoveSelection(val delta: Int, val extendRange: Boolean) : ExplorerKeyCommand
    data class MoveSelectionBoundary(val toEnd: Boolean, val extendRange: Boolean) : ExplorerKeyCommand
    data object OpenSelectedEntry : ExplorerKeyCommand
}

/**
 * Pure, testable hardware-keyboard command resolver used by BOTH Activity.dispatchKeyEvent
 * (which guarantees Bluetooth/USB keyboards work even when Compose focus is empty) and
 * Compose onPreviewKeyEvent (for Compose UI tests).
 */
object ExplorerKeyboardHandler {
    fun resolve(
        keyCode: Int,
        isCtrlPressed: Boolean,
        isShiftPressed: Boolean,
        isAltPressed: Boolean,
        repeatCount: Int = 0,
        hasActiveDialog: Boolean,
        isTextEditorDialog: Boolean,
        isEditingAddress: Boolean,
        isFilterFocused: Boolean,
        isGridView: Boolean,
        gridColumns: Int = 1,
    ): ExplorerKeyCommand? {
        // When a dialog is open, only intercept Escape (non-editor dialogs); let dialogs handle their own keys/text.
        if (hasActiveDialog) {
            return if (keyCode == KeyEvent.KEYCODE_ESCAPE && !isTextEditorDialog && repeatCount == 0) {
                ExplorerKeyCommand.DismissDialog
            } else {
                null
            }
        }

        // When address bar or filter text box is focused, NEVER steal editing keys (Ctrl+A/C/X/V, Backspace, arrows, Enter).
        if (isEditingAddress || isFilterFocused) {
            if (repeatCount != 0) return null
            return when {
                keyCode == KeyEvent.KEYCODE_ESCAPE -> ExplorerKeyCommand.ClearTextInputFocus
                isCtrlPressed && isShiftPressed && keyCode == KeyEvent.KEYCODE_F -> ExplorerKeyCommand.RecursiveSearch
                isCtrlPressed && !isShiftPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_L && !isEditingAddress ->
                    ExplorerKeyCommand.EditAddress
                isCtrlPressed && !isShiftPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_F && !isFilterFocused ->
                    ExplorerKeyCommand.FocusFilter
                isCtrlPressed && !isShiftPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_COMMA ->
                    ExplorerKeyCommand.OpenSettings
                else -> null
            }
        }

        // Repeatable navigation keys (holding Up/Down smoothly scrolls through entries)
        if (!isCtrlPressed && !isAltPressed) {
            val cols = gridColumns.coerceAtLeast(1)
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> return ExplorerKeyCommand.MoveSelection(
                    delta = if (isGridView) -cols else -1,
                    extendRange = isShiftPressed,
                )
                KeyEvent.KEYCODE_DPAD_DOWN -> return ExplorerKeyCommand.MoveSelection(
                    delta = if (isGridView) cols else 1,
                    extendRange = isShiftPressed,
                )
                KeyEvent.KEYCODE_DPAD_LEFT -> if (isGridView) {
                    return ExplorerKeyCommand.MoveSelection(delta = -1, extendRange = isShiftPressed)
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (isGridView) {
                    return ExplorerKeyCommand.MoveSelection(delta = 1, extendRange = isShiftPressed)
                }
                KeyEvent.KEYCODE_PAGE_UP -> return ExplorerKeyCommand.MoveSelection(
                    delta = if (isGridView) -(cols * 4) else -10,
                    extendRange = isShiftPressed,
                )
                KeyEvent.KEYCODE_PAGE_DOWN -> return ExplorerKeyCommand.MoveSelection(
                    delta = if (isGridView) (cols * 4) else 10,
                    extendRange = isShiftPressed,
                )
                KeyEvent.KEYCODE_MOVE_HOME -> return ExplorerKeyCommand.MoveSelectionBoundary(
                    toEnd = false,
                    extendRange = isShiftPressed,
                )
                KeyEvent.KEYCODE_MOVE_END -> return ExplorerKeyCommand.MoveSelectionBoundary(
                    toEnd = true,
                    extendRange = isShiftPressed,
                )
            }
        }

        // Non-repeatable action shortcuts
        if (repeatCount != 0) return null

        return when {
            isCtrlPressed && isShiftPressed && keyCode == KeyEvent.KEYCODE_N -> ExplorerKeyCommand.CreateFolder
            isCtrlPressed && isShiftPressed && keyCode == KeyEvent.KEYCODE_S -> ExplorerKeyCommand.ToggleSplitView
            isCtrlPressed && isShiftPressed && keyCode == KeyEvent.KEYCODE_F -> ExplorerKeyCommand.RecursiveSearch
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_R -> ExplorerKeyCommand.BatchRename
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_L -> ExplorerKeyCommand.EditAddress
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_F -> ExplorerKeyCommand.FocusFilter
            isCtrlPressed && isShiftPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_T -> ExplorerKeyCommand.OpenTerminal
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_GRAVE -> ExplorerKeyCommand.OpenTerminal
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_T -> ExplorerKeyCommand.NewTab
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_W -> ExplorerKeyCommand.CloseTab
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_TAB -> ExplorerKeyCommand.CycleTab
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_A -> ExplorerKeyCommand.SelectAll
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_C -> ExplorerKeyCommand.Copy
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_X -> ExplorerKeyCommand.Cut
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_V -> ExplorerKeyCommand.Paste
            isCtrlPressed && isShiftPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_Z -> ExplorerKeyCommand.Redo
            isCtrlPressed && !isShiftPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_Z -> ExplorerKeyCommand.Undo
            isCtrlPressed && !isShiftPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_Y -> ExplorerKeyCommand.Redo
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_H -> ExplorerKeyCommand.ToggleHidden
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_COMMA -> ExplorerKeyCommand.OpenSettings
            isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_SLASH -> ExplorerKeyCommand.ShowShortcuts
            isAltPressed && !isCtrlPressed && keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> ExplorerKeyCommand.GoBack
            isAltPressed && !isCtrlPressed && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> ExplorerKeyCommand.GoForward
            isAltPressed && !isCtrlPressed && isShiftPressed && keyCode == KeyEvent.KEYCODE_P ->
                ExplorerKeyCommand.ToggleDetailsPane
            isAltPressed && !isCtrlPressed && !isShiftPressed && keyCode == KeyEvent.KEYCODE_P ->
                ExplorerKeyCommand.TogglePreviewPane
            isAltPressed && !isCtrlPressed && (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) ->
                ExplorerKeyCommand.OpenProperties
            !isCtrlPressed && !isAltPressed && !isShiftPressed &&
                (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) ->
                ExplorerKeyCommand.OpenSelectedEntry
            !isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_F2 -> ExplorerKeyCommand.Rename
            !isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_F5 -> ExplorerKeyCommand.Refresh
            !isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_F1 -> ExplorerKeyCommand.ShowShortcuts
            !isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_FORWARD_DEL -> ExplorerKeyCommand.Delete
            !isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_DEL -> ExplorerKeyCommand.GoUp
            !isCtrlPressed && !isAltPressed && keyCode == KeyEvent.KEYCODE_SPACE -> ExplorerKeyCommand.ToggleRightPane
            keyCode == KeyEvent.KEYCODE_ESCAPE -> ExplorerKeyCommand.ClearSelectionOrDismiss
            else -> null
        }
    }

    fun isCtrlActive(event: KeyEvent): Boolean =
        event.isCtrlPressed || (event.metaState and KeyEvent.META_CTRL_MASK) != 0

    fun isShiftActive(event: KeyEvent): Boolean =
        event.isShiftPressed || (event.metaState and KeyEvent.META_SHIFT_MASK) != 0

    fun isAltActive(event: KeyEvent): Boolean =
        event.isAltPressed || (event.metaState and KeyEvent.META_ALT_MASK) != 0
}
