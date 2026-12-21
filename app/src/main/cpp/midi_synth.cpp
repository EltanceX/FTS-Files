#include <jni.h>
#include <sys/stat.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

#if defined(__clang__)
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Weverything"
#elif defined(__GNUC__)
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wall"
#pragma GCC diagnostic ignored "-Wextra"
#endif

#define TSF_IMPLEMENTATION
#include "third_party/tsf.h"

#define TML_IMPLEMENTATION
#include "third_party/tml.h"

#if defined(__clang__)
#pragma clang diagnostic pop
#elif defined(__GNUC__)
#pragma GCC diagnostic pop
#endif

namespace {

constexpr int kMaxSynthVoices = 256;
constexpr int kRenderSubBlockFrames = 64;
constexpr double kTailDecayMs = 1800.0;

struct CachedSoundFont {
    std::string path;
    int64_t sizeBytes = 0;
    int64_t mtimeSec = 0;
    tsf* baseSynth = nullptr;
};

std::mutex gCacheMutex;
CachedSoundFont gSoundFontCache;

bool StatSoundFont(const std::string& path, int64_t& outSize, int64_t& outMtime) {
    struct stat st {};
    if (stat(path.c_str(), &st) != 0) {
        return false;
    }
    if (!S_ISREG(st.st_mode)) {
        return false;
    }
    outSize = static_cast<int64_t>(st.st_size);
    outMtime = static_cast<int64_t>(st.st_mtime);
    return outSize > 0;
}

tsf* AcquireSoundFontCopy(const std::string& path, int& outPresetCount) {
    outPresetCount = 0;
    int64_t fileSize = 0;
    int64_t fileMtime = 0;
    if (!StatSoundFont(path, fileSize, fileMtime)) {
        return nullptr;
    }

    std::lock_guard<std::mutex> lock(gCacheMutex);
    if (gSoundFontCache.baseSynth != nullptr &&
        gSoundFontCache.path == path &&
        gSoundFontCache.sizeBytes == fileSize &&
        gSoundFontCache.mtimeSec == fileMtime) {
        tsf* cloned = tsf_copy(gSoundFontCache.baseSynth);
        if (cloned != nullptr) {
            outPresetCount = tsf_get_presetcount(cloned);
            return cloned;
        }
    }

    tsf* loaded = tsf_load_filename(path.c_str());
    if (loaded == nullptr) {
        return nullptr;
    }
    const int presets = tsf_get_presetcount(loaded);
    if (presets <= 0) {
        tsf_close(loaded);
        return nullptr;
    }

    if (gSoundFontCache.baseSynth != nullptr) {
        tsf_close(gSoundFontCache.baseSynth);
        gSoundFontCache.baseSynth = nullptr;
    }
    gSoundFontCache.path = path;
    gSoundFontCache.sizeBytes = fileSize;
    gSoundFontCache.mtimeSec = fileMtime;
    gSoundFontCache.baseSynth = loaded;

    tsf* cloned = tsf_copy(gSoundFontCache.baseSynth);
    if (cloned == nullptr) {
        return nullptr;
    }
    outPresetCount = presets;
    return cloned;
}

void InitChannelsForGeneralMidi(tsf* synth) {
    tsf_reset(synth);
    for (int ch = 0; ch < 16; ++ch) {
        if (ch == 9) {
            tsf_channel_set_bank_preset(synth, 9, 128, 0);
        } else {
            tsf_channel_set_presetnumber(synth, ch, 0, 0);
        }
    }
}

void ApplyControlOrStateEvent(tsf* synth, const tml_message* msg) {
    const int ch = static_cast<int>(msg->channel) & 0x0F;
    switch (msg->type) {
        case TML_PROGRAM_CHANGE: {
            const int prog = static_cast<int>(static_cast<unsigned char>(msg->program)) & 0x7F;
            tsf_channel_set_presetnumber(synth, ch, prog, ch == 9 ? 1 : 0);
            break;
        }
        case TML_CONTROL_CHANGE: {
            const int ctrl = static_cast<int>(static_cast<unsigned char>(msg->control)) & 0x7F;
            const int val = static_cast<int>(static_cast<unsigned char>(msg->control_value)) & 0x7F;
            tsf_channel_midi_control(synth, ch, ctrl, val);
            break;
        }
        case TML_PITCH_BEND: {
            tsf_channel_set_pitchwheel(synth, ch, static_cast<int>(msg->pitch_bend));
            break;
        }
        default:
            break;
    }
}

void DispatchMidiEvent(tsf* synth, const tml_message* msg) {
    const int ch = static_cast<int>(msg->channel) & 0x0F;
    switch (msg->type) {
        case TML_NOTE_ON: {
            const int key = static_cast<int>(static_cast<unsigned char>(msg->key)) & 0x7F;
            const int vel = static_cast<int>(static_cast<unsigned char>(msg->velocity)) & 0x7F;
            if (vel > 0) {
                tsf_channel_note_on(synth, ch, key, static_cast<float>(vel) / 127.0f);
            } else {
                tsf_channel_note_off(synth, ch, key);
            }
            break;
        }
        case TML_NOTE_OFF: {
            const int key = static_cast<int>(static_cast<unsigned char>(msg->key)) & 0x7F;
            tsf_channel_note_off(synth, ch, key);
            break;
        }
        case TML_PROGRAM_CHANGE:
        case TML_CONTROL_CHANGE:
        case TML_PITCH_BEND:
            ApplyControlOrStateEvent(synth, msg);
            break;
        default:
            break;
    }
}

inline float SoftLimit(float x) {
    constexpr float kThreshold = 0.85f;
    const float ax = std::fabs(x);
    if (ax <= kThreshold) {
        return x;
    }
    const float excess = (ax - kThreshold) / (1.0f - kThreshold);
    const float limited = kThreshold + (1.0f - kThreshold) * std::tanh(excess);
    return x >= 0.0f ? limited : -limited;
}

struct MidiSynthSession {
    std::mutex mutex;
    tsf* synth = nullptr;
    tml_message* head = nullptr;
    tml_message* cursor = nullptr;
    int sampleRate = 44100;
    int presetCount = 0;
    double durationMs = 0.0;
    double currentTimeMs = 0.0;
    double tailElapsedMs = 0.0;
    std::vector<float> floatScratch;

