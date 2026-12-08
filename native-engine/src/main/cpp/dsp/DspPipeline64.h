#pragma once

#include "DspNode.h"
#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>

namespace mizz::audio {

constexpr size_t kMaxPeqBands = 20;

struct DspRuntimeParams {
    bool bitPerfectBypass = false;
    bool eqEnabled = false;
    int32_t bandCount = 0;
    std::array<PeqBandConfig, kMaxPeqBands> bands{};
    double preampDb = 0.0;
    bool limiterEnabled = true;

    bool crossfeedEnabled = false;
    double crossfeedCutoffHz = 700.0;
    double crossfeedFeedDb = 4.5;

    double replayGainDb = 0.0;
    double balanceDb = 0.0; // negative = attenuate right, positive = attenuate left
    double volumeLinear = 0.5;
    bool bypassSoftwareVolume = false;

    DitherMode ditherMode = DitherMode::Tpdf;

    // AudioMod creative DSP (always bypassed when bitPerfectBypass == true)
    double reverbMix = 0.0;       // 0.0 .. 0.85
    int32_t reverbRoomId = 3;     // 0=Studio Booth, 1=Small Room, 2=Medium Room, 3=Acoustic Hall, 4=Concert Hall, 5=Cathedral, 6=Studio Plate
    double orbit8dDepth = 0.0;    // 0.0 .. 1.0
};

/**
 * Real-time 64-bit double-precision DSP pipeline.
 *
 * STRICT AUDIO THREAD SAFETY:
 * - processBlock() performs ZERO heap allocations, ZERO mutex locks, ZERO I/O.
 * - Parameter updates from UI/Kotlin write to an atomic double-buffered slot and bump
 *   an atomic version counter; audio callback swaps cleanly via lock-free load.
 * - All biquads run in Direct Form II Transposed in 64-bit IEEE-754 double precision
 *   at the track's native sample rate.
 */
class DspPipeline64 {
public:
    DspPipeline64() noexcept;

    void prepare(uint32_t sampleRateHz, uint32_t channels) noexcept;
    void resetState() noexcept;

    // Safe to call from any non-audio thread (UI / binder thread)
    void publishParams(const DspRuntimeParams& params) noexcept;

    // Trigger smooth 50-150 ms zero-cross mute/unmute ramp (click/pop suppression)
    void triggerRampMs(int32_t rampMs, bool fadeIn) noexcept;

    // Strictly real-time audio callback entry point
    void processBlock(double* interleaved, size_t frameCount, uint32_t channels) noexcept;

    [[nodiscard]] bool isFadeOutComplete() const noexcept {
        return rampTarget_ <= 0.0001 && rampGain_ <= 0.0005;
    }

private:
    struct BiquadState {
        double b0 = 1.0, b1 = 0.0, b2 = 0.0, a1 = 0.0, a2 = 0.0;
        double z1L = 0.0, z2L = 0.0;
        double z1R = 0.0, z2R = 0.0;
        bool active = false;
    };

    void rebuildFiltersFromActive() noexcept;
    static void computeBiquad(const PeqBandConfig& cfg, double sampleRate, BiquadState& out) noexcept;
    inline double nextTpdfNoise() noexcept;

    uint32_t sampleRateHz_ = 48000;
    uint32_t channels_ = 2;

    // Lock-free double-buffer for parameter handoff (no mutex!)
    DspRuntimeParams paramSlots_[2]{};
    std::atomic<uint32_t> publishedSlot_{0};
    std::atomic<uint64_t> publishedVersion_{0};
    uint64_t appliedVersion_{0};
    DspRuntimeParams active_{};

    std::array<BiquadState, kMaxPeqBands> eqFilters_{};

    // BS2B crossfeed 1st-order IIR states
    double bs2bLoA0_ = 0.0, bs2bLoB1_ = 0.0;
    double bs2bHiA0_ = 1.0, bs2bHiA1_ = 0.0, bs2bHiB1_ = 0.0;
    double bs2bLoL_ = 0.0, bs2bLoR_ = 0.0;
    double bs2bHiL_ = 0.0, bs2bHiR_ = 0.0;
    double bs2bPrevL_ = 0.0, bs2bPrevR_ = 0.0;
    double bs2bFeedGain_ = 0.0;

    // Smooth volume & click/pop ramp states
    double smoothedVol_ = 1.0;
    double rampGain_ = 0.0;
    double rampTarget_ = 1.0;
    double rampStepPerSample_ = 0.0003;
    std::atomic<int32_t> pendingRampSamples_{0};
    std::atomic<int32_t> pendingRampDirection_{0}; // 1 = fade in, -1 = fade out

    // Transparent peak limiter envelope
    double limiterGain_ = 1.0;

    // Pre-allocated fixed-size stereo hall reverb delay buffers (zero runtime malloc!)
    static constexpr size_t kDelay1Max = 16384;
    static constexpr size_t kDelay2Max = 32768;
    static constexpr size_t kDelay3Max = 49152;
    std::array<double, kDelay1Max> revBuf1L_{};
    std::array<double, kDelay1Max> revBuf1R_{};
    std::array<double, kDelay2Max> revBuf2L_{};
    std::array<double, kDelay2Max> revBuf2R_{};
    std::array<double, kDelay3Max> revBuf3L_{};
    std::array<double, kDelay3Max> revBuf3R_{};
    size_t revIdx1_ = 0, revIdx2_ = 0, revIdx3_ = 0;
    double revLpL_ = 0.0, revLpR_ = 0.0;
    double revHpPrevInL_ = 0.0, revHpPrevOutL_ = 0.0;
    double revHpPrevInR_ = 0.0, revHpPrevOutR_ = 0.0;

    // 8D spatial LFO oscillator state
    double lfoPhase_ = 0.0;

    // Fast lock-free xorshift64* PRNG for TPDF dither
    uint64_t rngState_ = 0x9E3779B97F4A7C15ULL;
    double noiseShapeErrL_ = 0.0;
    double noiseShapeErrR_ = 0.0;
};

} // namespace mizz::audio
