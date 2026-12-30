#pragma once

#include "BiquadTypes.h"
#include "StereoCompressor.h"

#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <mutex>

#if defined(__ARM_NEON) || defined(__ARM_NEON__) || defined(__aarch64__)
#include <arm_neon.h>
#define DSP_HAS_NEON 1
#else
#define DSP_HAS_NEON 0
#endif

namespace dsp {

/**
 * 4-Band Systolic Pipelined NEON Biquad Group
 *
 * 將 4 個串聯的 Biquad 濾波器打包進單一 128-bit float32x4_t 向量：
 *   Lane 0: Band k     處理 x[n]
 *   Lane 1: Band k+1   處理 y_k[n-1]
 *   Lane 2: Band k+2   處理 y_{k+1}[n-2]
 *   Lane 3: Band k+3   處理 y_{k+2}[n-3]
 *
 * 透過單一 vextq_f32 指令完成管線移位，4 個濾波器在同一週期內以 FMA 平行完成運算，
 * 達成 100% NEON 暫存器利用率，並僅引入固定的 3 samples/group（全 16-Band 共 12 samples = 0.25ms @48kHz）延遲。
 */
struct alignas(16) QuadBiquadGroup {
    // 當前生效係數 (4 lanes)
    alignas(16) float b0[4] = {1.f, 1.f, 1.f, 1.f};
    alignas(16) float b1[4] = {0.f, 0.f, 0.f, 0.f};
    alignas(16) float b2[4] = {0.f, 0.f, 0.f, 0.f};
    alignas(16) float a1[4] = {0.f, 0.f, 0.f, 0.f};
    alignas(16) float a2[4] = {0.f, 0.f, 0.f, 0.f};

    // 目標係數（用於參數平滑插值，避免拖動滑桿產生拉鍊雜音）
    alignas(16) float tb0[4] = {1.f, 1.f, 1.f, 1.f};
    alignas(16) float tb1[4] = {0.f, 0.f, 0.f, 0.f};
    alignas(16) float tb2[4] = {0.f, 0.f, 0.f, 0.f};
    alignas(16) float ta1[4] = {0.f, 0.f, 0.f, 0.f};
    alignas(16) float ta2[4] = {0.f, 0.f, 0.f, 0.f};

    // Direct Form II Transposed 狀態與管線延遲向量
    alignas(16) float s1[4] = {0.f, 0.f, 0.f, 0.f};
    alignas(16) float s2[4] = {0.f, 0.f, 0.f, 0.f};
    alignas(16) float prevOut[4] = {0.f, 0.f, 0.f, 0.f};

    int32_t smoothSamplesRemaining = 0;

    void resetStates() noexcept {
        for (int i = 0; i < 4; ++i) {
            s1[i] = 0.0f;
            s2[i] = 0.0f;
            prevOut[i] = 0.0f;
        }
    }

    void setTargetBand(int lane, const BiquadCoeffs& c, bool immediate) noexcept {
        tb0[lane] = c.b0;
        tb1[lane] = c.b1;
        tb2[lane] = c.b2;
        ta1[lane] = c.a1;
        ta2[lane] = c.a2;
        if (immediate) {
            b0[lane] = c.b0;
            b1[lane] = c.b1;
            b2[lane] = c.b2;
            a1[lane] = c.a1;
            a2[lane] = c.a2;
            smoothSamplesRemaining = 0;
        } else {
            // 256 samples (~5.3ms @48kHz) 平滑收斂，基於二階穩定三角形凸性保證 100% 穩定
            smoothSamplesRemaining = 256;
        }
    }
};

/**
 * 單聲道 16-Band IIR 串聯處理器 (4 x QuadBiquadGroup)
 */
class alignas(64) Neon16BandChannel {
public:
    Neon16BandChannel() noexcept = default;

    void reset() noexcept;
    void applyCoeffs(const std::array<BiquadCoeffs, kBandsPerChannel>& coeffs, bool immediate) noexcept;

    // 對單聲道連續浮點緩衝區進行 16-Band 原地 (in-place) 處理
    void processBlock(float* samples, int32_t numFrames) noexcept;

private:
    std::array<QuadBiquadGroup, kGroupsPerChannel> mGroups{};
};

/**
 * 雙聲道獨立 16-Band ARM NEON DSP 控制器
 *
 * 執行緒安全設計：
 * - UI 執行緒可隨時呼叫 setBandParams / setPreampDb / setBypass（僅寫入無鎖快照 + atomic 版本號）
 * - Oboe Real-Time Audio Thread 在每個 callback 開始時以 memory_order_acquire 檢查版本號，
 *   完全零 mutex、零記憶體配置、零阻塞。
 */
class StereoNeonDsp {
public:
    static constexpr bool isNeonCompiled() noexcept { return DSP_HAS_NEON == 1; }

