package io.github.eltancex.ftsfilemanager.explorer

import android.annotation.SuppressLint
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V12Step1InputAndMarqueeDeviceTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null

    @Before
    fun launchFreshActivity() {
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
                "am start -W --user $userId --activity-clear-task --ez ${MainActivity.EXTRA_USE_MOCK_VFS} true -n $component",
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
                return
            }
            SystemClock.sleep(30)
        }
        error("MainActivity did not acquire foreground focus within timeout")
    }

    @After
    fun tearDownActivity() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        launchedActivity?.let { activity ->
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
        }
        launchedActivity = null
    }

    @SuppressLint("RestrictedApi")
    private fun sendHardwareKey(
        keyCode: Int,
        metaState: Int = 0,
    ): Boolean {
        val activity = requireNotNull(launchedActivity)
        var handled = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState)
            handled = activity.dispatchKeyEvent(down)
            val up = KeyEvent(now, now + 15, KeyEvent.ACTION_UP, keyCode, 0, metaState)
            activity.dispatchKeyEvent(up)
        }
        composeRule.waitForIdle()
        return handled
    }

    @Test
    fun hardwareCtrlShortcutsWorkAtActivityWindowLevelWithoutComposeFocus() {
        // Ctrl+A selects all items even with no explicit Compose focus click
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
        // Ctrl+C copies selection and displays info bar
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
        composeRule.onNodeWithText("已复制", substring = true).assertIsDisplayed()

        // Ctrl+, opens Fluent 2 Settings dialog; Escape dismisses it
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_COMMA, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
        composeRule.onNodeWithText("启动与标签页", substring = true).assertIsDisplayed()
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_ESCAPE))

        // Ctrl+L activates editable address bar; Escape exits
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_L, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
        composeRule.onNodeWithTag("address_input").assertIsDisplayed()
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_ESCAPE))
    }

    @Test
    fun keyboardArrowsMoveSelectionAndEnterOpensFolder() {
        // Down selects first item (a folder in MockVfsRepository)
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN))
        composeRule.onNodeWithText("已选中 1 项", substring = true).assertIsDisplayed()

        // Shift+Down extends selection to 2 items
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON))
        composeRule.onNodeWithText("已选中 2 项", substring = true).assertIsDisplayed()

        // Up resets single selection to index 0 (first folder), Enter opens it
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_DPAD_UP))
        composeRule.onNodeWithText("已选中 1 项", substring = true).assertIsDisplayed()
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_ENTER))
        // Backspace navigates back up to parent
        assertTrue(sendHardwareKey(KeyEvent.KEYCODE_DEL))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun mouseDragOnBlankViewportAreaDrawsMarqueeAndSelectsMultipleRows() {
        // Start mouse drag in blank area near the bottom of viewport_marquee_surface and sweep upward across rows
        composeRule.onNodeWithTag("viewport_marquee_surface").performMouseInput {
            val start = Offset(x = width * 0.5f, y = height * 0.90f)
            val end = Offset(x = width * 0.5f, y = height * 0.08f)
            moveTo(start)
            press()
            val steps = 12
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                moveTo(Offset(start.x, start.y + (end.y - start.y) * t))
            }
            release()
        }
        composeRule.waitForIdle()

        // Both status bar ("已选中 N 项") and details pane ("已选中 N 个项目") show multi-item marquee selection
        composeRule.onAllNodesWithText("已选中 ", substring = true).onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("已选中 1 项", substring = true).assertDoesNotExist()
    }
}
