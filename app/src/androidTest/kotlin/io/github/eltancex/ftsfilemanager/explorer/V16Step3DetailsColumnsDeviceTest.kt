package io.github.eltancex.ftsfilemanager.explorer

import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.DetailsColumnConfig
import io.github.eltancex.ftsfilemanager.settings.DetailsColumnId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V16Step3DetailsColumnsDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null
    private var tempProbeDir: File? = null
    private var savedColumnConfig: DetailsColumnConfig? = null

    private fun launchActivity(initialPath: String): MainActivity {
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
                "am start -W --user $userId --activity-clear-task --es ${MainActivity.EXTRA_INITIAL_PATH} $initialPath -n $component",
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
        error("MainActivity did not acquire foreground focus within timeout")
    }

    @After
    fun tearDown() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = AppSettingsRepository.getShared(ctx)
        savedColumnConfig?.let { prev ->
            repo.update { it.copy(detailsColumns = prev) }
        }
        repo.clearSession()
        launchedActivity?.let { act ->
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                if (!act.isFinishing) act.finish()
            }
        }
        tempProbeDir?.deleteRecursively()
    }

    @Test
    fun headerMenuChooserAutoFitAndPersistenceRoundTrip() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = AppSettingsRepository.getShared(ctx)
        savedColumnConfig = repo.current.detailsColumns
        repo.clearSession()
        repo.update { it.copy(detailsColumns = DetailsColumnConfig.DEFAULT) }

        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val probeDir = File(downloads, "fts_v16_step3_probe_${System.currentTimeMillis()}").apply { mkdirs() }
        tempProbeDir = probeDir
        File(probeDir, "alpha.kt").writeText("fun main() {}")
        File(probeDir, "very_long_filename_for_details_header_autofit_check_2026.log").writeText("log content")

        launchActivity(probeDir.absolutePath)

        composeRule.waitUntil(timeoutMillis = 8_000L) {
            composeRule.onAllNodesWithTag("entry_row_alpha.kt").fetchSemanticsNodes().isNotEmpty()
        }

        // 1. Default 4 columns visible; optional columns hidden initially
        composeRule.onNodeWithTag("details_col_header_name").assertIsDisplayed()
        composeRule.onNodeWithTag("details_col_header_modified").assertIsDisplayed()
        composeRule.onNodeWithTag("details_col_header_type").assertIsDisplayed()
        composeRule.onNodeWithTag("details_col_header_size").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("details_col_header_extension").fetchSemanticsNodes().isEmpty())

        // 2. Open Win11 header menu -> verify 名称 locked disabled -> quick toggle 扩展名
        composeRule.onNodeWithTag("details_header_columns_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_entry_header_col_name").assertIsNotEnabled()
        composeRule.onNodeWithTag("menu_entry_header_col_extension").performClick()
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 4_000L) {
            composeRule.onAllNodesWithTag("details_col_header_extension").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(".kt").assertIsDisplayed()

        // 3. Open "其他 (M)..." Column Chooser dialog -> enable 权限 + SELinux, reorder 扩展名 up, confirm
        composeRule.onNodeWithTag("details_header_columns_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_entry_header_more_columns").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("column_chooser_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("col_chooser_check_mode").performClick()
        composeRule.onNodeWithTag("col_chooser_check_selinux").performClick()
        composeRule.onNodeWithTag("col_chooser_row_extension").performClick()
        composeRule.onNodeWithTag("col_chooser_move_up").performClick()
        composeRule.onNodeWithTag("col_chooser_move_up").performClick()
        composeRule.onNodeWithText("确定").performClick()
        composeRule.waitForIdle()

        // Verify persisted config includes extension, mode, selinux and header nodes exist
        val persistedAfterChooser = repo.current.detailsColumns
        assertTrue(persistedAfterChooser.isVisible(DetailsColumnId.EXTENSION))
        assertTrue(persistedAfterChooser.isVisible(DetailsColumnId.MODE))
        assertTrue(persistedAfterChooser.isVisible(DetailsColumnId.SELINUX))
        assertTrue(composeRule.onAllNodesWithTag("details_col_header_mode").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithTag("details_col_header_selinux").fetchSemanticsNodes().isNotEmpty())

        // 4. Trigger "将所有列调整为合适的大小 (A)" via header menu
        composeRule.onNodeWithTag("details_header_columns_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_entry_header_autofit_all").performClick()
        composeRule.waitForIdle()
        val fittedNameWidth = repo.current.detailsColumns.widthDpFor(DetailsColumnId.NAME)
        assertTrue("Auto-fit should widen NAME for long filename, got $fittedNameWidth", fittedNameWidth > 260f)

        // 5. Cold relaunch Activity -> verify customized columns persist across restart
        launchActivity(probeDir.absolutePath)
        composeRule.waitUntil(timeoutMillis = 8_000L) {
            composeRule.onAllNodesWithTag("details_col_header_extension").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("details_col_header_mode").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("details_col_header_selinux").fetchSemanticsNodes().isNotEmpty()
        }

        // 6. Reset defaults via Column Chooser dialog -> verify clean restoration to 4 default columns
        composeRule.onNodeWithTag("details_header_columns_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_entry_header_more_columns").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("col_chooser_reset_btn").performClick()
        composeRule.onNodeWithText("确定").performClick()
        composeRule.waitForIdle()

        val afterReset = repo.current.detailsColumns
        assertEquals(DetailsColumnConfig.DEFAULT.orderedVisibleColumns(), afterReset.orderedVisibleColumns())
        assertFalse(afterReset.isVisible(DetailsColumnId.MODE))
        assertFalse(afterReset.isVisible(DetailsColumnId.SELINUX))
        assertTrue(composeRule.onAllNodesWithTag("details_col_header_selinux").fetchSemanticsNodes().isEmpty())
    }
}
