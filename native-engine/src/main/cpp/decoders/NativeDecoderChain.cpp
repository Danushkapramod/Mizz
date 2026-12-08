#include "NativeDecoderChain.h"

#include <android/log.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaExtractor.h>
#include <media/NdkMediaFormat.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <unistd.h>
#include <vector>

#define DEC_TAG "MizzDecoder"

namespace mizz::audio {

namespace {

inline uint16_t readLe16(const uint8_t* p) noexcept {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8);
}

inline uint32_t readLe32(const uint8_t* p) noexcept {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) |
           (static_cast<uint32_t>(p[3]) << 24);
}

inline uint64_t readLe64(const uint8_t* p) noexcept {
    return static_cast<uint64_t>(readLe32(p)) | (static_cast<uint64_t>(readLe32(p + 4)) << 32);
}

// ============================================================================
// 1. BIT-EXACT WAV DIRECT DECODER (16 / 24 / 32-bit PCM & IEEE Float up to 768 kHz)
// ============================================================================
class WavDirectDecoder final : public AudioDecoder {
public:
    ~WavDirectDecoder() override { close(); }

    bool openFile(const std::string& path) override {
        close();
        file_ = std::fopen(path.c_str(), "rb");
        if (!file_) return false;
        return parseHeader();
    }

    bool openFd(int fd, int64_t offset, int64_t /*length*/) override {
        close();
        int dupFd = ::dup(fd);
        if (dupFd < 0) return false;
        file_ = ::fdopen(dupFd, "rb");
        if (!file_) {
            ::close(dupFd);
            return false;
        }
        baseOffset_ = offset;
        std::fseek(file_, static_cast<long>(baseOffset_), SEEK_SET);
        return parseHeader();
    }

    bool openSource(MediaDataSource* /*source*/) override { return false; }

    AudioStreamInfo streamInfo() const override { return info_; }

    int64_t decodeFrames(double* outInterleavedDouble, size_t maxFrames) override {
        if (!file_ || maxFrames == 0 || bytesPerFrame_ == 0) return 0;
        const int64_t remainingFrames = info_.totalFrames - currentFrame_;
        if (remainingFrames <= 0) return 0;

        const size_t framesToRead = static_cast<size_t>(std::min<int64_t>(remainingFrames, static_cast<int64_t>(maxFrames)));
        const size_t bytesNeeded = framesToRead * bytesPerFrame_;
        if (rawBuf_.size() < bytesNeeded) rawBuf_.resize(bytesNeeded);

        const size_t bytesRead = std::fread(rawBuf_.data(), 1, bytesNeeded, file_);
        const size_t actualFrames = bytesRead / bytesPerFrame_;
        if (actualFrames == 0) return 0;

        const uint32_t ch = info_.channelCount;
        const uint8_t* ptr = rawBuf_.data();

        for (size_t f = 0; f < actualFrames; ++f) {
            for (uint32_t c = 0; c < ch; ++c) {
                double sample = 0.0;
                if (audioFormat_ == 3 && info_.bitDepth == 32) {
                    float v = 0.0f;
                    std::memcpy(&v, ptr, 4);
                    sample = static_cast<double>(v);
                    ptr += 4;
                } else if (audioFormat_ == 3 && info_.bitDepth == 64) {
                    double v = 0.0;
                    std::memcpy(&v, ptr, 8);
                    sample = v;
                    ptr += 8;
                } else if (info_.bitDepth == 16) {
                    const int16_t v = static_cast<int16_t>(readLe16(ptr));
                    sample = static_cast<double>(v) / 32768.0;
                    ptr += 2;
                } else if (info_.bitDepth == 24) {
                    int32_t v = (static_cast<int32_t>(ptr[0])) |
                                (static_cast<int32_t>(ptr[1]) << 8) |
                                (static_cast<int32_t>(ptr[2]) << 16);
                    if (v & 0x800000) v |= ~0xFFFFFF;
                    sample = static_cast<double>(v) / 8388608.0;
                    ptr += 3;
                } else if (info_.bitDepth == 32) {
                    const int32_t v = static_cast<int32_t>(readLe32(ptr));
                    sample = static_cast<double>(v) / 2147483648.0;
                    ptr += 4;
                }
                outInterleavedDouble[f * ch + c] = sample;
            }
        }

        currentFrame_ += static_cast<int64_t>(actualFrames);
        return static_cast<int64_t>(actualFrames);
    }

