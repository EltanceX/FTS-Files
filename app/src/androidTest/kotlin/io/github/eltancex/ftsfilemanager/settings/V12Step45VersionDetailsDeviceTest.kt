package io.github.eltancex.ftsfilemanager.settings

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.BuildConfig
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.ui.settings.openExternalBrowserUrl
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V12Step45VersionDetailsDeviceTest {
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
    fun settingsVersionDetailsSubpageNavigationDiagnosticsAndReleaseLink() {
        val activity = requireNotNull(launchedActivity)

        // 1. Open Settings dialog
        composeRule.onNodeWithTag("open_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_dialog_root").assertIsDisplayed()

        // 2. Navigate into Version Details subpage
        composeRule.onNodeWithTag("settings_open_version_details")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("version_details_root").assertIsDisplayed()
        composeRule.onNodeWithText(AppVersionCatalog.GITHUB_RELEASES_URL).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("version_details_open_releases").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("version_details_open_repo").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("version_details_open_issues").performScrollTo().assertIsDisplayed()

        // 3. Offline changelog milestones are rendered
        composeRule.onNodeWithText("v1.6.0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v1.5.0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v1.4.0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v1.3.0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v1.2.0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v1.1.0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v1.0.0").performScrollTo().assertIsDisplayed()

        // 4. Copy diagnostics button populates Android clipboard
        composeRule.onNodeWithTag("version_details_copy_diagnostics")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        var copiedText = ""
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            copiedText = cm.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
        }
        assertTrue("Expected version name in copied diagnostics: $copiedText", copiedText.contains(BuildConfig.VERSION_NAME))
        assertTrue("Expected applicationId in copied diagnostics: $copiedText", copiedText.contains(BuildConfig.APPLICATION_ID))

        // 5. External URL helper rejects unsafe schemes and builds resolvable GitHub Releases Intent
        assertFalse(openExternalBrowserUrl(activity, "file:///etc/passwd").isSuccess)
        assertFalse(openExternalBrowserUrl(activity, "javascript:alert(1)").isSuccess)
        val releasesIntent = Intent(Intent.ACTION_VIEW, Uri.parse(AppVersionCatalog.GITHUB_RELEASES_URL)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        assertTrue(
            "Expected GitHub Releases URI to be valid https",
            releasesIntent.data?.scheme == "https" && releasesIntent.data?.host == "github.com",
        )

        // 6. Navigate back to Settings main page
        composeRule.onNodeWithTag("version_details_back")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_dialog_root").assertIsDisplayed()
    }
}
