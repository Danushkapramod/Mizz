#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

#include "RingBuffer.h"
#include "AudioDecoder.h"
#include "DspNode.h"
#include "AudioSink.h"
#include "../engine/MizzNativePlayer.h"
#include "../sinks/UsbUac2Control.h"

extern "C" {
#include "layer3.h"
}

#define MIZZ_LOG_TAG "MizzNativeEngine"

namespace {

struct ShineEncoderHolder {
    shine_t shine = nullptr;
    int channels = 2;
    int passShorts = 2304; // samplesPerPass * channels
    std::vector<int16_t> pending;
};

constexpr const char* kEngineVersion = "2.1.0-cpp20-rt";
std::unique_ptr<mizz::audio::MizzNativePlayer> gPlayer;

mizz::audio::MizzNativePlayer& getPlayer() {
    if (!gPlayer) {
        gPlayer = std::make_unique<mizz::audio::MizzNativePlayer>();
    }
    return *gPlayer;
}

std::string jstringToStd(JNIEnv* env, jstring jstr) {
    if (!jstr) return "";
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars) return "";
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

bool runRingBufferSelfCheck() noexcept {
    mizz::audio::LockFreeSpscRingBuffer<double> rb(2048);
    double src[4] = {0.25, -0.5, 0.75, -1.0};
    double dst[4] = {0.0, 0.0, 0.0, 0.0};
    if (rb.write(src, 4) != 4) return false;
    if (rb.availableToRead() != 4) return false;
    if (rb.read(dst, 4) != 4) return false;
    return dst[0] == 0.25 && dst[1] == -0.5 && dst[2] == 0.75 && dst[3] == -1.0;
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeGetEngineCapabilities(
    JNIEnv* env,
    jobject /* thiz */
) {
    const bool rbOk = runRingBufferSelfCheck();
    std::string json = "{";
    json += "\"version\":\""; json += kEngineVersion;
    json += "\",\"doublePrecisionDsp\":true";
    json += ",\"aaudioCompiled\":true";
    json += ",\"dsdDecoder\":true";
    json += ",\"usbUac2Control\":true";
    json += ",\"ffmpegLinked\":"; json += (MIZZ_HAS_FFMPEG ? "true" : "false");
    json += ",\"soxrLinked\":"; json += (MIZZ_HAS_SOXR ? "true" : "false");
    json += ",\"libusbLinked\":"; json += (MIZZ_HAS_LIBUSB ? "true" : "false");
    json += ",\"ringBufferVerified\":"; json += (rbOk ? "true" : "false");
    json += "}";
    return env->NewStringUTF(json.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeLoadTrack(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jPath,
    jint fd,
    jlong offset,
    jlong length,
    jboolean requestBitPerfect,
    jint targetDeviceId,
    jint clickPopRampMs,
    jboolean autoPlay
) {
    const std::string path = jstringToStd(env, jPath);
    const bool ok = getPlayer().loadAndPlay(
        path,
        static_cast<int>(fd),
        static_cast<int64_t>(offset),
        static_cast<int64_t>(length),
        requestBitPerfect == JNI_TRUE,
        static_cast<int32_t>(targetDeviceId),
        static_cast<int32_t>(clickPopRampMs),
        autoPlay == JNI_TRUE
    );
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativePreloadNext(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jPath,
    jint fd,
    jlong offset,
    jlong length
) {
    const std::string path = jstringToStd(env, jPath);
    return getPlayer().preloadNextTrack(path, static_cast<int>(fd), static_cast<int64_t>(offset), static_cast<int64_t>(length))
        ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativePlay(JNIEnv*, jobject) {
    return getPlayer().play() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativePause(JNIEnv*, jobject) {
    getPlayer().pause();
}

JNIEXPORT void JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeStop(JNIEnv*, jobject) {
    getPlayer().stop();
}

JNIEXPORT jboolean JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeReopenOutput(
    JNIEnv*,
    jobject,
    jint targetDeviceId,
    jboolean requestBitPerfect
) {
    return getPlayer().reopenOutputSink(
        static_cast<int32_t>(targetDeviceId),
        requestBitPerfect == JNI_TRUE
    ) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeSeekMs(JNIEnv*, jobject, jlong posMs) {
    getPlayer().seekToMs(static_cast<int64_t>(posMs));
}

JNIEXPORT void JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeSetAbLoop(JNIEnv*, jobject, jlong pointAMs, jlong pointBMs) {
    getPlayer().setAbLoopMs(static_cast<int64_t>(pointAMs), static_cast<int64_t>(pointBMs));
}

JNIEXPORT void JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeSetPlaybackSpeed(JNIEnv*, jobject, jdouble speed) {
    getPlayer().setPlaybackSpeed(static_cast<double>(speed));
}

JNIEXPORT void JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeUpdateDsp(
    JNIEnv* env,
    jobject /* thiz */,
    jboolean bitPerfectBypass,
    jboolean eqEnabled,
    jintArray jTypes,
    jdoubleArray jFreqs,
    jdoubleArray jGains,
    jdoubleArray jQs,
    jbooleanArray jEnabled,
    jdouble preampDb,
    jboolean limiterEnabled,
    jboolean crossfeedEnabled,
    jdouble crossfeedCutoffHz,
    jdouble crossfeedFeedDb,
    jdouble replayGainDb,
    jdouble balanceDb,
    jdouble volumeLinear,
    jboolean bypassSoftwareVolume,
    jint ditherMode,
    jdouble reverbMix,
    jint reverbRoomId,
    jdouble orbit8dDepth,
    jint clickPopRampMs
) {
    mizz::audio::DspRuntimeParams p{};
    p.bitPerfectBypass = (bitPerfectBypass == JNI_TRUE);
    p.eqEnabled = (eqEnabled == JNI_TRUE);
    p.preampDb = preampDb;
    p.limiterEnabled = (limiterEnabled == JNI_TRUE);
    p.crossfeedEnabled = (crossfeedEnabled == JNI_TRUE);
    p.crossfeedCutoffHz = crossfeedCutoffHz;
    p.crossfeedFeedDb = crossfeedFeedDb;
    p.replayGainDb = replayGainDb;
    p.balanceDb = balanceDb;
    p.volumeLinear = volumeLinear;
    p.bypassSoftwareVolume = (bypassSoftwareVolume == JNI_TRUE);
    p.ditherMode = static_cast<mizz::audio::DitherMode>(std::clamp<int>(ditherMode, 0, 2));
    p.reverbMix = reverbMix;
    p.reverbRoomId = std::clamp<int32_t>(static_cast<int32_t>(reverbRoomId), 0, 6);
    p.orbit8dDepth = orbit8dDepth;

    if (jTypes && jFreqs && jGains && jQs && jEnabled) {
        const jsize len = std::min<jsize>(env->GetArrayLength(jTypes), static_cast<jsize>(mizz::audio::kMaxPeqBands));
        p.bandCount = static_cast<int32_t>(len);
        jint* types = env->GetIntArrayElements(jTypes, nullptr);
        jdouble* freqs = env->GetDoubleArrayElements(jFreqs, nullptr);
        jdouble* gains = env->GetDoubleArrayElements(jGains, nullptr);
        jdouble* qs = env->GetDoubleArrayElements(jQs, nullptr);
        jboolean* en = env->GetBooleanArrayElements(jEnabled, nullptr);

        for (jsize i = 0; i < len; ++i) {
            p.bands[i].type = static_cast<mizz::audio::PeqFilterType>(std::clamp<int>(types[i], 0, 4));
            p.bands[i].frequencyHz = freqs[i];
            p.bands[i].gainDb = gains[i];
            p.bands[i].qFactor = qs[i];
            p.bands[i].enabled = (en[i] == JNI_TRUE);
        }

        env->ReleaseIntArrayElements(jTypes, types, JNI_ABORT);
        env->ReleaseDoubleArrayElements(jFreqs, freqs, JNI_ABORT);
        env->ReleaseDoubleArrayElements(jGains, gains, JNI_ABORT);
        env->ReleaseDoubleArrayElements(jQs, qs, JNI_ABORT);
        env->ReleaseBooleanArrayElements(jEnabled, en, JNI_ABORT);
    }

    auto& player = getPlayer();
    player.setClickPopRampMs(static_cast<int32_t>(clickPopRampMs));
    player.updateDspParams(p);
}

JNIEXPORT jstring JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeGetTelemetryJson(JNIEnv* env, jobject) {
    const auto s = getPlayer().snapshot();
    std::string j = "{";
    j += "\"isPlaying\":"; j += (s.isPlaying ? "true" : "false");
    j += ",\"trackEnded\":"; j += (s.trackEnded ? "true" : "false");
    j += ",\"streamDisconnected\":"; j += (s.streamDisconnected ? "true" : "false");
    j += ",\"positionMs\":"; j += std::to_string(s.positionMs);
    j += ",\"durationMs\":"; j += std::to_string(s.durationMs);
    j += ",\"sourceSampleRateHz\":"; j += std::to_string(s.sourceSampleRateHz);
    j += ",\"sourceBitDepth\":"; j += std::to_string(s.sourceBitDepth);
    j += ",\"sourceBitrateKbps\":"; j += std::to_string(s.sourceBitrateKbps);
    j += ",\"sourceCodec\":\""; j += s.sourceCodec; j += "\"";
    j += ",\"sourceIsLossless\":"; j += (s.sourceIsLossless ? "true" : "false");
    j += ",\"outputSampleRateHz\":"; j += std::to_string(s.outputSampleRateHz);
    j += ",\"outputBitDepth\":"; j += std::to_string(s.outputBitDepth);
    j += ",\"framesPerBurst\":"; j += std::to_string(s.framesPerBurst);
    j += ",\"isBitPerfectVerified\":"; j += (s.isBitPerfectVerified ? "true" : "false");
    j += ",\"outputDriverNote\":\""; j += s.outputDriverNote; j += "\"";
    j += ",\"gaplessTransitions\":"; j += std::to_string(s.gaplessTransitions);
    j += "}";
    return env->NewStringUTF(j.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeSetUsbHardwareVolumeDb(
    JNIEnv*,
    jobject,
    jint usbFd,
    jint controlInterfaceNum,
    jint featureUnitId,
    jfloat volumeDb,
    jboolean isUac2
) {
    return mizz::audio::UsbUac2Control::setHardwareVolumeDb(
        static_cast<int>(usbFd),
        static_cast<int>(controlInterfaceNum),
        static_cast<int>(featureUnitId),
        volumeDb,
        isUac2 == JNI_TRUE
    ) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeMp3Create(
    JNIEnv*,
    jobject,
    jint sampleRate,
    jint channels,
    jint bitrateKbps
) {
    const int srIdx = shine_find_samplerate_index(static_cast<int>(sampleRate));
    if (srIdx < 0) return 0;

    const int ch = (channels == 1) ? 1 : 2;
    const int mpegVer = shine_mpeg_version(srIdx);
    int bitr = static_cast<int>(bitrateKbps);
    if (shine_find_bitrate_index(bitr, mpegVer) < 0) {
        bitr = (mpegVer == MPEG_I) ? 256 : 128;
        if (shine_find_bitrate_index(bitr, mpegVer) < 0) return 0;
    }

    shine_config_t cfg{};
    shine_set_config_mpeg_defaults(&cfg.mpeg);
    cfg.wave.channels = (ch == 1) ? PCM_MONO : PCM_STEREO;
    cfg.wave.samplerate = static_cast<int>(sampleRate);
    cfg.mpeg.mode = (ch == 1) ? MONO : STEREO;
    cfg.mpeg.bitr = bitr;

    shine_t s = shine_initialise(&cfg);
    if (!s) return 0;

    auto* holder = new ShineEncoderHolder();
    holder->shine = s;
    holder->channels = ch;
    holder->passShorts = shine_samples_per_pass(s) * ch;
    holder->pending.reserve(static_cast<size_t>(holder->passShorts) * 2);
    return reinterpret_cast<jlong>(holder);
}

JNIEXPORT jint JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeMp3EncodeInterleaved(
    JNIEnv* env,
    jobject,
    jlong handle,
    jshortArray jPcm,
    jint sampleCount,
    jbyteArray jOutBuf
) {
    if (handle == 0 || !jPcm || !jOutBuf || sampleCount <= 0) return 0;
    auto* holder = reinterpret_cast<ShineEncoderHolder*>(handle);
    if (!holder->shine) return -1;

    const jsize pcmLen = env->GetArrayLength(jPcm);
    const jsize count = std::min<jsize>(sampleCount, pcmLen);
    if (count <= 0) return 0;

    const jsize outCap = env->GetArrayLength(jOutBuf);
    if (outCap <= 0) return -1;

    jshort* pcmPtr = env->GetShortArrayElements(jPcm, nullptr);
    jbyte* outPtr = env->GetByteArrayElements(jOutBuf, nullptr);
    if (!pcmPtr || !outPtr) {
        if (pcmPtr) env->ReleaseShortArrayElements(jPcm, pcmPtr, JNI_ABORT);
        if (outPtr) env->ReleaseByteArrayElements(jOutBuf, outPtr, JNI_ABORT);
        return -1;
    }

    jsize outPos = 0;
    const int passShorts = holder->passShorts;
    jsize inOffset = 0;

    // 1. Drain any previously buffered partial pass first
    if (!holder->pending.empty()) {
        const size_t needed = static_cast<size_t>(passShorts) - holder->pending.size();
        const size_t take = std::min<size_t>(needed, static_cast<size_t>(count));
        holder->pending.insert(holder->pending.end(), pcmPtr, pcmPtr + take);
        inOffset += static_cast<jsize>(take);
        if (static_cast<int>(holder->pending.size()) == passShorts) {
            int written = 0;
            unsigned char* data = shine_encode_buffer_interleaved(holder->shine, holder->pending.data(), &written);
            if (data && written > 0 && outPos + written <= outCap) {
                std::memcpy(outPtr + outPos, data, static_cast<size_t>(written));
                outPos += written;
            }
            holder->pending.clear();
        }
    }

    // 2. Encode complete passes directly from input buffer with zero extra copies
    while (inOffset + passShorts <= count) {
        int written = 0;
        unsigned char* data = shine_encode_buffer_interleaved(
            holder->shine,
            reinterpret_cast<int16_t*>(pcmPtr + inOffset),
            &written
        );
        if (data && written > 0 && outPos + written <= outCap) {
            std::memcpy(outPtr + outPos, data, static_cast<size_t>(written));
            outPos += written;
        }
        inOffset += passShorts;
    }

    // 3. Save trailing partial pass samples for the next call (or flush)
    if (inOffset < count) {
        holder->pending.insert(holder->pending.end(), pcmPtr + inOffset, pcmPtr + count);
    }

    env->ReleaseShortArrayElements(jPcm, pcmPtr, JNI_ABORT);
    env->ReleaseByteArrayElements(jOutBuf, outPtr, 0);
    return outPos;
}

JNIEXPORT jint JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeMp3Flush(
    JNIEnv* env,
    jobject,
    jlong handle,
    jbyteArray jOutBuf
) {
    if (handle == 0 || !jOutBuf) return 0;
    auto* holder = reinterpret_cast<ShineEncoderHolder*>(handle);
    if (!holder->shine) return 0;

    const jsize outCap = env->GetArrayLength(jOutBuf);
    if (outCap <= 0) return -1;
    jbyte* outPtr = env->GetByteArrayElements(jOutBuf, nullptr);
    if (!outPtr) return -1;

    jsize outPos = 0;
    if (!holder->pending.empty()) {
        holder->pending.resize(static_cast<size_t>(holder->passShorts), 0);
        int written = 0;
        unsigned char* data = shine_encode_buffer_interleaved(holder->shine, holder->pending.data(), &written);
        if (data && written > 0 && outPos + written <= outCap) {
            std::memcpy(outPtr + outPos, data, static_cast<size_t>(written));
            outPos += written;
        }
        holder->pending.clear();
    }

    int flushed = 0;
    unsigned char* fdata = shine_flush(holder->shine, &flushed);
    if (fdata && flushed > 0 && outPos + flushed <= outCap) {
        std::memcpy(outPtr + outPos, fdata, static_cast<size_t>(flushed));
        outPos += flushed;
    }

    env->ReleaseByteArrayElements(jOutBuf, outPtr, 0);
    return outPos;
}

JNIEXPORT void JNICALL
Java_com_mizz_player_nativeengine_NativeBridge_nativeMp3Close(
    JNIEnv*,
    jobject,
    jlong handle
) {
    if (handle == 0) return;
    auto* holder = reinterpret_cast<ShineEncoderHolder*>(handle);
    if (holder->shine) {
        shine_close(holder->shine);
        holder->shine = nullptr;
    }
    delete holder;
}

} // extern "C"