    bool seekToFrame(int64_t frameIndex) override {
        if (!file_ || bytesPerFrame_ == 0) return false;
        const int64_t clamped = std::clamp<int64_t>(frameIndex, 0, info_.totalFrames);
        const int64_t bytePos = dataOffset_ + clamped * static_cast<int64_t>(bytesPerFrame_);
        if (std::fseek(file_, static_cast<long>(bytePos), SEEK_SET) != 0) return false;
        currentFrame_ = clamped;
        return true;
    }

    void close() override {
        if (file_) {
            std::fclose(file_);
            file_ = nullptr;
        }
    }

private:
    bool parseHeader() {
        uint8_t riff[12];
        if (std::fread(riff, 1, 12, file_) != 12) return false;
        if (std::memcmp(riff, "RIFF", 4) != 0 || std::memcmp(riff + 8, "WAVE", 4) != 0) return false;

        bool foundFmt = false;
        bool foundData = false;
        uint32_t dataSize = 0;

        while (!foundData) {
            uint8_t chunkHdr[8];
            if (std::fread(chunkHdr, 1, 8, file_) != 8) break;
            const uint32_t chunkSize = readLe32(chunkHdr + 4);

            if (std::memcmp(chunkHdr, "fmt ", 4) == 0 && chunkSize >= 16) {
                std::vector<uint8_t> fmt(chunkSize);
                if (std::fread(fmt.data(), 1, chunkSize, file_) != chunkSize) return false;
                audioFormat_ = readLe16(fmt.data());
                info_.channelCount = readLe16(fmt.data() + 2);
                info_.sampleRateHz = readLe32(fmt.data() + 4);
                info_.bitDepth = readLe16(fmt.data() + 14);
                if (audioFormat_ == 0xFFFE && chunkSize >= 40) {
                    audioFormat_ = readLe16(fmt.data() + 24);
                }
                foundFmt = (audioFormat_ == 1 || audioFormat_ == 3) &&
                           info_.channelCount >= 1 && info_.channelCount <= 2 &&
                           (info_.bitDepth == 16 || info_.bitDepth == 24 || info_.bitDepth == 32 || info_.bitDepth == 64);
            } else if (std::memcmp(chunkHdr, "data", 4) == 0) {
                dataOffset_ = std::ftell(file_);
                dataSize = chunkSize;
                foundData = true;
                break;
            } else {
                std::fseek(file_, static_cast<long>(chunkSize + (chunkSize & 1)), SEEK_CUR);
            }
        }

        if (!foundFmt || !foundData || info_.sampleRateHz == 0) return false;

        bytesPerFrame_ = (info_.bitDepth / 8) * info_.channelCount;
        info_.totalFrames = dataSize / bytesPerFrame_;
        info_.durationMs = (info_.totalFrames * 1000LL) / info_.sampleRateHz;
        info_.bitrateKbps = (info_.sampleRateHz * info_.bitDepth * info_.channelCount) / 1000;
        info_.isLossless = true;
        info_.codecName = "WAV";
        info_.encoding = info_.bitDepth == 16 ? SampleEncoding::Pcm16
                        : (info_.bitDepth == 24 ? SampleEncoding::Pcm24 : SampleEncoding::Float32);
        return true;
    }

    FILE* file_ = nullptr;
    int64_t baseOffset_ = 0;
    int64_t dataOffset_ = 0;
    int64_t currentFrame_ = 0;
    uint16_t audioFormat_ = 1;
    uint32_t bytesPerFrame_ = 4;
    AudioStreamInfo info_{};
    std::vector<uint8_t> rawBuf_;
};

// ============================================================================
// 2. PURE C++20 DSD (.DSF) DECODER (64-Bit Decimation to 88.2 / 176.4 kHz PCM)
// ============================================================================
class DsfNativeDecoder final : public AudioDecoder {
public:
    ~DsfNativeDecoder() override { close(); }

    bool openFile(const std::string& path) override {
        close();
        file_ = std::fopen(path.c_str(), "rb");
        if (!file_) return false;
        return parseDsf();
    }

    bool openFd(int fd, int64_t offset, int64_t /*length*/) override {
        close();
        int dupFd = ::dup(fd);
        if (dupFd < 0) return false;
        file_ = ::fdopen(dupFd, "rb");
        if (!file_) { ::close(dupFd); return false; }
        std::fseek(file_, static_cast<long>(offset), SEEK_SET);
        return parseDsf();
    }

