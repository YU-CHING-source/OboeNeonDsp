#pragma once

#include "LockFreeRingBuffer.h"
#include "NeonBiquadChain.h"

#include <oboe/Oboe.h>

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>

namespace audio {

enum class TestSignalMode : int32_t {
    Off       = 0,
    PinkNoise = 1,
    DualTone  = 2,
    LogSweep  = 3
};

struct EngineTelemetry {
    int32_t sampleRate = 48000;
    int32_t framesPerBurst = 192;
    int32_t bufferSizeFrames = 384;
    int32_t xRunCount = 0;
    double latencyMillis = 0.0;
    bool isAAudio = false;
    bool isExclusive = false;
    bool isNeonActive = false;
    float leftPeak = 0.0f;
    float rightPeak = 0.0f;
    float compressorGrDb = 0.0f;
};

/**
 * Google Oboe 超低延遲 (<10ms) 音訊輸出引擎
 *
 * - 使用 AAudio Exclusive LowLatency 模式 (MMAP / FastTrack)
 * - 動態將緩衝區鎖定在 2 * framesPerBurst，並在發生 xrun 時自動微調
 * - 內建裝置熱插拔 (藍牙 / USB DAC / 3.5mm 耳機) 自動重建機制
 * - 整合 StereoNeonDsp 雙聲道 16-Band ARM NEON IIR 引擎
 */
class OboeDspEngine : public oboe::AudioStreamDataCallback,
                      public oboe::AudioStreamErrorCallback {
public:
    OboeDspEngine();
    ~OboeDspEngine() override;

    bool start();
    void stop();

    // 從 ExoPlayer / AudioPlaybackCapture 推送交錯立體聲 Float PCM
    uint32_t writePcmInterleaved(const float* data, uint32_t numFrames) noexcept;
    void flushRingBuffer() noexcept;

    // 內建測試訊號產生器（方便無網路時立即驗證 6 種 IIR 濾波器）
    void setTestSignalMode(TestSignalMode mode) noexcept {
        mTestSignalMode.store(static_cast<int32_t>(mode), std::memory_order_release);
    }

    dsp::StereoNeonDsp& dsp() noexcept { return mDsp; }
    const dsp::StereoNeonDsp& dsp() const noexcept { return mDsp; }

    EngineTelemetry getTelemetry() const noexcept;
    int32_t getSampleRate() const noexcept { return mSampleRate.load(std::memory_order_relaxed); }

    // oboe::AudioStreamDataCallback
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* audioStream,
                                          void* audioData,
                                          int32_t numFrames) override;

    // oboe::AudioStreamErrorCallback
    void onErrorAfterClose(oboe::AudioStream* audioStream, oboe::Result error) override;

private:
    bool openAndStartStreamLocked();
    void generateTestSignal(float* interleavedStereo, int32_t numFrames) noexcept;

    mutable std::mutex mStreamMutex;
    std::shared_ptr<oboe::AudioStream> mStream;
    std::atomic<bool> mRunning{false};
    std::atomic<int32_t> mSampleRate{48000};
    std::atomic<int32_t> mFramesPerBurst{192};
    std::atomic<int32_t> mTestSignalMode{0};

    LockFreeStereoRingBuffer mRingBuffer{32768};
    dsp::StereoNeonDsp mDsp;

    // 測試訊號產生器狀態 (僅於 Audio Thread 使用)
    uint32_t mRngState = 0x12345678u;
    float mPinkB[7] = {0.f};
    double mTonePhase1 = 0.0;
    double mTonePhase2 = 0.0;
    double mSweepPhase = 0.0;
    double mSweepTimeSec = 0.0;
};

} // namespace audio
