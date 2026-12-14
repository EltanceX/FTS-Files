package io.github.eltancex.ftsfilemanager.terminal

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
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.nativebridge.NativePtyBridge
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class V14Step3TerminalDeviceTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null

    @After
    fun tearDown() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        launchedActivity?.let { activity ->
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
        }
        launchedActivity = null
    }

    private fun launchMainActivityAt(path: String): MainActivity {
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
                "am start -W --user $userId --activity-clear-task --es ${MainActivity.EXTRA_INITIAL_PATH} $path -n $component",
            ),
        ).bufferedReader().use { it.readText() }
        check(out.lineSequence().any { it.trim() == "Status: ok" }) {
            "MainActivity failed to launch via shell: $out"
        }

        val deadline = SystemClock.elapsedRealtime() + 5_000L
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
            SystemClock.sleep(30)
        }
        error("MainActivity did not acquire foreground focus within timeout")
    }

    @Test
    fun nativePtySpawnsLocalShellExecutesAnsiCommandResizesAndExitsCleanly() {
        val handle = NativePtyBridge.spawnPty(
            cwd = "/storage/emulated/0",
            shellPath = "/system/bin/sh",
            termEnv = "xterm-256color",
            cols = 90,
            rows = 28,
        ).getOrThrow()

        try {
            assertEquals(0, NativePtyBridge.resizePty(handle.masterPfd.fd, 110, 34))

            val output = StringBuilder()
            val readerDone = CountDownLatch(1)
            val readerThread = Thread {
                try {
                    FileInputStream(handle.masterPfd.fileDescriptor).use { input ->
                        val buf = ByteArray(2048)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.append(String(buf, 0, n, StandardCharsets.UTF_8))
                        }
                    }
                } catch (_: Throwable) {
                    // Expected EIO when slave PTY closes after shell exits
                } finally {
                    readerDone.countDown()
                }
            }
            readerThread.start()

            FileOutputStream(handle.masterPfd.fileDescriptor).use { out ->
                val script = "echo FTS_PTY_CWD:\$(pwd)\nprintf '\\033[32mFTS_ANSI_OK\\033[0m\\n'\nexit 0\n"
                out.write(script.toByteArray(StandardCharsets.UTF_8))
                out.flush()
                assertTrue("PTY shell should exit within 5s", readerDone.await(5, TimeUnit.SECONDS))
            }

            val raw = output.toString()
            val plain = TerminalBackendResolver.stripAnsiForTranscript(raw)
            assertTrue("Expected cwd output in PTY transcript, got: $plain", plain.contains("FTS_PTY_CWD:/storage/emulated/0"))
            assertTrue("Expected ANSI colored output in PTY transcript, got: $plain", plain.contains("FTS_ANSI_OK"))

            // Wait briefly for process exit status
            var code = NativePtyBridge.PROCESS_STILL_RUNNING
            val deadline = SystemClock.elapsedRealtime() + 2_000L
            while (code == NativePtyBridge.PROCESS_STILL_RUNNING && SystemClock.elapsedRealtime() < deadline) {
                code = NativePtyBridge.waitProcessNoHang(handle.childPid)
                if (code == NativePtyBridge.PROCESS_STILL_RUNNING) SystemClock.sleep(25)
            }
            assertTrue("Shell should have exited cleanly (code=$code)", code == 0 || code == -1)
        } finally {
            runCatching { handle.masterPfd.close() }
            NativePtyBridge.terminateProcess(handle.childPid)
        }
    }

    @Test
    fun privilegedRootPtyExecutesUid0OverBinderFdWhenRootAvailable() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val privMgr = PrivilegedBackendManager.getShared(ctx)
        privMgr.connectRoot()

        val deadline = SystemClock.elapsedRealtime() + 5_000L
        while (!privMgr.state.value.root.isConnected && SystemClock.elapsedRealtime() < deadline) {
            if (privMgr.state.value.root.phase.name == "ERROR") break
            SystemClock.sleep(50)
        }
        val service = privMgr.serviceFor(AccessBackend.ROOT) ?: return // Skip gracefully on non-root devices

        val sessionId = 9001L
        val pfd = service.openPtySession(sessionId, "/data/local/tmp", 80, 24)
        try {
            assertEquals(0, service.resizePtySession(sessionId, 100, 30))

            val output = StringBuilder()
            val readerDone = CountDownLatch(1)
            Thread {
                try {
                    FileInputStream(pfd.fileDescriptor).use { input ->
                        val buf = ByteArray(2048)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.append(String(buf, 0, n, StandardCharsets.UTF_8))
                        }
                    }
                } catch (_: Throwable) {
                    // Expected EIO on shell exit
                } finally {
                    readerDone.countDown()
                }
            }.start()

            FileOutputStream(pfd.fileDescriptor).use { out ->
                out.write("id\nexit 0\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()
                assertTrue("Root PTY shell should exit within 5s", readerDone.await(5, TimeUnit.SECONDS))
            }

            val plain = TerminalBackendResolver.stripAnsiForTranscript(output.toString())
            assertTrue("Expected uid=0(root) from Root PTY, got: $plain", plain.contains("uid=0"))
        } finally {
            runCatching { pfd.close() }
            runCatching { service.closePtySession(sessionId) }
            privMgr.disconnectRoot()
        }
    }

    @Test
    fun terminalDialogSupportsMultiTabMinimizeRestoreAndExtraKeys() {
        launchMainActivityAt("/storage/emulated/0/Download")

        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithTag("cmd_terminal").fetchSemanticsNodes().isNotEmpty()
        }

        // 1. Open terminal via Command Bar
        composeRule.onNodeWithTag("cmd_terminal").performClick()
        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithTag("terminal_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("terminal_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("term_viewport").assertIsDisplayed()
        composeRule.onNodeWithTag("term_extra_keys").assertIsDisplayed()
        composeRule.onNodeWithTag("term_key_esc").assertIsDisplayed()
        composeRule.onNodeWithTag("term_key_tab").assertIsDisplayed()
        composeRule.onNodeWithTag("term_key_ctrl").assertIsDisplayed()
        composeRule.onNodeWithTag("term_key_ctrl_c").assertIsDisplayed()
        composeRule.onNodeWithText("SH · Download", substring = true).assertIsDisplayed()

        // 2. Spawn a second terminal tab from + menu
        composeRule.onNodeWithTag("term_new_tab_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4_000L) {
            composeRule.onAllNodesWithText("本地 Shell (/system/bin/sh)").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("本地 Shell (/system/bin/sh)").performClick()
        composeRule.waitUntil(timeoutMillis = 4_000L) {
            composeRule.onAllNodesWithText("SH · Download #2", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("SH · Download #2", substring = true).assertIsDisplayed()

        // 3. Exercise font size, Ctrl+C, and clear screen controls
        composeRule.onNodeWithTag("term_font_inc").performClick()
        composeRule.onNodeWithTag("term_key_ctrl_c").performClick()
        composeRule.onNodeWithTag("term_clear_btn").performClick()
        composeRule.waitForIdle()

        // 4. Minimize to bottom mini terminal bar (sessions stay alive while browsing!)
        composeRule.onNodeWithTag("term_minimize_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4_000L) {
            composeRule.onAllNodesWithTag("terminal_mini_bar").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("terminal_mini_bar").assertIsDisplayed()
        composeRule.onNodeWithText("共 2 个会话", substring = true).assertIsDisplayed()

        // 5. Expand back from bottom mini bar
        composeRule.onNodeWithTag("terminal_mini_expand_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4_000L) {
            composeRule.onAllNodesWithTag("terminal_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("terminal_dialog").assertIsDisplayed()

        // 6. Minimize and close all cleanly from bottom bar
        composeRule.onNodeWithTag("term_minimize_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4_000L) {
            composeRule.onAllNodesWithTag("terminal_mini_close_btn").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("terminal_mini_close_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4_000L) {
            composeRule.onAllNodesWithTag("terminal_mini_bar").fetchSemanticsNodes().isEmpty()
        }
    }
}
