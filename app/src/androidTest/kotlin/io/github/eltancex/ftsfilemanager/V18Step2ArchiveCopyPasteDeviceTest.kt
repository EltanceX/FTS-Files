package io.github.eltancex.ftsfilemanager

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V18Step2ArchiveCopyPasteDeviceTest {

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
    fun selectArchiveEntryClickCopyButtonAndPasteIntoDestinationFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workRoot = File(context.filesDir, "v18_step2_copy_${System.nanoTime()}").apply { mkdirs() }
        val srcFile = File(workRoot, "sample_note.txt").apply { writeText("FTS-v18-Step2-CopyPaste-OK") }
        val zipFile = File(workRoot, "copy_demo.zip")
        val destDir = File(workRoot, "dest_folder").apply { mkdirs() }

        ArchiveEngine().createArchive(
            sourcePaths = listOf(srcFile.absolutePath),
            outputArchivePath = zipFile.absolutePath,
            format = ArchiveFormat.ZIP,
            ops = DefaultPosixOpsAdapter(),
        )
        srcFile.delete()

        val activity = launchMainActivity(workRoot.absolutePath)
        try {
            // Wait for copy_demo.zip to appear and open it into FluentArchivePane
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithText("copy_demo.zip").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("copy_demo.zip").performClick()
            composeRule.waitForIdle()
            if (composeRule.onAllNodesWithTag("archive_copy_btn").fetchSemanticsNodes().isEmpty()) {
                composeRule.onNodeWithText("copy_demo.zip").performClick()
            }

            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithTag("archive_copy_btn").fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithContentDescription("选择 sample_note.txt").fetchSemanticsNodes().isNotEmpty()
            }

            // Select sample_note.txt inside archive
            composeRule.onNodeWithContentDescription("选择 sample_note.txt").performClick()
            composeRule.waitForIdle()

            // Verify BOTH archive toolbar Copy button AND top Win11 CommandBar Copy button are enabled!
            composeRule.onNodeWithTag("archive_copy_btn").assertIsEnabled()
            composeRule.onNodeWithTag("cmd_copy").assertIsEnabled()

            // Click top Win11 CommandBar Copy button to verify top toolbar Copy works directly!
            composeRule.onNodeWithTag("cmd_copy").performClick()
            composeRule.waitForIdle()

            // Exit archive back to parent folder
            composeRule.onNodeWithTag("archive_back_to_folder").performClick()
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithText("dest_folder").fetchSemanticsNodes().isNotEmpty()
            }

            // Open dest_folder (works in both Touch and Desktop interaction modes)
            composeRule.onNodeWithText("dest_folder").performClick()
            composeRule.waitForIdle()
            if (composeRule.onAllNodesWithText("copy_demo.zip").fetchSemanticsNodes().isNotEmpty()) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                }
            }
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithText("copy_demo.zip").fetchSemanticsNodes().isEmpty()
            }

            // Click top CommandBar Paste button
            composeRule.onNodeWithTag("cmd_paste").assertIsEnabled().performClick()

            // Verify sample_note.txt is extracted into dest_folder with exact contents
            val expectedFile = File(destDir, "sample_note.txt")
            val deadline = SystemClock.elapsedRealtime() + 10_000L
            while (!expectedFile.isFile && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(100L)
            }
            assertTrue("Expected pasted file at ${expectedFile.absolutePath}", expectedFile.isFile)
            assertEquals("FTS-v18-Step2-CopyPaste-OK", expectedFile.readText())
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                runCatching { activity.finish() }
            }
            workRoot.deleteRecursively()
        }
    }
}