    StereoNeonDsp() noexcept;

    void setSampleRate(double sampleRate) noexcept;
    double getSampleRate() const noexcept { return mSampleRate.load(std::memory_order_relaxed); }

    void setBandParams(int channel, int bandIndex, const BandParams& params) noexcept;
    void setPreampDb(float gainDb) noexcept;
    void setMasterBypass(bool bypass) noexcept;
    void setLimiterEnabled(bool enabled) noexcept;
    void setCompressorParams(const CompressorParams& params) noexcept;
    void resetStates() noexcept;

    /**
     * Real-Time Audio Callback 專用：原地處理交錯立體聲 (L, R, L, R...) PCM Float 緩衝區
     */
    void processInterleavedStereo(float* interleavedBuffer, int32_t numFrames) noexcept;

    /**
     * 計算指定聲道在各頻率點的總頻率響應 (dB)，供 UI 繪製即時 EQ 曲線
     */
    void computeFrequencyResponseDb(int channel,
                                    const float* frequenciesHz,
                                    float* outGainDb,
                                    int32_t count) const noexcept;

    /**
     * 計算單一頻段在各頻率點的獨立頻響 (dB)，供 Pro-Q 風格繪製半透明分頻段色塊
     */
    void computeSingleBandResponseDb(int channel,
                                     int bandIndex,
                                     const float* frequenciesHz,
                                     float* outGainDb,
                                     int32_t count) const noexcept;

    static constexpr int kSpectrumBins = 64;
    void copySpectrumDb(float* outBins, int32_t count) const noexcept;

    float getLeftPeakLinear() const noexcept { return mLeftPeak.load(std::memory_order_relaxed); }
    float getRightPeakLinear() const noexcept { return mRightPeak.load(std::memory_order_relaxed); }
    float getCompressorGrDb() const noexcept { return mCompressor.getGainReductionDb(); }

private:
    struct ControlSnapshot {
        std::array<std::array<BiquadCoeffs, kBandsPerChannel>, kNumChannels> coeffs{};
        CompressorParams comp{};
        float preampLinear = 1.0f;
        bool bypass = false;
        bool limiterEnabled = true;
    };

    void publishSnapshotLocked() noexcept;
    void syncAudioThreadIfNeeded() noexcept;

    // Seqlock 無鎖同步：Audio Thread 永遠 wait-free，即使 UI 批次套用 16 頻段預設也 100% 無競爭條件
    mutable std::mutex mUiMutex;
    ControlSnapshot mSharedSnapshot{};
    std::atomic<uint32_t> mConfigSeq{0};
    uint32_t mAudioObservedSeq = 0;

    // UI 端原始參數保存（用於取樣率變更時重算係數與繪製頻響）
    std::array<std::array<BandParams, kBandsPerChannel>, kNumChannels> mBandParams{};
    std::atomic<double> mSampleRate{48000.0};
    CompressorParams mUiCompParams{};
    float mUiPreampDb = 0.0f;
    bool mUiBypass = false;
    bool mUiLimiter = true;

    // Audio Thread 專屬狀態
    Neon16BandChannel mChannels[kNumChannels]{};
    StereoCompressor mCompressor{};
    float mCurrentPreamp = 1.0f;
    float mTargetPreamp = 1.0f;
    bool mAudioBypass = false;
    bool mAudioLimiter = true;
    std::atomic<bool> mPendingReset{false};

    // 輸出電平表（供 UI 顯示即時 Peak dB）
    std::atomic<float> mLeftPeak{0.0f};
    std::atomic<float> mRightPeak{0.0f};

    // 輕量級即時 128-point FFT 頻譜分析器 (供 Pro-Q 4 風格背景頻譜線使用，無鎖更新)
    static constexpr int kFftSize = 128;
    float mFftRing[kFftSize]{};
    int32_t mFftWritePos = 0;
    int32_t mFftHopCounter = 0;
    std::array<std::atomic<float>, kSpectrumBins> mSpectrumDb{};
    void updateSpectrumIfReady() noexcept;
};

} // namespace dsp
