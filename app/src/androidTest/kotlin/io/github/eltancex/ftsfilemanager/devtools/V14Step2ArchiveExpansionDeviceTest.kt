package io.github.eltancex.ftsfilemanager.devtools

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.archive.ArchiveCompressionLevel
import io.github.eltancex.ftsfilemanager.archive.ArchiveCreateOptions
import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.archive.ArchivePasswordRequiredException
import io.github.eltancex.ftsfilemanager.archive.ZipEncryptionType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random

@RunWith(AndroidJUnit4::class)
class V14Step2ArchiveExpansionDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun launchMainActivity(initialPath: String): MainActivity {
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
                "am start -W --user $userId --activity-clear-task --es ${MainActivity.EXTRA_INITIAL_PATH} $initialPath -n $component",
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
                    candidate.setTurnScreenOn(true)
                    candidate.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    launched = candidate
                }
            }
            if (launched == null) SystemClock.sleep(40)
        }
        return requireNotNull(launched) { "MainActivity did not acquire focus" }
    }

    @Test
    fun realDeviceMultiFormat7zBz2XzAndEncryptedSplitZipEngineRoundTrip() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sandbox = File(context.filesDir, "v14_step2_eng_${System.nanoTime()}").apply { mkdirs() }
        try {
            val engine = ArchiveEngine()
            val payloadDir = File(sandbox, "data").apply { mkdirs() }
            val randomBytes = ByteArray(180 * 1024).also { Random(1234L).nextBytes(it) }
            File(payloadDir, "random.bin").writeBytes(randomBytes)
            File(payloadDir, "notes.txt").writeText("Android 16 真机压缩测试 7z/bz2/xz/split-zip")

            // 1. Encrypted Split ZIP (AES-256 + 64 KiB volumes)
            val splitOutDir = File(sandbox, "split_out").apply { mkdirs() }
            val splitZip = File(splitOutDir, "vault.zip")
            val splitRes = engine.createArchive(
                sourcePaths = listOf(payloadDir.absolutePath),
                outputArchivePath = splitZip.absolutePath,
                format = ArchiveFormat.ZIP,
                options = ArchiveCreateOptions(
                    compressionLevel = ArchiveCompressionLevel.STORE,
                    password = "PadPassword#1",
                    zipEncryption = ZipEncryptionType.AES_256,
                    splitSizeBytes = ArchiveCreateOptions.MIN_ZIP_SPLIT_BYTES,
                ),
            )
            assertTrue("Expected >= 3 volumes, got ${splitRes.createdVolumePaths.size}", splitRes.createdVolumePaths.size >= 3)
            val listed = engine.listEntries(splitZip.absolutePath, password = "PadPassword#1")
            assertTrue(listed.isEncrypted)
            assertTrue(listed.isSplitArchive)

            try {
                engine.extractArchive(splitZip.absolutePath, File(sandbox, "bad_out").absolutePath, password = "wrong")
                fail("Wrong password should be rejected on device")
            } catch (e: ArchivePasswordRequiredException) {
                assertTrue(e.wrongPassword)
            }

            val splitExtracted = File(sandbox, "split_extracted")
            engine.extractArchive(splitZip.absolutePath, splitExtracted.absolutePath, password = "PadPassword#1")
            assertArrayEquals(randomBytes, File(splitExtracted, "data/random.bin").readBytes())
            assertEquals("Android 16 真机压缩测试 7z/bz2/xz/split-zip", File(splitExtracted, "data/notes.txt").readText())

            // 2. 7Z (LZMA2), TAR.BZ2, TAR.XZ round-trip on Android runtime
            for (fmt in listOf(ArchiveFormat.SEVEN_Z, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ)) {
                val outArc = File(sandbox, "pack_${fmt.name}${fmt.defaultExtension}")
                engine.createArchive(
                    sourcePaths = listOf(payloadDir.absolutePath),
                    outputArchivePath = outArc.absolutePath,
                    format = fmt,
                    options = ArchiveCreateOptions(compressionLevel = ArchiveCompressionLevel.FAST),
                )
                assertTrue(outArc.isFile && outArc.length() > 0L)
                val extDir = File(sandbox, "ext_${fmt.name}")
                engine.extractArchive(outArc.absolutePath, extDir.absolutePath)
                assertArrayEquals(randomBytes, File(extDir, "data/random.bin").readBytes())
                assertEquals("Android 16 真机压缩测试 7z/bz2/xz/split-zip", File(extDir, "data/notes.txt").readText())
            }
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun uiCreateEncryptedSplitZipAndUnlockExtractDialogFlow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sandbox = File(context.filesDir, "v14_step2_ui_${System.nanoTime()}").apply { mkdirs() }
        val blobBytes = ByteArray(150 * 1024).also { Random(77L).nextBytes(it) }
        File(sandbox, "secret_blob.bin").writeBytes(blobBytes)

        val activity = launchMainActivity(sandbox.absolutePath)
        try {
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching {
                    composeRule.onNodeWithText("secret_blob.bin").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // Select file -> open Create Archive dialog via overflow menu
            composeRule.onNodeWithText("secret_blob.bin").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cmd_overflow").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("打包压缩 (.zip / .7z / .tar.*)").performClick()
            composeRule.waitForIdle()

            // Verify 7Z / TAR.BZ2 / TAR.XZ buttons exist, then configure encrypted Split ZIP
            composeRule.onNodeWithTag("pack_format_SEVEN_Z").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("pack_format_TAR_BZ2").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("pack_format_TAR_XZ").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("pack_format_ZIP").performScrollTo().performClick()
            composeRule.onNodeWithTag("pack_level_STORE").performScrollTo().performClick()
            composeRule.onNodeWithTag("pack_enc_AES_256").performScrollTo().performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("pack_password_input").performScrollTo().performTextInput("UiPass42")
            composeRule.onNodeWithTag("pack_split_switch").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("pack_split_unit_KIB").performScrollTo().performClick()
            composeRule.onNodeWithTag("pack_split_size_input").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("pack_split_size_input").performTextInput("64")
            composeRule.onNodeWithTag("pack_archive_name").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("pack_archive_name").performTextInput("ui_vault")
            composeRule.waitForIdle()

            composeRule.onNodeWithText("开始压缩").performClick()

            // Wait for split files (.z01 + .zip) to appear on disk
            val outZip = File(sandbox, "ui_vault.zip")
            val outZ01 = File(sandbox, "ui_vault.z01")
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                outZip.isFile && outZ01.isFile
            }

            // Open the newly created encrypted split ZIP in Archive Browser dialog
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching {
                    composeRule.onNodeWithText("ui_vault.zip").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithText("ui_vault.zip").performClick()
            composeRule.waitForIdle()
            if (composeRule.onAllNodesWithTag("archive_extract_password").fetchSemanticsNodes().isEmpty()) {
                instrumentation.runOnMainSync {
                    val now = SystemClock.uptimeMillis()
                    activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0))
                }
                composeRule.waitForIdle()
            }
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("archive_extract_password").fetchSemanticsNodes().isNotEmpty()
            }

            // Try wrong password -> error displayed
            composeRule.onNodeWithTag("archive_extract_password").performTextInput("BadPass")
            composeRule.onNodeWithText("解压全部").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("archive_extract_error").fetchSemanticsNodes().isNotEmpty()
            }

            // Enter correct password -> extract succeeds
            composeRule.onNodeWithTag("archive_extract_password").performTextClearance()
            composeRule.onNodeWithTag("archive_extract_password").performTextInput("UiPass42")
            composeRule.onNodeWithText("解压全部").performClick()

            val extractedFile = File(sandbox, "ui_vault/secret_blob.bin")
            composeRule.waitUntil(timeoutMillis = 8_000L) {
                extractedFile.isFile && extractedFile.length() == blobBytes.size.toLong()
            }
            assertArrayEquals(blobBytes, extractedFile.readBytes())
        } finally {
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
            sandbox.deleteRecursively()
        }
    }
}