    bool openSource(MediaDataSource* /*source*/) override { return false; }
    AudioStreamInfo streamInfo() const override { return info_; }

    int64_t decodeFrames(double* outInterleavedDouble, size_t maxFrames) override {
        if (!file_ || maxFrames == 0 || blockSizePerChannel_ == 0) return 0;

        size_t produced = 0;
        // 32:1 decimation (DSD64 2.8224 MHz -> 88.2 kHz PCM; DSD128 -> 176.4 kHz PCM)
        constexpr int kBytesPerOutFrame = 4; // 32 DSD bits per output PCM sample

        while (produced < maxFrames && currentPcmFrame_ < info_.totalFrames) {
            if (blockBytePos_ >= blockSizePerChannel_) {
                const size_t totalBlockBytes = blockSizePerChannel_ * info_.channelCount;
                if (blockBuf_.size() < totalBlockBytes) blockBuf_.resize(totalBlockBytes);
                if (std::fread(blockBuf_.data(), 1, totalBlockBytes, file_) < totalBlockBytes) {
                    break;
                }
                blockBytePos_ = 0;
            }

            const size_t availOut = (blockSizePerChannel_ - blockBytePos_) / kBytesPerOutFrame;
            const size_t toGen = std::min<size_t>(availOut, std::min<size_t>(maxFrames - produced, static_cast<size_t>(info_.totalFrames - currentPcmFrame_)));
            if (toGen == 0) {
                blockBytePos_ = blockSizePerChannel_;
                continue;
            }

            const uint8_t* ch0 = blockBuf_.data() + blockBytePos_;
            const uint8_t* ch1 = (info_.channelCount > 1)
                ? (blockBuf_.data() + blockSizePerChannel_ + blockBytePos_)
                : ch0;

            for (size_t i = 0; i < toGen; ++i) {
                double sumL = 0.0, sumR = 0.0;
                for (int b = 0; b < kBytesPerOutFrame; ++b) {
                    const uint8_t byteL = ch0[i * kBytesPerOutFrame + b];
                    const uint8_t byteR = ch1[i * kBytesPerOutFrame + b];
                    for (int bit = 0; bit < 8; ++bit) {
                        const int shift = lsbFirst_ ? bit : (7 - bit);
                        sumL += ((byteL >> shift) & 1) ? 1.0 : -1.0;
                        sumR += ((byteR >> shift) & 1) ? 1.0 : -1.0;
                    }
                }
                // 2-pole smooth lowpass on 32-bit CIC average for ultra-clean DSD-to-PCM output
                const double rawL = sumL / 32.0;
                const double rawR = sumR / 32.0;
                lp1L_ = 0.55 * rawL + 0.45 * lp1L_;
                lp2L_ = 0.55 * lp1L_ + 0.45 * lp2L_;
                lp1R_ = 0.55 * rawR + 0.45 * lp1R_;
                lp2R_ = 0.55 * lp1R_ + 0.45 * lp2R_;

                outInterleavedDouble[(produced + i) * 2] = lp2L_;
                outInterleavedDouble[(produced + i) * 2 + 1] = lp2R_;
            }

            blockBytePos_ += toGen * kBytesPerOutFrame;
            produced += toGen;
            currentPcmFrame_ += static_cast<int64_t>(toGen);
        }

        return static_cast<int64_t>(produced);
    }

    bool seekToFrame(int64_t frameIndex) override {
        if (!file_ || blockSizePerChannel_ == 0) return false;
        const int64_t clamped = std::clamp<int64_t>(frameIndex, 0, info_.totalFrames);
        const int64_t framesPerBlock = static_cast<int64_t>(blockSizePerChannel_ / 4);
        const int64_t blockIdx = clamped / std::max<int64_t>(1, framesPerBlock);
        const int64_t byteOffset = dataOffset_ + blockIdx * static_cast<int64_t>(blockSizePerChannel_ * info_.channelCount);
        if (std::fseek(file_, static_cast<long>(byteOffset), SEEK_SET) != 0) return false;
        blockBytePos_ = blockSizePerChannel_;
        currentPcmFrame_ = blockIdx * framesPerBlock;
        lp1L_ = lp2L_ = lp1R_ = lp2R_ = 0.0;
        return true;
    }

