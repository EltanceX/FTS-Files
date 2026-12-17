package io.github.eltancex.ftsfilemanager.player

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V16Step5MusicPlayerDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null

    private fun realMvDir(): File = File("/storage/emulated/0/MainFiles/Music/2026.6")

    private fun fsEntryForFile(file: File): FsEntry = FsEntry(
        path = file.absolutePath,
        name = file.name,
        kind = FsEntryKind.FILE,
        sizeBytes = file.length(),
        modifiedLabel = "2026-12-17",
        modifiedEpochMs = file.lastModified(),
        typeLabel = if (BuiltInFileRouter.isVideoFileName(file.name)) "视频文件" else "音频文件",
        posixMode = "-rw-r--r--",
        owner = "app",
        selinuxContext = "u:object_r:media_rw_data_file:s0",
    )

    private fun launchMainActivityAt(initialPath: String) {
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
                return
            }
            SystemClock.sleep(40)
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

    private fun readText(tag: String): String {
        val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
        return node.config[SemanticsProperties.Text].joinToString("") { it.text }
    }

    @Test
    fun exoPlayerAudioOnlyCorePlaysRealMvVideoMixesAndControlsRelativeVolume() {
        val dir = realMvDir()
        val files = dir.listFiles()?.filter { it.isFile && it.canRead() }?.sortedBy { it.name }.orEmpty()
        val mp4Files = files.filter { BuiltInFileRouter.isVideoFileName(it.name) }
        assumeTrue("Real MV test folder missing on device: ${dir.absolutePath}", mp4Files.isNotEmpty())

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val entries = files.map(::fsEntryForFile)
        val targetVideo = entries.first { BuiltInFileRouter.isVideoFileName(it.name) }

        var persistedAllowConcurrent: Boolean? = null
        var persistedVolume: Float? = null

        val controller = BuiltInAudioController(
            context = context,
            privilegedManager = null,
            resolveOps = { DefaultPosixOpsAdapter() },
            initialAllowConcurrentPlayback = false,
            initialRelativeVolume = 1.0f,
            onPersistAudioSettings = { allow, vol ->
                persistedAllowConcurrent = allow
                persistedVolume = vol
            },
        )
        try {
            instrumentation.runOnMainSync {
                controller.playTrack(targetVideo, entries, AccessBackend.ORDINARY, dir.absolutePath)
            }

            // Wait for ExoPlayer audio-only core to prepare the MP4 video track
            val deadline = SystemClock.elapsedRealtime() + 8_000L
            while (SystemClock.elapsedRealtime() < deadline && !controller.state.value.isPrepared) {
                SystemClock.sleep(60)
            }
            val prepared = controller.state.value
            assertNull("Unexpected ExoPlayer error: ${prepared.errorMessage}", prepared.errorMessage)
            assertTrue("Video audio-only track should prepare cleanly", prepared.isPrepared)
            assertTrue("Expected video audio-only flag true", prepared.isCurrentTrackVideoAudioOnly)
            assertTrue("Duration should be > 10s, got ${prepared.durationMs}", prepared.durationMs > 10_000L)
            assertTrue("Mixed directory queue should include multiple media items", prepared.queue.size >= 2)
            assertEquals(1.0f, prepared.relativeVolume, 0.001f)
            assertFalse(prepared.allowConcurrentPlayback)

            // Wait briefly for async video cover frame extraction
            val artDeadline = SystemClock.elapsedRealtime() + 4_000L
            while (SystemClock.elapsedRealtime() < artDeadline && controller.state.value.albumArt == null) {
                SystemClock.sleep(60)
            }
            assertTrue("Video audio-only mode should extract video cover artwork", controller.state.value.albumArt != null)

            // Test independent relative volume control, mute/unmute, concurrent mixing toggle & seek
            instrumentation.runOnMainSync {
                controller.setRelativeVolume(0.45f, persist = true)
                controller.setAllowConcurrentPlayback(true)
                controller.seekTo(12_000L)
            }
            SystemClock.sleep(250)

            val updated = controller.state.value
            assertEquals(0.45f, updated.relativeVolume, 0.01f)
            assertEquals(45, updated.displayedVolumePercent)
            assertTrue(updated.allowConcurrentPlayback)
            assertEquals(true, persistedAllowConcurrent)
            assertEquals(0.45f, persistedVolume ?: -1f, 0.01f)
            assertTrue("Seek position should advance near 12000ms, got ${updated.positionMs}", updated.positionMs >= 10_000L)

            // Toggle mute -> 0% -> unmute -> back to 45%
            instrumentation.runOnMainSync { controller.toggleMute() }
            assertEquals(0, controller.state.value.displayedVolumePercent)
            assertTrue(controller.state.value.isMuted)

            instrumentation.runOnMainSync { controller.toggleMute() }
            assertEquals(45, controller.state.value.displayedVolumePercent)
            assertFalse(controller.state.value.isMuted)

            // Switch to next item in mixed audio/video queue
            instrumentation.runOnMainSync { controller.nextTrack() }
            val nextDeadline = SystemClock.elapsedRealtime() + 8_000L
            while (SystemClock.elapsedRealtime() < nextDeadline &&
                (controller.state.value.currentEntry?.path == targetVideo.path || !controller.state.value.isPrepared)
            ) {
                SystemClock.sleep(60)
            }
            assertNull(controller.state.value.errorMessage)
            assertTrue("Next track in mixed queue should prepare cleanly", controller.state.value.isPrepared)

            instrumentation.runOnMainSync { controller.stopAndRelease() }
            assertFalse(controller.state.value.isActive)
        } finally {
            instrumentation.runOnMainSync { controller.dispose() }
        }
    }

    @Test
    fun endToEndVideoAudioOnlyRelativeVolumeAndConcurrentMixingWorkInExplorerUi() {
        val dir = realMvDir()
        val targetFile = File(dir, "506079897-1-208.mp4")
        assumeTrue("Sample MP4 missing on device: ${targetFile.absolutePath}", targetFile.isFile && targetFile.canRead())

        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val settingsRepo = AppSettingsRepository.getShared(ctx)
        // Start from clean default audio settings
        settingsRepo.update { it.copy(allowConcurrentAudioPlayback = false, audioRelativeVolume = 1.0f) }

        try {
            launchMainActivityAt(dir.absolutePath)

            // 1. Select the MP4 file via checkbox
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithTag("entry_check_${targetFile.name}").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("entry_check_${targetFile.name}").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            // 2. Click "仅播音频" from Details Pane (or Preview Pane if active)
            val detailsBtnPresent = composeRule.onAllNodesWithTag("details_open_video_audio_only").fetchSemanticsNodes().isNotEmpty()
            if (detailsBtnPresent) {
                composeRule.onNodeWithTag("details_open_video_audio_only").performScrollTo().performClick()
            } else {
                composeRule.waitUntil(timeoutMillis = 6_000L) {
                    composeRule.onAllNodesWithTag("preview_open_video_audio_only").fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onNodeWithTag("preview_open_video_audio_only").performClick()
            }

            // 3. Verify Music Player Dialog opens with Video Audio-Only badge, 100% volume & concurrent switch
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithTag("audio_player_dialog_root").fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithTag("audio_video_only_badge").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("audio_video_only_badge").assertIsDisplayed()
            composeRule.onNodeWithTag("audio_volume_slider").assertIsDisplayed()
            assertEquals("100%", readText("audio_volume_percent"))

            // 4. Tap middle of relative volume slider -> volume drops to ~40%-60% and persists
            composeRule.onNodeWithTag("audio_volume_slider").performTouchInput {
                click(Offset(width * 0.5f, height * 0.5f))
            }
            composeRule.waitForIdle()
            val midVolPercent = readText("audio_volume_percent").removeSuffix("%").toInt()
            assertTrue("Expected volume around 50%, got $midVolPercent%", midVolPercent in 35..65)

            // 5. Toggle mute button -> 0% -> unmute -> restored
            composeRule.onNodeWithTag("audio_volume_mute_btn").performClick()
            composeRule.waitForIdle()
            assertEquals("0%", readText("audio_volume_percent"))
            composeRule.onNodeWithTag("audio_volume_mute_btn").performClick()
            composeRule.waitForIdle()
            assertEquals("$midVolPercent%", readText("audio_volume_percent"))

            // 6. Toggle concurrent playback mixing switch ON and verify persisted in AppSettingsRepository
            composeRule.onNodeWithTag("audio_concurrent_switch").performClick()
            composeRule.waitForIdle()
            assertTrue(
                "allowConcurrentAudioPlayback must persist to AppSettingsRepository",
                settingsRepo.current.allowConcurrentAudioPlayback,
            )
            assertTrue(
                "audioRelativeVolume must persist near $midVolPercent%",
                settingsRepo.current.audioRelativeVolume in 0.30f..0.70f,
            )

            // 7. Minimize to bottom mini-bar, expand back, and stop cleanly
            composeRule.onNodeWithTag("audio_minimize_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("audio_mini_bar").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("audio_mini_bar").assertIsDisplayed()

            composeRule.onNodeWithTag("audio_mini_expand_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("audio_player_dialog_root").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("audio_stop_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("audio_player_dialog_root").fetchSemanticsNodes().isEmpty() &&
                    composeRule.onAllNodesWithTag("audio_mini_bar").fetchSemanticsNodes().isEmpty()
            }
        } finally {
            // Restore clean default settings after device test
            settingsRepo.update { it.copy(allowConcurrentAudioPlayback = false, audioRelativeVolume = 1.0f) }
        }
    }
}
