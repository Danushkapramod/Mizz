#pragma once

#include <cstddef>
#include <cstdint>
#include <string>

namespace mizz::audio {

enum class SampleEncoding : int32_t {
    Pcm16 = 0,
    Pcm24 = 1,
    Pcm32 = 2,
    Float32 = 3,
    Float64 = 4,
    DsdNative = 5,
    DsdOverPcm = 6
};

struct AudioStreamInfo {
    uint32_t sampleRateHz = 0;
    uint32_t bitDepth = 0;
    uint32_t channelCount = 2;
    uint32_t bitrateKbps = 0;
    int64_t totalFrames = 0;
    int64_t durationMs = 0;
    SampleEncoding encoding = SampleEncoding::Pcm16;
    bool isLossless = false;
    bool isDsd = false;
    uint32_t dsdMultiplier = 0; // 64, 128, 256, 512
    double replayGainTrackDb = 0.0;
    double replayGainAlbumDb = 0.0;
    double replayGainTrackPeak = 1.0;
    double replayGainAlbumPeak = 1.0;
    bool hasReplayGain = false;
    std::string codecName;
};

/**
 * Pluggable data source interface (Tier 3 extensible: local file, SAF FD, HTTP/YouTube cache,
 * SMB/CIFS, WebDAV, UPnP/DLNA, Subsonic/Navidrome).
 */
class MediaDataSource {
public:
    virtual ~MediaDataSource() = default;
    virtual int64_t readAt(int64_t offset, uint8_t* buffer, size_t size) = 0;
    virtual int64_t size() const = 0;
    virtual bool isSeekable() const = 0;
    virtual std::string uri() const = 0;
};

/**
 * Abstract audio decoder running exclusively on the non-real-time decoder thread.
 * Always outputs canonical interleaved 64-bit floating-point PCM (or raw DSD packets when passthrough active).
 */
class AudioDecoder {
public:
    virtual ~AudioDecoder() = default;

    virtual bool openFile(const std::string& path) = 0;
    virtual bool openFd(int fd, int64_t offset, int64_t length) = 0;
    virtual bool openSource(MediaDataSource* source) = 0;

    virtual AudioStreamInfo streamInfo() const = 0;

    /**
     * Decodes up to `maxFrames` interleaved frames into `outInterleavedDouble`.
     * Returns number of frames decoded, 0 on clean EOF, or -1 on error.
     */
    virtual int64_t decodeFrames(double* outInterleavedDouble, size_t maxFrames) = 0;

    virtual bool seekToFrame(int64_t frameIndex) = 0;
    virtual void close() = 0;
};

} // namespace mizz::audio
