#include "AAudioSink.h"

#include <android/log.h>
#include <algorithm>
#include <cstring>

#define SINK_TAG "MizzAAudioSink"

namespace mizz::audio {

bool AAudioSink::open(const SinkConfig& config, AudioRenderCallback callback, void* userData) {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    if (stream_) {
        AAudioStream_requestStop(stream_);
        AAudioStream_close(stream_);
        stream_ = nullptr;
    }

    callback_ = callback;
    userData_ = userData;
    disconnected_.store(false, std::memory_order_release);

    AAudioStreamBuilder* builder = nullptr;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK || !builder) {
        return false;
    }

    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setChannelCount(builder, static_cast<int32_t>(config.channelCount > 0 ? config.channelCount : 2));
    if (config.sampleRateHz > 0) {
        AAudioStreamBuilder_setSampleRate(builder, static_cast<int32_t>(config.sampleRateHz));
    }
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_MEDIA);
    AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_NONE);
    AAudioStreamBuilder_setSharingMode(
        builder,
        config.requestBitPerfect ? AAUDIO_SHARING_MODE_EXCLUSIVE : AAUDIO_SHARING_MODE_SHARED
    );

    const int32_t devId = targetDeviceId_.load(std::memory_order_relaxed);
    if (devId > 0) {
        AAudioStreamBuilder_setDeviceId(builder, devId);
    }

    AAudioStreamBuilder_setDataCallback(builder, &AAudioSink::onDataCallback, this);
    AAudioStreamBuilder_setErrorCallback(builder, &AAudioSink::onErrorCallback, this);

    aaudio_result_t res = AAudioStreamBuilder_openStream(builder, &stream_);
    if (res != AAUDIO_OK && config.requestBitPerfect) {
        AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
        res = AAudioStreamBuilder_openStream(builder, &stream_);
    }
    if (res != AAUDIO_OK && devId > 0) {
        AAudioStreamBuilder_setDeviceId(builder, AAUDIO_UNSPECIFIED);
        res = AAudioStreamBuilder_openStream(builder, &stream_);
    }

    AAudioStreamBuilder_delete(builder);

    if (res != AAUDIO_OK || !stream_) {
        __android_log_print(ANDROID_LOG_ERROR, SINK_TAG, "AAudio openStream failed: %s", AAudio_convertResultToText(res));
        stream_ = nullptr;
        disconnected_.store(true, std::memory_order_release);
        return false;
    }

    const int32_t burst = AAudioStream_getFramesPerBurst(stream_);
    if (burst > 0) {
        AAudioStream_setBufferSizeInFrames(stream_, burst * 4);
    }

    actualFormat_ = AAudioStream_getFormat(stream_);
    actualChannels_ = static_cast<uint32_t>(std::max(1, AAudioStream_getChannelCount(stream_)));

    const aaudio_sharing_mode_t sharing = AAudioStream_getSharingMode(stream_);
    telemetry_.activeDriver = OutputDriverType::AAudioDirect;
    telemetry_.actualSampleRateHz = static_cast<uint32_t>(AAudioStream_getSampleRate(stream_));
    telemetry_.actualBitDepth = (actualFormat_ == AAUDIO_FORMAT_PCM_FLOAT) ? 32 : 16;
    telemetry_.framesPerBurst = static_cast<uint32_t>(std::max(0, burst));
    telemetry_.isBitPerfectVerified = (sharing == AAUDIO_SHARING_MODE_EXCLUSIVE &&
                                       telemetry_.actualSampleRateHz == config.sampleRateHz);
    telemetry_.isExclusiveUsbClaimed = false;
    telemetry_.diagnosticNote = (sharing == AAUDIO_SHARING_MODE_EXCLUSIVE)
        ? "AAudio Exclusive Direct"
        : "AAudio Shared Mixer";

    __android_log_print(
        ANDROID_LOG_INFO,
        SINK_TAG,
        "Opened AAudio: %u Hz, %u ch, fmt=%d, burst=%u, mode=%s",
        telemetry_.actualSampleRateHz,
        actualChannels_,
        actualFormat_,
        telemetry_.framesPerBurst,
        telemetry_.diagnosticNote.c_str()
    );
    return true;
}

bool AAudioSink::isHealthy() const noexcept {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    if (!stream_ || disconnected_.load(std::memory_order_acquire)) return false;
    const aaudio_stream_state_t st = AAudioStream_getState(stream_);
    return st != AAUDIO_STREAM_STATE_DISCONNECTED &&
           st != AAUDIO_STREAM_STATE_CLOSING &&
           st != AAUDIO_STREAM_STATE_CLOSED;
}

