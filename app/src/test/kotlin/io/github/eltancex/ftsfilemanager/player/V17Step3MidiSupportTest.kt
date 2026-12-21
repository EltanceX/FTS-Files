package io.github.eltancex.ftsfilemanager.player

import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.FileOpenAction
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class V17Step3MidiSupportTest {

    @Test
    fun midiExtensionsAndSoundFontRouterRecognition() {
        for (name in listOf("Closer.mid", "Unravel.MIDI", "classic.rmi", "score.smf")) {
            assertTrue("$name should be recognized as audio", BuiltInFileRouter.isAudioFileName(name))
            assertTrue("$name should be recognized as MIDI", BuiltInFileRouter.isMidiFileName(name))
            assertFalse("$name is not a SoundFont", BuiltInFileRouter.isSoundFontFileName(name))

            val decision = BuiltInFileRouter.resolveDefaultOpen(
                entry = dummyFile(name),
                backend = AccessBackend.ORDINARY,
                settings = AppSettings(),
            )
            assertEquals(FileOpenAction.AUDIO_PLAYER, decision.action)
        }

        assertTrue(BuiltInFileRouter.isSoundFontFileName("FluidR3_GM.sf2"))
        assertTrue(BuiltInFileRouter.isSoundFontFileName("GeneralUser.SF2"))
        assertFalse(BuiltInFileRouter.isAudioFileName("FluidR3_GM.sf2"))
        assertFalse(BuiltInFileRouter.isMidiFileName("FluidR3_GM.sf2"))
        assertFalse(BuiltInFileRouter.isMidiFileName("song.mp3"))
    }

    @Test
    fun smfParserSingleTrackConstantTempo() {
        val trackEvents = ByteArrayOutputStream().apply {
            // Delta 0: Track Name "Test Song"
            writeMetaEvent(0, 0x03, "Test Song".toByteArray(StandardCharsets.UTF_8))
            // Delta 0: Copyright "(c) FTS"
            writeMetaEvent(0, 0x02, "(c) FTS".toByteArray(StandardCharsets.UTF_8))
            // Delta 0: Instrument Name "Acoustic Grand Piano"
            writeMetaEvent(0, 0x04, "Acoustic Grand Piano".toByteArray(StandardCharsets.UTF_8))
            // Delta 0: Tempo 500,000 us/quarter (120 BPM)
            writeMetaEvent(0, 0x51, byteArrayOf(0x07, 0xA1.toByte(), 0x20))
            // 3 notes spanning 4 quarter notes (4 * 480 = 1920 ticks = 2000 ms)
            writeVlq(0); write(byteArrayOf(0x90.toByte(), 60, 100))
            writeVlq(480); write(byteArrayOf(0x80.toByte(), 60, 0))
            writeVlq(0); write(byteArrayOf(0x90.toByte(), 64, 100))
            writeVlq(480); write(byteArrayOf(0x80.toByte(), 64, 0))
            writeVlq(0); write(byteArrayOf(0x90.toByte(), 67, 100))
            writeVlq(960); write(byteArrayOf(0x80.toByte(), 67, 0))
            // End of Track
            writeMetaEvent(0, 0x2F, ByteArray(0))
        }.toByteArray()

        val smf = buildSmf(format = 0, ppqn = 480, tracks = listOf(trackEvents))
        val meta = SmfMetadataParser.parse(smf)

        assertTrue(meta.isValidSmf)
        assertFalse(meta.isRiffWrapped)
        assertEquals(0, meta.format)
        assertEquals(1, meta.trackCount)
        assertEquals(480, meta.ticksPerQuarterNote)
        assertEquals(120, meta.initialBpm)
        assertEquals(2000L, meta.durationMs)
        assertEquals("Test Song", meta.title)
        assertEquals("(c) FTS", meta.copyright)
        assertEquals(listOf("Acoustic Grand Piano"), meta.instrumentNames)
        assertEquals(3, meta.noteCount)
        assertEquals("MIDI Type 0 · 1 轨 · 120 BPM", meta.formatTechSummary())
    }

    @Test
    fun smfParserMultiTrackTempoMapChange() {
        // Track 0: tempo 120 BPM at tick 0 -> 500 ms for 480 ticks; then 60 BPM (1,000,000 us) at tick 480
        val tempoTrack = ByteArrayOutputStream().apply {
            writeMetaEvent(0, 0x51, byteArrayOf(0x07, 0xA1.toByte(), 0x20)) // 500,000 us
            writeMetaEvent(480, 0x51, byteArrayOf(0x0F, 0x42, 0x40)) // 1,000,000 us
            writeMetaEvent(0, 0x2F, ByteArray(0))
        }.toByteArray()

        // Track 1: note from tick 0 to tick 960 -> 500 ms + 1000 ms = 1500 ms
        val noteTrack = ByteArrayOutputStream().apply {
            writeVlq(0); write(byteArrayOf(0x90.toByte(), 60, 110))
            writeVlq(960); write(byteArrayOf(0x80.toByte(), 60, 0))
            writeMetaEvent(0, 0x2F, ByteArray(0))
        }.toByteArray()

        val smf = buildSmf(format = 1, ppqn = 480, tracks = listOf(tempoTrack, noteTrack))
        val meta = SmfMetadataParser.parse(smf)

        assertTrue(meta.isValidSmf)
        assertEquals(1, meta.format)
        assertEquals(2, meta.trackCount)
        assertEquals(120, meta.initialBpm)
        assertEquals(1500L, meta.durationMs)
        assertEquals(1, meta.noteCount)
    }

    @Test
    fun smfParserRiffRmidUnwrapping() {
        val track = ByteArrayOutputStream().apply {
            writeMetaEvent(0, 0x51, byteArrayOf(0x07, 0xA1.toByte(), 0x20))
            writeVlq(0); write(byteArrayOf(0x90.toByte(), 60, 96))
            writeVlq(1920); write(byteArrayOf(0x80.toByte(), 60, 0))
            writeMetaEvent(0, 0x2F, ByteArray(0))
        }.toByteArray()
        val innerSmf = buildSmf(format = 0, ppqn = 480, tracks = listOf(track))
        val riffBytes = wrapInRiffRmid(innerSmf)

        val extracted = SmfMetadataParser.extractSmfBytes(riffBytes)
        assertNotNull(extracted)
        assertEquals(innerSmf.size, extracted!!.size)

        val meta = SmfMetadataParser.parse(riffBytes)
        assertTrue(meta.isValidSmf)
        assertTrue(meta.isRiffWrapped)
        assertEquals(2000L, meta.durationMs)
    }

    @Test
    fun smfParserMalformedBytesReturnsInvalid() {
        assertFalse(SmfMetadataParser.parse(ByteArray(0)).isValidSmf)
        assertFalse(SmfMetadataParser.parse("NOT_A_MIDI_FILE_12345".toByteArray()).isValidSmf)
        assertNull(SmfMetadataParser.extractSmfBytes(byteArrayOf(1, 2, 3, 4)))
    }

    @Test
    fun midiSoundFontPathPersistedInAppSettingsRepository() {
        val tempDir = Files.createTempDirectory("fts_midi_settings_test").toFile()
        try {
            val repo1 = AppSettingsRepository(tempDir)
            assertNull(repo1.current.midiSoundFontPath)

            val sf2 = "/storage/emulated/0/SoundFonts/FluidR3_GM.sf2"
            repo1.update { it.copy(midiSoundFontPath = sf2) }

            val repo2 = AppSettingsRepository(tempDir)
            assertEquals(sf2, repo2.current.midiSoundFontPath)

            repo2.update { it.copy(midiSoundFontPath = null) }
            val repo3 = AppSettingsRepository(tempDir)
            assertNull(repo3.current.midiSoundFontPath)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun midiQueueBuilderIncludesSiblingMidiFilesAndExcludesSoundFont() {
        val target = dummyFile("Closer.mid")
        val siblings = listOf(
            dummyFile("Closer.mid"),
            dummyFile("Summer.midi"),
            dummyFile("Classic.rmi"),
            dummyFile("Score.smf"),
            dummyFile("FluidR3_GM.sf2"),
            dummyFile("MidiPack.zip"),
            dummyFile("Track.mp3"),
        )
        val (queue, idx) = AudioQueueLogic.buildSiblingAudioQueue(target, siblings)
        assertEquals(0, idx)
        assertEquals(
            listOf("Closer.mid", "Summer.midi", "Classic.rmi", "Score.smf", "Track.mp3"),
            queue.map { it.name },
        )
    }

    private fun dummyFile(name: String): FsEntry = FsEntry(
        name = name,
        path = "/storage/emulated/0/MainFiles/Music/MIDI/$name",
        kind = FsEntryKind.FILE,
        sizeBytes = 4096L,
        modifiedEpochMs = 1_700_000_000_000L,
        modifiedLabel = "2026-12-21 09:00",
        typeLabel = "MIDI 音频",
        posixMode = "0644",
        owner = "u0_a100",
        selinuxContext = "u:object_r:fuse:s0",
    )

    private fun buildSmf(format: Int, ppqn: Int, tracks: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("MThd".toByteArray(StandardCharsets.US_ASCII))
        out.writeUInt32BE(6)
        out.writeUInt16BE(format)
        out.writeUInt16BE(tracks.size)
        out.writeUInt16BE(ppqn)
        for (trk in tracks) {
            out.write("MTrk".toByteArray(StandardCharsets.US_ASCII))
            out.writeUInt32BE(trk.size)
            out.write(trk)
        }
        return out.toByteArray()
    }

    private fun wrapInRiffRmid(smf: ByteArray): ByteArray {
        val dataChunkSize = smf.size
        val pad = dataChunkSize and 1
        val riffPayloadSize = 4 + 8 + dataChunkSize + pad
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(StandardCharsets.US_ASCII))
        out.writeUInt32LE(riffPayloadSize)
        out.write("RMID".toByteArray(StandardCharsets.US_ASCII))
        out.write("data".toByteArray(StandardCharsets.US_ASCII))
        out.writeUInt32LE(dataChunkSize)
        out.write(smf)
        if (pad != 0) out.write(0)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeMetaEvent(delta: Int, type: Int, data: ByteArray) {
        writeVlq(delta)
        write(0xFF)
        write(type)
        writeVlq(data.size)
        write(data)
    }

    private fun ByteArrayOutputStream.writeVlq(value: Int) {
        var v = value
        val buf = IntArray(4)
        var count = 0
        buf[count++] = v and 0x7F
        v = v ushr 7
        while (v > 0) {
            buf[count++] = (v and 0x7F) or 0x80
            v = v ushr 7
        }
        for (i in count - 1 downTo 0) {
            write(buf[i])
        }
    }

    private fun ByteArrayOutputStream.writeUInt16BE(v: Int) {
        write((v ushr 8) and 0xFF)
        write(v and 0xFF)
    }

    private fun ByteArrayOutputStream.writeUInt32BE(v: Int) {
        write((v ushr 24) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 8) and 0xFF)
        write(v and 0xFF)
    }

    private fun ByteArrayOutputStream.writeUInt32LE(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 24) and 0xFF)
    }
}
