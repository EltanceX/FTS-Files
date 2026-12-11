package io.github.eltancex.ftsfilemanager.player

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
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
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class V13Step4MusicPlayerDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun synthesizeSineWav(file: File, durationSeconds: Double = 2.5, freqHz: Double = 440.0) {
        val sampleRate = 44_100
        val numSamples = (sampleRate * durationSeconds).toInt()
        val dataBytes = numSamples * 2 // 16-bit mono PCM
        val out = ByteArrayOutputStream(44 + dataBytes)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataBytes)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16) // PCM fmt chunk size
            putShort(1) // AudioFormat = PCM
            putShort(1) // Mono
            putInt(sampleRate)
            putInt(sampleRate * 2) // ByteRate
            putShort(2) // BlockAlign
            putShort(16) // BitsPerSample
            put("data".toByteArray())
            putInt(dataBytes)
        }
        out.write(header.array())
        val pcm = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until numSamples) {
            val sample = (sin(2.0 * PI * freqHz * i / sampleRate) * 6000.0).toInt().toShort()
            pcm.putShort(sample)
        }
        out.write(pcm.array())
        file.writeBytes(out.toByteArray())
    }

    private fun fsEntryForFile(file: File): FsEntry = FsEntry(
        path = file.absolutePath,
        name = file.name,
        kind = FsEntryKind.FILE,
        sizeBytes = file.length(),
        modifiedLabel = "2026-12-11",
        modifiedEpochMs = file.lastModified(),
        typeLabel = "音频文件",
        posixMode = "-rw-r--r--",
        owner = "app",
        selinuxContext = "u:object_r:app_data_file:s0",
    )

    @Test
    fun audioControllerPreparesPlaysSeeksChangesSpeedAndPlaysRealMusicLibraryIfPresent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dir = File(context.cacheDir, "v13_step4_wav_${System.nanoTime()}").apply { mkdirs() }
        val wav1 = File(dir, "tone_a.wav")
        val wav2 = File(dir, "tone_b.wav")
        synthesizeSineWav(wav1, durationSeconds = 3.0, freqHz = 440.0)
        synthesizeSineWav(wav2, durationSeconds = 3.0, freqHz = 523.25)

        val controller = BuiltInAudioController(
            context = context,
            privilegedManager = null,
            resolveOps = { DefaultPosixOpsAdapter() },
        )
        try {
            val e1 = fsEntryForFile(wav1)
            val e2 = fsEntryForFile(wav2)
            instrumentation.runOnMainSync {
                controller.playTrack(e1, listOf(e1, e2), AccessBackend.ORDINARY, dir.absolutePath)
            }

            // Wait for MediaPlayer prepare + playback start
            val deadline = SystemClock.elapsedRealtime() + 5_000L
            while (SystemClock.elapsedRealtime() < deadline && !controller.state.value.isPrepared) {
                SystemClock.sleep(50)
            }
            val preparedState = controller.state.value
            assertNull("Unexpected playback error: ${preparedState.errorMessage}", preparedState.errorMessage)
            assertTrue("WAV track should prepare cleanly", preparedState.isPrepared)
            assertTrue("Duration should be >= 2500ms, got ${preparedState.durationMs}", preparedState.durationMs >= 2_500L)

            // Seek to 1200ms and change speed to 1.5x
            instrumentation.runOnMainSync {
                controller.seekTo(1_200L)
                controller.setPlaybackSpeed(1.5f)
            }
            SystemClock.sleep(250)
            assertEquals(1.5f, controller.state.value.playbackSpeed, 0.01f)
            assertTrue("Position should reflect seek (>= 1000ms), got ${controller.state.value.positionMs}", controller.state.value.positionMs >= 1_000L)

            // Switch to next track in queue
            instrumentation.runOnMainSync { controller.nextTrack() }
            val nextDeadline = SystemClock.elapsedRealtime() + 5_000L
            while (SystemClock.elapsedRealtime() < nextDeadline &&
                (controller.state.value.currentEntry?.path != wav2.absolutePath || !controller.state.value.isPrepared)
            ) {
                SystemClock.sleep(50)
            }
            assertEquals(wav2.absolutePath, controller.state.value.currentEntry?.path)
            assertTrue("Second track should prepare cleanly", controller.state.value.isPrepared)

            // Also verify against real user library /storage/emulated/0/MainFiles/Music/ when accessible
            val realMusicDir = File("/storage/emulated/0/MainFiles/Music")
            val realAudioFiles = realMusicDir.listFiles()
                ?.filter { it.isFile && BuiltInFileRouter.isAudioFileName(it.name) && it.canRead() }
                ?.sortedBy { it.name }
                .orEmpty()
            if (realAudioFiles.isNotEmpty()) {
                val realEntries = realAudioFiles.map(::fsEntryForFile)
                val mp3Target = realEntries.firstOrNull { it.extensionLower == "mp3" } ?: realEntries.first()
                instrumentation.runOnMainSync {
                    controller.playTrack(mp3Target, realEntries, AccessBackend.ORDINARY, realMusicDir.absolutePath)
                }
                val realDeadline = SystemClock.elapsedRealtime() + 6_000L
                while (SystemClock.elapsedRealtime() < realDeadline &&
                    (!controller.state.value.isPrepared || controller.state.value.currentEntry?.path != mp3Target.path)
                ) {
                    SystemClock.sleep(60)
                }
                val realState = controller.state.value
                android.util.Log.i(
                    "FtsAudioDeviceTest",
                    "Real music verified: title=${realState.displayTitle} dur=${realState.durationMs}ms queue=${realState.queue.size} art=${realState.albumArt != null} err=${realState.errorMessage}",
                )
                assertNull("Real music playback error: ${realState.errorMessage}", realState.errorMessage)
                assertTrue("Real music track should prepare cleanly", realState.isPrepared)
                assertTrue("Real music duration should be > 0ms", realState.durationMs > 0L)
            }

            instrumentation.runOnMainSync { controller.stopAndRelease() }
            assertFalse("Stopped controller should be inactive", controller.state.value.isActive)
        } finally {
            instrumentation.runOnMainSync { controller.dispose() }
            dir.deleteRecursively()
        }
    }

    @Test
    fun musicPlayerDialogMinimizesToMiniBarAndContinuesAcrossDirectorySwitch() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dumpScreenshots = InstrumentationRegistry.getArguments().getString("dumpScreenshots") == "true"

        val wavA = File(context.filesDir, "v13_music_probe_a.wav")
        val wavB = File(context.filesDir, "v13_music_probe_b.wav")
        synthesizeSineWav(wavA, durationSeconds = 6.0, freqHz = 440.0)
        synthesizeSineWav(wavB, durationSeconds = 6.0, freqHz = 587.33)

        fun maybeDump(name: String) {
            if (!dumpScreenshots) return
            val bmp = instrumentation.uiAutomation.takeScreenshot() ?: return
            try {
                File(context.cacheDir, "$name.png").outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } finally {
                bmp.recycle()
            }
        }

        try {
            instrumentation.runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .forEach { it.finish() }
            }
            SystemClock.sleep(150)

            val pkg = context.packageName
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
                    launched = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<MainActivity>()
                        .firstOrNull()
                    launched?.setTurnScreenOn(true)
                    launched?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                if (launched == null) SystemClock.sleep(80)
            }
            assertNotNull("MainActivity must resume", launched)
            composeRule.waitForIdle()

            // Navigate to 应用私有目录 (context.filesDir) where probe wavs live
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("nav_tree_app_private").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("nav_tree_app_private").performClick()
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching { composeRule.onNodeWithText("v13_music_probe_a.wav").assertIsDisplayed(); true }.getOrDefault(false)
            }
            composeRule.onNodeWithText("v13_music_probe_a.wav").performClick()
            composeRule.waitForIdle()

            // Ensure Details Pane is open, then launch Built-in Music Player from Details Pane
            if (composeRule.onAllNodesWithTag("details_open_audio_player").fetchSemanticsNodes().isEmpty()) {
                if (composeRule.onAllNodesWithTag("cmd_details_pane").fetchSemanticsNodes().isNotEmpty()) {
                    composeRule.onNodeWithTag("cmd_details_pane").performClick()
                    composeRule.waitForIdle()
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("details_open_audio_player").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("details_open_audio_player").performClick()
            composeRule.waitForIdle()

            // Verify Music Player Dialog opens and controls work
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("audio_player_dialog_root").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("audio_track_title").assertIsDisplayed()
            composeRule.onNodeWithTag("audio_seek_bar").assertIsDisplayed()
            SystemClock.sleep(300)
            maybeDump("music_step4_dialog")

            // Cycle playback speed & repeat mode, then switch to next track
            composeRule.onNodeWithTag("audio_speed_btn").performClick()
            composeRule.onNodeWithTag("audio_repeat_btn").performClick()
            composeRule.onNodeWithTag("audio_next_btn").performClick()
            composeRule.waitForIdle()
            SystemClock.sleep(250)

            // Minimize dialog -> bottom collapsible mini-bar must appear
            composeRule.onNodeWithTag("audio_minimize_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 4_000L) {
                composeRule.onAllNodesWithTag("audio_mini_bar").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("audio_mini_bar").assertIsDisplayed()
            SystemClock.sleep(250)
            maybeDump("music_step4_minibar")

            // Navigate to another directory while music continues playing -> mini-bar must persist!
            if (composeRule.onAllNodesWithTag("nav_tree_internal_storage").fetchSemanticsNodes().isNotEmpty()) {
                composeRule.onNodeWithTag("nav_tree_internal_storage").performClick()
                composeRule.waitForIdle()
                SystemClock.sleep(250)
            }
            composeRule.onNodeWithTag("audio_mini_bar").assertIsDisplayed()

            // Expand back to full dialog and stop cleanly
            composeRule.onNodeWithTag("audio_mini_expand_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 4_000L) {
                composeRule.onAllNodesWithTag("audio_player_dialog_root").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("audio_stop_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 4_000L) {
                composeRule.onAllNodesWithTag("audio_player_dialog_root").fetchSemanticsNodes().isEmpty() &&
                    composeRule.onAllNodesWithTag("audio_mini_bar").fetchSemanticsNodes().isEmpty()
            }
        } finally {
            wavA.delete()
            wavB.delete()
        }
    }
}
