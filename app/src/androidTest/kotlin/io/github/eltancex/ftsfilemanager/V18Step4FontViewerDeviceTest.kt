package io.github.eltancex.ftsfilemanager

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.open.BuiltInTargetCompatibility
import io.github.eltancex.ftsfilemanager.open.DetectedContentKind
import io.github.eltancex.ftsfilemanager.open.FileContentInspector
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.viewer.FontContainerFormat
import io.github.eltancex.ftsfilemanager.viewer.FontLoadOutcome
import io.github.eltancex.ftsfilemanager.viewer.FontScriptCoverage
import io.github.eltancex.ftsfilemanager.viewer.FontSessionLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V18Step4FontViewerDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun launchMainActivity(initialPath: String): MainActivity {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>()
                .forEach { it.finish() }
        }
        SystemClock.sleep(150)

        val pkg = instrumentation.targetContext.packageName
        val component = "$pkg/${MainActivity::class.java.name}"
        val userId = Process.myUid() / 100_000
        val out = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(
                "am start -W --user $userId --activity-clear-task --es ${MainActivity.EXTRA_INITIAL_PATH} $initialPath -n $component",
            ),
        ).bufferedReader().use { it.readText() }
        check(out.lineSequence().any { it.trim() == "Status: ok" }) { "Launch failed: $out" }

        var launched: MainActivity? = null
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline && launched == null) {
            instrumentation.runOnMainSync {
                val candidate = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .firstOrNull { !it.isFinishing && it.hasWindowFocus() }
                if (candidate != null) {
                    candidate.setTurnScreenOn(true)
                    candidate.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    launched = candidate
                }
            }
            if (launched == null) SystemClock.sleep(40)
        }
        return requireNotNull(launched) { "MainActivity did not acquire focus" }
    }

    @Test
    fun decodesAndRendersAllRealTabletFontsIncludingWoff2OtfTtcAndCjkTtf() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sampleDir = File("/storage/emulated/0/tmp/Fonts")
        val fontFiles = sampleDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
        assertTrue("Expected real font samples in /storage/emulated/0/tmp/Fonts", fontFiles.isNotEmpty())

        val ops = DefaultPosixOpsAdapter()
        var testedWoff2 = false
        var testedOtf = false
        var testedTtc = false
        var testedCjkTtf = false

        for (file in fontFiles) {
            val probe = FileContentInspector.inspectFile(file.absolutePath, ops, file.name)
            assertEquals("Expected FONT magic for ${file.name}", DetectedContentKind.FONT, probe.kind)
            assertEquals(BuiltInOpenTarget.FONT_VIEWER, probe.recommendedTargets.first())
            assertEquals(
                BuiltInTargetCompatibility.Supported,
                FileContentInspector.checkTargetCompatibility(BuiltInOpenTarget.FONT_VIEWER, probe),
            )

            val outcome = FontSessionLoader.load(context, file.absolutePath, file.name, ops)
            assertTrue(
                "FontSessionLoader failed for ${file.name}: ${(outcome as? FontLoadOutcome.Failed)?.message}",
                outcome is FontLoadOutcome.Ready,
            )
            val session = (outcome as FontLoadOutcome.Ready).session
            try {
                val info = session.inspectResult
                assertTrue("Expected at least 1 face in ${file.name}", info.faces.isNotEmpty())
                for (face in info.faces) {
                    val composeFamily = session.fontFamilyForFace(face.faceIndex)
                    assertNotNull(composeFamily)
                    assertTrue(face.displayTitle.isNotBlank())
                }

                when (info.containerFormat) {
                    FontContainerFormat.WOFF2 -> {
                        testedWoff2 = true
                        assertTrue("WOFF2 must be marked transcoded", info.isWoffTranscoded)
                    }
                    FontContainerFormat.OTF -> testedOtf = true
                    FontContainerFormat.TTC, FontContainerFormat.OTC -> {
                        testedTtc = true
                        assertTrue("TTC ${file.name} should expose >=2 faces", info.faces.size >= 2)
                    }
                    FontContainerFormat.TTF -> {
                        if (FontScriptCoverage.CJK in info.faces.first().supportedScripts) {
                            testedCjkTtf = true
                        }
                    }
                    else -> Unit
                }
            } finally {
                session.close()
            }
        }

        assertTrue("Should have verified real .woff2 font", testedWoff2)
        assertTrue("Should have verified real .otf font", testedOtf)
        assertTrue("Should have verified real .ttc collection", testedTtc)
        assertTrue("Should have verified real CJK .ttf font", testedCjkTtf)

        // Verify an extensionless copy of the real .woff2 still inspects & loads identically!
        val woff2Src = fontFiles.first { it.name.endsWith(".woff2", ignoreCase = true) }
        val extlessCopy = File(context.filesDir, "v18_step4_extless_woff2_${System.nanoTime()}")
        try {
            woff2Src.copyTo(extlessCopy, overwrite = true)
            val probe = FileContentInspector.inspectFile(extlessCopy.absolutePath, ops, extlessCopy.name)
            assertEquals(DetectedContentKind.FONT, probe.kind)
            assertEquals(BuiltInOpenTarget.FONT_VIEWER, probe.recommendedTargets.first())
            val outcome = FontSessionLoader.load(context, extlessCopy.absolutePath, extlessCopy.name, ops)
            assertTrue(outcome is FontLoadOutcome.Ready)
            (outcome as FontLoadOutcome.Ready).session.use { s ->
                assertEquals(FontContainerFormat.WOFF2, s.inspectResult.containerFormat)
                assertNotNull(s.fontFamilyForFace(0))
            }
        } finally {
            extlessCopy.delete()
        }
    }

    @Test
    fun opensFontViewerAndPreviewPaneEndToEndOnTablet() {
        val sampleDir = File("/storage/emulated/0/tmp/Fonts")
        assertTrue("Expected /storage/emulated/0/tmp/Fonts on tablet", sampleDir.isDirectory)

        val activity = launchMainActivity(sampleDir.absolutePath)
        try {
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithTag("entry_check_cambria.ttc").fetchSemanticsNodes().isNotEmpty()
            }

            // Switch right pane to Preview mode via View menu if not already in preview mode
            if (composeRule.onAllNodesWithTag("preview_pane").fetchSemanticsNodes().isEmpty()) {
                composeRule.onNodeWithTag("cmd_view").performClick()
                composeRule.waitForIdle()
                composeRule.onNodeWithText("预览窗格").performClick()
                composeRule.waitUntil(timeoutMillis = 6_000L) {
                    composeRule.onAllNodesWithTag("preview_pane").fetchSemanticsNodes().isNotEmpty()
                }
            }

            // Select cambria.ttc deterministically via its checkbox (works in both Touch & Desktop modes)
            composeRule.onNodeWithTag("entry_check_cambria.ttc").performClick()

            composeRule.waitUntil(timeoutMillis = 8_000L) {
                composeRule.onAllNodesWithTag("preview_open_font_btn").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("preview_font_family_title").assertIsDisplayed()

            // Launch full built-in font viewer from Preview Pane
            composeRule.onNodeWithTag("preview_open_font_btn").performClick()

            composeRule.waitUntil(timeoutMillis = 8_000L) {
                composeRule.onAllNodesWithTag("font_viewer_waterfall_body").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("font_viewer_dialog_root").assertIsDisplayed()
            composeRule.onNodeWithTag("font_viewer_meta_panel").assertIsDisplayed()

            // Verify TTC multi-face button exists and switch to second face (Cambria Math)
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("font_viewer_face_1").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("font_viewer_face_1").performClick()

            // Switch to Specimen tab and adjust font size
            composeRule.onNodeWithTag("font_viewer_tab_specimen").performClick()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("font_viewer_specimen_body").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("font_viewer_size_plus").performClick()

            // Switch to Glyph Grid tab
            composeRule.onNodeWithTag("font_viewer_tab_glyphs").performClick()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("font_viewer_glyphs_body").fetchSemanticsNodes().isNotEmpty()
            }

            // Navigate to next sibling font in /storage/emulated/0/tmp/Fonts
            composeRule.onNodeWithTag("font_viewer_next_btn").performClick()
            composeRule.waitForIdle()

            // Close font viewer cleanly
            composeRule.onNodeWithTag("font_viewer_close_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("font_viewer_dialog_root").fetchSemanticsNodes().isEmpty()
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                activity.finish()
            }
        }
    }
}
