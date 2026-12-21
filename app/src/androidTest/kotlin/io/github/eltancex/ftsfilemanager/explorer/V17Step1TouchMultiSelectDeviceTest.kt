package io.github.eltancex.ftsfilemanager.explorer

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V17Step1TouchMultiSelectDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null

    private fun launchMockExplorer(): MainActivity {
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
        error("Timed out waiting for resumed focused MainActivity")
    }

    @After
    fun tearDown() {
        val act = launchedActivity
        launchedActivity = null
        if (act != null && !act.isFinishing) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                act.finish()
            }
        }
    }

    @Test
    fun selectionActionBarFillSpanRangeModeAndDeselectAllWorkEndToEnd() {
        launchMockExplorer()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("entry_check_Android").fetchSemanticsNodes().isNotEmpty()
        }

        // 1. Check first (Android) and fourth (Pictures) -> leaves a gap -> Fill Span appears
        composeRule.onNodeWithTag("entry_check_Android").performClick()
        composeRule.onNodeWithTag("entry_check_Pictures").performClick()

        composeRule.onNodeWithTag("selection_action_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("sel_bar_count").assertTextContains("已选 2 / 8")
        composeRule.onNodeWithTag("sel_bar_fill_span").assertIsDisplayed().performClick()

        // Filling span selects Android, Documents, Download, Pictures (4 items) and hides Fill Span
        composeRule.onNodeWithTag("sel_bar_count").assertTextContains("已选 4 / 8")
        assertTrue(
            "Fill span button should disappear once selection is contiguous",
            composeRule.onAllNodesWithTag("sel_bar_fill_span").fetchSemanticsNodes().isEmpty(),
        )

        // 2. Click Deselect All on floating selection bar
        composeRule.onNodeWithTag("sel_bar_deselect_all").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Selection bar should dismiss after Deselect All",
            composeRule.onAllNodesWithTag("selection_action_bar").fetchSemanticsNodes().isEmpty(),
        )

        // 3. Range multi-select mode: check Android, toggle Range Mode ON, tap Download -> selects 3 items
        composeRule.onNodeWithTag("entry_check_Android").performClick()
        composeRule.onNodeWithTag("sel_bar_range_mode").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("entry_check_Download").performClick()
        composeRule.onNodeWithTag("sel_bar_count").assertTextContains("已选 3 / 8")

        // 4. Deselect All from Command Bar overflow menu ("···" -> "全部取消")
        composeRule.onNodeWithTag("cmd_overflow").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("menu_entry_deselect_all").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Overflow Deselect All should clear selection",
            composeRule.onAllNodesWithTag("selection_action_bar").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun checkboxColumnSwipeSelectsAndDeselectsContiguousRowsSmoothly() {
        launchMockExplorer()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("entry_check_Android").fetchSemanticsNodes().isNotEmpty()
        }

        val surfaceBounds = composeRule.onNodeWithTag("viewport_marquee_surface")
            .fetchSemanticsNode().boundsInRoot
        val firstCheckBounds = composeRule.onNodeWithTag("entry_check_Android")
            .fetchSemanticsNode().boundsInRoot
        val fourthCheckBounds = composeRule.onNodeWithTag("entry_check_Pictures")
            .fetchSemanticsNode().boundsInRoot

        val localX = firstCheckBounds.center.x - surfaceBounds.left
        val startY = firstCheckBounds.center.y - surfaceBounds.top
        val endY = fourthCheckBounds.center.y - surfaceBounds.top

        // Swipe down across the left checkbox column from Android to Pictures (4 contiguous rows)
        composeRule.onNodeWithTag("viewport_marquee_surface").performTouchInput {
            down(Offset(localX, startY))
            val steps = 12
            for (i in 1..steps) {
                val y = startY + (endY - startY) * (i / steps.toFloat())
                moveTo(Offset(localX, y))
            }
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("selection_action_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("sel_bar_count").assertTextContains("已选 4 / 8")

        // Swipe down over already-checked rows 0..1 (Android..Documents) to deselect 2 rows -> leaves 2 selected
        val secondCheckBounds = composeRule.onNodeWithTag("entry_check_Documents")
            .fetchSemanticsNode().boundsInRoot
        val secondY = secondCheckBounds.center.y - surfaceBounds.top
        composeRule.onNodeWithTag("viewport_marquee_surface").performTouchInput {
            down(Offset(localX, startY))
            val steps = 8
            for (i in 1..steps) {
                val y = startY + (secondY - startY) * (i / steps.toFloat())
                moveTo(Offset(localX, y))
            }
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sel_bar_count").assertTextContains("已选 2 / 8")
    }
}
