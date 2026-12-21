package io.github.eltancex.ftsfilemanager.archive

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V17Step4ArchivePaneDeviceTest {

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
    fun nativeArchivePaneMultiColumnTestAddDeleteSideBySideAndReturn() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sandbox = File(context.filesDir, "v17_step4_ui_${System.nanoTime()}").apply { mkdirs() }
        val initSrc = File(sandbox, "_init_src").apply { mkdirs() }
        File(initSrc, "hello.txt").writeText("Hello from FTS v1.7 Archive Pane!")
        File(initSrc, "sub").mkdirs()
        File(initSrc, "sub/inner.md").writeText("# Inner doc")

        val demoZip = File(sandbox, "demo_pack.zip")
        val engine = ArchiveEngine()
        engine.createArchive(
            sourcePaths = listOf(File(initSrc, "hello.txt").absolutePath, File(initSrc, "sub").absolutePath),
            outputArchivePath = demoZip.absolutePath,
            format = ArchiveFormat.ZIP,
        )
        initSrc.deleteRecursively()

        File(sandbox, "extra_note.txt").writeText("Added dynamically via native archive pane")

        val activity = launchMainActivity(sandbox.absolutePath)
        try {
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching {
                    composeRule.onNodeWithText("demo_pack.zip").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // Open demo_pack.zip into native Archive Pane
            composeRule.onNodeWithText("demo_pack.zip").performClick()
            composeRule.waitForIdle()
            if (composeRule.onAllNodesWithTag("archive_pane_primary").fetchSemanticsNodes().isEmpty()) {
                instrumentation.runOnMainSync {
                    val now = SystemClock.uptimeMillis()
                    activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0))
                }
                composeRule.waitForIdle()
            }
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("archive_entry_list").fetchSemanticsNodes().isNotEmpty()
            }

            // Verify multi-column headers and footer exist
            composeRule.onNodeWithTag("archive_col_compressed_size").assertIsDisplayed()
            composeRule.onNodeWithTag("archive_col_uncompressed_size").assertIsDisplayed()
            composeRule.onNodeWithTag("archive_col_type").assertIsDisplayed()
            composeRule.onNodeWithTag("archive_col_modified").assertIsDisplayed()
            composeRule.onNodeWithTag("archive_status_footer").assertIsDisplayed()
            composeRule.onNodeWithText("hello.txt").assertIsDisplayed()

            // Click integrity test button -> verify result banner appears
            composeRule.onNodeWithTag("archive_test_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("archive_test_result").fetchSemanticsNodes().isNotEmpty()
            }

            // Click Add -> select extra_note.txt -> confirm Add -> verify extra_note.txt appears & persists
            composeRule.onNodeWithTag("archive_add_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("archive_add_picker_list").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("extra_note.txt").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("添加 (1 项)").performClick()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching {
                    composeRule.onNodeWithText("extra_note.txt").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            assertTrue(engine.listEntries(demoZip.absolutePath).entries.any { it.normalizedPath == "extra_note.txt" })

            // Select extra_note.txt checkbox -> click Delete -> confirm -> verify removed on disk
            composeRule.onNodeWithContentDescription("选择 extra_note.txt").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("archive_delete_btn").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("确认删除").performClick()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                engine.listEntries(demoZip.absolutePath).entries.none { it.normalizedPath == "extra_note.txt" }
            }
            assertFalse(engine.listEntries(demoZip.absolutePath).entries.any { it.normalizedPath == "extra_note.txt" })

            // Click Side-by-Side split button -> verify secondary pane opens alongside archive pane
            composeRule.onNodeWithTag("archive_side_by_side_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("pane_secondary").fetchSemanticsNodes().isNotEmpty()
            }

            // Restore single-pane mode so persisted session stays clean for subsequent tests
            composeRule.onNodeWithTag("toggle_split_view").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("pane_secondary").fetchSemanticsNodes().isEmpty()
            }

            // Click Back to Folder -> verify archive pane closes cleanly
            composeRule.onNodeWithTag("archive_back_to_folder").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("archive_pane_primary").fetchSemanticsNodes().isEmpty()
            }
        } finally {
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
            sandbox.deleteRecursively()
        }
    }
}
