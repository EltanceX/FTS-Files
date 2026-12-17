package io.github.eltancex.ftsfilemanager.ui.explorer

import android.view.KeyEvent
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.ExplorerSessionSnapshot
import io.github.eltancex.ftsfilemanager.settings.SavedTabSnapshot
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.RightPaneMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class V16Step2PreviewPaneTest {

    private fun fakeEntry(
        name: String,
        kind: FsEntryKind = FsEntryKind.FILE,
        sizeBytes: Long? = 1024L,
    ): FsEntry = FsEntry(
        path = "/storage/emulated/0/$name",
        name = name,
        kind = kind,
        sizeBytes = sizeBytes,
        modifiedLabel = "2026-12-17 12:00",
        modifiedEpochMs = 1_797_488_000_000L,
        typeLabel = if (kind == FsEntryKind.DIRECTORY) "文件夹" else "文件",
        posixMode = "rw-r--r--",
        owner = "1000:1000",
        selinuxContext = "u:object_r:fuse:s0",
    )

    @Test
    fun rightPaneMode_mutuallyExclusiveTransitionsAndToggleRightPane() {
        val controller = ExplorerController(repository = MockVfsRepository())

        assertEquals(RightPaneMode.DETAILS, controller.state.rightPaneMode)
        assertEquals(RightPaneMode.DETAILS, controller.state.lastActiveRightPaneMode)
        assertTrue(controller.state.showDetailsPane)
        assertFalse(controller.state.showPreviewPane)
        assertTrue(controller.state.hasRightPane)

        // Mutually exclusive switch from DETAILS -> PREVIEW
        controller.togglePreviewPane()
        assertEquals(RightPaneMode.PREVIEW, controller.state.rightPaneMode)
        assertEquals(RightPaneMode.PREVIEW, controller.state.lastActiveRightPaneMode)
        assertFalse(controller.state.showDetailsPane)
        assertTrue(controller.state.showPreviewPane)

        // Toggling PREVIEW again collapses to NONE while remembering PREVIEW as last active
        controller.togglePreviewPane()
        assertEquals(RightPaneMode.NONE, controller.state.rightPaneMode)
        assertEquals(RightPaneMode.PREVIEW, controller.state.lastActiveRightPaneMode)
        assertFalse(controller.state.hasRightPane)

        // toggleRightPane() (Space / command bar button) restores PREVIEW
        controller.toggleRightPane()
        assertEquals(RightPaneMode.PREVIEW, controller.state.rightPaneMode)

        // Mutually exclusive switch from PREVIEW -> DETAILS
        controller.toggleDetailsPane()
        assertEquals(RightPaneMode.DETAILS, controller.state.rightPaneMode)
        assertEquals(RightPaneMode.DETAILS, controller.state.lastActiveRightPaneMode)
        assertTrue(controller.state.showDetailsPane)
        assertFalse(controller.state.showPreviewPane)

        // Collapsing via toggleRightPane() remembers DETAILS and restores DETAILS
        controller.toggleRightPane()
        assertEquals(RightPaneMode.NONE, controller.state.rightPaneMode)
        assertEquals(RightPaneMode.DETAILS, controller.state.lastActiveRightPaneMode)
        controller.toggleRightPane()
        assertEquals(RightPaneMode.DETAILS, controller.state.rightPaneMode)
    }

    @Test
    fun keyboardHandler_resolvesWin11PreviewAndDetailsShortcuts() {
        val altP = ExplorerKeyboardHandler.resolve(
            keyCode = KeyEvent.KEYCODE_P,
            isCtrlPressed = false,
            isShiftPressed = false,
            isAltPressed = true,
            hasActiveDialog = false,
            isTextEditorDialog = false,
            isEditingAddress = false,
            isFilterFocused = false,
            isGridView = false,
        )
        assertEquals(ExplorerKeyCommand.TogglePreviewPane, altP)

        val altShiftP = ExplorerKeyboardHandler.resolve(
            keyCode = KeyEvent.KEYCODE_P,
            isCtrlPressed = false,
            isShiftPressed = true,
            isAltPressed = true,
            hasActiveDialog = false,
            isTextEditorDialog = false,
            isEditingAddress = false,
            isFilterFocused = false,
            isGridView = false,
        )
        assertEquals(ExplorerKeyCommand.ToggleDetailsPane, altShiftP)

        val space = ExplorerKeyboardHandler.resolve(
            keyCode = KeyEvent.KEYCODE_SPACE,
            isCtrlPressed = false,
            isShiftPressed = false,
            isAltPressed = false,
            hasActiveDialog = false,
            isTextEditorDialog = false,
            isEditingAddress = false,
            isFilterFocused = false,
            isGridView = false,
        )
        assertEquals(ExplorerKeyCommand.ToggleRightPane, space)

        // Must not fire when filter box or address bar is focused
        val altPWhileEditing = ExplorerKeyboardHandler.resolve(
            keyCode = KeyEvent.KEYCODE_P,
            isCtrlPressed = false,
            isShiftPressed = false,
            isAltPressed = true,
            hasActiveDialog = false,
            isTextEditorDialog = false,
            isEditingAddress = true,
            isFilterFocused = false,
            isGridView = false,
        )
        assertNull(altPWhileEditing)
    }

    @Test
    fun sessionSnapshot_persistsAndRestoresRightPaneMode() {
        val tmpDir = Files.createTempDirectory("fts_v16_step2_session").toFile()
        try {
            val repo1 = AppSettingsRepository(tmpDir)
            repo1.saveSession(
                ExplorerSessionSnapshot(
                    primaryTabs = listOf(SavedTabSnapshot(path = "/storage/emulated/0", title = "内部存储")),
                    rightPaneMode = RightPaneMode.PREVIEW,
                ),
            )
            val repo2 = AppSettingsRepository(tmpDir)
            val restored = repo2.loadSession()
            assertEquals(RightPaneMode.PREVIEW, restored?.rightPaneMode)

            val controller = ExplorerController(
                repository = MockVfsRepository(),
                initialSession = restored,
            )
            assertEquals(RightPaneMode.PREVIEW, controller.state.rightPaneMode)
            assertEquals(RightPaneMode.PREVIEW, controller.state.lastActiveRightPaneMode)

            val exported = controller.exportSessionSnapshot()
            assertEquals(RightPaneMode.PREVIEW, exported.rightPaneMode)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun previewPaneLogic_classifiesAllSelectionTypesCorrectly() {
        assertEquals(PreviewContentKind.EMPTY, PreviewPaneLogic.classifySelection(emptyList()))
        assertEquals(
            PreviewContentKind.MULTI_SELECTION,
            PreviewPaneLogic.classifySelection(listOf(fakeEntry("a.pdf"), fakeEntry("b.pdf"))),
        )
        assertEquals(
            PreviewContentKind.DIRECTORY,
            PreviewPaneLogic.classifySelection(listOf(fakeEntry("docs", kind = FsEntryKind.DIRECTORY, sizeBytes = null))),
        )
        assertEquals(PreviewContentKind.PDF, PreviewPaneLogic.classifySelection(listOf(fakeEntry("RTWSM.PDF"))))
        assertEquals(PreviewContentKind.IMAGE, PreviewPaneLogic.classifySelection(listOf(fakeEntry("shot.png"))))
        assertEquals(PreviewContentKind.IMAGE, PreviewPaneLogic.classifySelection(listOf(fakeEntry("photo.JPG"))))
        assertEquals(PreviewContentKind.TEXT, PreviewPaneLogic.classifySelection(listOf(fakeEntry("Main.kt"))))
        assertEquals(PreviewContentKind.TEXT, PreviewPaneLogic.classifySelection(listOf(fakeEntry("README", sizeBytes = 4096L))))
        assertEquals(PreviewContentKind.VIDEO, PreviewPaneLogic.classifySelection(listOf(fakeEntry("clip.mp4"))))
        assertEquals(PreviewContentKind.AUDIO, PreviewPaneLogic.classifySelection(listOf(fakeEntry("song.flac"))))
        assertEquals(PreviewContentKind.UNSUPPORTED, PreviewPaneLogic.classifySelection(listOf(fakeEntry("archive.7z"))))
        assertEquals(PreviewContentKind.UNSUPPORTED, PreviewPaneLogic.classifySelection(listOf(fakeEntry("firmware.bin"))))
    }

    @Test
    fun previewPaneLogic_decodesBoundedTextAndDetectsBinaryAndTruncation() {
        val bomText = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "line1\r\nline2\rline3".toByteArray(StandardCharsets.UTF_8)
        val decoded = PreviewPaneLogic.decodeBoundedTextBytes(bomText, totalFileBytes = bomText.size.toLong())
        assertFalse(decoded.isBinary)
        assertFalse(decoded.isTruncated)
        assertEquals("line1\nline2\nline3", decoded.text)

        val truncated = PreviewPaneLogic.decodeBoundedTextBytes(
            bytes = "hello".toByteArray(StandardCharsets.UTF_8),
            totalFileBytes = 100_000L,
        )
        assertTrue(truncated.isTruncated)

        val binary = PreviewPaneLogic.decodeBoundedTextBytes(
            bytes = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 0x00, 0x01),
            totalFileBytes = 6L,
        )
        assertTrue(binary.isBinary)

        assertEquals(PreviewPaneLogic.MIN_PREVIEW_PDF_ZOOM, PreviewPaneLogic.clampPreviewPdfZoom(0.10f), 0.001f)
        assertEquals(PreviewPaneLogic.MAX_PREVIEW_PDF_ZOOM, PreviewPaneLogic.clampPreviewPdfZoom(5.0f), 0.001f)
        assertEquals(384, PreviewPaneLogic.quantizeRenderWidthPx(380))
        assertEquals(224, PreviewPaneLogic.quantizeRenderWidthPx(100))
    }
}
