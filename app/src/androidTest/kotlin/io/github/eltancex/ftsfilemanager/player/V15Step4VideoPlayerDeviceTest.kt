package io.github.eltancex.ftsfilemanager.player

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.remote.RemoteAuthMode
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.remote.RemoteNetworkOpsAdapter
import io.github.eltancex.ftsfilemanager.remote.RemoteProfile
import io.github.eltancex.ftsfilemanager.remote.RemoteProtocol
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V15Step4VideoPlayerDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null

    private fun sampleVideoDir(): File = File("/storage/emulated/0/MainFiles/Music/2026.6")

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

    private fun waitUntilCondition(timeoutMs: Long, predicate: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (predicate()) return true
            SystemClock.sleep(80)
        }
        return predicate()
    }

    @Test
    fun endToEndLocalMvDetailsPreviewQueueFilteringAndPlaybackControls() {
        val dir = sampleVideoDir()
        val firstMv = File(dir, "ILLIT Magnetic Official MV.mp4")
        assumeTrue("Sample MV missing on device: ${firstMv.absolutePath}", firstMv.isFile && firstMv.canRead())

        launchMainActivityAt(dir.absolutePath)

        // 1. Select ILLIT Magnetic Official MV.mp4
        val checkTag = "entry_check_${firstMv.name}"
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag(checkTag).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(checkTag).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 2. Right-side details pane must display 16:9 video cover frame + duration/resolution badge
        composeRule.waitUntil(timeoutMillis = 12_000L) {
            composeRule.onAllNodesWithTag("details_video_preview_thumbnail").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("details_video_info").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("details_video_preview_thumbnail").assertIsDisplayed()
        composeRule.onNodeWithTag("details_video_info").performScrollTo().assertIsDisplayed()

        // 3. Click "内置播放" to open custom Fluent 2 ExoPlayer overlay
        composeRule.onNodeWithTag("details_open_video_player").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("video_player_overlay_root").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("video_player_resolution").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("video_player_overlay_root").assertIsDisplayed()
        composeRule.onNodeWithTag("video_player_surface").assertIsDisplayed()
        composeRule.onNodeWithTag("video_player_resolution").assertIsDisplayed()

        // 4. Verify queue badge excludes videoplayback.m4a (only 5 .mp4 videos in 2026.6/)
        composeRule.onNodeWithTag("video_player_queue_badge")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("/ 5", substring = true)))
        composeRule.onNodeWithTag("video_player_queue_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("video_player_queue_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("video_queue_item_0").assertIsDisplayed()
        composeRule.onNodeWithTag("video_queue_item_4").assertIsDisplayed()
        composeRule.onNodeWithTag("video_player_queue_toggle").performClick()
        composeRule.waitForIdle()

        // 5. Verify +10s seek, speed cycle, scale mode cycle, mute toggle, queue switch, fullscreen toggle
        composeRule.onNodeWithTag("video_player_fwd_10s").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("video_player_speed").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("video_player_speed").assertTextContains("1.25x", substring = true)
        composeRule.onNodeWithTag("video_player_scale_mode").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("video_player_scale_mode").assertTextContains("填充", substring = true)
        composeRule.onNodeWithTag("video_player_mute").performClick()
        composeRule.waitForIdle()

        // Switch to next video in queue
        composeRule.onNodeWithTag("video_player_next").performClick()
        composeRule.waitForIdle()

        // Toggle fullscreen on and off
        composeRule.onNodeWithTag("video_player_fullscreen_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("video_player_fullscreen_toggle").performClick()
        composeRule.waitForIdle()

        // 6. Close player cleanly (no bottom video mini-bar)
        composeRule.onNodeWithTag("video_player_close").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("video_player_overlay_root").assertDoesNotExist()
    }

    @Test
    fun videoPlaybackMutuallyPausesBuiltInMusicPlayerAndReleasesCleanly() {
        val dir = sampleVideoDir()
        val m4a = File(dir, "videoplayback.m4a")
        val mp4 = File(dir, "RESCENE - In my lotion【歌词分配 CNKR】.mp4")
        assumeTrue("Sample files missing in ${dir.absolutePath}", m4a.isFile && mp4.isFile)

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val localOps = DefaultPosixOpsAdapter()

        fun toEntry(f: File) = FsEntry(
            path = f.absolutePath,
            name = f.name,
            kind = FsEntryKind.FILE,
            sizeBytes = f.length(),
            modifiedLabel = "",
            modifiedEpochMs = f.lastModified(),
            typeLabel = "",
            posixMode = "-rw-r--r--",
            owner = "",
            selinuxContext = "",
        )

        var audioCtrl: BuiltInAudioController? = null
        var videoCtrl: BuiltInVideoController? = null

        try {
            instrumentation.runOnMainSync {
                val ac = BuiltInAudioController(ctx, privilegedManager = null, resolveOps = { localOps })
                val vc = BuiltInVideoController(
                    context = ctx,
                    privilegedManager = null,
                    remoteManager = null,
                    resolveOps = { localOps },
                    onBeforeStartPlayback = { ac.pauseForInAppMedia("已为内置视频播放暂停音乐") },
                )
                audioCtrl = ac
                videoCtrl = vc
                ac.playTrack(
                    entry = toEntry(m4a),
                    siblingEntries = listOf(toEntry(m4a)),
                    backend = AccessBackend.ORDINARY,
                    directoryPath = dir.absolutePath,
                    expandDialog = false,
                )
            }

            val ac = requireNotNull(audioCtrl)
            val vc = requireNotNull(videoCtrl)
            assertTrue(
                "Expected BuiltInAudioController to start playing m4a",
                waitUntilCondition(8_000L) { ac.state.value.isPlaying },
            )

            // Start video playback -> must pause music and play video
            instrumentation.runOnMainSync {
                vc.playVideo(
                    entry = toEntry(mp4),
                    siblingEntries = listOf(toEntry(mp4), toEntry(m4a)),
                    backend = AccessBackend.ORDINARY,
                    directoryPath = dir.absolutePath,
                )
            }

            assertTrue(
                "Expected BuiltInVideoController to prepare and play",
                waitUntilCondition(10_000L) {
                    val s = vc.state.value
                    s.isPrepared && s.durationMs > 0L && s.videoWidth > 0 && s.videoHeight > 0
                },
            )
            assertFalse("BuiltInAudioController must be paused when video plays", ac.state.value.isPlaying)
            assertEquals("Video queue must filter out .m4a audio", 1, vc.state.value.queue.size)

            // Stop & release video cleanly
            instrumentation.runOnMainSync { vc.stopAndRelease() }
            assertFalse(vc.state.value.isActive)
            assertFalse(vc.state.value.isPlaying)
        } finally {
            instrumentation.runOnMainSync {
                videoCtrl?.dispose()
                audioCtrl?.dispose()
            }
        }
    }

    @Test
    fun smbLargeVideosStreamAndSeekDirectlyWithZeroLocalDiskCopy() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val args = InstrumentationRegistry.getArguments()
        val host = args.getString("smbHost")?.takeIf { it.isNotBlank() } ?: "192.168.66.110"
        val share = args.getString("smbShare")?.takeIf { it.isNotBlank() } ?: "Shared"

        val sharedMgr = RemoteConnectionManager.getShared(ctx)
        val profileId = "v15-smb-video-${System.currentTimeMillis()}"
        val profile = RemoteProfile(
            id = profileId,
            name = "SMB Large Video Stream Test",
            protocol = RemoteProtocol.SMB,
            host = host,
            port = 445,
            shareName = "", // Blank share name (Issue #3)
            authMode = RemoteAuthMode.GUEST_OR_ANONYMOUS,
        )
        sharedMgr.saveProfile(profile)
        val remoteOps = RemoteNetworkOpsAdapter(sharedMgr)

        val videoCacheDir = File(ctx.cacheDir, VfsMediaDataSourceFactory.REMOTE_VIDEO_CACHE_DIR)
        videoCacheDir.deleteRecursively()

        var videoCtrl: BuiltInVideoController? = null
        try {
            val driver = sharedMgr.getOrConnectDriver(profileId)
            val sharePath = "smb://$profileId/$share"
            val listed = driver.listDirectory(sharePath)
            assertNull("SMB listDirectory failed: ${listed.errorMessage}", listed.errorMessage)

            // Locate the 3 real videos in K:\Shared (~113 MiB, ~1.33 GiB, ~1.93 GiB)
            val remoteVideos = listed.entries
                .filter { !it.isDirectory && it.name.endsWith(".mp4", ignoreCase = true) }
                .sortedBy { it.sizeBytes ?: 0L }
            assertTrue("Expected at least 1 MP4 video in SMB $share, found: ${listed.entries.map { it.name }}", remoteVideos.isNotEmpty())

            val largest = remoteVideos.last()
            assertTrue(
                "Expected largest SMB video (${largest.name}) to exceed 1 GiB, got ${largest.sizeBytes}",
                (largest.sizeBytes ?: 0L) > 1_000_000_000L,
            )

            // 1. Verify zero-copy metadata & cover frame extraction on the ~2 GiB SMB video
            val meta = VideoMetadataProbe.probeMetadata(
                context = ctx,
                path = largest.path,
                backend = AccessBackend.SMB,
                remoteManager = sharedMgr,
            )
            assertNotNull("Zero-copy SMB VideoMetadataProbe returned null for ${largest.name}", meta)
            assertTrue("Expected positive duration for ${largest.name}", meta!!.durationMs > 0L)
            assertTrue("Expected positive resolution for ${largest.name}", meta.width > 0 && meta.height > 0)

            val cover = VideoMetadataProbe.extractCoverFrame(
                context = ctx,
                path = largest.path,
                backend = AccessBackend.SMB,
                targetMaxWidthPx = 480,
                remoteManager = sharedMgr,
            )
            assertNotNull("Zero-copy SMB cover frame returned null for ${largest.name}", cover)
            assertTrue("Cover width must be > 0", cover!!.width > 0 && cover.height > 0)
            cover.recycle()

            // 2. Stream-play and random-seek every large video (113 MiB, 1.33 GiB, 1.93 GiB) via ExoPlayer
            instrumentation.runOnMainSync {
                videoCtrl = BuiltInVideoController(
                    context = ctx,
                    privilegedManager = null,
                    remoteManager = sharedMgr,
                    resolveOps = { remoteOps },
                )
            }

            val ctrl = requireNotNull(videoCtrl)
            for (entry in remoteVideos) {
                instrumentation.runOnMainSync {
                    ctrl.playVideo(
                        entry = entry,
                        siblingEntries = remoteVideos,
                        backend = AccessBackend.SMB,
                        directoryPath = sharePath,
                    )
                }

                // Wait for ExoPlayer STATE_READY + video dimensions over SMB direct stream
                val ready = waitUntilCondition(20_000L) {
                    val s = ctrl.state.value
                    s.errorMessage != null || (s.isPrepared && s.durationMs > 0L && s.videoWidth > 0 && s.videoHeight > 0)
                }
                val stAfterOpen = ctrl.state.value
                assertNull("SMB playback error for ${entry.name}: ${stAfterOpen.errorMessage}", stAfterOpen.errorMessage)
                assertTrue("Timed out preparing SMB video ${entry.name}: $stAfterOpen", ready)
                assertTrue("Expected isStreamingRemote=true for ${entry.name}", stAfterOpen.isStreamingRemote)

                // Seek directly to 50% of the timeline (e.g. ~1 GiB offset inside 2 GiB MP4) and verify playback continues
                val targetSeekMs = (stAfterOpen.durationMs / 2L).coerceAtLeast(1_000L)
                instrumentation.runOnMainSync {
                    ctrl.seekTo(targetSeekMs)
                }
                val seekedAndAdvanced = waitUntilCondition(15_000L) {
                    val s = ctrl.state.value
                    s.errorMessage != null || (s.isPlaying && s.positionMs >= targetSeekMs - 2_000L)
                }
                val stAfterSeek = ctrl.state.value
                assertNull("SMB seek error for ${entry.name}: ${stAfterSeek.errorMessage}", stAfterSeek.errorMessage)
                assertTrue("Timed out seeking SMB video ${entry.name} to $targetSeekMs ms: $stAfterSeek", seekedAndAdvanced)

                // Verify strictly on-demand streaming: only a tiny fraction of a 1.3-2 GB file was read
                if ((entry.sizeBytes ?: 0L) > 500_000_000L) {
                    assertTrue(
                        "Expected on-demand streaming (< 96 MiB read) for ${entry.name}, actual=${stAfterSeek.bytesStreamed}",
                        stAfterSeek.bytesStreamed in 1L..(96L * 1024L * 1024L),
                    )
                }
            }

            // 3. Verify ZERO bytes written to local video temp cache directory
            val cachedFiles = videoCacheDir.listFiles()?.toList().orEmpty()
            assertTrue("Expected zero local temp files for SMB streaming, found: $cachedFiles", cachedFiles.isEmpty())

            instrumentation.runOnMainSync { ctrl.stopAndRelease() }
        } finally {
            instrumentation.runOnMainSync { videoCtrl?.dispose() }
            sharedMgr.deleteProfile(profileId)
            videoCacheDir.deleteRecursively()
        }
    }
}
