package io.github.eltancex.ftsfilemanager.viewer

import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V15Step3PdfViewerDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null

    private fun samplePdfFile(): File = File("/storage/emulated/0/tmp/RTWSM.pdf")

    private fun launchMainActivityAt(initialPath: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>()
                .forEach { it.finish() }
        }
        SystemClock.sleep(150)

        val component = "${instrumentation.targetContext.packageName}/${MainActivity::class.java.name}"
        val userId = Process.myUid() / 100_000
        val out = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(
                "am start -W --user $userId --activity-clear-task --es ${MainActivity.EXTRA_INITIAL_PATH} $initialPath -n $component",
            ),
        ).bufferedReader().use { it.readText() }
        check(out.lineSequence().any { it.trim() == "Status: ok" }) { "Launch failed: $out" }

        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var found: MainActivity? = null
            instrumentation.runOnMainSync {
                val candidate = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .firstOrNull { !it.isFinishing && it.hasWindowFocus() }
                if (candidate != null) {
                    candidate.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    found = candidate
                }
            }
            if (found != null) {
                launchedActivity = found
                composeRule.waitForIdle()
                return
            }
            SystemClock.sleep(40)
        }
        error("MainActivity did not acquire foreground focus within timeout")
    }

    @After
    fun tearDown() {
        val act = launchedActivity ?: return
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            if (!act.isFinishing) act.finish()
        }
        launchedActivity = null
    }

    private fun hasNonWhitePixel(bitmap: android.graphics.Bitmap): Boolean {
        val stepX = (bitmap.width / 24).coerceAtLeast(1)
        val stepY = (bitmap.height / 24).coerceAtLeast(1)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                if (bitmap.getPixel(x, y) != Color.WHITE) return true
                x += stepX
            }
            y += stepY
        }
        return false
    }

    @Test
    fun realSampleRtwsmPdfSessionRendersPagesZoomAndThumbnailsCleanly() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pdfFile = samplePdfFile()
        assumeTrue("Sample PDF missing on device: ${pdfFile.absolutePath}", pdfFile.isFile && pdfFile.canRead())

        // 1. Metadata & page-1 thumbnail for Details Pane
        val meta = PdfDocumentSession.probeQuickMetadata(ctx, pdfFile.absolutePath, AccessBackend.ORDINARY)
        assertNotNull("probeQuickMetadata returned null for RTWSM.pdf", meta)
        assertTrue("Expected RTWSM.pdf to have >= 1 page, got ${meta!!.pageCount}", meta.pageCount >= 1)
        assertTrue("Expected positive page width", meta.firstPageWidthPt > 0)
        assertTrue("Expected positive page height", meta.firstPageHeightPt > 0)

        val thumb = PdfDocumentSession.renderFirstPageThumbnail(ctx, pdfFile.absolutePath, AccessBackend.ORDINARY, 384)
        assertNotNull("renderFirstPageThumbnail returned null for RTWSM.pdf", thumb)
        assertTrue("Thumbnail should fit within 384px max side", maxOf(thumb!!.width, thumb.height) <= 384)
        assertTrue("Thumbnail should contain rendered PDF content (non-blank)", hasNonWhitePixel(thumb))
        thumb.recycle()

        // 2. Full PdfDocumentSession open, base render, hi-res zoom render, and cache hit
        val outcome = PdfDocumentSession.open(ctx, pdfFile.absolutePath, AccessBackend.ORDINARY)
        assertTrue("Expected Success opening RTWSM.pdf, got $outcome", outcome is PdfOpenOutcome.Success)
        val session = (outcome as PdfOpenOutcome.Success).session
        try {
            assertEquals(meta.pageCount, session.pageCount)

            val page0Base = session.renderPage(0, viewportWidthPx = 900, zoomScale = 1.0f)
            assertNotNull("Page 0 failed to render", page0Base)
            assertTrue("Page 0 bitmap must contain non-white pixels", hasNonWhitePixel(page0Base!!.asAndroidBitmap()))

            val page0Cached = session.getExactCachedPage(0, viewportWidthPx = 900, zoomScale = 1.0f)
            assertNotNull("Expected LRU cache hit for page 0", page0Cached)

            val page0HiRes = session.renderPage(0, viewportWidthPx = 900, zoomScale = 2.5f)
            assertNotNull("Page 0 hi-res zoom failed to render", page0HiRes)
            assertTrue(
                "Hi-res bitmap must be larger than base render",
                page0HiRes!!.width > page0Base.width || page0HiRes.height > page0Base.height,
            )
            assertTrue(
                "Hi-res bitmap must not exceed MAX_RENDER_SIDE_PX",
                maxOf(page0HiRes.width, page0HiRes.height) <= PdfViewerMath.MAX_RENDER_SIDE_PX,
            )

            val lastIdx = session.pageCount - 1
            val lastPage = session.renderPage(lastIdx, viewportWidthPx = 900, zoomScale = 1.0f)
            assertNotNull("Last page ($lastIdx) failed to render", lastPage)
        } finally {
            session.close()
        }
    }

    @Test
    fun endToEndExplorerShowsPdfDetailsPreviewAndBuiltInViewerForRtwsmPdf() {
        val pdfFile = samplePdfFile()
        assumeTrue("Sample PDF missing on device: ${pdfFile.absolutePath}", pdfFile.isFile && pdfFile.canRead())

        launchMainActivityAt("/storage/emulated/0/tmp")

        // 1. Wait for RTWSM.pdf row to appear and select it via checkbox
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("entry_check_RTWSM.pdf").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("entry_check_RTWSM.pdf").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 2. Verify right-hand Details Pane renders PDF page-1 thumbnail + PDF page count info + primary action
        composeRule.waitUntil(timeoutMillis = 12_000L) {
            composeRule.onAllNodesWithTag("details_pdf_preview_thumbnail").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("details_pdf_info").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("details_pdf_preview_thumbnail").assertIsDisplayed()
        composeRule.onNodeWithTag("details_pdf_info").performScrollTo().assertIsDisplayed()

        // 3. Click "内置阅读" to launch FluentPdfViewerDialog
        composeRule.onNodeWithTag("details_open_pdf_viewer").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 12_000L) {
            composeRule.onAllNodesWithTag("pdf_page_counter").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("pdf_page_bitmap_0").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("pdf_viewer_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("pdf_page_counter").assertIsDisplayed()
        composeRule.onNodeWithTag("pdf_page_bitmap_0").assertIsDisplayed()

        // 4. Test zoom in -> fit width, night mode toggle, and page jump
        composeRule.onNodeWithTag("pdf_zoom_in_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pdf_zoom_fit_btn").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pdf_night_mode_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pdf_night_mode_btn").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pdf_page_input").performTextClearance()
        composeRule.onNodeWithTag("pdf_page_input").performTextInput("2")
        composeRule.onNodeWithTag("pdf_page_jump_btn").performClick()
        composeRule.waitForIdle()

        // 5. Close viewer cleanly
        composeRule.onNodeWithTag("pdf_viewer_close_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pdf_viewer_dialog").assertDoesNotExist()
    }
}
