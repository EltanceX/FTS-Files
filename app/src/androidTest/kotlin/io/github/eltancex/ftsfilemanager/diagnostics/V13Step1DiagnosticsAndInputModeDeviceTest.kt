package io.github.eltancex.ftsfilemanager.diagnostics

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.nativebridge.NativeProbe
import io.github.eltancex.ftsfilemanager.privileged.ConnectionPhase
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V13Step1DiagnosticsAndInputModeDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun launchRealMainActivity(): MainActivity {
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
                "am start -W --user $userId --activity-clear-task -n $component",
            ),
        ).bufferedReader().use { it.readText() }
        check(out.lineSequence().any { it.trim() == "Status: ok" }) {
            "MainActivity failed to launch via shell: $out"
        }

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
                composeRule.waitForIdle()
                return found
            }
            SystemClock.sleep(40)
        }
        error("MainActivity did not acquire foreground focus within timeout")
    }

    private fun finishActivity(activity: MainActivity) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            if (!activity.isFinishing) activity.finish()
        }
        SystemClock.sleep(200)
    }

    @Test
    fun rootLightweightInspectPipeMountsAndDiagnosticReportExport() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = PrivilegedBackendManager.getShared(context)

        manager.disconnectRoot()
        delay(200L)
        manager.connectRoot()

        var waitedMs = 0
        while (manager.state.value.root.phase == ConnectionPhase.CONNECTING && waitedMs < 20_000) {
            delay(100L)
            waitedMs += 100
        }
        val root = manager.state.value.root
        try {
            assertEquals("Root must connect via lightweight inspect + piped mountinfo (${root.message})", ConnectionPhase.CONNECTED, root.phase)
            assertEquals(0, root.uid)
            assertEquals(true, root.nativeLoaded)
            assertTrue("mountInfoRawBytes should be recorded", (root.mountInfoRawBytes ?: 0L) > 0L)
            assertTrue("Piped mountinfo should include / and /data", root.mounts.any { it.mountPoint == "/" } && root.mounts.any { it.mountPoint == "/data" })

            val caps = NativeProbe.collect(context)
            val report = DiagnosticsExporter.collectRuntimeReport(
                context = context,
                capabilities = caps,
                privilegedManager = manager,
            )
            assertTrue(report.contains("FTS Files Diagnostic Report"))
            assertTrue(report.contains("Root: phase=CONNECTED"))
            assertTrue(report.contains("nativeLoaded=true"))

            val saved = DiagnosticsExporter.saveReportToFile(context, report).getOrThrow()
            try {
                assertTrue("Saved diagnostic report must exist", saved.file.isFile && saved.file.length() > 200L)
            } finally {
                saved.file.delete()
            }
        } finally {
            manager.disconnectRoot()
        }
    }

    @Test
    fun inputModePersistsAcrossActivityRestartAndErrorReportDialogOpens() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = AppSettingsRepository.getShared(context)
        val originalMode = repo.current.inputInteractionMode
        var activity1: MainActivity? = null
        var activity2: MainActivity? = null
        try {
            repo.update { it.copy(inputInteractionMode = InputInteractionMode.AUTO) }

            activity1 = launchRealMainActivity()
            // AUTO -> DESKTOP via status bar
            composeRule.onNodeWithTag("status_input_mode").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals(InputInteractionMode.DESKTOP, repo.current.inputInteractionMode)

            // Open Settings -> Version Details -> Error Report Dialog
            composeRule.onNodeWithTag("open_settings").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_input_mode_desktop").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("settings_open_version_details").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("version_details_open_error_report").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("error_report_dialog_root").assertIsDisplayed()
            composeRule.onNodeWithTag("error_report_copy").assertIsDisplayed()
            composeRule.onNodeWithTag("error_report_save").assertIsDisplayed()
            finishActivity(activity1)
            activity1 = null

            // Re-launch real MainActivity and verify DESKTOP mode persisted across restart
            activity2 = launchRealMainActivity()
            assertEquals(InputInteractionMode.DESKTOP, repo.current.inputInteractionMode)
            // DESKTOP -> TOUCH via status bar
            composeRule.onNodeWithTag("status_input_mode").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals(InputInteractionMode.TOUCH, repo.current.inputInteractionMode)
        } finally {
            activity1?.let(::finishActivity)
            activity2?.let(::finishActivity)
            repo.update { it.copy(inputInteractionMode = originalMode) }
        }
    }
}
