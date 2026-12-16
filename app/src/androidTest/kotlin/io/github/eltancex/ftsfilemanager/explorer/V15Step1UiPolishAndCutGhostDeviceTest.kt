package io.github.eltancex.ftsfilemanager.explorer

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V15Step1UiPolishAndCutGhostDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null

    @Before
    fun launchMockActivity() {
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

    private fun hasCutState(): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已剪切")

    private fun hasNoCutState(): SemanticsMatcher =
        SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)

    @Test
    fun sidebarApkExtractorRemovedAndOverflowEntryStillWorks() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tree_open_app_extractor").assertDoesNotExist()
        composeRule.onNodeWithTag("cmd_overflow").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_entry_dev_app_extractor").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("app_extractor_dialog_root").assertIsDisplayed()
    }

    @Test
    fun cutIconGhostsAcrossViewsAndClearsOnCopyOrEscape() {
        val activity = requireNotNull(launchedActivity)
        composeRule.waitForIdle()

        // 1. Select "Download" folder via checkbox and cut it
        composeRule.onNodeWithTag("entry_check_Download").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cmd_cut").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 2. Details view: Download icon is ghosted, Documents icon stays normal
        composeRule.onNodeWithTag("entry_icon_Download", useUnmergedTree = true).assert(hasCutState())
        composeRule.onNodeWithTag("entry_icon_Documents", useUnmergedTree = true).assert(hasNoCutState())

        // 3. Switch to Grid view via status bar: cut ghosting persists on Grid tile icon
        composeRule.onNodeWithTag("status_view_grid").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_icon_Download", useUnmergedTree = true).assert(hasCutState())
        composeRule.onNodeWithTag("entry_icon_Documents", useUnmergedTree = true).assert(hasNoCutState())

        // 4. Switch back to Details view and press Esc -> cut ghosting clears immediately
        composeRule.onNodeWithTag("status_view_details").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE)
            activity.dispatchKeyEvent(down)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_icon_Download", useUnmergedTree = true).assert(hasNoCutState())

        // 5. Cut again, then Copy -> Copy immediately clears cut ghosting
        composeRule.onNodeWithTag("entry_check_Download").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cmd_cut").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_icon_Download", useUnmergedTree = true).assert(hasCutState())
        composeRule.onNodeWithTag("cmd_copy").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_icon_Download", useUnmergedTree = true).assert(hasNoCutState())
    }
}
