package io.github.eltancex.ftsfilemanager.explorer

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import java.io.File

@RunWith(AndroidJUnit4::class)
class V14IconsAndMultiSelectionStatsDeviceTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null
    private lateinit var testRoot: File

    @Before
    fun setUpFixtureAndLaunch() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        testRoot = File("/storage/emulated/0/Download/_fts_v14_multistat_test")
        if (testRoot.exists()) testRoot.deleteRecursively()
        val folderA = File(testRoot, "folder_a").apply { mkdirs() }
        val subA = File(folderA, "sub_a").apply { mkdirs() }
        val folderB = File(testRoot, "folder_b").apply { mkdirs() }

        // folder_a total = 4096 + 8192 + 4096 = 16384 B
        File(folderA, "alpha.bin").writeBytes(ByteArray(4096) { 0x11 })
        File(folderA, "beta.bin").writeBytes(ByteArray(8192) { 0x22 })
        File(subA, "nested.bin").writeBytes(ByteArray(4096) { 0x33 })
        // folder_b total = 20480 B
        File(folderB, "gamma.bin").writeBytes(ByteArray(20480) { 0x44 })
        // top-level archive + split apk = 10240 + 6144 = 16384 B
        // Grand total = 16384 + 20480 + 16384 = 53248 B = 52.0 KB
        File(testRoot, "bundle_archive.7z").writeBytes(ByteArray(10240) { 0x55 })
        File(testRoot, "installer_pkg.apks").writeBytes(ByteArray(6144) { 0x66 })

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
                "am start -W --user $userId --activity-clear-task --es ${MainActivity.EXTRA_INITIAL_PATH} ${testRoot.absolutePath} -n $component",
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
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        launchedActivity?.let { activity ->
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
        }
        launchedActivity = null
        if (::testRoot.isInitialized && testRoot.exists()) {
            testRoot.deleteRecursively()
        }
    }

    @Test
    fun multiSelectFilesAndFoldersShowsRecursiveTotalSizeInStatusBarDetailsPaneAndPropertiesDialog() {
        val activity = requireNotNull(launchedActivity)

        // Wait until directory entries are rendered
        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithText("bundle_archive.7z").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("installer_pkg.apks").assertIsDisplayed()
        composeRule.onNodeWithText("folder_a").assertIsDisplayed()
        composeRule.onNodeWithText("folder_b").assertIsDisplayed()

        // Press Ctrl+A to select all 4 items (2 folders + 2 files)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val now = SystemClock.uptimeMillis()
            activity.dispatchKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, 0, KeyEvent.META_CTRL_ON),
            )
            activity.dispatchKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A, 0, KeyEvent.META_CTRL_ON),
            )
        }

        // 1. Before manual click, status bar shows pending prompt without auto-scanning folders
        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithText("已选中 4 项 (16.0 KiB + 2 个文件夹，点击统计)", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("已选中 4 项 (16.0 KiB + 2 个文件夹，点击统计)", substring = true).assertIsDisplayed()

        // 2. Click status summary to trigger recursive calculation on demand
        composeRule.onNodeWithTag("status_summary").performClick()

        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithText("已选中 4 项 (共 52.0 KiB)", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("已选中 4 项 (共 52.0 KiB)", substring = true).assertIsDisplayed()

        // 3. Details pane (on tablet landscape) shows total size card + recursive counts
        if (composeRule.onAllNodesWithText("所选总大小").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithTag("details_multi_size_card").assertIsDisplayed()
            composeRule.onNodeWithText("6 个文件 · 3 个文件夹", substring = true).assertIsDisplayed()
        }

        // 3. Command Bar Properties button is enabled for multi-selection and opens MultiProperties dialog
        composeRule.onNodeWithTag("cmd_properties").assertIsEnabled().performClick()
        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithText("多选属性与总大小 · 4 个项目").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("多选属性与总大小 · 4 个项目").assertIsDisplayed()

        // Wait for exact byte total inside the MultiProperties dialog: 52.0 KiB (53,248 字节)
        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithText("52.0 KiB (53,248 字节)", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("52.0 KiB (53,248 字节)", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("6 个文件，3 个文件夹", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("multi_props_items_list").assertIsDisplayed()

        // Dismiss cleanly
        composeRule.onNodeWithText("关闭").performClick()
        composeRule.waitForIdle()
    }
}
