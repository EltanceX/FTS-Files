package io.github.eltancex.ftsfilemanager.jobs

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class V14Step1UndoAndExitDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun launchMainActivity(extraArgs: String = ""): MainActivity {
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
                "am start -W --user $userId --activity-clear-task $extraArgs -n $component",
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
        return requireNotNull(launched) { "MainActivity did not acquire foreground focus" }
    }

    @Test
    fun realFileSystemRenameMoveCopyBatchRenameUndoRedoOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sandbox = File(context.filesDir, "v14_step1_undo_${System.nanoTime()}").apply { mkdirs() }
        val targetDir = File(sandbox, "dest").apply { mkdirs() }
        val alpha = File(sandbox, "alpha.txt").apply { writeText("alpha-body") }
        val beta = File(sandbox, "beta.txt").apply { writeText("beta-body") }

        val manager = FileJobManager()
        fun awaitIdle() {
            val deadline = SystemClock.elapsedRealtime() + 6_000L
            while (SystemClock.elapsedRealtime() < deadline) {
                if (!manager.uiState.value.hasActiveJobs && !manager.undoState.value.isBusy) {
                    return
                }
                SystemClock.sleep(25)
            }
            error("FileJobManager did not settle within timeout")
        }

        fun runUndoSync(): UndoExecutionOutcome {
            val latch = CountDownLatch(1)
            lateinit var out: UndoExecutionOutcome
            manager.performUndo {
                out = it
                latch.countDown()
            }
            assertTrue("Undo timed out", latch.await(5, TimeUnit.SECONDS))
            return out
        }

        fun runRedoSync(): UndoExecutionOutcome {
            val latch = CountDownLatch(1)
            lateinit var out: UndoExecutionOutcome
            manager.performRedo {
                out = it
                latch.countDown()
            }
            assertTrue("Redo timed out", latch.await(5, TimeUnit.SECONDS))
            return out
        }

        try {
            // 1. Rename -> Undo -> Redo
            manager.enqueueRename(alpha.absolutePath, "alpha_v2.txt")
            awaitIdle()
            val alphaV2 = File(sandbox, "alpha_v2.txt")
            assertTrue(alphaV2.isFile)
            assertFalse(alpha.exists())
            assertTrue(manager.undoState.value.canUndo)

            assertTrue(runUndoSync() is UndoExecutionOutcome.Success)
            assertTrue(alpha.isFile)
            assertFalse(alphaV2.exists())
            assertTrue(runRedoSync() is UndoExecutionOutcome.Success)
            assertTrue(alphaV2.isFile)

            // 2. Move -> Undo -> Redo
            manager.enqueueMove(listOf(alphaV2.absolutePath), targetDir.absolutePath)
            awaitIdle()
            val movedAlpha = File(targetDir, "alpha_v2.txt")
            assertTrue(movedAlpha.isFile)
            assertFalse(alphaV2.exists())

            assertTrue(runUndoSync() is UndoExecutionOutcome.Success)
            assertTrue(alphaV2.isFile)
            assertFalse(movedAlpha.exists())

            // 3. Copy -> Undo deletes unmodified copy; modified copy is protected
            manager.enqueueCopy(listOf(beta.absolutePath), targetDir.absolutePath)
            awaitIdle()
            val copiedBeta = File(targetDir, "beta.txt")
            assertTrue(copiedBeta.isFile)
            assertTrue(runUndoSync() is UndoExecutionOutcome.Success)
            assertFalse(copiedBeta.exists())
            assertTrue(runRedoSync() is UndoExecutionOutcome.Success)
            assertTrue(copiedBeta.isFile)

            // Modify copiedBeta -> undo must block to protect user edit
            copiedBeta.writeText("edited-on-device")
            val blocked = runUndoSync()
            assertTrue("Modified copy must be protected on device", blocked is UndoExecutionOutcome.Blocked)
            assertEquals("edited-on-device", copiedBeta.readText())

            // 4. Atomic BatchRename swap -> Undo
            manager.enqueueBatchRename(
                pairs = listOf(
                    alphaV2.absolutePath to "beta.txt",
                    beta.absolutePath to "alpha_v2.txt",
                ),
                parentDirPath = sandbox.absolutePath,
            )
            awaitIdle()
            assertEquals("alpha-body", File(sandbox, "beta.txt").readText())
            assertEquals("beta-body", File(sandbox, "alpha_v2.txt").readText())

            assertTrue(runUndoSync() is UndoExecutionOutcome.Success)
            assertEquals("alpha-body", File(sandbox, "alpha_v2.txt").readText())
            assertEquals("beta-body", File(sandbox, "beta.txt").readText())
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun uiCtrlZUndoCommandBarAndSettingsExitAppFlow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sandbox = File(context.filesDir, "v14_step1_ui_${System.nanoTime()}").apply { mkdirs() }
        val probe = File(sandbox, "rename_probe.txt").apply { writeText("probe-data") }

        val activity = launchMainActivity("--es ${MainActivity.EXTRA_INITIAL_PATH} ${sandbox.absolutePath}")
        try {
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching {
                    composeRule.onNodeWithText("rename_probe.txt").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // Select file & rename via command bar
            composeRule.onNodeWithText("rename_probe.txt").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cmd_rename").performClick()
            composeRule.waitForIdle()

            // Wait for rename dialog and input new name
            composeRule.waitUntil(timeoutMillis = 4_000L) {
                composeRule.onAllNodesWithTag("dialog_rename_input").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("dialog_rename_input").performTextClearance()
            composeRule.onNodeWithTag("dialog_rename_input").performTextInput("renamed_probe.txt")
            composeRule.onNodeWithText("确定").performClick()
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                File(sandbox, "renamed_probe.txt").isFile && !probe.exists()
            }

            // Trigger Ctrl+Z via window-level dispatchKeyEvent
            instrumentation.runOnMainSync {
                val now = SystemClock.uptimeMillis()
                val ev = KeyEvent(
                    now,
                    now,
                    KeyEvent.ACTION_DOWN,
                    KeyEvent.KEYCODE_Z,
                    0,
                    KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON,
                )
                activity.dispatchKeyEvent(ev)
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                probe.isFile && !File(sandbox, "renamed_probe.txt").exists()
            }

            // Click command bar Redo button -> restores renamed_probe.txt
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cmd_redo").assertIsDisplayed().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                File(sandbox, "renamed_probe.txt").isFile && !probe.exists()
            }

            // Verify Settings -> Exit App button triggers graceful exit cleanup chain cleanly
            val exitHookTriggered = AtomicBoolean(false)
            activity.onGracefulExitTestHook = { exitHookTriggered.set(true) }

            composeRule.onNodeWithTag("open_settings").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_dialog_root").assertIsDisplayed()

            composeRule.onNodeWithTag("settings_exit_app")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertTrue("Exit App button in Settings must invoke graceful exit cleanup", exitHookTriggered.get())
            assertNotNull("Probe file should remain intact after graceful exit", File(sandbox, "renamed_probe.txt"))
        } finally {
            activity.onGracefulExitTestHook = null
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
            sandbox.deleteRecursively()
        }
    }
}
