package io.github.eltancex.ftsfilemanager.jobs

import android.view.KeyEvent
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerKeyCommand
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerKeyboardHandler
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class V14Step1UndoAndExitTest {

    private fun toPosix(file: File): String {
        val raw = file.absolutePath.replace('\\', '/')
        return if (raw.startsWith("/")) raw else "/$raw"
    }

    private fun executeSync(
        executor: LocalFileJobExecutor,
        kind: FileJobKind,
        request: FileJobRequest,
        conflictAction: ConflictAction = ConflictAction.SKIP,
    ): FileJobSnapshot = runBlocking {
        val initial = FileJobSnapshot(
            id = "test-job",
            kind = kind,
            title = kind.verb,
            targetDirPath = request.targetDirPath,
            status = FileJobStatus.QUEUED,
        )
        executor.execute(
            jobId = "test-job",
            initialSnapshot = initial,
            request = request,
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(conflictAction, applyToAll = true) },
        )
    }

    @Test
    fun undoStackEnforcesMaxHistoryAndClearsRedoOnNewRecord() {
        val stack = FileUndoStack(maxHistory = 3)
        repeat(4) { i ->
            stack.record(UndoableFileOp.CreateItem(AccessBackend.ORDINARY, "/tmp/f$i", isDirectory = false))
        }
        assertEquals(3, stack.uiState.value.undoCount)
        assertTrue(stack.uiState.value.canUndo)
        assertFalse(stack.uiState.value.canRedo)

        stack.commitUndo()
        assertEquals(2, stack.uiState.value.undoCount)
        assertEquals(1, stack.uiState.value.redoCount)
        assertTrue(stack.uiState.value.canRedo)

        // New record clears redo stack
        stack.record(UndoableFileOp.CreateItem(AccessBackend.ORDINARY, "/tmp/f_new", isDirectory = false))
        assertEquals(0, stack.uiState.value.redoCount)
        assertFalse(stack.uiState.value.canRedo)
    }

    @Test
    fun renameAndBatchRenameIncludingSwapChainUndoAndRedoCleanly() {
        val tmpDir = Files.createTempDirectory("fts_undo_rename_").toFile()
        try {
            val ops = DefaultPosixOpsAdapter()
            val executor = LocalFileJobExecutor(ops = ops)
            val fileA = File(tmpDir, "alpha.txt").apply { writeText("content-A") }
            val fileB = File(tmpDir, "beta.txt").apply { writeText("content-B") }

            // 1. Single rename -> undo -> redo
            val renameSnap = executeSync(
                executor,
                FileJobKind.RENAME,
                FileJobRequest.Rename(toPosix(fileA), "alpha_renamed.txt", toPosix(tmpDir)),
            )
            assertEquals(FileJobStatus.COMPLETED, renameSnap.status)
            val renameOp = requireNotNull(renameSnap.undoableOp)
            assertFalse(fileA.exists())
            assertTrue(File(tmpDir, "alpha_renamed.txt").exists())

            val undoRes = FileUndoEngine.undo(renameOp, { true }, { ops })
            assertTrue("Expected undo success: $undoRes", undoRes is UndoExecutionOutcome.Success)
            assertTrue(fileA.exists())
            assertEquals("content-A", fileA.readText())

            // Conflict guard: occupying target blocks redo without overwriting
            File(tmpDir, "alpha_renamed.txt").writeText("occupied")
            val blockedRedo = FileUndoEngine.redo(renameOp, { true }, { ops })
            assertTrue("Expected conflict block on redo", blockedRedo is UndoExecutionOutcome.Blocked)
            assertEquals("occupied", File(tmpDir, "alpha_renamed.txt").readText())
            File(tmpDir, "alpha_renamed.txt").delete()

            val redoRes = FileUndoEngine.redo(renameOp, { true }, { ops })
            assertTrue("Expected redo success: $redoRes", redoRes is UndoExecutionOutcome.Success)
            assertTrue(File(tmpDir, "alpha_renamed.txt").exists())

            // 2. Batch rename swap chain (alpha_renamed.txt <-> beta.txt)
            val renamedA = File(tmpDir, "alpha_renamed.txt")
            val batchSnap = executeSync(
                executor,
                FileJobKind.BATCH_RENAME,
                FileJobRequest.BatchRename(
                    pairs = listOf(
                        toPosix(renamedA) to "beta.txt",
                        toPosix(fileB) to "alpha_renamed.txt",
                    ),
                    targetDirPath = toPosix(tmpDir),
                ),
            )
            assertEquals(FileJobStatus.COMPLETED, batchSnap.status)
            val batchOp = requireNotNull(batchSnap.undoableOp)
            assertEquals("content-A", File(tmpDir, "beta.txt").readText())
            assertEquals("content-B", File(tmpDir, "alpha_renamed.txt").readText())

            val batchUndo = FileUndoEngine.undo(batchOp, { true }, { ops })
            assertTrue("Swap batch undo must succeed: $batchUndo", batchUndo is UndoExecutionOutcome.Success)
            assertEquals("content-A", File(tmpDir, "alpha_renamed.txt").readText())
            assertEquals("content-B", File(tmpDir, "beta.txt").readText())

            val batchRedo = FileUndoEngine.redo(batchOp, { true }, { ops })
            assertTrue("Swap batch redo must succeed: $batchRedo", batchRedo is UndoExecutionOutcome.Success)
            assertEquals("content-A", File(tmpDir, "beta.txt").readText())
            assertEquals("content-B", File(tmpDir, "alpha_renamed.txt").readText())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun moveCopyAndCreateItemUndoRedoAndDataSafetyGuards() {
        val tmpDir = Files.createTempDirectory("fts_undo_transfer_").toFile()
        try {
            val ops = DefaultPosixOpsAdapter()
            val executor = LocalFileJobExecutor(ops = ops)
            val subDir = File(tmpDir, "sub").apply { mkdirs() }
            val srcFile = File(tmpDir, "doc.txt").apply { writeText("hello-fts") }

            // 1. Move -> undo -> redo
            val moveSnap = executeSync(
                executor,
                FileJobKind.MOVE,
                FileJobRequest.Move(listOf(toPosix(srcFile)), toPosix(subDir)),
            )
            val moveOp = requireNotNull(moveSnap.undoableOp)
            assertFalse(srcFile.exists())
            assertTrue(File(subDir, "doc.txt").exists())

            assertTrue(FileUndoEngine.undo(moveOp, { true }, { ops }) is UndoExecutionOutcome.Success)
            assertTrue(srcFile.exists())
            assertFalse(File(subDir, "doc.txt").exists())

            assertTrue(FileUndoEngine.redo(moveOp, { true }, { ops }) is UndoExecutionOutcome.Success)
            assertTrue(File(subDir, "doc.txt").exists())

            // Replace conflict during move must NOT produce undoable op (would silently lose overwritten file)
            val overwriteSrc = File(tmpDir, "replace_me.txt").apply { writeText("new") }
            val existingDst = File(subDir, "replace_me.txt").apply { writeText("old-data") }
            val replaceSnap = executeSync(
                executor,
                FileJobKind.MOVE,
                FileJobRequest.Move(listOf(toPosix(overwriteSrc)), toPosix(subDir)),
                conflictAction = ConflictAction.REPLACE,
            )
            assertEquals(FileJobStatus.COMPLETED, replaceSnap.status)
            assertNull("Overwriting move must not be pushed onto undo stack", replaceSnap.undoableOp)
            assertEquals("new", existingDst.readText())

            // 2. Copy -> undo removes unmodified copy; modified copy is protected!
            val copySrc = File(subDir, "doc.txt")
            val copySnap = executeSync(
                executor,
                FileJobKind.COPY,
                FileJobRequest.Copy(listOf(toPosix(copySrc)), toPosix(tmpDir)),
            )
            val copyOp = requireNotNull(copySnap.undoableOp)
            val copiedFile = File(tmpDir, "doc.txt")
            assertTrue(copiedFile.exists())

            // Modify copied file -> undo must refuse to delete user-edited file!
            copiedFile.writeText("user edited after copy!")
            val blockedCopyUndo = FileUndoEngine.undo(copyOp, { true }, { ops })
            assertTrue("Modified copy must be protected from undo deletion", blockedCopyUndo is UndoExecutionOutcome.Blocked)
            assertTrue(copiedFile.exists())

            // Unmodified copy -> undo deletes copy cleanly, redo copies again
            val freshCopySnap = executeSync(
                executor,
                FileJobKind.COPY,
                FileJobRequest.Copy(listOf(toPosix(copySrc)), toPosix(subDir)), // same dir KEEP_BOTH -> doc (1).txt
            )
            val freshCopyOp = requireNotNull(freshCopySnap.undoableOp) as UndoableFileOp.Copy
            val keepBothFile = File(subDir, "doc (1).txt")
            assertTrue(keepBothFile.exists())
            assertTrue(FileUndoEngine.undo(freshCopyOp, { true }, { ops }) is UndoExecutionOutcome.Success)
            assertFalse(keepBothFile.exists())
            val copyRedo = FileUndoEngine.redo(freshCopyOp, { true }, { ops })
            assertTrue(copyRedo is UndoExecutionOutcome.Success)
            assertTrue(keepBothFile.exists())

            // 3. Create empty dir / empty file -> undo refuses if non-empty, succeeds when empty
            val mkDirSnap = executeSync(
                executor,
                FileJobKind.CREATE_DIR,
                FileJobRequest.CreateDirectory(toPosix(tmpDir), "empty_dir"),
            )
            val mkDirOp = requireNotNull(mkDirSnap.undoableOp)
            val createdDir = File(tmpDir, "empty_dir")
            val childInside = File(createdDir, "keep.txt").apply { writeText("important") }
            assertTrue(
                "Non-empty created directory must be blocked from undo deletion",
                FileUndoEngine.undo(mkDirOp, { true }, { ops }) is UndoExecutionOutcome.Blocked,
            )
            childInside.delete()
            assertTrue(FileUndoEngine.undo(mkDirOp, { true }, { ops }) is UndoExecutionOutcome.Success)
            assertFalse(createdDir.exists())
            assertTrue(FileUndoEngine.redo(mkDirOp, { true }, { ops }) is UndoExecutionOutcome.Success)
            assertTrue(createdDir.isDirectory)

            val mkFileSnap = executeSync(
                executor,
                FileJobKind.CREATE_FILE,
                FileJobRequest.CreateFile(toPosix(tmpDir), "blank.txt"),
            )
            val mkFileOp = requireNotNull(mkFileSnap.undoableOp)
            val blankFile = File(tmpDir, "blank.txt")
            blankFile.writeText("non-empty")
            assertTrue(
                "Non-empty created file must be blocked from undo deletion",
                FileUndoEngine.undo(mkFileOp, { true }, { ops }) is UndoExecutionOutcome.Blocked,
            )
            blankFile.writeBytes(ByteArray(0))
            assertTrue(FileUndoEngine.undo(mkFileOp, { true }, { ops }) is UndoExecutionOutcome.Success)
            assertFalse(blankFile.exists())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun ordinaryFirstGuardBlocksUndoWhenPrivilegedBackendDisconnected() {
        val rootOp = UndoableFileOp.Rename(
            backend = AccessBackend.ROOT,
            oldPath = "/data/local/tmp/a",
            newPath = "/data/local/tmp/b",
        )
        val res = FileUndoEngine.undo(
            op = rootOp,
            isBackendAvailable = { it == AccessBackend.ORDINARY },
            opsFor = { DefaultPosixOpsAdapter() },
        )
        assertTrue(res is UndoExecutionOutcome.Blocked)
        assertTrue((res as UndoExecutionOutcome.Blocked).reason.contains("Root"))
    }

    @Test
    fun keyboardHandlerResolvesCtrlZAndCtrlYWithFocusAndDialogGuards() {
        assertEquals(
            ExplorerKeyCommand.Undo,
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_Z,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = false,
                isFilterFocused = false,
                isGridView = false,
            ),
        )
        assertEquals(
            ExplorerKeyCommand.Redo,
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_Y,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = false,
                isFilterFocused = false,
                isGridView = false,
            ),
        )
        assertEquals(
            ExplorerKeyCommand.Redo,
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_Z,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = false,
                isFilterFocused = false,
                isGridView = false,
            ),
        )
        // Must NEVER hijack Ctrl+Z while editing address bar, filter box, or inside dialogs (Hex/Text Editor)
        assertNull(
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_Z,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = true,
                isTextEditorDialog = true,
                isEditingAddress = false,
                isFilterFocused = false,
                isGridView = false,
            ),
        )
        assertNull(
            ExplorerKeyboardHandler.resolve(
                keyCode = KeyEvent.KEYCODE_Z,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                hasActiveDialog = false,
                isTextEditorDialog = false,
                isEditingAddress = true,
                isFilterFocused = false,
                isGridView = false,
            ),
        )
    }

    @Test
    fun mockControllerSupportsUndoAndRedoEndToEnd() {
        val controller = ExplorerController(repository = MockVfsRepository())
        val initialEntries = controller.state.focusedTab.entries
        val target = initialEntries.first { !it.isDirectory }
        val origName = target.name
        val newName = "renamed_by_test.txt"

        controller.confirmRename(target.path, newName)
        assertTrue(controller.undoState.value.canUndo)
        assertTrue(controller.state.infoCanQuickUndo)
        assertTrue(controller.state.focusedTab.entries.any { it.name == newName })

        controller.undoLastFileOp()
        assertFalse(controller.undoState.value.canUndo)
        assertTrue(controller.undoState.value.canRedo)
        assertTrue(controller.state.focusedTab.entries.any { it.name == origName })

        controller.redoLastFileOp()
        assertTrue(controller.undoState.value.canUndo)
        assertTrue(controller.state.focusedTab.entries.any { it.name == newName })

        // Create folder -> undo -> redo
        controller.confirmCreateItem("UndoTestFolder", isDirectory = true)
        assertTrue(controller.state.focusedTab.entries.any { it.name == "UndoTestFolder" })
        controller.undoLastFileOp()
        assertFalse(controller.state.focusedTab.entries.any { it.name == "UndoTestFolder" })
        controller.redoLastFileOp()
        assertTrue(controller.state.focusedTab.entries.any { it.name == "UndoTestFolder" })

        // Batch rename -> undo
        val renamedPath = PathFormat.childPath(controller.state.focusedTab.path, newName)
        controller.confirmBatchRename(listOf(renamedPath to "batch_done.txt"))
        assertTrue(controller.state.focusedTab.entries.any { it.name == "batch_done.txt" })
        controller.undoLastFileOp()
        assertTrue(controller.state.focusedTab.entries.any { it.name == newName })
    }
}
