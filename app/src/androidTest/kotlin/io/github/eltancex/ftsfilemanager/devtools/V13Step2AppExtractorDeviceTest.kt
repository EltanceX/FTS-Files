package io.github.eltancex.ftsfilemanager.devtools

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class V13Step2AppExtractorDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun extractsRealUserAndSystemAppsAndSplitBundleIfPresent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val apps = AppExtractorEngine.queryInstalledApps(context)
        assertTrue("QUERY_ALL_PACKAGES should return many apps, got ${apps.size}", apps.size >= 10)

        val selfApp = apps.firstOrNull { it.packageName == context.packageName }
        assertNotNull("Own app must be listed in installed apps", selfApp)
        requireNotNull(selfApp)
        assertTrue("Own app should be a user app", !selfApp.isSystemApp)

        val systemApp = apps.firstOrNull {
            it.isSystemApp && !it.isSplitApk && File(it.baseApkPath).canRead() && it.totalApkBytes in 1024L..(40L * 1024L * 1024L)
        } ?: apps.firstOrNull { it.isSystemApp && File(it.baseApkPath).canRead() }
        assertNotNull("Device should have at least one readable system app", systemApp)
        requireNotNull(systemApp)

        val splitApp = apps.firstOrNull { app ->
            app.isSplitApk &&
                app.totalApkBytes in 1024L..(64L * 1024L * 1024L) &&
                app.allSourcePaths.all { File(it).canRead() }
        }

        val outDir = File(context.cacheDir, "v13_step2_apk_extract_${System.nanoTime()}").apply { mkdirs() }
        try {
            val targets = buildList {
                add(selfApp)
                add(systemApp)
                if (splitApp != null && splitApp.packageName != selfApp.packageName && splitApp.packageName != systemApp.packageName) {
                    add(splitApp)
                }
            }
            val res = AppExtractorEngine.extractBatch(
                apps = targets,
                targetDir = outDir,
                splitMode = SplitExtractMode.BUNDLE_APKS,
            )
            assertEquals("All real extracted apps should succeed (${res.items})", targets.size, res.succeededCount)

            val selfOut = File(requireNotNull(res.items[0].outputPath))
            assertTrue(selfOut.isFile && selfOut.length() > 100_000L)
            val selfInfo = ApkInspector.inspect(context, selfOut.absolutePath)
            assertNotNull("Extracted self APK must parse cleanly", selfInfo)
            assertEquals(context.packageName, selfInfo?.packageName)

            val sysOut = File(requireNotNull(res.items[1].outputPath))
            assertTrue(sysOut.isFile && sysOut.length() > 1024L)
            if (!systemApp.isSplitApk) {
                val sysInfo = ApkInspector.inspect(context, sysOut.absolutePath)
                assertEquals(systemApp.packageName, sysInfo?.packageName)
            }

            if (splitApp != null && res.items.size >= 3) {
                val bundleOut = File(requireNotNull(res.items[2].outputPath))
                assertTrue("Split app should export as .apks", bundleOut.name.endsWith(".apks"))
                ZipFile(bundleOut).use { zf ->
                    val count = zf.entries().asSequence().count()
                    assertEquals(splitApp.apkFileCount, count)
                }
            }
        } finally {
            outDir.deleteRecursively()
        }
    }

    @Test
    fun appExtractorDialogOpensFromSidebarFiltersAndShowsSelfPackage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>()
                .forEach { it.finish() }
        }
        SystemClock.sleep(150)

        val pkg = instrumentation.targetContext.packageName
        val component = "$pkg/${MainActivity::class.java.name}"
        val userId = Process.myUid() / 100_000
        val out = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(
                "am start -W --user $userId --activity-clear-task -n $component",
            ),
        ).bufferedReader().use { it.readText() }
        check(out.lineSequence().any { it.trim() == "Status: ok" }) { "Launch failed: $out" }

        var launched: MainActivity? = null
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline && launched == null) {
            instrumentation.runOnMainSync {
                val candidate = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .firstOrNull { !it.isFinishing && it.hasWindowFocus() }
                if (candidate != null) {
                    candidate.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    launched = candidate
                }
            }
            if (launched == null) SystemClock.sleep(40)
        }
        val activity = requireNotNull(launched)
        try {
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("tree_open_app_extractor").assertDoesNotExist()
            composeRule.onNodeWithTag("cmd_overflow").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("menu_entry_dev_app_extractor").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("app_extractor_dialog_root").assertIsDisplayed()

            // Wait for background PackageManager scan to populate list
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                runCatching {
                    composeRule.onNodeWithTag("app_extractor_list").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            composeRule.onNodeWithTag("app_extractor_tab_system").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("app_extractor_tab_user").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("app_extractor_search").performTextInput("ftsfilemanager")
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("app_extractor_row_$pkg").assertIsDisplayed()
        } finally {
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
        }
    }
}
