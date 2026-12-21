package io.github.eltancex.ftsfilemanager.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.nativebridge.NativeMidiSynth
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import org.junit.After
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
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class V17Step3MidiPlaybackDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val createdTempFiles = mutableListOf<File>()

    @After
    fun cleanupTempFiles() {
        createdTempFiles.forEach { runCatching { it.delete() } }
        createdTempFiles.clear()
        NativeMidiSynth.clearSoundFontCache()
    }

    @Test
    fun realMidiFilesPlaySeekVolumeAndQueueSwitchOnTablet() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("libfts_native_core.so should load on tablet", NativeMidiSynth.isNativeLoaded)

        val midiDir = File("/storage/emulated/0/MainFiles/Music/MIDI")
        val midiFiles: List<File> = if (midiDir.isDirectory && midiDir.canRead()) {
            midiDir.listFiles()
                ?.filter { it.isFile && BuiltInFileRouter.isMidiFileName(it.name) }
                ?.sortedBy { it.name.lowercase() }
                .orEmpty()
        } else {
            emptyList()
        }

        val testFiles = if (midiFiles.size >= 2) {
            midiFiles.take(4)
        } else {
            listOf(
                createTempMidiFile(context, "test_midi_a.mid", 60),
                createTempMidiFile(context, "test_midi_b.mid", 64),
            )
        }
        val entries = testFiles.map { fileToEntry(it) }

        val controller = runOnMainSync {
            BuiltInAudioController(
                context = context,
                privilegedManager = null,
                resolveOps = { DefaultPosixOpsAdapter() },
                remoteManager = null,
                initialAllowConcurrentPlayback = true,
                initialRelativeVolume = 0.6f,
                initialMidiSoundFontPath = null,
            )
        }

        try {
            runOnMainSync {
                controller.playTrack(
                    entry = entries.first(),
                    siblingEntries = entries,
                    backend = AccessBackend.ORDINARY,
                    directoryPath = testFiles.first().parent ?: context.cacheDir.absolutePath,
                    expandDialog = true,
                )
            }

            waitUntil(timeoutMs = 8_000L) {
                val st = controller.state.value
                st.isPrepared && st.isPlaying && st.errorMessage == null
            }

            val playingState = controller.state.value
            assertNull("MIDI playback should have no error", playingState.errorMessage)
            assertTrue("MIDI track should be prepared", playingState.isPrepared)
            assertTrue("MIDI track should be playing", playingState.isPlaying)
            assertTrue("MIDI duration should be > 0", playingState.durationMs > 0L)
            assertEquals("MIDI · 系统音色", playingState.activeMidiEngineBadge)
            assertTrue(
                "SMF summary should start with MIDI Type",
                playingState.metadata?.midiTechSummary?.startsWith("MIDI Type") == true,
            )

            // Wait briefly for ticker to advance playback position
            waitUntil(timeoutMs = 3_000L) { controller.state.value.positionMs > 0L }
            assertTrue("Position should advance while playing MIDI", controller.state.value.positionMs > 0L)

            // Seek forward and adjust independent relative volume
            val seekTarget = minOf(3_000L, (playingState.durationMs / 2L).coerceAtLeast(500L))
            runOnMainSync {
                controller.seekTo(seekTarget)
                controller.setRelativeVolume(0.35f, persist = false)
            }
            assertEquals(35, controller.state.value.displayedVolumePercent)

            // Pause and verify state
            runOnMainSync { controller.togglePlayPause() }
            waitUntil(timeoutMs = 2_000L) { !controller.state.value.isPlaying }
            assertFalse(controller.state.value.isPlaying)

            // Switch to next MIDI track in queue
            val firstPath = playingState.currentEntry?.path
            runOnMainSync { controller.nextTrack() }
            waitUntil(timeoutMs = 8_000L) {
                val st = controller.state.value
                st.isPrepared && st.isPlaying && st.currentEntry?.path != firstPath
            }
            assertTrue(controller.state.value.isPlaying)
            assertNull(controller.state.value.errorMessage)
        } finally {
            runOnMainSync { controller.dispose() }
        }
    }

    @Test
    fun nativeTinySoundFontSynthesizesMinimalSf2AndHotSwapsEngine() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("NativeMidiSynth library should be loaded", NativeMidiSynth.isNativeLoaded)

        val sf2File = createMinimalValidSf2File(context, "fts_unit_sine.sf2")
        val midiFile = createTempMidiFile(context, "fts_unit_note.mid", 69)
        val midiBytes = midiFile.readBytes()

        // 1. Direct NDK TinySoundFont validation + stereo PCM16 synthesis check
        val presetCount = NativeMidiSynth.validateSoundFont(sf2File.absolutePath)
        assertTrue("Minimal valid SF2 should report >= 1 preset, got $presetCount", presetCount >= 1)

        val handle = NativeMidiSynth.createSession(sf2File.absolutePath, midiBytes, 44_100)
        assertTrue("Native synth session handle must be non-zero", handle != 0L)
        try {
            val dur = NativeMidiSynth.getDurationMs(handle)
            assertTrue("MIDI duration from TML should be >= 1000ms, got $dur", dur >= 1_000L)

            val pcm = ShortArray(512 * 2)
            var maxAbsSample = 0
            var totalFrames = 0
            repeat(6) {
                val frames = NativeMidiSynth.renderPcm16(handle, pcm, 512, 1.0f, 1.0f)
                totalFrames += frames
                for (i in 0 until frames * 2) {
                    val v = abs(pcm[i].toInt())
                    if (v > maxAbsSample) maxAbsSample = v
                }
            }
            assertTrue("Rendered frames should be > 0", totalFrames > 0)
            assertTrue("Synthesized SF2 audio must be non-silent (maxAbs=$maxAbsSample)", maxAbsSample > 100)

            NativeMidiSynth.seekMs(handle, 500L)
            assertEquals(500L, NativeMidiSynth.getPositionMs(handle))
        } finally {
            NativeMidiSynth.destroySession(handle)
        }

        // 2. End-to-end BuiltInAudioController with TinySoundFont + 1.5x speed + live fallback to Sonivox
        val entry = fileToEntry(midiFile)
        val controller = runOnMainSync {
            BuiltInAudioController(
                context = context,
                privilegedManager = null,
                resolveOps = { DefaultPosixOpsAdapter() },
                remoteManager = null,
                initialAllowConcurrentPlayback = true,
                initialRelativeVolume = 0.25f,
                initialMidiSoundFontPath = sf2File.absolutePath,
            )
        }

        try {
            runOnMainSync {
                controller.playTrack(
                    entry = entry,
                    siblingEntries = listOf(entry),
                    backend = AccessBackend.ORDINARY,
                    directoryPath = context.cacheDir.absolutePath,
                    expandDialog = true,
                )
            }
            waitUntil(timeoutMs = 8_000L) {
                val st = controller.state.value
                st.isPrepared && st.isPlaying && st.activeMidiEngineBadge == "MIDI · SF2"
            }

            assertEquals("MIDI · SF2", controller.state.value.activeMidiEngineBadge)
            assertTrue("TinySoundFont engine must support variable speed", controller.state.value.activeMidiSupportsSpeed)

            runOnMainSync { controller.setPlaybackSpeed(1.5f) }
            assertEquals(1.5f, controller.state.value.playbackSpeed, 0.01f)

            // Live hot-swap back to system Sonivox GM
            runOnMainSync { controller.setMidiSoundFontPath(null, persist = false) }
            waitUntil(timeoutMs = 8_000L) {
                val st = controller.state.value
                st.isPrepared && st.activeMidiEngineBadge == "MIDI · 系统音色"
            }
            assertEquals("MIDI · 系统音色", controller.state.value.activeMidiEngineBadge)
        } finally {
            runOnMainSync { controller.dispose() }
        }
    }

    @Test
    fun settingsDialogOpensSoundFontPickerUiOnTablet() {
        launchMainActivityViaShell()

        composeRule.waitUntil(timeoutMillis = 12_000L) {
            composeRule.onAllNodesWithTag("open_settings").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("open_settings").performClick()

        composeRule.waitUntil(timeoutMillis = 8_000L) {
            composeRule.onAllNodesWithTag("settings_midi_sf2_btn").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings_midi_sf2_btn").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithTag("midi_sf2_picker_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("midi_sf2_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("midi_sf2_path_input").assertIsDisplayed()
    }

    private fun launchMainActivityViaShell() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pkg = instrumentation.targetContext.packageName
        val userId = android.os.Process.myUserHandle().hashCode()
        val cmd = "am start -W --user $userId --activity-clear-task -n $pkg/$pkg.MainActivity"
        val pfd = instrumentation.uiAutomation.executeShellCommand(cmd)
        pfd.close()
    }

    private fun fileToEntry(file: File): FsEntry = FsEntry(
        name = file.name,
        path = file.absolutePath,
        kind = FsEntryKind.FILE,
        sizeBytes = file.length(),
        modifiedEpochMs = file.lastModified(),
        modifiedLabel = "2026-12-21 09:00",
        typeLabel = "MIDI 音频",
        posixMode = "0644",
        owner = "u0_a100",
        selinuxContext = "u:object_r:fuse:s0",
    )

    private fun <T> runOnMainSync(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return block()
        }
        var result: T? = null
        var error: Throwable? = null
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                result = block()
            } catch (t: Throwable) {
                error = t
            } finally {
                latch.countDown()
            }
        }
        assertTrue("Main thread operation timed out", latch.await(10, TimeUnit.SECONDS))
        error?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun waitUntil(timeoutMs: Long, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(60L)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms", predicate())
    }

    private fun createTempMidiFile(context: Context, name: String, midiKey: Int): File {
        val track = ByteArrayOutputStream().apply {
            // Tempo 120 BPM (500,000 us/quarter)
            write(byteArrayOf(0x00, 0xFF.toByte(), 0x51, 0x03, 0x07, 0xA1.toByte(), 0x20))
            // Program change 0 on channel 0
            write(byteArrayOf(0x00, 0xC0.toByte(), 0x00))
            // Note On at tick 0
            write(byteArrayOf(0x00, 0x90.toByte(), midiKey.toByte(), 110))
            // Note Off at tick 2880 (6 quarter notes = 3000 ms; VLQ 2880 = 0x96 0x40)
            write(byteArrayOf(0x96.toByte(), 0x40, 0x80.toByte(), midiKey.toByte(), 0))
            // End of Track
            write(byteArrayOf(0x00, 0xFF.toByte(), 0x2F, 0x00))
        }.toByteArray()

        val smf = ByteArrayOutputStream().apply {
            write("MThd".toByteArray(StandardCharsets.US_ASCII))
            writeUInt32BE(6)
            writeUInt16BE(0)
            writeUInt16BE(1)
            writeUInt16BE(480)
            write("MTrk".toByteArray(StandardCharsets.US_ASCII))
            writeUInt32BE(track.size)
            write(track)
        }.toByteArray()

        val file = File(context.cacheDir, name)
        file.writeBytes(smf)
        createdTempFiles += file
        return file
    }

    /**
     * Generates a 100% SoundFont 2.01 spec-compliant minimal `.sf2` containing a 440 Hz
     * looped sine-wave sample mapped to GM Bank 0 Preset 0.
     */
    private fun createMinimalValidSf2File(context: Context, name: String): File {
        val sampleRate = 44_100
        val periodSamples = 100 // 441 Hz loop
        val totalSamples = periodSamples + 64

        val smplData = ByteArrayOutputStream().apply {
            for (i in 0 until totalSamples) {
                val sample = (sin(2.0 * PI * i.toDouble() / periodSamples.toDouble()) * 20_000.0)
                    .roundToInt()
                    .coerceIn(-32767, 32767)
                writeUInt16LE(sample and 0xFFFF)
            }
        }.toByteArray()

        val sdtaList = buildListChunk("sdta", buildSubChunk("smpl", smplData))

        // phdr (38 bytes x 2)
        val phdr = ByteArrayOutputStream().apply {
            writeFixedAscii("Test Sine", 20)
            writeUInt16LE(0) // preset 0
            writeUInt16LE(0) // bank 0
            writeUInt16LE(0) // pbagNdx 0
            writeUInt32LE(0); writeUInt32LE(0); writeUInt32LE(0)
            writeFixedAscii("EOP", 20)
            writeUInt16LE(0); writeUInt16LE(0)
            writeUInt16LE(1) // pbagNdx 1
            writeUInt32LE(0); writeUInt32LE(0); writeUInt32LE(0)
        }.toByteArray()

        // pbag (4 bytes x 2)
        val pbag = ByteArrayOutputStream().apply {
            writeUInt16LE(0); writeUInt16LE(0)
            writeUInt16LE(1); writeUInt16LE(0)
        }.toByteArray()

        // pmod (10 bytes x 1 terminal)
        val pmod = ByteArray(10)

        // pgen (4 bytes x 2): oper 41 = Instrument -> 0
        val pgen = ByteArrayOutputStream().apply {
            writeUInt16LE(41); writeUInt16LE(0)
            writeUInt16LE(0); writeUInt16LE(0)
        }.toByteArray()

        // inst (22 bytes x 2)
        val inst = ByteArrayOutputStream().apply {
            writeFixedAscii("SineInst", 20)
            writeUInt16LE(0)
            writeFixedAscii("EOI", 20)
            writeUInt16LE(1)
        }.toByteArray()

        // ibag (4 bytes x 2)
        val ibag = ByteArrayOutputStream().apply {
            writeUInt16LE(0); writeUInt16LE(0)
            writeUInt16LE(2); writeUInt16LE(0)
        }.toByteArray()

        // imod (10 bytes x 1 terminal)
        val imod = ByteArray(10)

        // igen (4 bytes x 3): oper 54 = SampleModes (1=loop), oper 53 = SampleID (0), terminal
        val igen = ByteArrayOutputStream().apply {
            writeUInt16LE(54); writeUInt16LE(1)
            writeUInt16LE(53); writeUInt16LE(0)
            writeUInt16LE(0); writeUInt16LE(0)
        }.toByteArray()

        // shdr (46 bytes x 2)
        val shdr = ByteArrayOutputStream().apply {
            writeFixedAscii("Sine440", 20)
            writeUInt32LE(0) // start
            writeUInt32LE(periodSamples) // end
            writeUInt32LE(0) // startLoop
            writeUInt32LE(periodSamples) // endLoop
            writeUInt32LE(sampleRate) // sampleRate
            write(69) // originalPitch A4
            write(0) // pitchCorrection
            writeUInt16LE(0) // sampleLink
            writeUInt16LE(1) // monoSample

            writeFixedAscii("EOS", 20)
            write(ByteArray(26))
        }.toByteArray()

        val pdtaBody = ByteArrayOutputStream().apply {
            write(buildSubChunk("phdr", phdr))
            write(buildSubChunk("pbag", pbag))
            write(buildSubChunk("pmod", pmod))
            write(buildSubChunk("pgen", pgen))
            write(buildSubChunk("inst", inst))
            write(buildSubChunk("ibag", ibag))
            write(buildSubChunk("imod", imod))
            write(buildSubChunk("igen", igen))
            write(buildSubChunk("shdr", shdr))
        }.toByteArray()
        val pdtaList = buildListChunk("pdta", pdtaBody)

        val infoBody = ByteArrayOutputStream().apply {
            write(buildSubChunk("ifil", byteArrayOf(2, 0, 1, 0)))
            write(buildSubChunk("isng", "EMU8000\u0000".toByteArray(StandardCharsets.US_ASCII)))
            write(buildSubChunk("INAM", "FTS Test\u0000".toByteArray(StandardCharsets.US_ASCII)))
        }.toByteArray()
        val infoList = buildListChunk("INFO", infoBody)

        val riffPayload = ByteArrayOutputStream().apply {
            write("sfbk".toByteArray(StandardCharsets.US_ASCII))
            write(infoList)
            write(sdtaList)
            write(pdtaList)
        }.toByteArray()

        val sf2Bytes = ByteArrayOutputStream().apply {
            write("RIFF".toByteArray(StandardCharsets.US_ASCII))
            writeUInt32LE(riffPayload.size)
            write(riffPayload)
        }.toByteArray()

        val file = File(context.cacheDir, name)
        file.writeBytes(sf2Bytes)
        createdTempFiles += file
        return file
    }

    private fun buildSubChunk(id: String, data: ByteArray): ByteArray {
        val pad = data.size and 1
        return ByteArrayOutputStream().apply {
            write(id.toByteArray(StandardCharsets.US_ASCII))
            writeUInt32LE(data.size)
            write(data)
            if (pad != 0) write(0)
        }.toByteArray()
    }

    private fun buildListChunk(listType: String, body: ByteArray): ByteArray {
        val payload = ByteArrayOutputStream().apply {
            write(listType.toByteArray(StandardCharsets.US_ASCII))
            write(body)
        }.toByteArray()
        return buildSubChunk("LIST", payload)
    }

    private fun ByteArrayOutputStream.writeFixedAscii(text: String, size: Int) {
        val raw = text.toByteArray(StandardCharsets.US_ASCII)
        val count = minOf(raw.size, size)
        write(raw, 0, count)
        for (i in count until size) write(0)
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

    private fun ByteArrayOutputStream.writeUInt16LE(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeUInt32LE(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 24) and 0xFF)
    }
}
