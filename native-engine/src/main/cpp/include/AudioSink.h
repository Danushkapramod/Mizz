#pragma once

#include "AudioDecoder.h"
#include <cstddef>
#include <cstdint>
#include <string>

namespace mizz::audio {

enum class OutputDriverType : int32_t {
    UsbExclusiveUac2 = 0,
    AndroidBitPerfectApi = 1,
    AAudioDirect = 2,
    AudioTrackFallback = 3
};

struct SinkConfig {
    uint32_t sampleRateHz = 48000;
    uint32_t bitDepth = 24;
    uint32_t channelCount = 2;
    SampleEncoding encoding = SampleEncoding::Float32;
    bool requestBitPerfect = true;
    int32_t usbBufferMs = 20;
    int32_t usbFileDescriptor = -1;
};

struct SinkTelemetry {
    OutputDriverType activeDriver = OutputDriverType::AAudioDirect;
    uint32_t actualSampleRateHz = 0;
    uint32_t actualBitDepth = 0;
    uint32_t framesPerBurst = 0;
    bool isBitPerfectVerified = false;
    bool isExclusiveUsbClaimed = false;
    bool hardwareVolumeSupported = false;
    float hardwareVolumeDb = 0.0f;
    std::string deviceName;
    std::string diagnosticNote;
};

/**
 * Real-time callback pulled by the active AudioSink (AAudio, BitPerfect AudioTrack, or USB UAC2 ISO).
 * Must remain strictly lock-free and allocation-free.
 */
using AudioRenderCallback = size_t (*)(double* outInterleaved, size_t requestedFrames, void* userData) noexcept;

class AudioSink {
public:
    virtual ~AudioSink() = default;

    virtual bool open(const SinkConfig& config, AudioRenderCallback callback, void* userData) = 0;
    virtual bool start() = 0;
    virtual bool pause() = 0;
    virtual void flush() = 0;
    virtual void close() = 0;

    virtual bool setHardwareVolumeDb(float db) = 0;
    virtual SinkTelemetry telemetry() const = 0;
};

} // namespace mizz::audio
