package io.github.eltancex.ftsfilemanager.player

import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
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
import org.junit.rules.TemporaryFolder

class V15Step4VideoPlayerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun entry(name: String, kind: FsEntryKind = FsEntryKind.FILE, size: Long = 20_000_000L): FsEntry =
        FsEntry(
            path = "/storage/emulated/0/MainFiles/Music/2026.6/$name",
            name = name,
            kind = kind,
            sizeBytes = if (kind == FsEntryKind.DIRECTORY) null else size,
            modifiedLabel = "2026-06-01 12:00",
            modifiedEpochMs = 1780315200000L,
            typeLabel = if (kind == FsEntryKind.DIRECTORY) "文件夹" else "视频文件",
            posixMode = "-rw-r--r--",
            owner = "u0_a1:media_rw",
            selinuxContext = "u:object_r:fuse:s0",
        )

    @Test
    fun siblingVideoQueueFiltersOutAudioAndDirectoriesPreservingOrder() {
        val dir = entry("SubFolder", kind = FsEntryKind.DIRECTORY)
        val audio = entry("videoplayback.m4a", size = 4_800_000L)
        val v1 = entry("506079897-1-208.mp4", size = 66_000_000L)
        val v2 = entry("ILLIT Magnetic Official MV.mp4", size = 23_000_000L)
        val v3 = entry("NewJeans Bubble Gum Official MV.mp4", size = 43_000_000L)
        val cover = entry("cover.jpg", size = 500_000L)

        val siblings = listOf(dir, v1, audio, v2, cover, v3)
        val (queue, idx) = VideoQueueLogic.buildSiblingVideoQueue(v2, siblings)

        assertEquals(3, queue.size)
        assertEquals(listOf(v1.name, v2.name, v3.name), queue.map { it.name })
        assertEquals(1, idx)
        assertFalse(queue.any { it.name.endsWith(".m4a") })
        assertEquals(2, VideoQueueLogic.resolveNextIndex(idx, queue.size))
        assertEquals(0, VideoQueueLogic.resolveNextIndex(2, queue.size))
        assertEquals(0, VideoQueueLogic.resolvePreviousIndex(idx, queue.size))
        assertEquals(2, VideoQueueLogic.resolvePreviousIndex(0, queue.size))
        assertNull(VideoQueueLogic.resolveNextIndex(0, 1))
    }

    @Test
    fun durationMetadataSpeedAndScaleFormattingWorks() {
        assertEquals("00:00", VideoTimeFormat.formatDuration(0L))
        assertEquals("03:24", VideoTimeFormat.formatDuration(204_000L))
        assertEquals("1:05:09", VideoTimeFormat.formatDuration(3_909_000L))

        assertEquals("1920×1080", VideoMetadataFormatter.formatResolution(1920, 1080))
        assertNull(VideoMetadataFormatter.formatResolution(0, 1080))
        assertEquals("03:24 · 1920×1080", VideoMetadataFormatter.formatCompactBadge(204_000L, 1920, 1080))

        val summary = VideoMetadataFormatter.formatFullSummary(
            durationMs = 204_000L,
            width = 1920,
            height = 1080,
            bitrateBps = 8_500_000,
            mimeType = "video/mp4",
        )
        assertNotNull(summary)
        assertTrue(summary!!.contains("03:24"))
        assertTrue(summary.contains("1920×1080"))
        assertTrue(summary.contains("8.5 Mbps"))
        assertTrue(summary.contains("video/mp4"))

        assertEquals(1.25f, VideoPlaybackSpeed.nextSpeed(1.0f), 0.001f)
        assertEquals(0.5f, VideoPlaybackSpeed.nextSpeed(2.0f), 0.001f)
        assertEquals("1.0x", VideoPlaybackSpeed.formatLabel(1.0f))
        assertEquals("1.25x", VideoPlaybackSpeed.formatLabel(1.25f))

        assertEquals(VideoScaleMode.FILL, VideoScaleMode.FIT.next())
        assertEquals(VideoScaleMode.ORIGINAL, VideoScaleMode.FILL.next())
        assertEquals(VideoScaleMode.FIT, VideoScaleMode.ORIGINAL.next())
    }

    @Test
    fun routerRoutesVideosToBuiltInPlayerAndProtectsPrivilegedPaths() {
        val mp4 = entry("12月7日.mp4", size = 2_068_797_658L)
        val mkv = entry("clip.MKV", size = 500_000_000L)
        val m4a = entry("videoplayback.m4a", size = 4_800_000L)

        assertTrue(BuiltInFileRouter.isVideoFileName(mp4.name))
        assertTrue(BuiltInFileRouter.isVideoFileName(mkv.name))
        assertFalse(BuiltInFileRouter.isVideoFileName(m4a.name))
        assertTrue(BuiltInFileRouter.isAudioFileName(m4a.name))

        // Default enabled -> VIDEO_PLAYER across Ordinary, SMB, and Root
        val defaultSettings = AppSettings()
        assertEquals(
            FileOpenAction.VIDEO_PLAYER,
            BuiltInFileRouter.resolveDefaultOpen(mp4, AccessBackend.ORDINARY, defaultSettings).action,
        )
        assertEquals(
            FileOpenAction.VIDEO_PLAYER,
            BuiltInFileRouter.resolveDefaultOpen(mp4, AccessBackend.SMB, defaultSettings).action,
        )
        assertEquals(
            FileOpenAction.VIDEO_PLAYER,
            BuiltInFileRouter.resolveDefaultOpen(mp4, AccessBackend.ROOT, defaultSettings).action,
        )

        // Disabled -> Ordinary & SMB fall back to EXTERNAL, Root STILL stays in-app VIDEO_PLAYER
        val disabledSettings = AppSettings(openVideoWithBuiltInPlayer = false)
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(mp4, AccessBackend.ORDINARY, disabledSettings).action,
        )
        assertEquals(
            FileOpenAction.EXTERNAL,
            BuiltInFileRouter.resolveDefaultOpen(mp4, AccessBackend.SMB, disabledSettings).action,
        )
        assertEquals(
            FileOpenAction.VIDEO_PLAYER,
            BuiltInFileRouter.resolveDefaultOpen(mp4, AccessBackend.ROOT, disabledSettings).action,
        )

        // Saved external rule must NEVER leak Root/Shizuku video files
        val extRuleSettings = AppSettings(
            defaultOpenRules = mapOf(
                "mp4" to DefaultOpenTarget.ExternalApp("org.videolan.vlc", ".MainActivity", "VLC"),
            ),
        )
        assertEquals(
            FileOpenAction.EXTERNAL_COMPONENT,
            BuiltInFileRouter.resolveDefaultOpen(mp4, AccessBackend.ORDINARY, extRuleSettings).action,
        )
        assertEquals(
            FileOpenAction.VIDEO_PLAYER,
            BuiltInFileRouter.resolveDefaultOpen(mp4, AccessBackend.ROOT, extRuleSettings).action,
        )
    }

    @Test
    fun settingsRepositoryPersistsVideoToggleAndBuiltInRule() {
        val dir = tempFolder.newFolder("settings_v15_step4")
        val repo1 = AppSettingsRepository(dir)
        assertTrue(repo1.current.openVideoWithBuiltInPlayer)

        repo1.update {
            it.copy(
                openVideoWithBuiltInPlayer = false,
                defaultOpenRules = mapOf("mkv" to DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.VIDEO_PLAYER)),
            )
        }

        val repo2 = AppSettingsRepository(dir)
        assertFalse(repo2.current.openVideoWithBuiltInPlayer)
        assertEquals(
            DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.VIDEO_PLAYER),
            repo2.current.defaultOpenRules["mkv"],
        )
    }
}
