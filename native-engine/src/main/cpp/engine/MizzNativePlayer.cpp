#include "MizzNativePlayer.h"
#include "../decoders/NativeDecoderChain.h"

#include <android/log.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>

#define ENG_TAG "MizzNativePlayer"

namespace mizz::audio {

namespace {
constexpr size_t kRingCapacitySamples = 524288;
constexpr size_t kDecodeChunkFrames = 2048;

inline double hermite4(double y0, double y1, double y2, double y3, double mu) noexcept {
    const double c0 = y1;
    const double c1 = 0.5 * (y2 - y0);
    const double c2 = y0 - 2.5 * y1 + 2.0 * y2 - 0.5 * y3;
    const double c3 = 0.5 * (y3 - y0) + 1.5 * (y1 - y2);
    return ((c3 * mu + c2) * mu + c1) * mu + c0;
}
} // namespace

MizzNativePlayer::MizzNativePlayer()
    : ringBuffer_(kRingCapacitySamples) {}

MizzNativePlayer::~MizzNativePlayer() {
    stop();
}

void MizzNativePlayer::stopDecoderThreadLocked() {
    threadStop_.store(true, std::memory_order_release);
    {
        std::lock_guard<std::mutex> cvLock(cvMutex_);
        decodeCv_.notify_all();
    }
    if (decoderThread_.joinable()) {
        decoderThread_.join();
    }
    threadStop_.store(false, std::memory_order_release);
}

bool MizzNativePlayer::openSinkInternalLocked(int32_t targetDeviceId, bool requestBitPerfect) {
    lastTargetDeviceId_ = targetDeviceId;
    lastRequestBitPerfect_ = requestBitPerfect;

    SinkConfig sinkCfg{};
    sinkCfg.sampleRateHz = currentInfo_.sampleRateHz > 0 ? currentInfo_.sampleRateHz : 48000;
    sinkCfg.bitDepth = currentInfo_.bitDepth > 0 ? currentInfo_.bitDepth : 24;
    sinkCfg.channelCount = 2;
    sinkCfg.requestBitPerfect = requestBitPerfect;

    sink_.setTargetDeviceId(targetDeviceId);
    if (!sink_.open(sinkCfg, &MizzNativePlayer::audioRenderCallback, this)) {
        return false;
    }

    const SinkTelemetry st = sink_.telemetry();
    const uint32_t outRate = st.actualSampleRateHz > 0 ? st.actualSampleRateHz : sinkCfg.sampleRateHz;
    activeOutputRate_.store(outRate, std::memory_order_release);
    dsp_.prepare(outRate, 2);
    return true;
}

bool MizzNativePlayer::loadAndPlay(
    const std::string& path,
    int fd,
    int64_t offset,
    int64_t length,
    bool requestBitPerfect,
    int32_t targetDeviceId,
    int32_t clickPopRampMs,
    bool autoPlay
) {
    std::lock_guard<std::mutex> lock(controlMutex_);

    clickPopRampMs_.store(std::clamp(clickPopRampMs, 50, 150), std::memory_order_relaxed);

    if (playing_.load(std::memory_order_acquire) && sink_.isHealthy()) {
        dsp_.triggerRampMs(std::min(clickPopRampMs, 60), false);
        std::this_thread::sleep_for(std::chrono::milliseconds(45));
    }

    playing_.store(false, std::memory_order_release);
    sink_.pause();
    stopDecoderThreadLocked();

    auto newDecoder = openNativeDecoder(path, fd, offset, length, false);
    if (!newDecoder) {
        __android_log_print(ANDROID_LOG_ERROR, ENG_TAG, "Failed to open decoder for path=%s fd=%d", path.c_str(), fd);
        return false;
    }

    const AudioStreamInfo info = newDecoder->streamInfo();
    if (info.sampleRateHz == 0) {
        __android_log_print(ANDROID_LOG_ERROR, ENG_TAG, "Decoder returned 0 Hz sample rate");
        return false;
    }

    decoder_ = std::move(newDecoder);
    {
        std::lock_guard<std::mutex> nextLock(nextDecoderMutex_);
        nextDecoder_.reset();
    }
    currentInfo_ = info;
    activeSourceRate_.store(info.sampleRateHz, std::memory_order_release);

    ringBuffer_.reset();
    playedOutputFrames_.store(0, std::memory_order_release);
    playbackStartSourceFrame_.store(0, std::memory_order_release);
    pendingSeekMs_.store(-1, std::memory_order_release);
    decoderEof_.store(false, std::memory_order_release);
    trackEnded_.store(false, std::memory_order_release);

    if (!openSinkInternalLocked(targetDeviceId, requestBitPerfect)) {
        __android_log_print(ANDROID_LOG_ERROR, ENG_TAG, "AAudioSink open failed");
        decoder_.reset();
        return false;
    }

    threadStop_.store(false, std::memory_order_release);
    decoderThread_ = std::thread(&MizzNativePlayer::decoderThreadLoop, this);

    for (int i = 0; i < 24; ++i) {
        if (ringBuffer_.availableToRead() >= 16384 || decoderEof_.load(std::memory_order_acquire)) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }

    if (autoPlay) {
        dsp_.triggerRampMs(clickPopRampMs_.load(std::memory_order_relaxed), true);
        if (sink_.start()) {
            playing_.store(true, std::memory_order_release);
        } else {
            playing_.store(false, std::memory_order_release);
        }
    }

    return true;
}

bool MizzNativePlayer::preloadNextTrack(const std::string& path, int fd, int64_t offset, int64_t length) {
    auto candidate = openNativeDecoder(path, fd, offset, length, false);
    if (!candidate) return false;
    std::lock_guard<std::mutex> lock(nextDecoderMutex_);
    nextInfo_ = candidate->streamInfo();
    nextDecoder_ = std::move(candidate);
    return true;
}

bool MizzNativePlayer::play() {
    std::lock_guard<std::mutex> lock(controlMutex_);
    if (!decoder_) return false;

    if (!sink_.isHealthy()) {
        __android_log_print(ANDROID_LOG_INFO, ENG_TAG, "Sink unhealthy on play(), reopening AAudio route...");
        if (!openSinkInternalLocked(lastTargetDeviceId_, lastRequestBitPerfect_)) {
            if (lastTargetDeviceId_ != 0) {
                if (!openSinkInternalLocked(0, lastRequestBitPerfect_)) {
                    playing_.store(false, std::memory_order_release);
                    return false;
                }
            } else {
                playing_.store(false, std::memory_order_release);
                return false;
            }
        }
    }

    dsp_.triggerRampMs(clickPopRampMs_.load(std::memory_order_relaxed), true);
    if (!sink_.start()) {
        // Retry once with clean default route if stream was invalidated mid-call
        if (!openSinkInternalLocked(0, lastRequestBitPerfect_) || !sink_.start()) {
            playing_.store(false, std::memory_order_release);
            return false;
        }
    }

    playing_.store(true, std::memory_order_release);
    decodeCv_.notify_all();
    return true;
}

void MizzNativePlayer::pause() {
    std::lock_guard<std::mutex> lock(controlMutex_);
    const bool wasPlaying = playing_.load(std::memory_order_acquire);
    if (wasPlaying && sink_.isHealthy()) {
        dsp_.triggerRampMs(std::min(clickPopRampMs_.load(std::memory_order_relaxed), 60), false);
        std::this_thread::sleep_for(std::chrono::milliseconds(45));
    }
    playing_.store(false, std::memory_order_release);
    sink_.pause();
}

void MizzNativePlayer::stop() {
    std::lock_guard<std::mutex> lock(controlMutex_);
    playing_.store(false, std::memory_order_release);
    trackEnded_.store(false, std::memory_order_release);
    decoderEof_.store(false, std::memory_order_release);
    // Stop and join decoder thread FIRST (decoder thread NEVER touches controlMutex_, so join is 100% deadlock-free)
    stopDecoderThreadLocked();
    sink_.close();
    decoder_.reset();
    {
        std::lock_guard<std::mutex> nextLock(nextDecoderMutex_);
        nextDecoder_.reset();
    }
    ringBuffer_.reset();
    playedOutputFrames_.store(0, std::memory_order_release);
    playbackStartSourceFrame_.store(0, std::memory_order_release);
}

bool MizzNativePlayer::reopenOutputSink(int32_t targetDeviceId, bool requestBitPerfect) {
    std::lock_guard<std::mutex> lock(controlMutex_);
    const bool wasPlaying = playing_.load(std::memory_order_acquire);

    if (!decoder_) {
        lastTargetDeviceId_ = targetDeviceId;
        lastRequestBitPerfect_ = requestBitPerfect;
        sink_.close();
        return true;
    }

    // Preserve exact current source frame position across route change (e.g., 3.5mm plug/unplug)
    const uint32_t srcRate = activeSourceRate_.load(std::memory_order_acquire);
    const uint32_t oldOutRate = activeOutputRate_.load(std::memory_order_acquire);
    const double speed = playbackSpeed_.load(std::memory_order_acquire);
    const int64_t played = playedOutputFrames_.load(std::memory_order_acquire);
    const int64_t elapsedSrc = (oldOutRate > 0)
        ? static_cast<int64_t>(static_cast<double>(played) * (static_cast<double>(srcRate) * speed / static_cast<double>(oldOutRate)))
        : 0;
    const int64_t preservedSrcFrame = playbackStartSourceFrame_.load(std::memory_order_acquire) + elapsedSrc;

    playing_.store(false, std::memory_order_release);
    sink_.close();

    if (!openSinkInternalLocked(targetDeviceId, requestBitPerfect)) {
        if (targetDeviceId != 0) {
            if (!openSinkInternalLocked(0, requestBitPerfect)) {
                return false;
            }
        } else {
            return false;
        }
    }

    playbackStartSourceFrame_.store(preservedSrcFrame, std::memory_order_release);
    playedOutputFrames_.store(0, std::memory_order_release);

    if (wasPlaying) {
        dsp_.triggerRampMs(clickPopRampMs_.load(std::memory_order_relaxed), true);
        if (sink_.start()) {
            playing_.store(true, std::memory_order_release);
            decodeCv_.notify_all();
            return true;
        }
        playing_.store(false, std::memory_order_release);
        return false;
    }
    return true;
}

void MizzNativePlayer::seekToMs(int64_t positionMs) {
    const int64_t clamped = std::max<int64_t>(0, positionMs);
    dsp_.triggerRampMs(50, false);
    pendingSeekMs_.store(clamped, std::memory_order_release);
    trackEnded_.store(false, std::memory_order_release);
    decodeCv_.notify_all();
}

void MizzNativePlayer::setAbLoopMs(int64_t pointAMs, int64_t pointBMs) {
    abLoopAMs_.store(pointAMs, std::memory_order_relaxed);
    abLoopBMs_.store(pointBMs, std::memory_order_release);
}

void MizzNativePlayer::setPlaybackSpeed(double speed) {
    playbackSpeed_.store(std::clamp(speed, 0.55, 1.55), std::memory_order_release);
}

void MizzNativePlayer::setClickPopRampMs(int32_t rampMs) {
    clickPopRampMs_.store(std::clamp(rampMs, 50, 150), std::memory_order_relaxed);
}

void MizzNativePlayer::updateDspParams(const DspRuntimeParams& params) {
    dsp_.publishParams(params);
}

NativeTelemetrySnapshot MizzNativePlayer::snapshot() const {
    NativeTelemetrySnapshot snap{};
    snap.isPlaying = playing_.load(std::memory_order_acquire);
    snap.trackEnded = trackEnded_.load(std::memory_order_acquire);
    snap.streamDisconnected = sink_.isDisconnected();
    snap.gaplessTransitions = gaplessTransitions_.load(std::memory_order_acquire);

    const uint32_t srcRate = activeSourceRate_.load(std::memory_order_acquire);
    const uint32_t outRate = activeOutputRate_.load(std::memory_order_acquire);
    const double speed = playbackSpeed_.load(std::memory_order_acquire);

    const int64_t startSrcFrame = playbackStartSourceFrame_.load(std::memory_order_acquire);
    const int64_t outPlayed = playedOutputFrames_.load(std::memory_order_acquire);
    const int64_t elapsedSrcFrames = (outRate > 0)
        ? static_cast<int64_t>(static_cast<double>(outPlayed) * (static_cast<double>(srcRate) * speed / static_cast<double>(outRate)))
        : 0;
    const int64_t curSrcFrame = startSrcFrame + elapsedSrcFrames;

    snap.positionMs = (srcRate > 0) ? (curSrcFrame * 1000LL) / static_cast<int64_t>(srcRate) : 0;

    if (controlMutex_.try_lock()) {
        snap.durationMs = currentInfo_.durationMs;
        snap.sourceSampleRateHz = currentInfo_.sampleRateHz;
        snap.sourceBitDepth = currentInfo_.bitDepth;
        snap.sourceBitrateKbps = currentInfo_.bitrateKbps;
        snap.sourceCodec = currentInfo_.codecName;
        snap.sourceIsLossless = currentInfo_.isLossless;
        const SinkTelemetry st = sink_.telemetry();
        snap.outputSampleRateHz = st.actualSampleRateHz;
        snap.outputBitDepth = st.actualBitDepth;
        snap.framesPerBurst = st.framesPerBurst;
        snap.isBitPerfectVerified = st.isBitPerfectVerified;
        snap.outputDriverNote = st.diagnosticNote;
        controlMutex_.unlock();
    } else {
        snap.sourceSampleRateHz = srcRate;
        snap.outputSampleRateHz = outRate;
    }

    if (snap.durationMs > 0 && snap.positionMs > snap.durationMs) {
        snap.positionMs = snap.durationMs;
    }
    return snap;
}

void MizzNativePlayer::decoderThreadLoop() {
    std::vector<double> rawDecode(kDecodeChunkFrames * 2);
    std::vector<double> stereoBuf;
    stereoBuf.reserve(kDecodeChunkFrames * 4);
    std::vector<double> resampledOut;
    resampledOut.reserve(kDecodeChunkFrames * 4);

    double fracPos = 0.0;
    size_t stereoAvailFrames = 0;
    size_t stereoReadFrame = 0;

    while (!threadStop_.load(std::memory_order_acquire)) {
        const int64_t seekMs = pendingSeekMs_.exchange(-1, std::memory_order_acq_rel);
        if (seekMs >= 0 && decoder_) {
            const uint32_t srcRate = activeSourceRate_.load(std::memory_order_acquire);
            const int64_t targetFrame = (seekMs * static_cast<int64_t>(srcRate)) / 1000LL;
            if (decoder_->seekToFrame(targetFrame)) {
                ringBuffer_.reset();
                stereoBuf.clear();
                stereoAvailFrames = 0;
                stereoReadFrame = 0;
                fracPos = 0.0;
                playbackStartSourceFrame_.store(targetFrame, std::memory_order_release);
                playedOutputFrames_.store(0, std::memory_order_release);
                decoderEof_.store(false, std::memory_order_release);
                trackEnded_.store(false, std::memory_order_release);
                dsp_.triggerRampMs(50, true);
            }
        }

        const int64_t loopA = abLoopAMs_.load(std::memory_order_relaxed);
        const int64_t loopB = abLoopBMs_.load(std::memory_order_acquire);
        if (loopA >= 0 && loopB > loopA && playing_.load(std::memory_order_relaxed)) {
            const uint32_t srcRate = activeSourceRate_.load(std::memory_order_acquire);
            const uint32_t outRate = activeOutputRate_.load(std::memory_order_acquire);
            const double speed = playbackSpeed_.load(std::memory_order_relaxed);
            const int64_t played = playedOutputFrames_.load(std::memory_order_relaxed);
            const int64_t curSrc = playbackStartSourceFrame_.load(std::memory_order_relaxed) +
                static_cast<int64_t>(static_cast<double>(played) * (static_cast<double>(srcRate) * speed / std::max(1.0, static_cast<double>(outRate))));
            const int64_t curMs = (srcRate > 0) ? (curSrc * 1000LL) / srcRate : 0;
            if (curMs >= loopB) {
                pendingSeekMs_.store(loopA, std::memory_order_release);
                continue;
            }
        }

        if (ringBuffer_.availableToWrite() < kDecodeChunkFrames * 4) {
            std::unique_lock<std::mutex> cvLock(cvMutex_);
            decodeCv_.wait_for(cvLock, std::chrono::milliseconds(8), [this] {
                return threadStop_.load(std::memory_order_acquire) ||
                       pendingSeekMs_.load(std::memory_order_acquire) >= 0;
            });
            continue;
        }

        if (!decoder_ || decoderEof_.load(std::memory_order_acquire)) {
            std::unique_lock<std::mutex> cvLock(cvMutex_);
            decodeCv_.wait_for(cvLock, std::chrono::milliseconds(15), [this] {
                return threadStop_.load(std::memory_order_acquire) ||
                       pendingSeekMs_.load(std::memory_order_acquire) >= 0;
            });
            continue;
        }

        const uint32_t srcCh = std::max(1u, currentInfo_.channelCount);
        const uint32_t srcRate = activeSourceRate_.load(std::memory_order_acquire);
        const uint32_t outRate = activeOutputRate_.load(std::memory_order_acquire);
        const double speed = playbackSpeed_.load(std::memory_order_acquire);
        const double stepRatio = (static_cast<double>(srcRate) * speed) / static_cast<double>(std::max(1u, outRate));
        const bool needsResample = std::abs(stepRatio - 1.0) > 1e-4;

        if (!needsResample) {
            const int64_t frames = decoder_->decodeFrames(rawDecode.data(), kDecodeChunkFrames);
            if (frames > 0) {
                if (srcCh == 2) {
                    ringBuffer_.write(rawDecode.data(), static_cast<size_t>(frames) * 2);
                } else {
                    resampledOut.resize(static_cast<size_t>(frames) * 2);
                    for (int64_t i = 0; i < frames; ++i) {
                        const double s = rawDecode[static_cast<size_t>(i) * srcCh];
                        resampledOut[static_cast<size_t>(i) * 2] = s;
                        resampledOut[static_cast<size_t>(i) * 2 + 1] = s;
                    }
                    ringBuffer_.write(resampledOut.data(), static_cast<size_t>(frames) * 2);
                }
            } else {
                bool handedOff = false;
                if (!threadStop_.load(std::memory_order_acquire)) {
                    std::lock_guard<std::mutex> nextLock(nextDecoderMutex_);
                    if (nextDecoder_ && nextInfo_.sampleRateHz == currentInfo_.sampleRateHz) {
                        decoder_ = std::move(nextDecoder_);
                        currentInfo_ = nextInfo_;
                        playbackStartSourceFrame_.store(0, std::memory_order_release);
                        playedOutputFrames_.store(0, std::memory_order_release);
                        gaplessTransitions_.fetch_add(1, std::memory_order_release);
                        handedOff = true;
                    }
                }
                if (!handedOff) {
                    decoderEof_.store(true, std::memory_order_release);
                }
            }
        } else {
            if (stereoAvailFrames - stereoReadFrame < 16) {
                const size_t tail = stereoAvailFrames - stereoReadFrame;
                if (tail > 0 && stereoReadFrame > 0) {
                    std::memmove(stereoBuf.data(), stereoBuf.data() + stereoReadFrame * 2, tail * 2 * sizeof(double));
                }
                stereoBuf.resize(tail * 2);
                stereoReadFrame = 0;
                stereoAvailFrames = tail;

                const int64_t frames = decoder_->decodeFrames(rawDecode.data(), kDecodeChunkFrames);
                if (frames > 0) {
                    const size_t oldSize = stereoBuf.size();
                    stereoBuf.resize(oldSize + static_cast<size_t>(frames) * 2);
                    for (int64_t i = 0; i < frames; ++i) {
                        const double l = rawDecode[static_cast<size_t>(i) * srcCh];
                        const double r = (srcCh > 1) ? rawDecode[static_cast<size_t>(i) * srcCh + 1] : l;
                        stereoBuf[oldSize + static_cast<size_t>(i) * 2] = l;
                        stereoBuf[oldSize + static_cast<size_t>(i) * 2 + 1] = r;
                    }
                    stereoAvailFrames += static_cast<size_t>(frames);
                } else {
                    decoderEof_.store(true, std::memory_order_release);
                    continue;
                }
            }

            resampledOut.clear();
            while (stereoReadFrame + 3 < stereoAvailFrames && resampledOut.size() < kDecodeChunkFrames * 2) {
                const size_t i0 = stereoReadFrame;
                const size_t i1 = stereoReadFrame + 1;
                const size_t i2 = stereoReadFrame + 2;
                const size_t i3 = stereoReadFrame + 3;

                const double outL = hermite4(
                    stereoBuf[i0 * 2], stereoBuf[i1 * 2], stereoBuf[i2 * 2], stereoBuf[i3 * 2], fracPos
                );
                const double outR = hermite4(
                    stereoBuf[i0 * 2 + 1], stereoBuf[i1 * 2 + 1], stereoBuf[i2 * 2 + 1], stereoBuf[i3 * 2 + 1], fracPos
                );
                resampledOut.push_back(outL);
                resampledOut.push_back(outR);

                fracPos += stepRatio;
                const size_t advance = static_cast<size_t>(fracPos);
                if (advance > 0) {
                    stereoReadFrame += advance;
                    fracPos -= static_cast<double>(advance);
                }
            }
            if (!resampledOut.empty()) {
                ringBuffer_.write(resampledOut.data(), resampledOut.size());
            }
        }
    }
}

size_t MizzNativePlayer::audioRenderCallback(
    double* outInterleaved,
    size_t requestedFrames,
    void* userData
) noexcept {
    auto* self = static_cast<MizzNativePlayer*>(userData);
    if (!self || !outInterleaved || requestedFrames == 0) return 0;

    if (!self->playing_.load(std::memory_order_acquire)) {
        std::fill(outInterleaved, outInterleaved + requestedFrames * 2, 0.0);
        return requestedFrames;
    }

    const size_t samplesWanted = requestedFrames * 2;
    const size_t samplesRead = self->ringBuffer_.read(outInterleaved, samplesWanted);
    const size_t framesRead = samplesRead / 2;

    if (samplesRead < samplesWanted) {
        std::fill(outInterleaved + samplesRead, outInterleaved + samplesWanted, 0.0);
        if (self->decoderEof_.load(std::memory_order_acquire) && framesRead == 0) {
            self->trackEnded_.store(true, std::memory_order_release);
            self->playing_.store(false, std::memory_order_release);
        }
    }

    if (framesRead > 0) {
        self->playedOutputFrames_.fetch_add(static_cast<int64_t>(framesRead), std::memory_order_relaxed);
    }

    self->dsp_.processBlock(outInterleaved, requestedFrames, 2);
    return requestedFrames;
}

} // namespace mizz::audio
