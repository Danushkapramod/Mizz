#pragma once

#include <cstddef>
#include <cstdint>

namespace mizz::audio {

enum class PeqFilterType : int32_t {
    Peaking = 0,
    LowShelf = 1,
    HighShelf = 2,
    LowPass = 3,
    HighPass = 4
};

enum class DitherMode : int32_t {
    Off = 0,
    Tpdf = 1,
    NoiseShaped = 2
};

struct PeqBandConfig {
    bool enabled = true;
    PeqFilterType type = PeqFilterType::Peaking;
    double frequencyHz = 1000.0;
    double gainDb = 0.0;
    double qFactor = 1.414;
};

struct DspTelemetry {
    bool bitPerfectBypass = false;
    bool peqActive = false;
    int32_t activePeqBands = 0;
    double appliedPreampDb = 0.0;
    bool limiterActive = false;
    bool crossfeedActive = false;
    bool replayGainActive = false;
    bool resamplerActive = false;
    bool audioModActive = false;
    DitherMode ditherMode = DitherMode::Off;
    double leftBalanceDb = 0.0;
    double rightBalanceDb = 0.0;
};

/**
 * Real-time 64-bit double-precision DSP node contract.
 *
 * STRICT GUARDRAILS:
 * - process() runs on the real-time audio thread: NO malloc/new, NO mutex locks, NO logging, NO I/O.
 * - prepare() is called off the audio thread whenever the track's native sample rate changes
 *   so biquad coefficients are always calculated at the track's native rate without pre-resampling.
 */
class DspNode {
public:
    virtual ~DspNode() = default;

    virtual void prepare(uint32_t sampleRateHz, uint32_t channelCount) noexcept = 0;
    virtual void reset() noexcept = 0;
    virtual void process(double* interleaved, size_t frameCount, uint32_t channelCount) noexcept = 0;
    [[nodiscard]] virtual bool isEnabled() const noexcept = 0;
};

} // namespace mizz::audio