    ~MidiSynthSession() {
        if (head != nullptr) {
            tml_free(head);
            head = nullptr;
        }
        if (synth != nullptr) {
            tsf_close(synth);
            synth = nullptr;
        }
    }
};

std::string JStringToStd(JNIEnv* env, jstring jstr) {
    if (jstr == nullptr) return {};
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeMidiSynth_nativeValidateSoundFont(
    JNIEnv* env,
    jobject /* this */,
    jstring sf2Path) {
    const std::string path = JStringToStd(env, sf2Path);
    if (path.empty()) return 0;

    int presets = 0;
    tsf* copy = AcquireSoundFontCopy(path, presets);
    if (copy == nullptr) {
        return 0;
    }
    tsf_close(copy);
    return static_cast<jint>(presets);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeMidiSynth_nativeClearSoundFontCache(
    JNIEnv* /* env */,
    jobject /* this */) {
    std::lock_guard<std::mutex> lock(gCacheMutex);
    if (gSoundFontCache.baseSynth != nullptr) {
        tsf_close(gSoundFontCache.baseSynth);
        gSoundFontCache.baseSynth = nullptr;
    }
    gSoundFontCache.path.clear();
    gSoundFontCache.sizeBytes = 0;
    gSoundFontCache.mtimeSec = 0;
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeMidiSynth_nativeCreateSession(
    JNIEnv* env,
    jobject /* this */,
    jstring sf2Path,
    jbyteArray midiBytes,
    jint sampleRate) {
    if (sf2Path == nullptr || midiBytes == nullptr) {
        return 0;
    }
    const std::string path = JStringToStd(env, sf2Path);
    const jsize midiLen = env->GetArrayLength(midiBytes);
    if (path.empty() || midiLen <= 0) {
        return 0;
    }
    const int clampedRate = std::clamp(static_cast<int>(sampleRate), 8000, 96000);

    std::vector<uint8_t> rawMidi(static_cast<size_t>(midiLen));
    env->GetByteArrayRegion(
        midiBytes,
        0,
        midiLen,
        reinterpret_cast<jbyte*>(rawMidi.data())
    );
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return 0;
    }

    tml_message* head = tml_load_memory(rawMidi.data(), static_cast<int>(midiLen));
    if (head == nullptr) {
        return 0;
    }

    int presets = 0;
    tsf* synth = AcquireSoundFontCopy(path, presets);
    if (synth == nullptr) {
        tml_free(head);
        return 0;
    }

    tsf_set_output(synth, TSF_STEREO_INTERLEAVED, clampedRate, -2.0f);
    tsf_set_max_voices(synth, kMaxSynthVoices);
    InitChannelsForGeneralMidi(synth);

    unsigned int timeLengthMs = 0;
    tml_get_info(head, nullptr, nullptr, nullptr, nullptr, &timeLengthMs);

    auto* session = new MidiSynthSession();
    session->synth = synth;
    session->head = head;
    session->cursor = head;
    session->sampleRate = clampedRate;
    session->presetCount = presets;
    session->durationMs = static_cast<double>(timeLengthMs);
    session->currentTimeMs = 0.0;
    session->tailElapsedMs = 0.0;
    session->floatScratch.resize(static_cast<size_t>(kRenderSubBlockFrames) * 2U, 0.0f);

    return reinterpret_cast<jlong>(session);
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeMidiSynth_nativeGetDurationMs(
    JNIEnv* /* env */,
    jobject /* this */,
    jlong handle) {
    if (handle == 0) return 0;
    auto* session = reinterpret_cast<MidiSynthSession*>(handle);
    std::lock_guard<std::mutex> lock(session->mutex);
    return static_cast<jlong>(std::llround(session->durationMs));
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeMidiSynth_nativeGetPositionMs(
    JNIEnv* /* env */,
    jobject /* this */,
    jlong handle) {
    if (handle == 0) return 0;
    auto* session = reinterpret_cast<MidiSynthSession*>(handle);
    std::lock_guard<std::mutex> lock(session->mutex);
    const double clamped = std::clamp(session->currentTimeMs, 0.0, session->durationMs);
    return static_cast<jlong>(std::llround(clamped));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeMidiSynth_nativeGetPresetCount(
    JNIEnv* /* env */,
    jobject /* this */,
    jlong handle) {
    if (handle == 0) return 0;
    auto* session = reinterpret_cast<MidiSynthSession*>(handle);
    std::lock_guard<std::mutex> lock(session->mutex);
    return static_cast<jint>(session->presetCount);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeMidiSynth_nativeSeekMs(
    JNIEnv* /* env */,
    jobject /* this */,
    jlong handle,
    jlong targetMs) {
    if (handle == 0) return;
    auto* session = reinterpret_cast<MidiSynthSession*>(handle);
    std::lock_guard<std::mutex> lock(session->mutex);

    const double clampedTarget = std::clamp(
        static_cast<double>(targetMs),
        0.0,
        session->durationMs
    );

    InitChannelsForGeneralMidi(session->synth);
    tml_message* msg = session->head;
    while (msg != nullptr && static_cast<double>(msg->time) < clampedTarget) {
        ApplyControlOrStateEvent(session->synth, msg);
        msg = msg->next;
    }
    session->cursor = msg;
    session->currentTimeMs = clampedTarget;
    session->tailElapsedMs = 0.0;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeMidiSynth_nativeRenderPcm16(
    JNIEnv* env,
    jobject /* this */,
    jlong handle,
    jshortArray outBuffer,
    jint frameCount,
    jfloat speed,
    jfloat gain) {
    if (handle == 0 || outBuffer == nullptr || frameCount <= 0) {
        return 0;
    }
    const jsize outCapacity = env->GetArrayLength(outBuffer);
    const int maxFrames = std::min(static_cast<int>(frameCount), static_cast<int>(outCapacity / 2));
    if (maxFrames <= 0) {
        return 0;
    }

    auto* session = reinterpret_cast<MidiSynthSession*>(handle);
    const float clampedSpeed = std::clamp(static_cast<float>(speed), 0.25f, 4.0f);
    const float clampedGain = std::clamp(static_cast<float>(gain), 0.0f, 1.5f);

    std::vector<int16_t> pcmOut(static_cast<size_t>(maxFrames) * 2U, 0);
    int framesRendered = 0;

    {
        std::lock_guard<std::mutex> lock(session->mutex);
        if (session->cursor == nullptr &&
            (tsf_active_voice_count(session->synth) == 0 || session->tailElapsedMs >= kTailDecayMs)) {
            return 0;
        }

        while (framesRendered < maxFrames) {
            const int blockFrames = std::min(kRenderSubBlockFrames, maxFrames - framesRendered);
            const double wallBlockMs =
                (static_cast<double>(blockFrames) * 1000.0) / static_cast<double>(session->sampleRate);
            const double midiStepMs = wallBlockMs * static_cast<double>(clampedSpeed);

            if (session->cursor != nullptr) {
                session->currentTimeMs += midiStepMs;
                while (session->cursor != nullptr &&
                       static_cast<double>(session->cursor->time) <= session->currentTimeMs) {
                    DispatchMidiEvent(session->synth, session->cursor);
                    session->cursor = session->cursor->next;
                }
            } else {
                session->tailElapsedMs += wallBlockMs;
                if (tsf_active_voice_count(session->synth) == 0 ||
                    session->tailElapsedMs >= kTailDecayMs) {
                    break;
                }
            }

            float* scratch = session->floatScratch.data();
            tsf_render_float(session->synth, scratch, blockFrames, 0);

            const size_t sampleCount = static_cast<size_t>(blockFrames) * 2U;
            const size_t dstBase = static_cast<size_t>(framesRendered) * 2U;
            for (size_t i = 0; i < sampleCount; ++i) {
                const float limited = SoftLimit(scratch[i] * clampedGain);
                const int scaled = static_cast<int>(std::lround(limited * 32767.0f));
                pcmOut[dstBase + i] = static_cast<int16_t>(std::clamp(scaled, -32768, 32767));
            }
            framesRendered += blockFrames;
        }
    }

    if (framesRendered > 0) {
        env->SetShortArrayRegion(
            outBuffer,
            0,
            static_cast<jsize>(framesRendered * 2),
            reinterpret_cast<const jshort*>(pcmOut.data())
        );
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return 0;
        }
    }
    return static_cast<jint>(framesRendered);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeMidiSynth_nativeDestroySession(
    JNIEnv* /* env */,
    jobject /* this */,
    jlong handle) {
    if (handle == 0) return;
    auto* session = reinterpret_cast<MidiSynthSession*>(handle);
    delete session;
}
