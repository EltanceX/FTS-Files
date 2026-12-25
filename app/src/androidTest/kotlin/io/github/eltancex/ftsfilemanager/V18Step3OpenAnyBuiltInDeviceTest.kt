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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V18Step3OpenAnyBuiltInDeviceTest {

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
    fun extensionlessZipOffersAllBuiltInToolsRejectsMismatchAndOpensViaSuggestedArchiveBrowser() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workRoot = File(context.filesDir, "v18_step3_open_any_${System.nanoTime()}").apply { mkdirs() }
        val inner = File(workRoot, "secret_inside.txt").apply { writeText("Hello inside extensionless zip!") }
        val tmpZip = File(workRoot, "tmp.zip")
        ArchiveEngine().createArchive(
            sourcePaths = listOf(inner.absolutePath),
            outputArchivePath = tmpZip.absolutePath,
            format = ArchiveFormat.ZIP,
            ops = DefaultPosixOpsAdapter(),
        )
        inner.delete()
        val extlessZip = File(workRoot, "mystery_pack")
        assertTrue(tmpZip.renameTo(extlessZip))

        val activity = launchMainActivity(workRoot.absolutePath)
        try {
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithText("mystery_pack").fetchSemanticsNodes().isNotEmpty()
            }

            // Long-click extensionless file -> click "打开方式…"
            composeRule.onNodeWithText("mystery_pack").performTouchInput { longClick() }
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithText("打开方式…").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("打开方式…").performClick()

            composeRule.waitUntil(timeoutMillis = 8_000L) {
                composeRule.onAllNodesWithTag("open_with_dialog_root").fetchSemanticsNodes().isNotEmpty()
            }

            // Verify ALL 8 built-in tools are offered even for an extensionless file!
            val allBuiltInTags = listOf(
                "open_with_builtin_archive_browser",
                "open_with_builtin_text_editor",
                "open_with_builtin_image_viewer",
                "open_with_builtin_pdf_viewer",
                "open_with_builtin_audio_player",
                "open_with_builtin_video_player",
                "open_with_builtin_hex_editor",
                "open_with_builtin_read_only_viewer",
            )
            for (tag in allBuiltInTags) {
                assertTrue(
                    "Expected built-in option $tag to be present for extensionless file",
                    composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty(),
                )
            }

            // Deliberately choose Image Viewer for a real ZIP -> verify friendly mismatch dialog!
            composeRule.onNodeWithTag("open_with_builtin_image_viewer").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("open_with_confirm_btn").performClick()

            composeRule.waitUntil(timeoutMillis = 8_000L) {
                composeRule.onAllNodesWithTag("open_tool_mismatch_dialog").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("改用「内置归档浏览器」打开").assertIsDisplayed().performClick()

            // Suggested Archive Browser opens extensionless ZIP directly in native archive pane!
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithText("secret_inside.txt").fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                runCatching { activity.finish() }
            }
            workRoot.deleteRecursively()
        }
    }
}
