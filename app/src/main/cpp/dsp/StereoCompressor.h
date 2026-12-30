#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>

namespace dsp {

struct CompressorParams {
    bool enabled = false;
    float thresholdDb = -18.0f; // -48 .. 0 dB
    float ratio = 4.0f;         // 1.0 .. 20.0
    float attackMs = 10.0f;     // 0.1 .. 100 ms
    float releaseMs = 120.0f;   // 10 .. 1000 ms
    float kneeDb = 6.0f;        // 0 .. 18 dB
    float makeupDb = 0.0f;      // -6 .. +24 dB
    float mix = 1.0f;           // 0.0 .. 1.0 (Parallel Compression)
};

/**
 * 錄音室等級立體聲連偵 Soft-Knee Compressor (Feed-Forward, Log-Domain Ballistics)
 * - 零額外延遲、無記憶體配置，專為 Oboe Real-Time Audio Callback 設計
 * - 採用 Giannoulis 二次軟拐點公式與對數域獨立 Attack/Release 包絡
 * - 支援平行壓縮 (Dry/Wet Mix) 與即時 Gain Reduction (dB) 輸出電平表
 */
class StereoCompressor {
public:
    void reset() noexcept {
        mEnvDb = 0.0f;
        mGainReductionDb.store(0.0f, std::memory_order_relaxed);
    }

    void configure(const CompressorParams& p, double sampleRate) noexcept {
        mParams.enabled = p.enabled;
        mParams.thresholdDb = std::clamp(p.thresholdDb, -48.0f, 0.0f);
        mParams.ratio = std::clamp(p.ratio, 1.0f, 20.0f);
        mParams.attackMs = std::clamp(p.attackMs, 0.1f, 100.0f);
        mParams.releaseMs = std::clamp(p.releaseMs, 10.0f, 1000.0f);
        mParams.kneeDb = std::clamp(p.kneeDb, 0.0f, 18.0f);
        mParams.makeupDb = std::clamp(p.makeupDb, -6.0f, 24.0f);
        mParams.mix = std::clamp(p.mix, 0.0f, 1.0f);

        const double sr = std::max(sampleRate, 8000.0);
        mAttackCoeff = static_cast<float>(std::exp(-1.0 / ((mParams.attackMs * 0.001) * sr)));
        mReleaseCoeff = static_cast<float>(std::exp(-1.0 / ((mParams.releaseMs * 0.001) * sr)));
        mMakeupLinear = std::pow(10.0f, mParams.makeupDb / 20.0f);
        mSlope = (1.0f / mParams.ratio) - 1.0f;
    }

    void processBlock(float* __restrict left, float* __restrict right, int32_t numFrames) noexcept {
        if (!mParams.enabled || numFrames <= 0) {
            mEnvDb *= 0.85f;
            mGainReductionDb.store(0.0f, std::memory_order_relaxed);
            return;
        }

        const float thresh = mParams.thresholdDb;
        const float knee = mParams.kneeDb;
        const float halfKnee = knee * 0.5f;
        const float invTwoKnee = (knee > 1e-4f) ? (1.0f / (2.0f * knee)) : 0.0f;
        const float slope = mSlope;
        const float atk = mAttackCoeff;
        const float rel = mReleaseCoeff;
        const float makeup = mMakeupLinear;
        const float wet = mParams.mix;
        const float dry = 1.0f - wet;

        float envDb = mEnvDb;
        float maxGrDb = 0.0f; // 最負值（最大壓縮量）

        for (int32_t i = 0; i < numFrames; ++i) {
            const float inL = left[i];
            const float inR = right[i];

            // 立體聲連偵（Stereo-Linked Peak Detector，保持左右音像置中不偏移）
            const float peak = std::max(std::abs(inL), std::abs(inR));
            const float inDb = (peak > 1e-5f) ? (20.0f * std::log10(peak)) : -100.0f;

            // Soft-Knee Gain Computer
            const float overDb = inDb - thresh;
            float targetGrDb = 0.0f;
            if (knee > 1e-4f && overDb > -halfKnee && overDb < halfKnee) {
                const float x = overDb + halfKnee;
                targetGrDb = slope * x * x * invTwoKnee;
            } else if (overDb >= halfKnee) {
                targetGrDb = slope * overDb;
            }

            // Log-Domain Attack / Release Ballistics (envDb <= 0)
            if (targetGrDb < envDb) {
                envDb = atk * envDb + (1.0f - atk) * targetGrDb;
            } else {
                envDb = rel * envDb + (1.0f - rel) * targetGrDb;
            }

            if (envDb < maxGrDb) {
                maxGrDb = envDb;
            }

            const float gain = std::pow(10.0f, envDb * 0.05f) * makeup;
            left[i] = inL * dry + (inL * gain) * wet;
            right[i] = inR * dry + (inR * gain) * wet;
        }

        mEnvDb = envDb;
        const float prevGr = mGainReductionDb.load(std::memory_order_relaxed);
        mGainReductionDb.store(std::min(maxGrDb, prevGr * 0.82f), std::memory_order_relaxed);
    }

    float getGainReductionDb() const noexcept {
        return mGainReductionDb.load(std::memory_order_relaxed);
    }

private:
    CompressorParams mParams{};
    float mAttackCoeff = 0.99f;
    float mReleaseCoeff = 0.999f;
    float mMakeupLinear = 1.0f;
    float mSlope = -0.75f;
    float mEnvDb = 0.0f;
    std::atomic<float> mGainReductionDb{0.0f};
};

} // namespace dsp
