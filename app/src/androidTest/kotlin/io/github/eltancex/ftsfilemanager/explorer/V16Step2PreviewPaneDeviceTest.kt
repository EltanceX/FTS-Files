package io.github.eltancex.ftsfilemanager.explorer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.PaneLayoutBounds
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class V16Step2PreviewPaneDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null
    private var tempProbeDir: File? = null
    private var savedPreviewWidthDp: Float? = null
    private var savedDetailsWidthDp: Float? = null

    private fun launchActivity(initialPath: String): MainActivity {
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
                return found
            }
            SystemClock.sleep(40)
        }
        error("MainActivity did not acquire foreground focus within timeout")
    }

    private fun createSampleMultiPagePdf(target: File, pageCount: Int = 5) {
        val doc = PdfDocument()
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 36f
            }
            val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 103, 192)
                style = Paint.Style.FILL
            }
            for (idx in 0 until pageCount) {
                val info = PdfDocument.PageInfo.Builder(595, 842, idx + 1).create()
                val page = doc.startPage(info)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                canvas.drawRect(40f, 40f, 555f, 110f, accentPaint)
                canvas.drawText("FTS Preview Probe Page ${idx + 1} / $pageCount", 60f, 180f, paint)
                doc.finishPage(page)
            }
            FileOutputStream(target).use { out -> doc.writeTo(out) }
        } finally {
            doc.close()
        }
    }

    private fun createSamplePng(target: File) {
        val bmp = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(bmp)
            c.drawColor(Color.rgb(24, 118, 210))
            val p = Paint().apply { color = Color.WHITE }
            c.drawCircle(160f, 100f, 52f, p)
            FileOutputStream(target).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bmp.recycle()
        }
    }

    @After
    fun tearDown() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = AppSettingsRepository.getShared(ctx)
        if (savedPreviewWidthDp != null || savedDetailsWidthDp != null) {
            repo.update { cur ->
                cur.copy(
                    previewPaneWidthDp = savedPreviewWidthDp ?: PaneLayoutBounds.DEFAULT_PREVIEW_PANE_DP,
                    detailsPaneWidthDp = savedDetailsWidthDp ?: PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP,
                )
            }
        }
        repo.clearSession()
        launchedActivity?.let { act ->
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                if (!act.isFinishing) act.finish()
            }
        }
        tempProbeDir?.deleteRecursively()
    }

    @Test
    fun viewMenuMutuallySwitchesPanesAndMultiPagePdfLivePreview() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = AppSettingsRepository.getShared(ctx)
        savedPreviewWidthDp = repo.current.previewPaneWidthDp
        savedDetailsWidthDp = repo.current.detailsPaneWidthDp
        repo.clearSession()
        repo.update {
            it.copy(
                previewPaneWidthDp = PaneLayoutBounds.DEFAULT_PREVIEW_PANE_DP,
                detailsPaneWidthDp = PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP,
            )
        }

        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val probeDir = File(downloads, "fts_v16_step2_probe_${System.currentTimeMillis()}").apply { mkdirs() }
        tempProbeDir = probeDir

        createSampleMultiPagePdf(File(probeDir, "01_multipage_probe.pdf"), pageCount = 5)
        File(probeDir, "02_readme_probe.txt").writeText("FTS Preview Pane Text Line 1\nLine 2: Kotlin + Compose")
        createSamplePng(File(probeDir, "03_sample_image.png"))

        launchActivity(initialPath = probeDir.absolutePath)

        // Wait for files to load
        composeRule.waitUntil(timeoutMillis = 8_000L) {
            composeRule.onAllNodesWithTag("entry_row_01_multipage_probe.pdf")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Initially Details Pane is active
        composeRule.onNodeWithTag("details_pane").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("preview_pane").fetchSemanticsNodes().isEmpty())

        // Open View dropdown -> select "预览窗格" (mutually exclusive switch)
        composeRule.onNodeWithTag("cmd_view").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("预览窗格").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("preview_pane").assertIsDisplayed()
        assertTrue(
            "Details pane must be hidden when Preview pane is active",
            composeRule.onAllNodesWithTag("details_pane").fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onNodeWithTag("cmd_details_pane").assertTextContains("预览")
        composeRule.onNodeWithTag("preview_empty_state").assertIsDisplayed()

        // Select 5-page PDF via checkbox (deterministic in both Touch and Desktop modes) -> live multi-page preview loads
        composeRule.onNodeWithTag("entry_check_01_multipage_probe.pdf").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("preview_pdf_page_bitmap_0").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("preview_pdf_page_counter").onChild().assertTextContains("1 / 5")

        // Scroll down inside right-side Preview Pane PDF list -> advances page counter
        repeat(3) {
            composeRule.onNodeWithTag("preview_pdf_page_list").performTouchInput {
                swipeUp(startY = bottom * 0.85f, endY = top + (bottom - top) * 0.12f, durationMillis = 180L)
            }
            composeRule.waitForIdle()
        }
        val counterTextAfter = composeRule.onNodeWithTag("preview_pdf_page_counter")
            .onChild()
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Text)
            ?.joinToString("") { it.text }
            .orEmpty()
        assertTrue(
            "PDF preview should advance past page 1 after swipeUp! counterTextAfter=$counterTextAfter",
            counterTextAfter.endsWith("/ 5") && counterTextAfter != "1 / 5",
        )

        // Zoom in inside Preview Pane
        composeRule.onNodeWithTag("preview_pdf_zoom_in").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("preview_pdf_zoom_label").assertTextContains("120%")

        // Check text file while PDF is checked -> multi-selection state shown cleanly
        composeRule.onNodeWithTag("entry_check_02_readme_probe.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("preview_multi_state").fetchSemanticsNodes().isNotEmpty()
        }

        // Uncheck PDF -> only text file selected -> PDF closes cleanly, text preview renders
        composeRule.onNodeWithTag("entry_check_01_multipage_probe.pdf").performClick()
        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithTag("preview_text_content").fetchSemanticsNodes().isNotEmpty()
        }

        // Switch selection to PNG image -> uncheck text file, check PNG -> image preview renders
        composeRule.onNodeWithTag("entry_check_02_readme_probe.txt").performClick()
        composeRule.onNodeWithTag("entry_check_03_sample_image.png").performClick()
        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithTag("preview_image_bitmap").fetchSemanticsNodes().isNotEmpty()
        }

        // Resize Preview Pane independently via splitter and verify previewPaneWidthDp updates while detailsPaneWidthDp stays untouched
        val initialPreviewW = composeRule.onNodeWithTag("preview_pane").getUnclippedBoundsInRoot().width.value
        composeRule.onNodeWithTag("right_sidebar_resize_handle").performTouchInput {
            swipeLeft(startX = centerX, endX = centerX - 240f, durationMillis = 280L)
        }
        composeRule.waitForIdle()
        val resizedPreviewW = composeRule.onNodeWithTag("preview_pane").getUnclippedBoundsInRoot().width.value
        assertTrue(
            "Preview pane width should widen after dragging splitter left: $initialPreviewW -> $resizedPreviewW",
            resizedPreviewW > initialPreviewW + 40f,
        )
        assertTrue(
            "detailsPaneWidthDp must remain untouched when resizing preview pane",
            kotlin.math.abs(repo.current.detailsPaneWidthDp - PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP) < 1f,
        )

        // Click quick-switch button inside Preview Pane -> switches back to Details Pane
        composeRule.onNodeWithTag("preview_switch_to_details_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("details_pane").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("preview_pane").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun realRtwsmPdfLivePreviewAndFullScreenHandoffOnTablet() {
        val rtwsm = File("/storage/emulated/0/tmp/RTWSM.pdf")
        if (!rtwsm.isFile || !rtwsm.canRead()) {
            // Skip gracefully on devices without the real RTWSM.pdf sample
            return
        }
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = AppSettingsRepository.getShared(ctx)
        savedPreviewWidthDp = repo.current.previewPaneWidthDp
        savedDetailsWidthDp = repo.current.detailsPaneWidthDp
        repo.clearSession()

        launchActivity(initialPath = "/storage/emulated/0/tmp")

        composeRule.waitUntil(timeoutMillis = 8_000L) {
            composeRule.onAllNodesWithTag("entry_row_RTWSM.pdf").fetchSemanticsNodes().isNotEmpty()
        }

        // Switch to Preview Pane
        composeRule.onNodeWithTag("cmd_view").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("预览窗格").performClick()
        composeRule.waitForIdle()

        // Select real 13MB RTWSM.pdf via checkbox
        composeRule.onNodeWithTag("entry_check_RTWSM.pdf").performClick()
        composeRule.waitUntil(timeoutMillis = 12_000L) {
            composeRule.onAllNodesWithTag("preview_pdf_page_bitmap_0").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("preview_pdf_page_counter").assertIsDisplayed()

        // Scroll down multiple pages
        repeat(3) {
            composeRule.onNodeWithTag("preview_pdf_page_list").performTouchInput {
                swipeUp(startY = bottom * 0.85f, endY = top + (bottom - top) * 0.12f, durationMillis = 180L)
            }
            composeRule.waitForIdle()
        }

        // Handoff to full-screen PDF viewer from Preview Pane
        composeRule.onNodeWithTag("preview_open_pdf_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("pdf_viewer_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("pdf_viewer_close_btn").performClick()
        composeRule.waitForIdle()
    }
}