    void close() override {
        if (file_) { std::fclose(file_); file_ = nullptr; }
    }

private:
    bool parseDsf() {
        uint8_t hdr[92];
        if (std::fread(hdr, 1, 92, file_) != 92) return false;
        if (std::memcmp(hdr, "DSD ", 4) != 0 || std::memcmp(hdr + 28, "fmt ", 4) != 0 || std::memcmp(hdr + 80, "data", 4) != 0) {
            return false;
        }
        const uint32_t channels = readLe32(hdr + 52);
        const uint32_t dsdRate = readLe32(hdr + 56);
        const uint32_t bitsPerSample = readLe32(hdr + 60);
        const uint64_t dsdSamples = readLe64(hdr + 64);
        blockSizePerChannel_ = readLe32(hdr + 72);
        lsbFirst_ = (bitsPerSample == 1);

        if (channels < 1 || channels > 2 || dsdRate < 2822400 || blockSizePerChannel_ == 0) return false;

        dataOffset_ = std::ftell(file_);
        blockBytePos_ = blockSizePerChannel_;
        info_.channelCount = 2;
        info_.sampleRateHz = dsdRate / 32; // DSD64 -> 88200 Hz, DSD128 -> 176400 Hz
        info_.bitDepth = 24;
        info_.isDsd = true;
        info_.isLossless = true;
        info_.dsdMultiplier = dsdRate / 44100;
        info_.totalFrames = static_cast<int64_t>(dsdSamples / 32);
        info_.durationMs = (info_.totalFrames * 1000LL) / info_.sampleRateHz;
        info_.bitrateKbps = (dsdRate * channels) / 1000;
        info_.codecName = "DSD" + std::to_string(info_.dsdMultiplier);
        info_.encoding = SampleEncoding::Float64;
        return true;
    }

    FILE* file_ = nullptr;
    int64_t dataOffset_ = 0;
    uint32_t blockSizePerChannel_ = 4096;
    size_t blockBytePos_ = 4096;
    bool lsbFirst_ = true;
    int64_t currentPcmFrame_ = 0;
    double lp1L_ = 0.0, lp2L_ = 0.0, lp1R_ = 0.0, lp2R_ = 0.0;
    AudioStreamInfo info_{};
    std::vector<uint8_t> blockBuf_;
};

// ============================================================================
// 3. ANDROID NDK AMEDIACODEC DECODER (FLAC, MP3, AAC, M4A, ALAC, OPUS, OGG, WEBM)
// ============================================================================
class MediaCodecNdkDecoder final : public AudioDecoder {
public:
    ~MediaCodecNdkDecoder() override { close(); }

    bool openFile(const std::string& path) override {
        close();
        const int fd = ::open(path.c_str(), O_RDONLY);
        if (fd < 0) return false;
        const off_t fileLen = ::lseek(fd, 0, SEEK_END);
        ::lseek(fd, 0, SEEK_SET);
        const bool ok = openInternalFd(fd, 0, fileLen > 0 ? fileLen : 0x7fffffffffffffffLL);
        ::close(fd);
        return ok;
    }

    bool openFd(int fd, int64_t offset, int64_t length) override {
        close();
        return openInternalFd(fd, offset, length);
    }

    bool openSource(MediaDataSource* /*source*/) override { return false; }
    AudioStreamInfo streamInfo() const override { return info_; }

