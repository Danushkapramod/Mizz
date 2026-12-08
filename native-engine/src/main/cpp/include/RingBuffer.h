#pragma once

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <type_traits>
#include <vector>

namespace mizz::audio {

/**
 * Lock-free Single-Producer Single-Consumer (SPSC) Ring Buffer.
 *
 * Real-Time Audio Safety Guarantees:
 * - Zero heap allocations after construction.
 * - Zero mutex locks or syscalls in write() / read().
 * - Cache-line aligned (64-byte) head and tail atomics eliminate false sharing
 *   between the decoder thread (producer) and audio render callback (consumer).
 */
template <typename T>
class LockFreeSpscRingBuffer {
    static_assert(std::is_trivially_copyable_v<T>, "RingBuffer elements must be trivially copyable");

public:
    explicit LockFreeSpscRingBuffer(size_t requestedCapacity)
        : capacity_(nextPowerOfTwo(requestedCapacity < 1024 ? 1024 : requestedCapacity)),
          mask_(capacity_ - 1),
          storage_(capacity_) {}

    LockFreeSpscRingBuffer(const LockFreeSpscRingBuffer&) = delete;
    LockFreeSpscRingBuffer& operator=(const LockFreeSpscRingBuffer&) = delete;

    [[nodiscard]] size_t capacity() const noexcept { return capacity_; }

    [[nodiscard]] size_t availableToRead() const noexcept {
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t r = readIndex_.load(std::memory_order_relaxed);
        return w - r;
    }

    [[nodiscard]] size_t availableToWrite() const noexcept {
        const size_t w = writeIndex_.load(std::memory_order_relaxed);
        const size_t r = readIndex_.load(std::memory_order_acquire);
        return capacity_ - (w - r);
    }

    size_t write(const T* src, size_t count) noexcept {
        const size_t freeSpace = availableToWrite();
        const size_t toWrite = count < freeSpace ? count : freeSpace;
        if (toWrite == 0) return 0;

        const size_t w = writeIndex_.load(std::memory_order_relaxed);
        const size_t pos = w & mask_;
        const size_t firstChunk = std::min(toWrite, capacity_ - pos);

        std::memcpy(storage_.data() + pos, src, firstChunk * sizeof(T));
        const size_t secondChunk = toWrite - firstChunk;
        if (secondChunk > 0) {
            std::memcpy(storage_.data(), src + firstChunk, secondChunk * sizeof(T));
        }

        writeIndex_.store(w + toWrite, std::memory_order_release);
        return toWrite;
    }

    size_t read(T* dst, size_t count) noexcept {
        const size_t avail = availableToRead();
        const size_t toRead = count < avail ? count : avail;
        if (toRead == 0) return 0;

        const size_t r = readIndex_.load(std::memory_order_relaxed);
        const size_t pos = r & mask_;
        const size_t firstChunk = std::min(toRead, capacity_ - pos);

        std::memcpy(dst, storage_.data() + pos, firstChunk * sizeof(T));
        const size_t secondChunk = toRead - firstChunk;
        if (secondChunk > 0) {
            std::memcpy(dst + firstChunk, storage_.data(), secondChunk * sizeof(T));
        }

        readIndex_.store(r + toRead, std::memory_order_release);
        return toRead;
    }

    void reset() noexcept {
        readIndex_.store(0, std::memory_order_relaxed);
        writeIndex_.store(0, std::memory_order_release);
    }

private:
    static size_t nextPowerOfTwo(size_t v) noexcept {
        size_t p = 1;
        while (p < v) p <<= 1;
        return p;
    }

    const size_t capacity_;
    const size_t mask_;
    std::vector<T> storage_;

    alignas(64) std::atomic<size_t> writeIndex_{0};
    alignas(64) std::atomic<size_t> readIndex_{0};
};

} // namespace mizz::audio
