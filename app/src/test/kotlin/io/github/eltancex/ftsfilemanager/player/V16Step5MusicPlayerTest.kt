package io.github.eltancex.ftsfilemanager.player

import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class V16Step5MusicPlayerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun entry(name: String, isDir: Boolean = false): FsEntry = FsEntry(
        path = "/storage/emulated/0/Music/$name",
        name = name,
        kind = if (isDir) FsEntryKind.DIRECTORY else FsEntryKind.FILE,
        sizeBytes = if (isDir) null else 10_000_000L,
        modifiedLabel = "2026-12-17",
        modifiedEpochMs = 1_700_000_000_000L,
        typeLabel = if (isDir) "文件夹" else "媒体文件",
        posixMode = "-rw-r--r--",
        owner = "app",
        selinuxContext = "u:object_r:media_rw_data_file:s0",
    )

    @Test
    fun relativeVolumeAndDuckingMathClampsAndMultipliesAccurately() {
        assertEquals(1.0f, AudioVolumeAndFocusMath.clampRelativeVolume(Float.NaN), 0.0001f)
        assertEquals(0.0f, AudioVolumeAndFocusMath.clampRelativeVolume(-0.3f), 0.0001f)
        assertEquals(1.0f, AudioVolumeAndFocusMath.clampRelativeVolume(2.5f), 0.0001f)
        assertEquals(0.65f, AudioVolumeAndFocusMath.clampRelativeVolume(0.65f), 0.0001f)

        // Normal unmuted, unducked
        assertEquals(1.0f, AudioVolumeAndFocusMath.computeEffectiveVolume(1.0f, isMuted = false, isDucked = false), 0.0001f)
        assertEquals(0.60f, AudioVolumeAndFocusMath.computeEffectiveVolume(0.60f, isMuted = false, isDucked = false), 0.0001f)

        // Ducked multiplies relative volume by DUCK_MULTIPLIER (0.25)
        assertEquals(0.15f, AudioVolumeAndFocusMath.computeEffectiveVolume(0.60f, isMuted = false, isDucked = true), 0.0001f)

        // Muted always yields 0 even when ducked or volume > 0
        assertEquals(0.0f, AudioVolumeAndFocusMath.computeEffectiveVolume(0.80f, isMuted = true, isDucked = false), 0.0001f)
        assertEquals(0.0f, AudioVolumeAndFocusMath.computeEffectiveVolume(0.80f, isMuted = true, isDucked = true), 0.0001f)

        // Display labels
        assertEquals("100%", AudioVolumeAndFocusMath.formatVolumePercent(1.0f, isMuted = false))
        assertEquals("42%", AudioVolumeAndFocusMath.formatVolumePercent(0.424f, isMuted = false))
        assertEquals("0%", AudioVolumeAndFocusMath.formatVolumePercent(0.75f, isMuted = true))

        // Focus policy for concurrent playback mixing
        assertTrue(AudioVolumeAndFocusMath.shouldRequestSystemAudioFocus(allowConcurrentPlayback = false))
        assertTrue(AudioVolumeAndFocusMath.shouldReactToSystemAudioFocusChange(allowConcurrentPlayback = false))
        assertFalse(AudioVolumeAndFocusMath.shouldRequestSystemAudioFocus(allowConcurrentPlayback = true))
        assertFalse(AudioVolumeAndFocusMath.shouldReactToSystemAudioFocusChange(allowConcurrentPlayback = true))
    }

    @Test
    fun siblingQueueIncludesVideosWhenOpenedFromVideoAudioOnlyAndKeepsAudioOnlyOtherwise() {
        val dir = entry("subdir", isDir = true)
        val song1 = entry("01_track.m4a")
        val mv1 = entry("02_live_mv.mp4")
        val note = entry("readme.txt")
        val song2 = entry("03_encore.flac")
        val mv2 = entry("04_stage.mkv")
        val siblings = listOf(dir, song1, mv1, note, song2, mv2)

        // Opening an audio file keeps classic audio-only sibling queue
        val (audioQueue, audioIdx) = AudioQueueLogic.buildSiblingAudioQueue(song1, siblings)
        assertEquals(listOf(song1, song2), audioQueue)
        assertEquals(0, audioIdx)

        // Opening a video file in audio-only mode queues both audio and video files in directory order
        val (mixedQueue, videoIdx) = AudioQueueLogic.buildSiblingAudioQueue(mv1, siblings)
        assertEquals(listOf(song1, mv1, song2, mv2), mixedQueue)
        assertEquals(1, videoIdx)

        val videoState = AudioPlayerUiState(
            isActive = true,
            queue = mixedQueue,
            currentIndex = videoIdx,
            relativeVolume = 0.72f,
        )
        assertTrue(videoState.isCurrentTrackVideoAudioOnly)
        assertEquals(72, videoState.displayedVolumePercent)

        val mutedState = videoState.copy(isMuted = true)
        assertEquals(0, mutedState.displayedVolumePercent)
    }

    @Test
    fun settingsRepositoryPersistsConcurrentAudioPlaybackAndRelativeVolume() {
        val dir = tempFolder.newFolder("v16_step5_audio_settings")
        val repo1 = AppSettingsRepository(dir)
        assertFalse(repo1.current.allowConcurrentAudioPlayback)
        assertEquals(1.0f, repo1.current.audioRelativeVolume, 0.0001f)

        repo1.update {
            it.copy(
                allowConcurrentAudioPlayback = true,
                audioRelativeVolume = 0.55f,
                defaultOpenRules = mapOf("mp4" to DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.AUDIO_PLAYER)),
            )
        }

        val repo2 = AppSettingsRepository(dir)
        assertTrue(repo2.current.allowConcurrentAudioPlayback)
        assertEquals(0.55f, repo2.current.audioRelativeVolume, 0.001f)

        // Saved built-in AUDIO_PLAYER rule on .mp4 routes to AUDIO_PLAYER even on Ordinary & Root
        val mp4 = entry("concert.mp4")
        val decision = BuiltInFileRouter.resolveDefaultOpen(mp4, AccessBackend.ORDINARY, repo2.current)
        assertEquals(io.github.eltancex.ftsfilemanager.open.FileOpenAction.AUDIO_PLAYER, decision.action)
    }

    @Test
    fun defaultAppSettingsKeepStandardFocusAndFullRelativeVolume() {
        val defaults = AppSettings()
        assertFalse(defaults.allowConcurrentAudioPlayback)
        assertEquals(1.0f, defaults.audioRelativeVolume, 0.0001f)
    }
}
