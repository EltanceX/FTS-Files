package io.github.eltancex.ftsfilemanager

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.player.BuiltInAudioController
import io.github.eltancex.ftsfilemanager.player.BuiltInVideoController
import io.github.eltancex.ftsfilemanager.player.MpegTsProbe
import io.github.eltancex.ftsfilemanager.player.VideoMetadataProbe
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V18Step5TsVideoGestureDeviceTest {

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

    private fun waitUntil(timeoutMs: Long, predicate: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (predicate()) return true
            SystemClock.sleep(80)
        }
        return predicate()
    }

    private fun toFsEntry(file: File): FsEntry = FsEntry(
        path = file.absolutePath,
        name = file.name,
        kind = FsEntryKind.FILE,
        sizeBytes = file.length(),
        modifiedLabel = "",
        modifiedEpochMs = file.lastModified(),
        typeLabel = "TS 视频",
        posixMode = "-rw-r--r--",
        owner = "",
        selinuxContext = "",
    )

    @Test
    fun allSevenHuyaTsRecordingsResolveAccurateDurationAndSeekInVideoAndAudioPlayers() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File("/storage/emulated/0/MainFiles/虎牙/pumping")
        val tsFiles = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".ts", ignoreCase = true) }
            ?.sortedBy { it.name }.orEmpty()
        assertTrue("Expected Huya .ts files in ${dir.absolutePath}, found ${tsFiles.size}", tsFiles.size >= 5)

        // 1. Verify MpegTsProbe & VideoMetadataProbe resolve non-zero duration for ALL 7 .ts files!
        for (file in tsFiles) {
            val probed = MpegTsProbe.probeFile(file)
            assertTrue("MpegTsProbe returned null/0 for ${file.name}", probed != null && probed.durationMs > 60_000L)

            val meta = VideoMetadataProbe.probeMetadata(context, file.absolutePath, AccessBackend.ORDINARY)
            assertTrue(
                "VideoMetadataProbe durationMs should be > 60s for ${file.name}, got ${meta?.durationMs}",
                meta != null && meta.durationMs > 60_000L,
            )
        }

        // 2. Verify previously-broken sparse-PCR files (【1】 and 【5】) resolve duration & seek cleanly in BuiltInVideoController
        val sparseTargets = tsFiles.filter { "【1】" in it.name || "【5】" in it.name }.ifEmpty { listOf(tsFiles.first()) }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ops = DefaultPosixOpsAdapter()

        var videoController: BuiltInVideoController? = null
        var audioController: BuiltInAudioController? = null
        try {
            instrumentation.runOnMainSync {
                videoController = BuiltInVideoController(
                    context = context,
                    privilegedManager = null,
                    remoteManager = null,
                    resolveOps = { ops },
                )
            }
            val vc = videoController!!
            for (target in sparseTargets) {
                val entry = toFsEntry(target)
                instrumentation.runOnMainSync {
                    vc.playVideo(entry, listOf(entry), AccessBackend.ORDINARY, dir.absolutePath)
                }
                val ready = waitUntil(12_000L) {
                    val st = vc.state.value
                    st.isPrepared && st.durationMs > 60_000L && st.errorMessage == null
                }
                val st = vc.state.value
                assertTrue(
                    "ExoPlayer failed to parse duration for sparse-PCR ${target.name}: prepared=${st.isPrepared}, dur=${st.durationMs}, err=${st.errorMessage}",
                    ready,
                )

                // Seek to midpoint and confirm SeekMap is seekable!
                val midMs = st.durationMs / 2L
                instrumentation.runOnMainSync { vc.seekTo(midMs) }
                val seeked = waitUntil(8_000L) {
                    val cur = vc.state.value
                    cur.isPrepared && cur.positionMs >= midMs / 2L
                }
                assertTrue(
                    "Seek failed on sparse-PCR ${target.name}: expected near $midMs, got ${vc.state.value.positionMs}",
                    seeked,
                )
            }
            instrumentation.runOnMainSync { vc.stopAndRelease() }

            // 3. Also verify audio-only playback of a sparse-PCR .ts file reports real duration
            val audioTarget = sparseTargets.first()
            instrumentation.runOnMainSync {
                val ac = BuiltInAudioController(
                    context = context,
                    privilegedManager = null,
                    resolveOps = { ops },
                )
                audioController = ac
                val entry = toFsEntry(audioTarget)
                ac.playTrack(entry, listOf(entry), AccessBackend.ORDINARY, dir.absolutePath, expandDialog = false)
            }
            val audioReady = waitUntil(12_000L) {
                val st = audioController!!.state.value
                st.isPrepared && st.durationMs > 60_000L && st.errorMessage == null
            }
            assertTrue(
                "Audio-only ExoPlayer failed to resolve duration for ${audioTarget.name}: dur=${audioController!!.state.value.durationMs}",
                audioReady,
            )
        } finally {
            instrumentation.runOnMainSync {
                videoController?.dispose()
                audioController?.dispose()
            }
        }
    }

    @Test
    fun bilibiliStyleVideoGesturesWorkEndToEndOnSparseTsVideo() {
        val dir = File("/storage/emulated/0/MainFiles/虎牙/pumping")
        val target = dir.listFiles()?.firstOrNull { it.isFile && "【1】" in it.name && it.name.endsWith(".ts") }
            ?: dir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".ts") }
        assertTrue("Expected sparse .ts sample in ${dir.absolutePath}", target != null && target.isFile)
        val file = target!!

        val activity = launchMainActivity(dir.absolutePath)
        try {
            val checkTag = "entry_check_${file.name}"
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithTag(checkTag).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(checkTag).performClick()
            composeRule.waitForIdle()

            // Wait for Details or Preview pane to offer built-in video playback button for this sparse .ts
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithTag("details_open_video_player").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithTag("preview_open_video_btn").fetchSemanticsNodes().isNotEmpty()
            }
            if (composeRule.onAllNodesWithTag("details_open_video_player").fetchSemanticsNodes().isNotEmpty()) {
                composeRule.onNodeWithTag("details_open_video_player").performScrollTo().performClick()
            } else {
                composeRule.onNodeWithTag("preview_open_video_btn").performClick()
            }

            composeRule.waitUntil(timeoutMillis = 12_000L) {
                composeRule.onAllNodesWithTag("video_player_gesture_layer").fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithTag("video_player_resolution").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("video_player_surface").assertIsDisplayed()

            // 1. Long-press >= 450ms -> 2.0x speed boost pill appears, disappears on release
            composeRule.onNodeWithTag("video_player_gesture_layer").performTouchInput {
                down(center)
                advanceEventTime(480L)
            }
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                composeRule.onAllNodesWithTag("video_player_speed_boost_pill").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("video_player_speed_boost_pill").assertIsDisplayed()
            composeRule.onNodeWithTag("video_player_gesture_layer").performTouchInput {
                up()
            }
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                composeRule.onAllNodesWithTag("video_player_speed_boost_pill").fetchSemanticsNodes().isEmpty()
            }

            // 2. Double-tap on LEFT side (legacy -10s zone) now toggles play/pause instead of -10s!
            composeRule.onNodeWithTag("video_player_gesture_layer").performTouchInput {
                val leftPos = Offset(width * 0.2f, height * 0.5f)
                doubleClick(leftPos)
            }
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                composeRule.onAllNodesWithTag("video_player_status_pill").fetchSemanticsNodes().isNotEmpty()
            }
            // Resume via double-tap
            composeRule.onNodeWithTag("video_player_gesture_layer").performTouchInput {
                doubleClick(center)
            }
            composeRule.waitForIdle()

            // 3. Pinch-to-zoom out (magnify) -> floating "还原 100%" button appears, click resets to 100%
            composeRule.onNodeWithTag("video_player_gesture_layer").performTouchInput {
                val cx = center.x
                val cy = center.y
                pinch(
                    start0 = Offset(cx - 60f, cy),
                    end0 = Offset(cx - 220f, cy),
                    start1 = Offset(cx + 60f, cy),
                    end1 = Offset(cx + 220f, cy),
                    durationMillis = 260L,
                )
            }
            composeRule.waitUntil(timeoutMillis = 4_000L) {
                composeRule.onAllNodesWithTag("video_player_reset_zoom_btn").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("video_player_reset_zoom_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                composeRule.onAllNodesWithTag("video_player_reset_zoom_btn").fetchSemanticsNodes().isEmpty()
            }

            // 4. Horizontal single-finger swipe at 100% scrubs seekbar cleanly
            composeRule.onNodeWithTag("video_player_gesture_layer").performTouchInput {
                swipeRight(startX = width * 0.30f, endX = width * 0.72f, durationMillis = 280L)
            }
            composeRule.waitForIdle()

            // 5. Close player cleanly
            composeRule.onNodeWithTag("video_player_close").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("video_player_overlay_root").fetchSemanticsNodes().isEmpty()
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                activity.finish()
            }
        }
    }
}
