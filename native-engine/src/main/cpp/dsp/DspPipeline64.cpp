#include "DspPipeline64.h"

#include <algorithm>
#include <cmath>

namespace mizz::audio {

namespace {
constexpr double kPi = 3.14159265358979323846;

inline double dbToLinear(double db) noexcept {
    return std::pow(10.0, db / 20.0);
}
} // namespace

DspPipeline64::DspPipeline64() noexcept {
    resetState();
}

void DspPipeline64::prepare(uint32_t sampleRateHz, uint32_t channels) noexcept {
    sampleRateHz_ = sampleRateHz > 0 ? sampleRateHz : 48000;
    channels_ = channels > 0 ? channels : 2;
    resetState();
    rebuildFiltersFromActive();
}

void DspPipeline64::resetState() noexcept {
    for (auto& f : eqFilters_) {
        f.z1L = f.z2L = f.z1R = f.z2R = 0.0;
    }
    bs2bLoL_ = bs2bLoR_ = bs2bHiL_ = bs2bHiR_ = bs2bPrevL_ = bs2bPrevR_ = 0.0;
    limiterGain_ = 1.0;
    revBuf1L_.fill(0.0); revBuf1R_.fill(0.0);
    revBuf2L_.fill(0.0); revBuf2R_.fill(0.0);
    revBuf3L_.fill(0.0); revBuf3R_.fill(0.0);
    revIdx1_ = revIdx2_ = revIdx3_ = 0;
    revLpL_ = revLpR_ = 0.0;
    revHpPrevInL_ = revHpPrevOutL_ = revHpPrevInR_ = revHpPrevOutR_ = 0.0;
    noiseShapeErrL_ = noiseShapeErrR_ = 0.0;
}

void DspPipeline64::publishParams(const DspRuntimeParams& params) noexcept {
    const uint32_t nextSlot = 1u - publishedSlot_.load(std::memory_order_relaxed);
    paramSlots_[nextSlot] = params;
    publishedSlot_.store(nextSlot, std::memory_order_release);
    publishedVersion_.fetch_add(1, std::memory_order_release);
}

void DspPipeline64::triggerRampMs(int32_t rampMs, bool fadeIn) noexcept {
    const int32_t clampedMs = std::clamp(rampMs, 50, 150);
    const int32_t samples = static_cast<int32_t>((static_cast<int64_t>(sampleRateHz_) * clampedMs) / 1000);
    pendingRampSamples_.store(std::max(128, samples), std::memory_order_relaxed);
    pendingRampDirection_.store(fadeIn ? 1 : -1, std::memory_order_release);
}

void DspPipeline64::computeBiquad(const PeqBandConfig& cfg, double sampleRate, BiquadState& out) noexcept {
    if (!cfg.enabled || sampleRate <= 0.0) {
        out.active = false;
        out.b0 = 1.0; out.b1 = out.b2 = out.a1 = out.a2 = 0.0;
        return;
    }
    if (cfg.type == PeqFilterType::Peaking && std::abs(cfg.gainDb) < 0.01) {
        out.active = false;
        return;
    }

    const double fc = std::clamp(cfg.frequencyHz, 10.0, sampleRate * 0.495);
    const double q = std::clamp(cfg.qFactor, 0.1, 25.0);
    const double w0 = 2.0 * kPi * fc / sampleRate;
    const double cosW0 = std::cos(w0);
    const double sinW0 = std::sin(w0);
    const double alpha = sinW0 / (2.0 * q);
    const double aAmp = std::pow(10.0, cfg.gainDb / 40.0);

    double b0 = 1.0, b1 = 0.0, b2 = 0.0, a0 = 1.0, a1 = 0.0, a2 = 0.0;

    switch (cfg.type) {
        case PeqFilterType::Peaking:
            b0 = 1.0 + alpha * aAmp;
            b1 = -2.0 * cosW0;
            b2 = 1.0 - alpha * aAmp;
            a0 = 1.0 + alpha / aAmp;
            a1 = -2.0 * cosW0;
            a2 = 1.0 - alpha / aAmp;
            break;
        case PeqFilterType::LowShelf: {
            const double twoSqrtAAlpha = 2.0 * std::sqrt(aAmp) * alpha;
            b0 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cosW0 + twoSqrtAAlpha);
            b1 = 2.0 * aAmp * ((aAmp - 1.0) - (aAmp + 1.0) * cosW0);
            b2 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cosW0 - twoSqrtAAlpha);
            a0 = (aAmp + 1.0) + (aAmp - 1.0) * cosW0 + twoSqrtAAlpha;
            a1 = -2.0 * ((aAmp - 1.0) + (aAmp + 1.0) * cosW0);
            a2 = (aAmp + 1.0) + (aAmp - 1.0) * cosW0 - twoSqrtAAlpha;
            break;
        }
        case PeqFilterType::HighShelf: {
            const double twoSqrtAAlpha = 2.0 * std::sqrt(aAmp) * alpha;
            b0 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cosW0 + twoSqrtAAlpha);
            b1 = -2.0 * aAmp * ((aAmp - 1.0) + (aAmp + 1.0) * cosW0);
            b2 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cosW0 - twoSqrtAAlpha);
            a0 = (aAmp + 1.0) - (aAmp - 1.0) * cosW0 + twoSqrtAAlpha;
            a1 = 2.0 * ((aAmp - 1.0) - (aAmp + 1.0) * cosW0);
            a2 = (aAmp + 1.0) - (aAmp - 1.0) * cosW0 - twoSqrtAAlpha;
            break;
        }
        case PeqFilterType::LowPass:
            b0 = (1.0 - cosW0) * 0.5;
            b1 = 1.0 - cosW0;
            b2 = (1.0 - cosW0) * 0.5;
            a0 = 1.0 + alpha;
            a1 = -2.0 * cosW0;
            a2 = 1.0 - alpha;
            break;
        case PeqFilterType::HighPass:
            b0 = (1.0 + cosW0) * 0.5;
            b1 = -(1.0 + cosW0);
            b2 = (1.0 + cosW0) * 0.5;
            a0 = 1.0 + alpha;
            a1 = -2.0 * cosW0;
            a2 = 1.0 - alpha;
            break;
    }

    const double invA0 = 1.0 / a0;
    out.b0 = b0 * invA0;
    out.b1 = b1 * invA0;
    out.b2 = b2 * invA0;
    out.a1 = a1 * invA0;
    out.a2 = a2 * invA0;
    out.active = true;
}

