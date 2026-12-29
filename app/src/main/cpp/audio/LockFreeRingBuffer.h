#pragma once

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <vector>

namespace audio {

/**
 * Wait-Free SPSC (Single-Producer, Single-Consumer) Lock-Free Ring Buffer
 *
 * 專為串流解碼執行緒 (ExoPlayer / AudioPlaybackCapture) 與 Oboe Real-Time Audio Callback
 * 之間的低延遲 PCM 傳輸設計。容量為 2 的冪次，以位元遮罩取代取餘數，並透過 64-byte 快取行對齊
 * 避免 False Sharing。
 */
class LockFreeStereoRingBuffer {
public:
    // 預設 32768 stereo frames (~682ms @48kHz)，足夠吸收網路串流抖動同時維持低延遲讀取
    explicit LockFreeStereoRingBuffer(uint32_t capacityFramesPowerOf2 = 32768)
        : mCapacityFrames(roundUpPowerOf2(capacityFramesPowerOf2)),
          mMask(mCapacityFrames - 1),
          mBuffer(static_cast<size_t>(mCapacityFrames) * 2, 0.0f) {}

    void clear() noexcept {
        mReadIndex.store(mWriteIndex.load(std::memory_order_acquire), std::memory_order_release);
    }

    uint32_t availableReadFrames() const noexcept {
        const uint32_t w = mWriteIndex.load(std::memory_order_acquire);
        const uint32_t r = mReadIndex.load(std::memory_order_relaxed);
        return w - r;
    }

    uint32_t availableWriteFrames() const noexcept {
        const uint32_t w = mWriteIndex.load(std::memory_order_relaxed);
        const uint32_t r = mReadIndex.load(std::memory_order_acquire);
        return mCapacityFrames - (w - r);
    }

    /**
     * Producer 寫入交錯立體聲浮點 PCM (L, R, L, R...)
     * @return 實際寫入的 frame 數
     */
    uint32_t write(const float* interleavedStereo, uint32_t numFrames) noexcept {
        if (!interleavedStereo || numFrames == 0) return 0;

        const uint32_t w = mWriteIndex.load(std::memory_order_relaxed);
        const uint32_t r = mReadIndex.load(std::memory_order_acquire);
        const uint32_t freeFrames = mCapacityFrames - (w - r);
        const uint32_t toWrite = std::min(numFrames, freeFrames);
        if (toWrite == 0) return 0;

        const uint32_t startPos = w & mMask;
        const uint32_t firstPart = std::min(toWrite, mCapacityFrames - startPos);
        const uint32_t secondPart = toWrite - firstPart;

        std::memcpy(&mBuffer[static_cast<size_t>(startPos) * 2],
                    interleavedStereo,
                    static_cast<size_t>(firstPart) * 2 * sizeof(float));

        if (secondPart > 0) {
            std::memcpy(&mBuffer[0],
                        interleavedStereo + static_cast<size_t>(firstPart) * 2,
                        static_cast<size_t>(secondPart) * 2 * sizeof(float));
        }

        mWriteIndex.store(w + toWrite, std::memory_order_release);
        return toWrite;
    }

    /**
     * Consumer (Oboe Audio Callback) 讀取交錯立體聲浮點 PCM
     * 若資料不足則將剩餘部分填零，絕不阻塞。
     */
    uint32_t read(float* outInterleavedStereo, uint32_t numFrames) noexcept {
        if (!outInterleavedStereo || numFrames == 0) return 0;

        const uint32_t r = mReadIndex.load(std::memory_order_relaxed);
        const uint32_t w = mWriteIndex.load(std::memory_order_acquire);
        const uint32_t avail = w - r;
        const uint32_t toRead = std::min(numFrames, avail);

        if (toRead > 0) {
            const uint32_t startPos = r & mMask;
            const uint32_t firstPart = std::min(toRead, mCapacityFrames - startPos);
            const uint32_t secondPart = toRead - firstPart;

            std::memcpy(outInterleavedStereo,
                        &mBuffer[static_cast<size_t>(startPos) * 2],
                        static_cast<size_t>(firstPart) * 2 * sizeof(float));

            if (secondPart > 0) {
                std::memcpy(outInterleavedStereo + static_cast<size_t>(firstPart) * 2,
                            &mBuffer[0],
                            static_cast<size_t>(secondPart) * 2 * sizeof(float));
            }

            mReadIndex.store(r + toRead, std::memory_order_release);
        }

        if (toRead < numFrames) {
            std::memset(outInterleavedStereo + static_cast<size_t>(toRead) * 2,
                        0,
                        static_cast<size_t>(numFrames - toRead) * 2 * sizeof(float));
        }

        return toRead;
    }

private:
    static uint32_t roundUpPowerOf2(uint32_t v) noexcept {
        if (v < 256) return 256;
        --v;
        v |= v >> 1;
        v |= v >> 2;
        v |= v >> 4;
        v |= v >> 8;
        v |= v >> 16;
        return v + 1;
    }

    const uint32_t mCapacityFrames;
    const uint32_t mMask;
    std::vector<float> mBuffer;

    alignas(64) std::atomic<uint32_t> mWriteIndex{0};
    alignas(64) std::atomic<uint32_t> mReadIndex{0};
};

} // namespace audio
