package io.github.eltancex.ftsfilemanager.nativebridge

/**
 * JNI bridge to the NDK C++20 MIT TinySoundFont (`tsf.h` + `tml.h`) MIDI synthesizer
 * compiled into `libfts_native_core.so` (16 KB ELF page-aligned).
 *
 * Used strictly when the user configures a custom local `.sf2` SoundFont file; when no `.sf2`
 * is set, the built-in player uses Android's built-in Sonivox GM wavetable with zero APK bloat.
 */
object NativeMidiSynth {
    val isNativeLoaded: Boolean by lazy {
        runCatching {
            System.loadLibrary("fts_native_core")
            true
        }.getOrDefault(false)
    }

    /**
     * Validates a local `.sf2` SoundFont file and warms the native cache.
     * Returns the number of presets (`> 0`) if valid, or `0` if invalid/unreadable.
     */
    fun validateSoundFont(sf2Path: String): Int {
        if (!isNativeLoaded || sf2Path.isBlank()) return 0
        return runCatching { nativeValidateSoundFont(sf2Path) }.getOrDefault(0)
    }

    fun clearSoundFontCache() {
        if (!isNativeLoaded) return
        runCatching { nativeClearSoundFontCache() }
    }

    fun createSession(sf2Path: String, midiBytes: ByteArray, sampleRate: Int = 44_100): Long {
        if (!isNativeLoaded || sf2Path.isBlank() || midiBytes.isEmpty()) return 0L
        return runCatching { nativeCreateSession(sf2Path, midiBytes, sampleRate) }.getOrDefault(0L)
    }

    fun getDurationMs(handle: Long): Long {
        if (!isNativeLoaded || handle == 0L) return 0L
        return runCatching { nativeGetDurationMs(handle) }.getOrDefault(0L)
    }

    fun getPositionMs(handle: Long): Long {
        if (!isNativeLoaded || handle == 0L) return 0L
        return runCatching { nativeGetPositionMs(handle) }.getOrDefault(0L)
    }

    fun getPresetCount(handle: Long): Int {
        if (!isNativeLoaded || handle == 0L) return 0
        return runCatching { nativeGetPresetCount(handle) }.getOrDefault(0)
    }

    fun seekMs(handle: Long, targetMs: Long) {
        if (!isNativeLoaded || handle == 0L) return
        runCatching { nativeSeekMs(handle, targetMs.coerceAtLeast(0L)) }
    }

    /**
     * Renders up to [frameCount] stereo PCM16 frames (`2 * frameCount` shorts) into [outBuffer].
     * Returns frames rendered (`> 0`), or `0` when the MIDI stream + voice decay tail have finished.
     */
    fun renderPcm16(
        handle: Long,
        outBuffer: ShortArray,
        frameCount: Int,
        speed: Float,
        gain: Float,
    ): Int {
        if (!isNativeLoaded || handle == 0L || frameCount <= 0) return 0
        return runCatching { nativeRenderPcm16(handle, outBuffer, frameCount, speed, gain) }.getOrDefault(0)
    }

    fun destroySession(handle: Long) {
        if (!isNativeLoaded || handle == 0L) return
        runCatching { nativeDestroySession(handle) }
    }

    private external fun nativeValidateSoundFont(sf2Path: String): Int
    private external fun nativeClearSoundFontCache()
    private external fun nativeCreateSession(sf2Path: String, midiBytes: ByteArray, sampleRate: Int): Long
    private external fun nativeGetDurationMs(handle: Long): Long
    private external fun nativeGetPositionMs(handle: Long): Long
    private external fun nativeGetPresetCount(handle: Long): Int
    private external fun nativeSeekMs(handle: Long, targetMs: Long)
    private external fun nativeRenderPcm16(
        handle: Long,
        outBuffer: ShortArray,
        frameCount: Int,
        speed: Float,
        gain: Float,
    ): Int
    private external fun nativeDestroySession(handle: Long)
}
