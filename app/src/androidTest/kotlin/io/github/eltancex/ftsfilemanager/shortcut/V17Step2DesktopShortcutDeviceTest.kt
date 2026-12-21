package io.github.eltancex.ftsfilemanager.shortcut

import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V17Step2DesktopShortcutDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null
    private var tempDir: File? = null

    private fun launchViaShell(extraArgs: String): MainActivity {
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
                "am start -W --user $userId --activity-clear-task $extraArgs -n $component",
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
        tempDir?.deleteRecursively()
        tempDir = null
    }

    @Test
    fun createShortcutDialogPreviewsLabelAndModesAndRendersAdaptiveBitmaps() {
        // Verify adaptive icon renderer outputs valid 192x192 bitmaps for folder & file types
        val sampleEntries = listOf(
            FsEntry("/storage/emulated/0/Documents", "Documents", FsEntryKind.DIRECTORY, null, "2026-12-21", 0L, "文件夹", "drwxrwx---", "u0", ""),
            FsEntry("/storage/emulated/0/report.pdf", "report.pdf", FsEntryKind.FILE, 1024L, "2026-12-21", 0L, "PDF", "-rw-rw----", "u0", ""),
            FsEntry("/storage/emulated/0/song.mid", "song.mid", FsEntryKind.FILE, 1024L, "2026-12-21", 0L, "MIDI", "-rw-rw----", "u0", ""),
            FsEntry("/data/local/tmp/sys.log", "sys.log", FsEntryKind.FILE, 1024L, "2026-12-21", 0L, "日志", "-rw-r--r--", "root", ""),
        )
        for ((idx, item) in sampleEntries.withIndex()) {
            val backend = if (idx == 3) AccessBackend.ROOT else AccessBackend.ORDINARY
            val bmp = DesktopShortcutIconRenderer.renderAdaptiveShortcutIcon(item, backend)
            assertEquals(DesktopShortcutIconRenderer.ICON_SIZE_PX, bmp.width)
            assertEquals(DesktopShortcutIconRenderer.ICON_SIZE_PX, bmp.height)
            assertFalse(bmp.isRecycled)
            bmp.recycle()
        }

        launchViaShell("--ez ${MainActivity.EXTRA_USE_MOCK_VFS} true")
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("entry_check_Documents").fetchSemanticsNodes().isNotEmpty()
        }

        // Open Create Shortcut dialog for a folder via Command Bar overflow menu
        composeRule.onNodeWithTag("entry_check_Documents").performClick()
        composeRule.onNodeWithTag("cmd_overflow").performClick()
        composeRule.onNodeWithTag("menu_entry_dev_create_shortcut").assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("shortcut_icon_preview").assertIsDisplayed()
        composeRule.onNodeWithTag("shortcut_preview_label").assertTextContains("Documents")
        composeRule.onNodeWithTag("shortcut_label_input").performTextClearance()
        composeRule.onNodeWithTag("shortcut_label_input").performTextInput("我的文档")
        composeRule.onNodeWithTag("shortcut_preview_label").assertTextContains("我的文档")

        // Dismiss folder dialog, then open Create Shortcut for a file via row context menu
        composeRule.onNodeWithText("取消").performClick()
        composeRule.onNodeWithTag("entry_menu_v1-design.md").performClick()
        composeRule.onNodeWithTag("menu_entry_ctx_create_shortcut").assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("shortcut_mode_open_file").assertIsDisplayed()
        composeRule.onNodeWithTag("shortcut_mode_locate_dir").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("shortcut_mode_open_file").performClick()
        composeRule.onNodeWithText("取消").performClick()
    }

    @Test
    fun deepLinkShortcutIntentsNavigateToFolderAndAutoOpenFile() {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "fts-shortcut-probe-${System.currentTimeMillis()}",
        ).apply { mkdirs() }
        tempDir = dir
        val probeFile = File(dir, "hello_shortcut.txt").apply {
            writeText("Hello from FTS desktop shortcut!")
        }

        // 1. Folder shortcut deep-link on real filesystem
        launchViaShell(
            "-a ${DesktopShortcutManager.ACTION_OPEN_SHORTCUT} " +
                "--es ${DesktopShortcutManager.EXTRA_SHORTCUT_PATH} ${dir.absolutePath} " +
                "--es ${DesktopShortcutManager.EXTRA_SHORTCUT_BACKEND} ORDINARY " +
                "--ez ${DesktopShortcutManager.EXTRA_SHORTCUT_IS_DIRECTORY} true",
        )
        composeRule.waitUntil(8_000L) {
            composeRule.onAllNodesWithTag("entry_row_hello_shortcut.txt").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("entry_row_hello_shortcut.txt").assertIsDisplayed()

        // 2. File shortcut deep-link with autoOpenFile=true -> navigates to parent dir and auto-opens in built-in editor
        launchViaShell(
            "-a ${DesktopShortcutManager.ACTION_OPEN_SHORTCUT} " +
                "--es ${DesktopShortcutManager.EXTRA_SHORTCUT_PATH} ${probeFile.absolutePath} " +
                "--es ${DesktopShortcutManager.EXTRA_SHORTCUT_BACKEND} ORDINARY " +
                "--ez ${DesktopShortcutManager.EXTRA_SHORTCUT_IS_DIRECTORY} false " +
                "--ez ${DesktopShortcutManager.EXTRA_SHORTCUT_AUTO_OPEN_FILE} true",
        )
        composeRule.waitUntil(8_000L) {
            composeRule.onAllNodesWithTag("text_editor_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("text_editor_dialog").assertIsDisplayed()
    }
}
