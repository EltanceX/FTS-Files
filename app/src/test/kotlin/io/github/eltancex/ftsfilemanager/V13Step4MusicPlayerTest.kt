package io.github.eltancex.ftsfilemanager

import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.player.AudioPlaybackSpeed
import io.github.eltancex.ftsfilemanager.player.AudioQueueLogic
import io.github.eltancex.ftsfilemanager.player.AudioRepeatMode
import io.github.eltancex.ftsfilemanager.player.AudioTimeFormat
import io.github.eltancex.ftsfilemanager.player.PreviousTrackAction
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class V13Step4MusicPlayerTest {

    private fun sampleFile(name: String, path: String = "/storage/emulated/0/Music/$name", size: Long = 4_096_000L): FsEntry =
        FsEntry(
            path = path,
            name = name,
            kind = FsEntryKind.FILE,
            sizeBytes = size,
            modifiedEpochMs = 0L,
            modifiedLabel = "2026-12-11 17:00",
            typeLabel = "文件",
            posixMode = "-rw-r--r--",
            owner = "u0_a258:media_rw",
            selinuxContext = "u:object_r:fuse:s0",
        )

    @Test
    fun audioAndVideoIconCategoriesAreDistinctAndComprehensive() {
        val audioNames = listOf("song.mp3", "lossless.flac", "voice.m4a", "track.aac", "theme.ogg", "pcm.wav", "chat.opus", "score.mid")
        audioNames.forEach { name ->
            assertEquals("$name should map to AUDIO icon", FileIconCategory.AUDIO, sampleFile(name).iconCategory)
            assertTrue("$name should be recognized as audio", BuiltInFileRouter.isAudioFileName(name))
        }

        val videoNames = listOf("clip.mp4", "movie.mkv", "capture.mov", "web.webm", "old.avi", "stream.flv")
        videoNames.forEach { name ->
            assertEquals("$name should map to VIDEO icon", FileIconCategory.VIDEO, sampleFile(name).iconCategory)
            assertFalse("$name should not be misrouted to audio player", BuiltInFileRouter.isAudioFileName(name))
        }

        val imageNames = listOf("cover.jpg", "icon.png", "banner.webp", "photo.heic")
        imageNames.forEach { name ->
            assertEquals("$name should map to IMAGE icon", FileIconCategory.IMAGE, sampleFile(name).iconCategory)
        }
    }

    @Test
    fun builtInRouterRoutesAudioWithSettingsToggleAndPrivilegedProtection() {
        val mp3 = sampleFile("Track01.MP3")

        // Default setting: openAudioWithBuiltInPlayer = true -> built-in audio player
        val defaultDecision = BuiltInFileRouter.resolveDefaultOpen(mp3, AccessBackend.ORDINARY, AppSettings())
        assertEquals(FileOpenAction.AUDIO_PLAYER, defaultDecision.action)

        // When user disables built-in audio player on ordinary storage -> external chooser
        val disabledSettings = AppSettings(openAudioWithBuiltInPlayer = false)
        val extDecision = BuiltInFileRouter.resolveDefaultOpen(mp3, AccessBackend.ORDINARY, disabledSettings)
        assertEquals(FileOpenAction.EXTERNAL, extDecision.action)

        // Security invariant: Root / Shizuku audio files NEVER leak to external apps even when toggle is off or external rule saved
        val rootDisabledDecision = BuiltInFileRouter.resolveDefaultOpen(mp3, AccessBackend.ROOT, disabledSettings)
        assertEquals(FileOpenAction.AUDIO_PLAYER, rootDisabledDecision.action)

        val externalSavedRule = AppSettings(
            defaultOpenRules = mapOf(
                "mp3" to DefaultOpenTarget.ExternalApp("com.example.player", ".Main", "External Player"),
            ),
        )
        val shizukuRuleDecision = BuiltInFileRouter.resolveDefaultOpen(mp3, AccessBackend.SHIZUKU, externalSavedRule)
        assertEquals(FileOpenAction.AUDIO_PLAYER, shizukuRuleDecision.action)

        // Explicit BuiltIn AUDIO_PLAYER rule works even when global toggle is false
        val builtInRule = AppSettings(
            openAudioWithBuiltInPlayer = false,
            defaultOpenRules = mapOf("mp3" to DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.AUDIO_PLAYER)),
        )
        val ruleDecision = BuiltInFileRouter.resolveDefaultOpen(mp3, AccessBackend.ORDINARY, builtInRule)
        assertEquals(FileOpenAction.AUDIO_PLAYER, ruleDecision.action)
        assertEquals("mp3", ruleDecision.matchedRuleKey)
    }

    @Test
    fun settingsRepositoryPersistsOpenAudioWithBuiltInPlayer() {
        val tmpDir = Files.createTempDirectory("fts_audio_settings").toFile()
        try {
            val repo1 = AppSettingsRepository(tmpDir)
            assertTrue(repo1.current.openAudioWithBuiltInPlayer)

            repo1.update {
                it.copy(
                    openAudioWithBuiltInPlayer = false,
                    defaultOpenRules = mapOf("flac" to DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.AUDIO_PLAYER)),
                )
            }

            val repo2 = AppSettingsRepository(tmpDir)
            assertFalse(repo2.current.openAudioWithBuiltInPlayer)
            assertEquals(
                DefaultOpenTarget.BuiltIn(BuiltInOpenTarget.AUDIO_PLAYER),
                repo2.current.defaultOpenRules["flac"],
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun audioQueueLogicHandlesLoopSingleShuffleSpeedAndFormatting() {
        val cover = sampleFile("Folder.jpg")
        val video = sampleFile("Clip.mp4")
        val t1 = sampleFile("01_Alpha.mp3")
        val t2 = sampleFile("02_Beta.m4a")
        val t3 = sampleFile("03_Gamma.aac")
        val siblings = listOf(cover, t1, video, t2, t3)

        val (queue, startIdx) = AudioQueueLogic.buildSiblingAudioQueue(t2, siblings)
        assertEquals(listOf(t1, t2, t3), queue)
        assertEquals(1, startIdx)

        // List loop wraps around
        assertEquals(2, AudioQueueLogic.resolveNextIndex(1, 3, AudioRepeatMode.LIST_LOOP, fromCompletion = true))
        assertEquals(0, AudioQueueLogic.resolveNextIndex(2, 3, AudioRepeatMode.LIST_LOOP, fromCompletion = true))

        // Single loop repeats on completion, advances on manual next
        assertEquals(1, AudioQueueLogic.resolveNextIndex(1, 3, AudioRepeatMode.SINGLE_LOOP, fromCompletion = true))
        assertEquals(2, AudioQueueLogic.resolveNextIndex(1, 3, AudioRepeatMode.SINGLE_LOOP, fromCompletion = false))

        // Shuffle never picks the exact same index when queueSize > 1
        for (cur in 0 until 3) {
            val picked = AudioQueueLogic.resolveNextIndex(cur, 3, AudioRepeatMode.SHUFFLE, fromCompletion = false) { 0 }
            assertNotEquals(cur, picked)
        }

        // Previous restarts current if > 3 seconds, otherwise switches to previous wrapping around
        assertEquals(
            PreviousTrackAction.RestartCurrent,
            AudioQueueLogic.resolvePreviousAction(1, 3, currentPositionMs = 4_500L, repeatMode = AudioRepeatMode.LIST_LOOP),
        )
        assertEquals(
            PreviousTrackAction.SwitchTo(2),
            AudioQueueLogic.resolvePreviousAction(0, 3, currentPositionMs = 1_200L, repeatMode = AudioRepeatMode.LIST_LOOP),
        )

        // Speed presets & formatting
        assertEquals(1.25f, AudioPlaybackSpeed.nextSpeed(1.0f), 0.001f)
        assertEquals(0.75f, AudioPlaybackSpeed.nextSpeed(2.0f), 0.001f)
        assertEquals("1.0x", AudioPlaybackSpeed.formatLabel(1.0f))
        assertEquals("1.25x", AudioPlaybackSpeed.formatLabel(1.25f))

        // Time formatting
        assertEquals("00:00", AudioTimeFormat.formatDuration(0L))
        assertEquals("03:05", AudioTimeFormat.formatDuration(185_000L))
        assertEquals("1:02:09", AudioTimeFormat.formatDuration(3_729_000L))

        // Technical summary
        assertEquals(
            "MP3 · 320 kbps · 44.1 kHz",
            AudioQueueLogic.formatTechSummary("mp3", "audio/mpeg", 320_000, 44_100),
        )
        assertEquals(
            "FLAC · 48 kHz",
            AudioQueueLogic.formatTechSummary("flac", "audio/flac", null, 48_000),
        )
    }
}
