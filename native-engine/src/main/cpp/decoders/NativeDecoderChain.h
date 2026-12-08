#pragma once

#include "AudioDecoder.h"
#include <memory>
#include <string>

namespace mizz::audio {

/**
 * Factory selecting the optimal bit-exact native decoder for any local file, SAF FD, or cached stream:
 * 1. WavDirectDecoder  — Bit-exact RIFF WAV (16/24/32-bit int & float up to 768 kHz)
 * 2. DsdDirectDecoder  — Pure C++20 .dsf / .dff DSD64-256 (DoP or 64-bit FIR DSD-to-PCM)
 * 3. MediaCodecDecoder — Android NDK AMediaExtractor/AMediaCodec (FLAC, MP3, AAC, M4A, ALAC, OPUS, OGG, WEBM)
 */
std::unique_ptr<AudioDecoder> openNativeDecoder(
    const std::string& path,
    int fd,
    int64_t offset,
    int64_t length,
    bool preferDoP
);

} // namespace mizz::audio