bool AAudioSink::start() {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    if (!stream_ || disconnected_.load(std::memory_order_acquire)) return false;
    const aaudio_stream_state_t st = AAudioStream_getState(stream_);
    if (st == AAUDIO_STREAM_STATE_DISCONNECTED || st == AAUDIO_STREAM_STATE_CLOSED) {
        disconnected_.store(true, std::memory_order_release);
        return false;
    }
    if (st == AAUDIO_STREAM_STATE_STARTED || st == AAUDIO_STREAM_STATE_STARTING) {
        return true;
    }
    const aaudio_result_t res = AAudioStream_requestStart(stream_);
    if (res != AAUDIO_OK) {
        __android_log_print(ANDROID_LOG_WARN, SINK_TAG, "requestStart failed: %s", AAudio_convertResultToText(res));
        if (res == AAUDIO_ERROR_DISCONNECTED || res == AAUDIO_ERROR_INVALID_STATE) {
            disconnected_.store(true, std::memory_order_release);
        }
        return false;
    }
    return true;
}

bool AAudioSink::pause() {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    if (!stream_) return false;
    const aaudio_stream_state_t st = AAudioStream_getState(stream_);
    if (st == AAUDIO_STREAM_STATE_DISCONNECTED || st == AAUDIO_STREAM_STATE_CLOSED) {
        disconnected_.store(true, std::memory_order_release);
        return false;
    }
    if (st == AAUDIO_STREAM_STATE_PAUSED || st == AAUDIO_STREAM_STATE_PAUSING || st == AAUDIO_STREAM_STATE_OPEN) {
        return true;
    }
    return AAudioStream_requestPause(stream_) == AAUDIO_OK;
}

void AAudioSink::flush() {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    if (!stream_ || disconnected_.load(std::memory_order_acquire)) return;
    AAudioStream_requestFlush(stream_);
}

void AAudioSink::close() {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    if (stream_) {
        AAudioStream_requestStop(stream_);
        AAudioStream_close(stream_);
        stream_ = nullptr;
    }
    disconnected_.store(false, std::memory_order_release);
}

bool AAudioSink::setHardwareVolumeDb(float /*db*/) {
    return false;
}

SinkTelemetry AAudioSink::telemetry() const {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    return telemetry_;
}

aaudio_data_callback_result_t AAudioSink::onDataCallback(
    AAudioStream* /*stream*/,
    void* userData,
    void* audioData,
    int32_t numFrames
) noexcept {
    auto* self = static_cast<AAudioSink*>(userData);
    if (!self || !audioData || numFrames <= 0) {
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    const uint32_t ch = self->actualChannels_;
    size_t remaining = static_cast<size_t>(numFrames);
    size_t frameOffset = 0;

    while (remaining > 0) {
        const size_t chunk = std::min(remaining, kMaxCallbackFrames);
        size_t produced = 0;
        if (self->callback_) {
            produced = self->callback_(self->scratchDouble_.data(), chunk, self->userData_);
        }
        if (produced < chunk) {
            std::fill(
                self->scratchDouble_.data() + produced * ch,
                self->scratchDouble_.data() + chunk * ch,
                0.0
            );
        }

        if (self->actualFormat_ == AAUDIO_FORMAT_PCM_FLOAT) {
            auto* outF = static_cast<float*>(audioData) + frameOffset * ch;
            const size_t sampleCount = chunk * ch;
            for (size_t i = 0; i < sampleCount; ++i) {
                outF[i] = static_cast<float>(self->scratchDouble_[i]);
            }
        } else {
            auto* outI16 = static_cast<int16_t*>(audioData) + frameOffset * ch;
            const size_t sampleCount = chunk * ch;
            for (size_t i = 0; i < sampleCount; ++i) {
                const double clamped = std::clamp(self->scratchDouble_[i], -1.0, 1.0);
                outI16[i] = static_cast<int16_t>(clamped * 32767.0);
            }
        }

        frameOffset += chunk;
        remaining -= chunk;
    }

    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void AAudioSink::onErrorCallback(
    AAudioStream* /*stream*/,
    void* userData,
    aaudio_result_t error
) noexcept {
    auto* self = static_cast<AAudioSink*>(userData);
    if (self) {
        __android_log_print(ANDROID_LOG_WARN, SINK_TAG, "AAudio error callback: %s", AAudio_convertResultToText(error));
        if (error == AAUDIO_ERROR_DISCONNECTED || error == AAUDIO_ERROR_INVALID_STATE) {
            self->disconnected_.store(true, std::memory_order_release);
        }
    }
}

} // namespace mizz::audio