void DspPipeline64::rebuildFiltersFromActive() noexcept {
    const double sr = static_cast<double>(sampleRateHz_);
    const int32_t count = std::clamp(active_.bandCount, 0, static_cast<int32_t>(kMaxPeqBands));
    for (size_t i = 0; i < kMaxPeqBands; ++i) {
        if (static_cast<int32_t>(i) < count && active_.eqEnabled && !active_.bitPerfectBypass) {
            computeBiquad(active_.bands[i], sr, eqFilters_[i]);
        } else {
            eqFilters_[i].active = false;
        }
    }

    // BS2B crossfeed coefficients (1st-order low-pass crossfeed + gentle shelf compensation)
    const double fc = std::clamp(active_.crossfeedCutoffHz, 300.0, 2000.0);
    const double x = std::exp(-2.0 * kPi * fc / sr);
    bs2bLoB1_ = x;
    bs2bLoA0_ = 1.0 - x;
    bs2bFeedGain_ = dbToLinear(-std::clamp(active_.crossfeedFeedDb, 1.0, 15.0));
    const double directGain = 1.0 / (1.0 + bs2bFeedGain_);
    bs2bHiA0_ = directGain;
    bs2bHiA1_ = 0.0;
    bs2bHiB1_ = 0.0;
}

inline double DspPipeline64::nextTpdfNoise() noexcept {
    auto stepRng = [this]() noexcept -> double {
        uint64_t x = rngState_;
        x ^= x >> 12;
        x ^= x << 25;
        x ^= x >> 27;
        rngState_ = x;
        return static_cast<double>((x * 0x2545F4914F6CDD1DULL) >> 11) * (1.0 / 9007199254740992.0);
    };
    return (stepRng() - stepRng()); // Triangular PDF in [-1, 1]
}

