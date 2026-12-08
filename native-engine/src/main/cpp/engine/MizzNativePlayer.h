#pragma once

#include "AudioDecoder.h"
#include "RingBuffer.h"
#include "../dsp/DspPipeline64.h"
#include "../sinks/AAudioSink.h"

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace mizz::audio {

struct NativeTelemetrySnapshot {
    bool isPlaying = false;
    bool trackEnded = false;
    bool streamDisconnected = false;
    int64_t positionMs = 0;
    int64_t durationMs = 0;
    uint32_t sourceSampleRateHz = 0;
    uint32_t sourceBitDepth = 0;
    uint32_t sourceBitrateKbps = 0;
    std::string sourceCodec;
    bool sourceIsLossless = false;
    uint32_t outputSampleRateHz = 0;
    uint32_t outputBitDepth = 0;
    uint32_t framesPerBurst = 0;
    bool isBitPerfectVerified = false;
    std::string outputDriverNote;
    uint64_t gaplessTransitions = 0;
};

class MizzNativePlayer {
public:
    MizzNativePlayer();
    ~MizzNativePlayer();

    bool loadAndPlay(
        const std::string& path,
        int fd,
        int64_t offset,
        int64_t length,
        bool requestBitPerfect,
        int32_t targetDeviceId,
        int32_t clickPopRampMs,
        bool autoPlay
    );

    bool preloadNextTrack(const std::string& path, int fd, int64_t offset, int64_t length);

    bool play();
    void pause();
    void stop();
    bool reopenOutputSink(int32_t targetDeviceId, bool requestBitPerfect);
    void seekToMs(int64_t positionMs);

    void setAbLoopMs(int64_t pointAMs, int64_t pointBMs);
    void setPlaybackSpeed(double speed);
    void setClickPopRampMs(int32_t rampMs);
    void updateDspParams(const DspRuntimeParams& params);

    NativeTelemetrySnapshot snapshot() const;

private:
    static size_t audioRenderCallback(double* outInterleaved, size_t requestedFrames, void* userData) noexcept;
    void decoderThreadLoop();
    void stopDecoderThreadLocked();
    bool openSinkInternalLocked(int32_t targetDeviceId, bool requestBitPerfect);

    mutable std::mutex controlMutex_;
    mutable std::mutex nextDecoderMutex_;
    std::condition_variable decodeCv_;
    std::mutex cvMutex_;

    LockFreeSpscRingBuffer<double> ringBuffer_;
    DspPipeline64 dsp_;
    AAudioSink sink_;

    std::unique_ptr<AudioDecoder> decoder_;
    std::unique_ptr<AudioDecoder> nextDecoder_;
    AudioStreamInfo currentInfo_{};
    AudioStreamInfo nextInfo_{};

    std::thread decoderThread_;
    std::atomic<bool> threadStop_{false};
    std::atomic<bool> playing_{false};
    std::atomic<bool> trackEnded_{false};
    std::atomic<bool> decoderEof_{false};

    std::atomic<int64_t> pendingSeekMs_{-1};
    std::atomic<int64_t> playedOutputFrames_{0};
    std::atomic<int64_t> playbackStartSourceFrame_{0};
    std::atomic<int64_t> abLoopAMs_{-1};
    std::atomic<int64_t> abLoopBMs_{-1};
    std::atomic<double> playbackSpeed_{1.0};
    std::atomic<int32_t> clickPopRampMs_{80};
    std::atomic<uint32_t> activeOutputRate_{48000};
    std::atomic<uint32_t> activeSourceRate_{48000};
    std::atomic<uint64_t> gaplessTransitions_{0};

    bool lastRequestBitPerfect_ = false;
    int32_t lastTargetDeviceId_ = 0;
};

} // namespace mizz::audio
