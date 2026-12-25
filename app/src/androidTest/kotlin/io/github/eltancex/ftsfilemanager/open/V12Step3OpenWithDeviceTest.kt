package io.github.eltancex.ftsfilemanager.open

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V12Step3OpenWithDeviceTest {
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
    fun tearDown() {
        val act = launchedActivity ?: return
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            if (!act.isFinishing) act.finish()
        }
        launchedActivity = null
    }

    @Test
    fun externalOpenerDiscoversRealAppsLoadsIconsAndDetectsMissingComponent() {
        val activity = requireNotNull(launchedActivity)
        val probeEntry = FsEntry(
            path = "/storage/emulated/0/test.txt",
            name = "test.txt",
            kind = FsEntryKind.FILE,
            sizeBytes = 128L,
            modifiedEpochMs = System.currentTimeMillis(),
            modifiedLabel = "now",
            typeLabel = "文本",
            posixMode = "-rw-r--r--",
            owner = "0:0",
            selinuxContext = "",
        )

        val allApps = ExternalOpener.queryCandidateApps(activity, probeEntry, OpenWithMimeCategory.ALL)
        assertTrue("Expected at least one installed viewer app on real tablet", allApps.isNotEmpty())
        assertTrue(
            "Self package must be filtered out",
            allApps.none { it.packageName == activity.packageName },
        )

        val first = allApps.first()
        val icon = ExternalOpener.loadAppIcon(activity, first.packageName, first.activityName, 96)
        assertNotNull("Expected real app icon bitmap for ${first.packageName}", icon)

        val missingResult = ExternalOpener.openWithComponent(
            activity = activity,
            entry = probeEntry,
            packageName = "io.nonexistent.uninstalled.pkg",
            activityName = "io.nonexistent.uninstalled.pkg.MainActivity",
        )
        assertTrue(
            "Expected TargetMissing for uninstalled package, got $missingResult",
            missingResult is ExternalOpenResult.TargetMissing,
        )
    }

    @Test
    fun openWithDialogSavesDefaultRuleAndSettingsManagesIt() {
        // Select a file in Mock VFS root (/storage/emulated/0)
        composeRule.onNodeWithText("v1-design.md").performClick()
        composeRule.waitForIdle()

        // Click "打开方式…" in Details Pane
        composeRule.onAllNodesWithTag("details_open_with").onFirst().performClick()
        composeRule.waitForIdle()

        // Verify FluentOpenWithDialog is visible
        composeRule.onNodeWithTag("open_with_dialog_root").assertIsDisplayed()

        // Select Built-in Read-Only Viewer and check "Remember as default"
        composeRule.onNodeWithTag("open_with_builtin_read_only_viewer")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("open_with_remember_checkbox").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("设为默认并打开").assertIsDisplayed()
        composeRule.onNodeWithTag("open_with_confirm_btn").performClick()
        composeRule.waitForIdle()

        // Dismiss the opened FileViewer dialog via "关闭"
        composeRule.onNodeWithText("关闭").performClick()
        composeRule.waitForIdle()

        // Open Settings dialog and verify saved .md rule is listed & removable
        composeRule.onNodeWithTag("open_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_dialog_root").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_remove_open_rule_md").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_clear_all_open_rules").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_open_rules_empty").performScrollTo().assertIsDisplayed()
    }
}