void DspPipeline64::processBlock(double* interleaved, size_t frameCount, uint32_t channels) noexcept {
    if (!interleaved || frameCount == 0 || channels == 0) return;

    // 1. Lock-free parameter refresh if UI published new state
    const uint64_t ver = publishedVersion_.load(std::memory_order_acquire);
    if (ver != appliedVersion_) {
        const uint32_t slot = publishedSlot_.load(std::memory_order_acquire);
        active_ = paramSlots_[slot];
        appliedVersion_ = ver;
        rebuildFiltersFromActive();
    }

    // Check pending click/pop mute ramp command
    const int32_t dir = pendingRampDirection_.exchange(0, std::memory_order_acquire);
    if (dir != 0) {
        const int32_t samples = std::max(64, pendingRampSamples_.load(std::memory_order_relaxed));
        rampTarget_ = (dir > 0) ? 1.0 : 0.0;
        rampStepPerSample_ = 1.0 / static_cast<double>(samples);
        if (dir > 0 && rampGain_ < 0.001) {
            rampGain_ = 0.0;
        }
    }

    const bool bitPerfect = active_.bitPerfectBypass;

    // Fast Pure Bit-Perfect Path (only applies click/pop zero-cross ramp if transitioning)
    if (bitPerfect) {
        const bool ramping = std::abs(rampGain_ - rampTarget_) > 1e-6;
        if (!ramping) {
            if (rampTarget_ <= 0.0001) {
                std::fill(interleaved, interleaved + frameCount * channels, 0.0);
            }
            return;
        }
        for (size_t i = 0; i < frameCount; ++i) {
            if (rampGain_ < rampTarget_) {
                rampGain_ = std::min(rampTarget_, rampGain_ + rampStepPerSample_);
            } else if (rampGain_ > rampTarget_) {
                rampGain_ = std::max(rampTarget_, rampGain_ - rampStepPerSample_);
            }
            const double g = rampGain_;
            for (uint32_t ch = 0; ch < channels; ++ch) {
                interleaved[i * channels + ch] *= g;
            }
        }
        return;
    }

    // 2. Full 64-Bit Double-Precision Audiophile DSP Pipeline
    const double preampLinear = dbToLinear(active_.preampDb + active_.replayGainDb);
    const double balLeft = active_.balanceDb > 0.0 ? dbToLinear(-active_.balanceDb) : 1.0;
    const double balRight = active_.balanceDb < 0.0 ? dbToLinear(active_.balanceDb) : 1.0;
    const double targetVol = active_.bypassSoftwareVolume ? 1.0 : std::clamp(active_.volumeLinear, 0.0, 1.0);
    const double volSmoothCoeff = 1.0 - std::exp(-1.0 / (0.015 * static_cast<double>(sampleRateHz_)));

    const double sr = static_cast<double>(sampleRateHz_);

    struct ReverbRoomSpec {
        double d1Sec;
        double d2Sec;
        double d3Sec;
        double feedback;
        double lpCutoffHz;
        double hpCutoffHz;
        double wetScale;
    };
    static constexpr ReverbRoomSpec kRooms[7] = {
        {0.013, 0.023, 0.037, 0.24, 5200.0, 180.0, 0.55}, // 0: Studio Booth
        {0.021, 0.039, 0.061, 0.34, 4000.0, 150.0, 0.60}, // 1: Small Room
        {0.031, 0.055, 0.089, 0.42, 3200.0, 135.0, 0.65}, // 2: Medium Room
        {0.043, 0.079, 0.131, 0.50, 2600.0, 120.0, 0.72}, // 3: Acoustic Hall
        {0.059, 0.107, 0.179, 0.58, 2300.0, 110.0, 0.78}, // 4: Concert Hall
        {0.079, 0.149, 0.241, 0.66, 1900.0, 100.0, 0.84}, // 5: Cathedral
        {0.019, 0.047, 0.083, 0.54, 6800.0, 220.0, 0.70}  // 6: Studio Plate
    };
    const auto& room = kRooms[std::clamp<int32_t>(active_.reverbRoomId, 0, 6)];

    const size_t d1Len = std::clamp<size_t>(static_cast<size_t>(sr * room.d1Sec), 64, kDelay1Max - 1);
    const size_t d2Len = std::clamp<size_t>(static_cast<size_t>(sr * room.d2Sec), 64, kDelay2Max - 1);
    const size_t d3Len = std::clamp<size_t>(static_cast<size_t>(sr * room.d3Sec), 64, kDelay3Max - 1);
    // Keep ring indices strictly in-bounds when switching from a large room to a smaller room
    if (revIdx1_ >= d1Len) revIdx1_ %= d1Len;
    if (revIdx2_ >= d2Len) revIdx2_ %= d2Len;
    if (revIdx3_ >= d3Len) revIdx3_ %= d3Len;

    const double revMix = std::clamp(active_.reverbMix, 0.0, 0.85);
    const bool useReverb = revMix > 0.005;
    const double orbitDepth = std::clamp(active_.orbit8dDepth, 0.0, 0.90);
    const bool useOrbit = orbitDepth > 0.005;
    const double lfoInc = (2.0 * kPi * 0.12) / sr;

    // Room-tuned warm reverb damping coefficients
    const double lpCoeff = 1.0 - std::exp(-2.0 * kPi * std::min(room.lpCutoffHz, sr * 0.42) / sr);
    const double hpCoeff = std::exp(-2.0 * kPi * room.hpCutoffHz / sr);
    const double revFeedback = room.feedback;
    const double revWetScale = room.wetScale;

    // Limiter release coefficient (~60 ms transparent release)
    const double limRelease = std::exp(-1.0 / (0.060 * sr));
    const double ditherLsb = 1.0 / 8388608.0; // 24-bit LSB scale

    for (size_t i = 0; i < frameCount; ++i) {
        double l = interleaved[i * channels];
        double r = (channels > 1) ? interleaved[i * channels + 1] : l;

        // Preamp + ReplayGain
        l *= preampLinear;
        r *= preampLinear;

        // 64-Bit Direct Form II Transposed PEQ Cascade
        if (active_.eqEnabled) {
            for (size_t b = 0; b < kMaxPeqBands; ++b) {
                auto& f = eqFilters_[b];
                if (!f.active) continue;

                const double outL = f.b0 * l + f.z1L;
                f.z1L = f.b1 * l - f.a1 * outL + f.z2L;
                f.z2L = f.b2 * l - f.a2 * outL;
                l = outL;

                const double outR = f.b0 * r + f.z1R;
                f.z1R = f.b1 * r - f.a1 * outR + f.z2R;
                f.z2R = f.b2 * r - f.a2 * outR;
                r = outR;
            }
        }

        // BS2B Stereo Crossfeed (reduces IEM hard-panned fatigue)
        if (active_.crossfeedEnabled) {
            bs2bLoL_ = bs2bLoA0_ * l + bs2bLoB1_ * bs2bLoL_;
            bs2bLoR_ = bs2bLoA0_ * r + bs2bLoB1_ * bs2bLoR_;
            const double newL = bs2bHiA0_ * (l + bs2bFeedGain_ * bs2bLoR_);
            const double newR = bs2bHiA0_ * (r + bs2bFeedGain_ * bs2bLoL_);
            l = newL;
            r = newR;
        }

        // Optional AudioMod Acoustic Hall Reverb (zero noise, zero metallic ringing)
        if (useReverb) {
            const double hpL = hpCoeff * (revHpPrevOutL_ + l - revHpPrevInL_);
            revHpPrevInL_ = l; revHpPrevOutL_ = hpL;
            const double hpR = hpCoeff * (revHpPrevOutR_ + r - revHpPrevInR_);
            revHpPrevInR_ = r; revHpPrevOutR_ = hpR;

            const double tap1L = revBuf1L_[revIdx1_];
            const double tap1R = revBuf1R_[revIdx1_];
            const double tap2L = revBuf2L_[revIdx2_];
            const double tap2R = revBuf2R_[revIdx2_];
            const double tap3L = revBuf3L_[revIdx3_];
            const double tap3R = revBuf3R_[revIdx3_];

            // Room-tuned low-pass damped cross-coupled feedback
            revLpL_ += lpCoeff * ((hpL + revFeedback * tap3R) - revLpL_);
            revLpR_ += lpCoeff * ((hpR + revFeedback * tap3L) - revLpR_);

            revBuf1L_[revIdx1_] = revLpL_;
            revBuf1R_[revIdx1_] = revLpR_;
            revBuf2L_[revIdx2_] = tap1L;
            revBuf2R_[revIdx2_] = tap1R;
            revBuf3L_[revIdx3_] = tap2L;
            revBuf3R_[revIdx3_] = tap2R;

            revIdx1_ = (revIdx1_ + 1) % d1Len;
            revIdx2_ = (revIdx2_ + 1) % d2Len;
            revIdx3_ = (revIdx3_ + 1) % d3Len;

            const double wetL = 0.42 * tap1L + 0.34 * tap2R + 0.24 * tap3L;
            const double wetR = 0.42 * tap1R + 0.34 * tap2L + 0.24 * tap3R;
            const double dryGain = std::max(0.52, 1.0 - revMix * 0.36);
            l = l * dryGain + wetL * revMix * revWetScale;
            r = r * dryGain + wetR * revMix * revWetScale;
        }

        // Optional AudioMod 8D Spatial Orbit LFO
        if (useOrbit) {
            const double pan = std::sin(lfoPhase_) * orbitDepth; // -0.9 .. +0.9
            lfoPhase_ += lfoInc;
            if (lfoPhase_ >= 2.0 * kPi) lfoPhase_ -= 2.0 * kPi;
            const double angle = (pan + 1.0) * (kPi * 0.25);
            l *= std::cos(angle) * 1.15;
            r *= std::sin(angle) * 1.15;
        }

        // 0.1 dB Precision L/R Channel Balance
        l *= balLeft;
        r *= balRight;

        // Smooth 100-Step / 0.5 dB Fine Volume & Click/Pop Ramp
        smoothedVol_ += volSmoothCoeff * (targetVol - smoothedVol_);
        if (rampGain_ < rampTarget_) {
            rampGain_ = std::min(rampTarget_, rampGain_ + rampStepPerSample_);
        } else if (rampGain_ > rampTarget_) {
            rampGain_ = std::max(rampTarget_, rampGain_ - rampStepPerSample_);
        }
        const double totalGain = smoothedVol_ * rampGain_;
        l *= totalGain;
        r *= totalGain;

        // Transparent Peak Limiter (guarantees zero digital clipping)
        if (active_.limiterEnabled) {
            const double peak = std::max(std::abs(l), std::abs(r));
            constexpr double threshold = 0.985;
            if (peak > threshold) {
                const double needed = threshold / peak;
                if (needed < limiterGain_) limiterGain_ = needed;
            } else {
                limiterGain_ = 1.0 - limRelease * (1.0 - limiterGain_);
            }
            l *= limiterGain_;
            r *= limiterGain_;
        }

        // Post-DSP Dithering
        if (active_.ditherMode == DitherMode::Tpdf) {
            l += nextTpdfNoise() * ditherLsb;
            r += nextTpdfNoise() * ditherLsb;
        } else if (active_.ditherMode == DitherMode::NoiseShaped) {
            const double dL = nextTpdfNoise() * ditherLsb;
            const double dR = nextTpdfNoise() * ditherLsb;
            const double qL = l + dL - 0.5 * noiseShapeErrL_;
            const double qR = r + dR - 0.5 * noiseShapeErrR_;
            noiseShapeErrL_ = qL - l;
            noiseShapeErrR_ = qR - r;
            l = qL;
            r = qR;
        }

        interleaved[i * channels] = std::clamp(l, -1.0, 1.0);
        if (channels > 1) {
            interleaved[i * channels + 1] = std::clamp(r, -1.0, 1.0);
        }
    }
}

} // namespace mizz::audio
