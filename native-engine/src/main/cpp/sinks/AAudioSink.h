#pragma once

#include "AudioSink.h"
#include <aaudio/AAudio.h>
#include <array>
#include <atomic>
#include <mutex>

namespace mizz::audio {

/**
 * Native Android AAudio output sink.
 * Handles wired 3.5mm headset & USB-C DAC route changes cleanly via disconnect detection
 * and truthful start/pause state reporting so UI controls never desync.
 */
class AAudioSink final : public AudioSink {
public:
    AAudioSink() = default;
    ~AAudioSink() override { close(); }

    void setTargetDeviceId(int32_t deviceId) noexcept { targetDeviceId_.store(deviceId, std::memory_order_relaxed); }

    bool open(const SinkConfig& config, AudioRenderCallback callback, void* userData) override;
    bool start() override;
    bool pause() override;
    void flush() override;
    void close() override;

    bool setHardwareVolumeDb(float db) override;
    SinkTelemetry telemetry() const override;

    bool isDisconnected() const noexcept { return disconnected_.load(std::memory_order_acquire); }
    bool isHealthy() const noexcept;

private:
    static aaudio_data_callback_result_t onDataCallback(
        AAudioStream* stream,
        void* userData,
        void* audioData,
        int32_t numFrames
    ) noexcept;

    static void onErrorCallback(
        AAudioStream* stream,
        void* userData,
        aaudio_result_t error
    ) noexcept;

    mutable std::mutex lifecycleMutex_;
    AAudioStream* stream_ = nullptr;
    AudioRenderCallback callback_ = nullptr;
    void* userData_ = nullptr;

    std::atomic<int32_t> targetDeviceId_{0};
    std::atomic<bool> disconnected_{false};
    aaudio_format_t actualFormat_ = AAUDIO_FORMAT_PCM_FLOAT;
    uint32_t actualChannels_ = 2;
    SinkTelemetry telemetry_{};

    static constexpr size_t kMaxCallbackFrames = 8192;
    std::array<double, kMaxCallbackFrames * 2> scratchDouble_{};
};

} // namespace mizz::audio
