package io.github.eltancex.ftsfilemanager.ui.explorer

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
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
class ExplorerScreenUiTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null

    @Before
    fun launchFreshActivity() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Finish any previous instance so each test begins from fresh state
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

    @Test
    fun tabSwitchingAddCloseAndSplitViewWork() {
        composeRule.onNodeWithTag("tab_tab-1").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_tab-2").performClick()
        composeRule.onNodeWithTag("entry_row_fts-filemanager-debug.apk").assertIsDisplayed()

        // Add new tab and close it
        composeRule.onNodeWithTag("tab_add").performClick()
        composeRule.onNodeWithTag("tab_tab-4").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_close_tab-4").performClick()
        composeRule.onNodeWithTag("tab_tab-4").assertDoesNotExist()

        // Toggle Split View
        composeRule.onNodeWithTag("toggle_split_view").performClick()
        composeRule.onNodeWithTag("pane_primary").assertIsDisplayed()
        composeRule.onNodeWithTag("pane_secondary").assertIsDisplayed()
        composeRule.onNodeWithTag("split_divider").assertIsDisplayed()

        // Disable Split View back to single pane
        composeRule.onNodeWithTag("toggle_split_view").performClick()
        composeRule.onNodeWithTag("pane_secondary").assertDoesNotExist()
    }

    @Test
    fun breadcrumbEditViewSwitchHiddenToggleAndCreateFolderWork() {
        // Edit address bar directly to /storage/emulated/0/Documents/Projects
        composeRule.onNodeWithTag("address_edit_button").performClick()
        composeRule.onNodeWithTag("address_input").performTextClearance()
        composeRule.onNodeWithTag("address_input").performTextInput("/storage/emulated/0/Documents/Projects")
        composeRule.onNodeWithTag("address_commit").performClick()
        composeRule.onNodeWithTag("entry_row_posix_fs.cpp").assertIsDisplayed()

        // Toggle hidden files to show .gitignore
        composeRule.onNodeWithTag("entry_row_.gitignore").assertDoesNotExist()
        composeRule.onNodeWithTag("cmd_hidden").performClick()
        composeRule.onNodeWithTag("entry_row_.gitignore").assertIsDisplayed()

        // Switch to Grid view and back to Details view
        composeRule.onNodeWithTag("status_view_grid").performClick()
        composeRule.onNodeWithTag("entry_grid_posix_fs.cpp").assertIsDisplayed()
        composeRule.onNodeWithTag("status_view_details").performClick()
        composeRule.onNodeWithTag("entry_row_posix_fs.cpp").assertIsDisplayed()

        // Create a folder via Command Bar menu + Fluent dialog
        composeRule.onNodeWithTag("cmd_new").performClick()
        composeRule.onNodeWithText("新建文件夹").performClick()
        composeRule.onNodeWithTag("dialog_name_input").performTextClearance()
        composeRule.onNodeWithTag("dialog_name_input").performTextInput("ui-test-dir")
        composeRule.onNodeWithText("创建").performClick()
        composeRule.onNodeWithTag("entry_row_ui-test-dir").assertIsDisplayed()
    }

    @Test
    fun rootTabShowsWarningBannerOnDeleteConfirmation() {
        composeRule.onNodeWithTag("tab_tab-3").performClick()
        composeRule.onNodeWithTag("entry_check_mountinfo.log").performClick()
        composeRule.onNodeWithTag("cmd_delete").performClick()
        composeRule.onNodeWithText("确认删除 1 个项目？").assertIsDisplayed()
        composeRule.onNodeWithText("取消").performClick()
    }
}
