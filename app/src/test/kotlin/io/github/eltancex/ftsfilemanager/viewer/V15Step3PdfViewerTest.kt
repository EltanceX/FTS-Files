package io.github.eltancex.ftsfilemanager.viewer

import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class V15Step3PdfViewerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun samplePdfEntry(
        path: String = "/storage/emulated/0/tmp/RTWSM.pdf",
        name: String = "RTWSM.pdf",
        sizeBytes: Long = 13L * 1024L * 1024L,
    ): FsEntry = FsEntry(
        path = path,
        name = name,
        kind = FsEntryKind.FILE,
        sizeBytes = sizeBytes,
        modifiedLabel = "2026-12-16 12:00",
        modifiedEpochMs = 1_700_000_000_000L,
        typeLabel = "PDF 文档",
        posixMode = "-rw-r--r--",
        owner = "10258:10258",
        selinuxContext = "u:object_r:media_rw_data_file:s0",
    )

    @Test
    fun renderDimensionsPreserveAspectAndCapLongestSide() {
        // Standard A4 portrait at 1x on a 1000px viewport
        val (w1, h1) = PdfViewerMath.computeRenderDimensions(
            pageWidthPt = 595,
            pageHeightPt = 842,
            viewportWidthPx = 1000,
            zoomScale = 1.0f,
        )
        assertEquals(1000, w1)
        assertEquals(1415, h1)

        // Zooming 4x on a tall page must clamp the longest side to MAX_RENDER_SIDE_PX (2800)
        val (w4, h4) = PdfViewerMath.computeRenderDimensions(
            pageWidthPt = 595,
            pageHeightPt = 842,
            viewportWidthPx = 1000,
            zoomScale = 4.0f,
        )
        assertEquals(PdfViewerMath.MAX_RENDER_SIDE_PX, h4)
        assertTrue("Width must scale down proportionally: $w4", w4 in 1975..1982)

        // Landscape wide poster must cap width to MAX_RENDER_SIDE_PX
        val (wL, hL) = PdfViewerMath.computeRenderDimensions(
            pageWidthPt = 1684,
            pageHeightPt = 842,
            viewportWidthPx = 1200,
            zoomScale = 3.0f,
        )
        assertEquals(PdfViewerMath.MAX_RENDER_SIDE_PX, wL)
        assertEquals(PdfViewerMath.MAX_RENDER_SIDE_PX / 2, hL)
    }

    @Test
    fun zoomQuantizationAndPageJumpParsingHandleEdgeCases() {
        assertEquals(PdfViewerMath.MIN_ZOOM, PdfViewerMath.quantizeZoomBucket(0.15f), 0.001f)
        assertEquals(0.5f, PdfViewerMath.quantizeZoomBucket(0.5f), 0.001f)
        assertEquals(1.25f, PdfViewerMath.quantizeZoomBucket(1.23f), 0.001f)
        assertEquals(2.5f, PdfViewerMath.quantizeZoomBucket(2.48f), 0.001f)
        assertEquals(4.0f, PdfViewerMath.quantizeZoomBucket(6.0f), 0.001f)

        assertNull(PdfViewerMath.parseJumpPageInput("", 20))
        assertNull(PdfViewerMath.parseJumpPageInput("abc", 20))
        assertNull(PdfViewerMath.parseJumpPageInput("0", 20))
        assertNull(PdfViewerMath.parseJumpPageInput("-3", 20))
        assertEquals(0, PdfViewerMath.parseJumpPageInput("1", 20))
        assertEquals(9, PdfViewerMath.parseJumpPageInput(" 10 ", 20))
        assertEquals(19, PdfViewerMath.parseJumpPageInput("999", 20))

        assertTrue(PdfViewerMath.formatPageSizeSummary(595, 842).contains("A4 竖版"))
        assertTrue(PdfViewerMath.formatPageSizeSummary(842, 595).contains("A4 横版"))
        assertEquals("共 8 页 · Letter 竖版", PdfViewerMath.formatCompactPageBadge(8, 612, 792))
        assertEquals("共 12 页 · A4 竖版", PdfViewerMath.formatCompactPageBadge(12, 595, 842))
    }

    @Test
    fun routerRoutesPdfAccordingToSettingsAndPrivilegedSecurityInvariant() {
        val pdf = samplePdfEntry()
        assertTrue(BuiltInFileRouter.isPdfFileName("RTWSM.pdf"))
        assertTrue(BuiltInFileRouter.isPdfFileName("Spec.PDF"))
        assertFalse(BuiltInFileRouter.isPdfFileName("readme.txt"))
        assertEquals(FileIconCategory.PDF, pdf.iconCategory)
        assertTrue(pdf.supportsThumbnail)

        // Default: built-in PDF viewer enabled -> opens internally on Ordinary & SMB
        val defaultSettings = AppSettings()
        assertEquals(
            FileOpenAction.PDF_VIEWER,
            BuiltInFileRouter.resolveDefaultOpen(pdf, AccessBackend.ORDINARY, defaultSettings).action,
        )
        assertEquals(
            FileOpenAction.PDF_VIEWER,
            BuiltInFileRouter.resolveDefaultOpen(pdf, AccessBackend.SMB, defaultSettings).action,
        )

        // When user disables built-in PDF viewer: Ordinary falls back to EXTERNAL,
        // but Root/Shizuku MUST stay internal (never leak privileged files to external apps).
        val disabledSettings = AppSettings(openPdfWithBuiltInViewer = false)
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(pdf, AccessBackend.ORDINARY, disabledSettings).action,
        )
        val rootDecision = BuiltInFileRouter.resolveDefaultOpen(pdf, AccessBackend.ROOT, disabledSettings)
        assertEquals(FileOpenAction.PDF_VIEWER, rootDecision.action)
        assertTrue(rootDecision.notice?.contains("内置 PDF") == true)

        // External saved rule on Root must also fall back safely to built-in PDF viewer
        val externalRuleSettings = AppSettings(
            defaultOpenRules = mapOf(
                "pdf" to DefaultOpenTarget.ExternalApp("com.example.reader", "ReaderAct", "Reader"),
            ),
        )
        assertEquals(
            FileOpenAction.EXTERNAL_COMPONENT,
            BuiltInFileRouter.resolveDefaultOpen(pdf, AccessBackend.ORDINARY, externalRuleSettings).action,
        )
        assertEquals(
            FileOpenAction.PDF_VIEWER,
            BuiltInFileRouter.resolveDefaultOpen(pdf, AccessBackend.ROOT, externalRuleSettings).action,
        )

        // Explicit saved built-in PDF rule overrides disabled global switch
        val builtInRuleSettings = AppSettings(
            openPdfWithBuiltInViewer = false,
            defaultOpenRules = mapOf("pdf" to DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.PDF_VIEWER)),
        )
        assertEquals(
            FileOpenAction.PDF_VIEWER,
            BuiltInFileRouter.resolveDefaultOpen(pdf, AccessBackend.ORDINARY, builtInRuleSettings).action,
        )
    }

    @Test
    fun settingsRepositoryPersistsPdfToggleAndBuiltInRule() {
        val dir = tempFolder.newFolder("pdf_settings_repo")
        val repo1 = AppSettingsRepository(dir)
        assertTrue(repo1.current.openPdfWithBuiltInViewer)

        repo1.update {
            it.copy(
                openPdfWithBuiltInViewer = false,
                defaultOpenRules = mapOf("pdf" to DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.PDF_VIEWER)),
            )
        }

        val repo2 = AppSettingsRepository(dir)
        assertFalse(repo2.current.openPdfWithBuiltInViewer)
        assertEquals(
            DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.PDF_VIEWER),
            repo2.current.defaultOpenRules["pdf"],
        )
    }
}
