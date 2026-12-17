package io.github.eltancex.ftsfilemanager.viewer

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class V16Step4PdfReaderDeviceTest {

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

    private fun readNodeText(tag: String, child: Boolean = false): String {
        val interaction = if (child) {
            composeRule.onNodeWithTag(tag).onChild()
        } else {
            composeRule.onNodeWithTag(tag)
        }
        val node = interaction.fetchSemanticsNode()
        return node.config[SemanticsProperties.Text].joinToString("") { it.text }
    }

    private fun parseZoomPercent(text: String): Int =
        text.trim().removeSuffix("%").toInt()

    @Test
    fun builtInPdfReaderSupports35PercentZoomCenterAnchorPinchAndTwoPageSpread() {
        val pdfFile = samplePdfFile()
        assumeTrue("Sample PDF missing on device: ${pdfFile.absolutePath}", pdfFile.isFile && pdfFile.canRead())

        launchMainActivityAt("/storage/emulated/0/tmp")

        // 1. Select RTWSM.pdf via checkbox and open built-in PDF viewer
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("entry_check_RTWSM.pdf").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("entry_check_RTWSM.pdf").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Ensure Details Pane button is available (in case previous run persisted Preview Pane)
        if (composeRule.onAllNodesWithTag("details_open_pdf_viewer").fetchSemanticsNodes().isEmpty()) {
            composeRule.onNodeWithTag("preview_open_full_btn").performClick()
        } else {
            composeRule.onNodeWithTag("details_open_pdf_viewer").performScrollTo().performClick()
        }

        composeRule.waitUntil(timeoutMillis = 12_000L) {
            composeRule.onAllNodesWithTag("pdf_page_bitmap_0").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("pdf_viewer_dialog").assertIsDisplayed()
        assertEquals("100%", readNodeText("pdf_zoom_label"))

        val viewportBounds = composeRule.onNodeWithTag("pdf_viewport_surface").getUnclippedBoundsInRoot()
        val viewportCenterX = (viewportBounds.left.value + viewportBounds.right.value) / 2f

        // 2. Zoom out all the way down to 35% and verify page stays centered and button disables at floor
        repeat(6) {
            if (parseZoomPercent(readNodeText("pdf_zoom_label")) > 35) {
                composeRule.onNodeWithTag("pdf_zoom_out_btn").performClick()
                composeRule.waitForIdle()
            }
        }
        assertEquals("35%", readNodeText("pdf_zoom_label"))
        composeRule.onNodeWithTag("pdf_zoom_out_btn").assertIsNotEnabled()

        val shrunkPageBounds = composeRule.onNodeWithTag("pdf_page_0").getUnclippedBoundsInRoot()
        val shrunkPageCenterX = (shrunkPageBounds.left.value + shrunkPageBounds.right.value) / 2f
        assertTrue(
            "35% shrunk page must stay horizontally centered (viewportCenterX=$viewportCenterX, pageCenterX=$shrunkPageCenterX)",
            abs(shrunkPageCenterX - viewportCenterX) < 8f,
        )

        // 3. Reset to 100%, then click Zoom In twice (156%) and verify center-anchored zoom keeps page centered
        composeRule.onNodeWithTag("pdf_zoom_fit_btn").performClick()
        composeRule.waitForIdle()
        assertEquals("100%", readNodeText("pdf_zoom_label"))

        composeRule.onNodeWithTag("pdf_zoom_in_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pdf_zoom_in_btn").performClick()
        composeRule.waitForIdle()
        val zoomedPercent = parseZoomPercent(readNodeText("pdf_zoom_label"))
        assertTrue("Expected zoom around 156%, got $zoomedPercent%", zoomedPercent in 150..162)

        // Wait a beat for horizontalScroll layout settle
        composeRule.waitForIdle()
        val zoomedPageBounds = composeRule.onNodeWithTag("pdf_page_0").getUnclippedBoundsInRoot()
        val zoomedPageCenterX = (zoomedPageBounds.left.value + zoomedPageBounds.right.value) / 2f
        assertTrue(
            "Button zoom must anchor at viewport center without left drift (viewportCenterX=$viewportCenterX, pageCenterX=$zoomedPageCenterX)",
            abs(zoomedPageCenterX - viewportCenterX) < 16f,
        )

        // 4. Perform real two-finger pinch zoom-out on viewport surface
        val zoomBeforePinch = parseZoomPercent(readNodeText("pdf_zoom_label"))
        composeRule.onNodeWithTag("pdf_viewport_surface").performTouchInput {
            val cx = width * 0.55f
            val cy = height * 0.45f
            pinch(
                start0 = Offset(cx - 220f, cy),
                end0 = Offset(cx - 90f, cy),
                start1 = Offset(cx + 220f, cy),
                end1 = Offset(cx + 90f, cy),
                durationMillis = 320L,
            )
        }
        composeRule.waitForIdle()
        val zoomAfterPinch = parseZoomPercent(readNodeText("pdf_zoom_label"))
        assertTrue(
            "Two-finger pinch-in must reduce zoom scale (before=$zoomBeforePinch%, after=$zoomAfterPinch%)",
            zoomAfterPinch < zoomBeforePinch,
        )

        // Reset zoom back to 100% before verifying two-page spread mode
        composeRule.onNodeWithTag("pdf_zoom_fit_btn").performClick()
        composeRule.waitForIdle()

        // 5. Switch to Two-Page Spread mode (default coverPageSolo = ON)
        composeRule.onNodeWithTag("pdf_layout_mode_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pdf_cover_solo_btn").assertIsDisplayed()

        // Page 1 cover sits solo in row 0 -> badge shows "1 / N"
        val coverCounter = readNodeText("pdf_page_counter", child = true)
        assertTrue("Expected solo cover page '1 / ...', got '$coverCounter'", coverCounter.startsWith("1 / "))

        // Click Next Page -> moves to spread row 1 showing pages 2 and 3 side-by-side
        composeRule.onNodeWithTag("pdf_next_page_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 8_000L) {
            composeRule.onAllNodesWithTag("pdf_page_1").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("pdf_page_2").fetchSemanticsNodes().isNotEmpty()
        }
        val spreadCounter = readNodeText("pdf_page_counter", child = true)
        assertTrue("Expected spread range '2-3 / ...', got '$spreadCounter'", spreadCounter.startsWith("2-3 / "))

        val leftPageBounds = composeRule.onNodeWithTag("pdf_page_1").getUnclippedBoundsInRoot()
        val rightPageBounds = composeRule.onNodeWithTag("pdf_page_2").getUnclippedBoundsInRoot()
        assertTrue(
            "Page 3 must render to the right of Page 2 in spread row (p2.right=${leftPageBounds.right}, p3.left=${rightPageBounds.left})",
            rightPageBounds.left.value >= leftPageBounds.right.value - 1f,
        )
        assertTrue(
            "Page 2 and Page 3 must align horizontally in the same row (p2.top=${leftPageBounds.top}, p3.top=${rightPageBounds.top})",
            abs(leftPageBounds.top.value - rightPageBounds.top.value) < 12f,
        )

        // 6. Toggle "封面单独" OFF -> pages pair directly as 1-2, 3-4; jump to page 1 to verify 1-2 side by side
        composeRule.onNodeWithTag("pdf_cover_solo_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pdf_page_input").performTextClearance()
        composeRule.onNodeWithTag("pdf_page_input").performTextInput("1")
        composeRule.onNodeWithTag("pdf_page_jump_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 8_000L) {
            composeRule.onAllNodesWithTag("pdf_page_0").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("pdf_page_1").fetchSemanticsNodes().isNotEmpty()
        }
        val directCounter = readNodeText("pdf_page_counter", child = true)
        assertTrue("Expected direct pair '1-2 / ...', got '$directCounter'", directCounter.startsWith("1-2 / "))

        val p0Bounds = composeRule.onNodeWithTag("pdf_page_0").getUnclippedBoundsInRoot()
        val p1Bounds = composeRule.onNodeWithTag("pdf_page_1").getUnclippedBoundsInRoot()
        assertTrue(
            "Page 2 must sit to the right of Page 1 when coverSolo is OFF",
            p1Bounds.left.value >= p0Bounds.right.value - 1f,
        )

        // 7. Toggle back to single page and close cleanly
        composeRule.onNodeWithTag("pdf_layout_mode_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pdf_viewer_close_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pdf_viewer_dialog").assertDoesNotExist()
    }
}