    int64_t decodeFrames(double* outInterleavedDouble, size_t maxFrames) override {
        if (!extractor_ || !codec_ || maxFrames == 0) return 0;

        const uint32_t ch = info_.channelCount;
        size_t outFrames = 0;

        while (outFrames < maxFrames) {
            // Drain leftover decoded PCM first
            if (pcmReadPos_ < pcmBuf_.size()) {
                const size_t availSamples = pcmBuf_.size() - pcmReadPos_;
                const size_t availFrames = availSamples / ch;
                const size_t takeFrames = std::min(availFrames, maxFrames - outFrames);
                std::memcpy(
                    outInterleavedDouble + outFrames * ch,
                    pcmBuf_.data() + pcmReadPos_,
                    takeFrames * ch * sizeof(double)
                );
                pcmReadPos_ += takeFrames * ch;
                outFrames += takeFrames;
                if (pcmReadPos_ >= pcmBuf_.size()) {
                    pcmBuf_.clear();
                    pcmReadPos_ = 0;
                }
                if (outFrames >= maxFrames) break;
            }

            if (outputEof_) break;

            // Feed compressed input packets into AMediaCodec
            if (!inputEof_) {
                const ssize_t inIdx = AMediaCodec_dequeueInputBuffer(codec_, 2000);
                if (inIdx >= 0) {
                    size_t bufSize = 0;
                    uint8_t* inBuf = AMediaCodec_getInputBuffer(codec_, static_cast<size_t>(inIdx), &bufSize);
                    const ssize_t sampleSize = AMediaExtractor_readSampleData(extractor_, inBuf, bufSize);
                    if (sampleSize < 0) {
                        AMediaCodec_queueInputBuffer(codec_, static_cast<size_t>(inIdx), 0, 0, 0, AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                        inputEof_ = true;
                    } else {
                        const int64_t ptsUs = AMediaExtractor_getSampleTime(extractor_);
                        AMediaCodec_queueInputBuffer(codec_, static_cast<size_t>(inIdx), 0, static_cast<size_t>(sampleSize), ptsUs >= 0 ? static_cast<uint64_t>(ptsUs) : 0, 0);
                        AMediaExtractor_advance(extractor_);
                    }
                }
            }

            // Pull decoded PCM output from AMediaCodec
            AMediaCodecBufferInfo bufInfo{};
            const ssize_t outIdx = AMediaCodec_dequeueOutputBuffer(codec_, &bufInfo, 5000);
            if (outIdx >= 0) {
                tryAgainCount_ = 0;
                size_t outSize = 0;
                uint8_t* outBuf = AMediaCodec_getOutputBuffer(codec_, static_cast<size_t>(outIdx), &outSize);
                if (outBuf && bufInfo.size > 0) {
                    appendDecodedPcm(outBuf + bufInfo.offset, static_cast<size_t>(bufInfo.size));
                }
                AMediaCodec_releaseOutputBuffer(codec_, static_cast<size_t>(outIdx), false);
                if (bufInfo.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) {
                    outputEof_ = true;
                }
            } else if (outIdx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
                tryAgainCount_ = 0;
                AMediaFormat* fmt = AMediaCodec_getOutputFormat(codec_);
                if (fmt) {
                    int32_t sr = 0, channels = 0, pcmEnc = 2;
                    if (AMediaFormat_getInt32(fmt, AMEDIAFORMAT_KEY_SAMPLE_RATE, &sr) && sr > 0) {
                        info_.sampleRateHz = static_cast<uint32_t>(sr);
                    }
                    if (AMediaFormat_getInt32(fmt, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &channels) && channels > 0) {
                        info_.channelCount = static_cast<uint32_t>(channels);
                    }
                    if (AMediaFormat_getInt32(fmt, "pcm-encoding", &pcmEnc)) {
                        pcmEncoding_ = pcmEnc;
                    }
                    AMediaFormat_delete(fmt);
                }
            } else if (outIdx == AMEDIACODEC_INFO_TRY_AGAIN_LATER) {
                // Bounded stall protection prevents infinite spin whether inputEof_ is true or codec stalled
                const int limit = inputEof_ ? 40 : 120;
                if (++tryAgainCount_ > limit) {
                    outputEof_ = true;
                }
            } else if (outIdx != AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED) {
                // Unexpected AMediaCodec error -> exit decode loop cleanly instead of spinning forever
                __android_log_print(ANDROID_LOG_WARN, DEC_TAG, "AMediaCodec dequeueOutputBuffer error=%zd, ending stream", outIdx);
                outputEof_ = true;
            }
        }

        return static_cast<int64_t>(outFrames);
    }

    bool seekToFrame(int64_t frameIndex) override {
        if (!extractor_ || !codec_ || info_.sampleRateHz == 0) return false;
        const int64_t clamped = std::max<int64_t>(0, frameIndex);
        const int64_t targetUs = (clamped * 1000000LL) / static_cast<int64_t>(info_.sampleRateHz);
        AMediaExtractor_seekTo(extractor_, targetUs, AMEDIAEXTRACTOR_SEEK_CLOSEST_SYNC);
        AMediaCodec_flush(codec_);
        pcmBuf_.clear();
        pcmReadPos_ = 0;
        inputEof_ = false;
        outputEof_ = false;
        tryAgainCount_ = 0;
        return true;
    }

    void close() override {
        if (codec_) {
            AMediaCodec_stop(codec_);
            AMediaCodec_delete(codec_);
            codec_ = nullptr;
        }
        if (extractor_) {
            AMediaExtractor_delete(extractor_);
            extractor_ = nullptr;
        }
        pcmBuf_.clear();
        pcmReadPos_ = 0;
    }

private:
    void appendDecodedPcm(const uint8_t* data, size_t sizeBytes) {
        if (pcmEncoding_ == 4) { // AudioFormat.ENCODING_PCM_FLOAT
            const size_t count = sizeBytes / 4;
            const auto* f = reinterpret_cast<const float*>(data);
            pcmBuf_.reserve(pcmBuf_.size() + count);
            for (size_t i = 0; i < count; ++i) pcmBuf_.push_back(static_cast<double>(f[i]));
        } else if (pcmEncoding_ == 21) { // AudioFormat.ENCODING_PCM_24BIT_PACKED
            const size_t count = sizeBytes / 3;
            pcmBuf_.reserve(pcmBuf_.size() + count);
            for (size_t i = 0; i < count; ++i) {
                const uint8_t* p = data + i * 3;
                int32_t v = (static_cast<int32_t>(p[0])) |
                            (static_cast<int32_t>(p[1]) << 8) |
                            (static_cast<int32_t>(p[2]) << 16);
                if (v & 0x800000) v |= ~0xFFFFFF;
                pcmBuf_.push_back(static_cast<double>(v) / 8388608.0);
            }
        } else if (pcmEncoding_ == 22) { // AudioFormat.ENCODING_PCM_32BIT
            const size_t count = sizeBytes / 4;
            const auto* s = reinterpret_cast<const int32_t*>(data);
            pcmBuf_.reserve(pcmBuf_.size() + count);
            for (size_t i = 0; i < count; ++i) pcmBuf_.push_back(static_cast<double>(s[i]) / 2147483648.0);
        } else { // Standard ENCODING_PCM_16BIT (2)
            const size_t count = sizeBytes / 2;
            const auto* s = reinterpret_cast<const int16_t*>(data);
            pcmBuf_.reserve(pcmBuf_.size() + count);
            for (size_t i = 0; i < count; ++i) pcmBuf_.push_back(static_cast<double>(s[i]) / 32768.0);
        }
    }

    bool openInternalFd(int fd, int64_t offset, int64_t length) {
        extractor_ = AMediaExtractor_new();
        if (!extractor_) return false;

        if (AMediaExtractor_setDataSourceFd(extractor_, fd, offset, length) != AMEDIA_OK) {
            __android_log_print(ANDROID_LOG_ERROR, DEC_TAG, "AMediaExtractor_setDataSourceFd failed");
            return false;
        }

        const size_t trackCount = AMediaExtractor_getTrackCount(extractor_);
        int audioTrack = -1;
        AMediaFormat* trackFmt = nullptr;
        std::string mimeStr;

        for (size_t i = 0; i < trackCount; ++i) {
            AMediaFormat* fmt = AMediaExtractor_getTrackFormat(extractor_, i);
            const char* mime = nullptr;
            if (fmt && AMediaFormat_getString(fmt, AMEDIAFORMAT_KEY_MIME, &mime) && mime) {
                if (std::strncmp(mime, "audio/", 6) == 0) {
                    audioTrack = static_cast<int>(i);
                    trackFmt = fmt;
                    mimeStr = mime;
                    break;
                }
            }
            if (fmt) AMediaFormat_delete(fmt);
        }

        if (audioTrack < 0 || !trackFmt) return false;
        AMediaExtractor_selectTrack(extractor_, static_cast<size_t>(audioTrack));

        int32_t sr = 48000, ch = 2, bitrate = 0, pcmEnc = 2, bitsPerSample = 0;
        int64_t durationUs = 0;
        AMediaFormat_getInt32(trackFmt, AMEDIAFORMAT_KEY_SAMPLE_RATE, &sr);
        AMediaFormat_getInt32(trackFmt, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &ch);
        AMediaFormat_getInt32(trackFmt, AMEDIAFORMAT_KEY_BIT_RATE, &bitrate);
        AMediaFormat_getInt64(trackFmt, AMEDIAFORMAT_KEY_DURATION, &durationUs);
        if (AMediaFormat_getInt32(trackFmt, "pcm-encoding", &pcmEnc)) {
            pcmEncoding_ = pcmEnc;
        }
        AMediaFormat_getInt32(trackFmt, "bits-per-sample", &bitsPerSample);

        // Request float or 24-bit output from lossless decoders where Android supports it
        codec_ = AMediaCodec_createDecoderByType(mimeStr.c_str());
        if (!codec_) {
            AMediaFormat_delete(trackFmt);
            return false;
        }

        if (AMediaCodec_configure(codec_, trackFmt, nullptr, nullptr, 0) != AMEDIA_OK ||
            AMediaCodec_start(codec_) != AMEDIA_OK) {
            AMediaFormat_delete(trackFmt);
            close();
            return false;
        }
        AMediaFormat_delete(trackFmt);

        info_.sampleRateHz = sr > 0 ? static_cast<uint32_t>(sr) : 48000;
        info_.channelCount = ch > 0 ? static_cast<uint32_t>(ch) : 2;
        info_.durationMs = durationUs > 0 ? (durationUs / 1000LL) : 0;
        info_.totalFrames = (durationUs > 0 && info_.sampleRateHz > 0)
            ? (durationUs * info_.sampleRateHz) / 1000000LL : 0;
        info_.bitrateKbps = bitrate > 0 ? static_cast<uint32_t>(bitrate / 1000) : 0;

        if (mimeStr.find("flac") != std::string::npos) {
            info_.codecName = "FLAC"; info_.isLossless = true;
            info_.bitDepth = bitsPerSample > 0 ? static_cast<uint32_t>(bitsPerSample) : (pcmEncoding_ == 4 ? 24 : 16);
        } else if (mimeStr.find("alac") != std::string::npos) {
            info_.codecName = "ALAC"; info_.isLossless = true; info_.bitDepth = bitsPerSample > 0 ? static_cast<uint32_t>(bitsPerSample) : 16;
        } else if (mimeStr.find("opus") != std::string::npos) {
            info_.codecName = "OPUS"; info_.isLossless = false; info_.bitDepth = 16;
        } else if (mimeStr.find("vorbis") != std::string::npos) {
            info_.codecName = "OGG"; info_.isLossless = false; info_.bitDepth = 16;
        } else if (mimeStr.find("mp4a") != std::string::npos || mimeStr.find("aac") != std::string::npos) {
            info_.codecName = "AAC"; info_.isLossless = false; info_.bitDepth = 16;
        } else if (mimeStr.find("mpeg") != std::string::npos) {
            info_.codecName = "MP3"; info_.isLossless = false; info_.bitDepth = 16;
        } else if (mimeStr.find("raw") != std::string::npos) {
            info_.codecName = "PCM"; info_.isLossless = true; info_.bitDepth = bitsPerSample > 0 ? static_cast<uint32_t>(bitsPerSample) : 16;
        } else {
            info_.codecName = "AUDIO"; info_.isLossless = false; info_.bitDepth = 16;
        }

        return true;
    }

    AMediaExtractor* extractor_ = nullptr;
    AMediaCodec* codec_ = nullptr;
    int32_t pcmEncoding_ = 2;
    bool inputEof_ = false;
    bool outputEof_ = false;
    int tryAgainCount_ = 0;
    AudioStreamInfo info_{};
    std::vector<double> pcmBuf_;
    size_t pcmReadPos_ = 0;
};

} // namespace

std::unique_ptr<AudioDecoder> openNativeDecoder(
    const std::string& path,
    int fd,
    int64_t offset,
    int64_t length,
    bool /*preferDoP*/
) {
    // 1. Try bit-exact WAV direct decoder first (supports up to 768 kHz / 32-bit float)
    {
        auto wav = std::make_unique<WavDirectDecoder>();
        const bool ok = (fd >= 0) ? wav->openFd(fd, offset, length) : wav->openFile(path);
        if (ok) return wav;
    }

    // 2. Try pure C++20 DSD (.dsf) decoder
    {
        auto dsf = std::make_unique<DsfNativeDecoder>();
        const bool ok = (fd >= 0) ? dsf->openFd(fd, offset, length) : dsf->openFile(path);
        if (ok) return dsf;
    }

    // 3. Universal NDK AMediaExtractor / AMediaCodec decoder (FLAC, MP3, AAC, M4A, ALAC, OPUS, OGG, WEBM)
    {
        auto mc = std::make_unique<MediaCodecNdkDecoder>();
        const bool ok = (fd >= 0) ? mc->openFd(fd, offset, length) : mc->openFile(path);
        if (ok) return mc;
    }

    return nullptr;
}

} // namespace mizz::audio
