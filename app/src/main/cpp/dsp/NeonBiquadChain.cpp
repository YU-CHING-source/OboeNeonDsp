#include "NeonBiquadChain.h"

#include <algorithm>
#include <cmath>

namespace dsp {

namespace {

// 預設 16-Band 標準 1/3 ~ 1/2 八度音中心頻率 (25Hz ~ 18kHz)
constexpr float kDefaultBandFreqs[kBandsPerChannel] = {
    25.0f, 40.0f, 63.0f, 100.0f,
    160.0f, 250.0f, 400.0f, 630.0f,
    1000.0f, 1600.0f, 2500.0f, 4000.0f,
    6300.0f, 10000.0f, 14000.0f, 18000.0f
};

// 單塊處理大小：128 frames 完美駐留於 L1 Cache 並避免堆疊溢出
constexpr int32_t kMaxChunkFrames = 128;

// 啟用 ARM64 FPCR Flush-to-Zero (FZ) 防止靜音訊號觸發次正規數 (Denormal) 效能雪崩
inline void enableFlushToZero() noexcept {
#if defined(__aarch64__)
    uint64_t fpcr = 0;
    asm volatile("mrs %0, fpcr" : "=r"(fpcr));
    if ((fpcr & (1ULL << 24)) == 0) {
        fpcr |= (1ULL << 24); // FZ bit
        asm volatile("msr fpcr, %0" : : "r"(fpcr));
    }
#endif
}

inline float scalarSoftClip(float x) noexcept {
    x = std::clamp(x, -3.0f, 3.0f);
    const float x2 = x * x;
    return x * (27.0f + x2) / (27.0f + 9.0f * x2);
}

#if DSP_HAS_NEON

inline float32x4_t neonFma(float32x4_t acc, float32x4_t a, float32x4_t b) noexcept {
#if defined(__aarch64__) || defined(__ARM_FEATURE_FMA)
    return vfmaq_f32(acc, a, b);
#else
    return vmlaq_f32(acc, a, b);
#endif
}

inline float32x4_t neonFms(float32x4_t acc, float32x4_t a, float32x4_t b) noexcept {
#if defined(__aarch64__) || defined(__ARM_FEATURE_FMA)
    return vfmsq_f32(acc, a, b);
#else
    return vmlsq_f32(acc, a, b);
#endif
}

/**
 * NEON 向量化 Padé tanh 軟限幅器：
 * tanh(x) ≈ x * (27 + x^2) / (27 + 9 * x^2)，將輸入鉗位在 [-3, 3]
 * 確保 +18dB EQ 增益下依然平順無數位削波 (Hard Clipping)
 */
inline float32x4_t neonSoftClip(float32x4_t x) noexcept {
    const float32x4_t minVal = vdupq_n_f32(-3.0f);
    const float32x4_t maxVal = vdupq_n_f32(3.0f);
    x = vmaxq_f32(minVal, vminq_f32(maxVal, x));

    const float32x4_t x2 = vmulq_f32(x, x);
    const float32x4_t c27 = vdupq_n_f32(27.0f);
    const float32x4_t c9 = vdupq_n_f32(9.0f);

    const float32x4_t num = vmulq_f32(x, vaddq_f32(c27, x2));
    const float32x4_t den = neonFma(c27, c9, x2);

#if defined(__aarch64__)
    return vdivq_f32(num, den);
#else
    // ARMv7 使用 Newton-Raphson 倒數近似 (精準度 > 23-bit)
    float32x4_t inv = vrecpeq_f32(den);
    inv = vmulq_f32(vrecpsq_f32(den, inv), inv);
    inv = vmulq_f32(vrecpsq_f32(den, inv), inv);
    return vmulq_f32(num, inv);
#endif
}

/**
 * 單組 4-Band NEON 核心迴圈（暫存器常駐版）
 * 整段 numFrames 執行期間，係數 b0..a2 與狀態 s1, s2, prevOut 全部鎖定在 NEON 暫存器 v0..v7，
 * 內部迴圈完全無記憶體讀寫係數與無條件分支！
 */
inline void processGroupNeon(QuadBiquadGroup& g, float* __restrict samples, int32_t numFrames) noexcept {
    float32x4_t b0 = vld1q_f32(g.b0);
    float32x4_t b1 = vld1q_f32(g.b1);
    float32x4_t b2 = vld1q_f32(g.b2);
    float32x4_t a1 = vld1q_f32(g.a1);
    float32x4_t a2 = vld1q_f32(g.a2);

    float32x4_t s1 = vld1q_f32(g.s1);
    float32x4_t s2 = vld1q_f32(g.s2);
    float32x4_t prevOut = vld1q_f32(g.prevOut);

    if (g.smoothSamplesRemaining <= 0) {
        // === 極速穩態路徑 (Steady-State Fast Path) ===
        for (int32_t i = 0; i < numFrames; ++i) {
            // 構造輸入向量 [x[n], prevOut[0], prevOut[1], prevOut[2]]
            const float32x4_t inVec = vextq_f32(vdupq_n_f32(samples[i]), prevOut, 3);

            // Direct Form II Transposed (4 個頻段平行計算)
            const float32x4_t out = neonFma(s1, b0, inVec);
            s1 = neonFms(neonFma(s2, b1, inVec), a1, out);
            s2 = neonFms(vmulq_f32(b2, inVec), a2, out);
            prevOut = out;

            // 取出第 4 個頻段 (Lane 3) 的串聯輸出
            samples[i] = vgetq_lane_f32(out, 3);
        }
    } else {
        // === 平滑過渡路徑 (Glitch-Free Coefficient Interpolation) ===
        const float32x4_t tb0 = vld1q_f32(g.tb0);
        const float32x4_t tb1 = vld1q_f32(g.tb1);
        const float32x4_t tb2 = vld1q_f32(g.tb2);
        const float32x4_t ta1 = vld1q_f32(g.ta1);
        const float32x4_t ta2 = vld1q_f32(g.ta2);
        const float32x4_t kSmooth = vdupq_n_f32(0.03f);

        int32_t rem = g.smoothSamplesRemaining;
        for (int32_t i = 0; i < numFrames; ++i) {
            if (rem > 0) {
                b0 = neonFma(b0, vsubq_f32(tb0, b0), kSmooth);
                b1 = neonFma(b1, vsubq_f32(tb1, b1), kSmooth);
                b2 = neonFma(b2, vsubq_f32(tb2, b2), kSmooth);
                a1 = neonFma(a1, vsubq_f32(ta1, a1), kSmooth);
                a2 = neonFma(a2, vsubq_f32(ta2, a2), kSmooth);
                --rem;
                if (rem == 0) {
                    b0 = tb0; b1 = tb1; b2 = tb2; a1 = ta1; a2 = ta2;
                }
            }
            const float32x4_t inVec = vextq_f32(vdupq_n_f32(samples[i]), prevOut, 3);
            const float32x4_t out = neonFma(s1, b0, inVec);
            s1 = neonFms(neonFma(s2, b1, inVec), a1, out);
            s2 = neonFms(vmulq_f32(b2, inVec), a2, out);
            prevOut = out;
            samples[i] = vgetq_lane_f32(out, 3);
        }

        vst1q_f32(g.b0, b0);
        vst1q_f32(g.b1, b1);
        vst1q_f32(g.b2, b2);
        vst1q_f32(g.a1, a1);
        vst1q_f32(g.a2, a2);
        g.smoothSamplesRemaining = rem;
    }

    vst1q_f32(g.s1, s1);
    vst1q_f32(g.s2, s2);
    vst1q_f32(g.prevOut, prevOut);
}

#else

/**
 * x86 / x86_64 模擬器相容回退版本（數學行為與 ARM NEON 管線版本完全一致）
 */
inline void processGroupScalar(QuadBiquadGroup& g, float* __restrict samples, int32_t numFrames) noexcept {
    for (int32_t i = 0; i < numFrames; ++i) {
        if (g.smoothSamplesRemaining > 0) {
            constexpr float kSmooth = 0.03f;
            for (int l = 0; l < 4; ++l) {
                g.b0[l] += (g.tb0[l] - g.b0[l]) * kSmooth;
                g.b1[l] += (g.tb1[l] - g.b1[l]) * kSmooth;
                g.b2[l] += (g.tb2[l] - g.b2[l]) * kSmooth;
                g.a1[l] += (g.ta1[l] - g.a1[l]) * kSmooth;
                g.a2[l] += (g.ta2[l] - g.a2[l]) * kSmooth;
            }
            if (--g.smoothSamplesRemaining == 0) {
                for (int l = 0; l < 4; ++l) {
                    g.b0[l] = g.tb0[l]; g.b1[l] = g.tb1[l]; g.b2[l] = g.tb2[l];
                    g.a1[l] = g.ta1[l]; g.a2[l] = g.ta2[l];
                }
            }
        }

        const float in[4] = {samples[i], g.prevOut[0], g.prevOut[1], g.prevOut[2]};
        float out[4];
        for (int l = 0; l < 4; ++l) {
            const float y = g.b0[l] * in[l] + g.s1[l];
            g.s1[l] = g.b1[l] * in[l] - g.a1[l] * y + g.s2[l];
            g.s2[l] = g.b2[l] * in[l] - g.a2[l] * y;
            out[l] = y;
        }
        for (int l = 0; l < 4; ++l) {
            g.prevOut[l] = out[l];
        }
        samples[i] = out[3];
    }
}

#endif

} // namespace

// ============================================================================
// Neon16BandChannel
// ============================================================================

void Neon16BandChannel::reset() noexcept {
    for (auto& g : mGroups) {
        g.resetStates();
    }
}

void Neon16BandChannel::applyCoeffs(const std::array<BiquadCoeffs, kBandsPerChannel>& coeffs,
                                    bool immediate) noexcept {
    for (int g = 0; g < kGroupsPerChannel; ++g) {
        for (int lane = 0; lane < kBandsPerGroup; ++lane) {
            const int bandIdx = g * kBandsPerGroup + lane;
            mGroups[g].setTargetBand(lane, coeffs[bandIdx], immediate);
        }
    }
}

void Neon16BandChannel::processBlock(float* samples, int32_t numFrames) noexcept {
    // 依序通過 4 組 4-Band NEON 群組 = 完整 16-Band IIR 串聯
    for (int g = 0; g < kGroupsPerChannel; ++g) {
#if DSP_HAS_NEON
        processGroupNeon(mGroups[g], samples, numFrames);
#else
        processGroupScalar(mGroups[g], samples, numFrames);
#endif
    }
}

// ============================================================================
// StereoNeonDsp
// ============================================================================

StereoNeonDsp::StereoNeonDsp() noexcept {
    for (int ch = 0; ch < kNumChannels; ++ch) {
        for (int b = 0; b < kBandsPerChannel; ++b) {
            BandParams p;
            p.enabled = true;
            p.frequencyHz = kDefaultBandFreqs[b];
            p.q = (b == 0 || b == kBandsPerChannel - 1) ? 0.707f : 1.414f;
            p.gainDb = 0.0f;
            p.type = (b == 0) ? FilterType::LowShelf
                   : (b == kBandsPerChannel - 1) ? FilterType::HighShelf
                   : FilterType::Peaking;
            mBandParams[ch][b] = p;
        }
    }
    for (int i = 0; i < kSpectrumBins; ++i) {
        mSpectrumDb[i].store(-90.0f, std::memory_order_relaxed);
    }
    publishSnapshotLocked();
    // 初始直接套用至 Audio Thread 狀態
    syncAudioThreadIfNeeded();
}

void StereoNeonDsp::setSampleRate(double sampleRate) noexcept {
    if (sampleRate <= 0.0) return;
    std::lock_guard<std::mutex> lock(mUiMutex);
    mSampleRate.store(sampleRate, std::memory_order_relaxed);
    publishSnapshotLocked();
}

void StereoNeonDsp::setBandParams(int channel, int bandIndex, const BandParams& params) noexcept {
    if (channel < 0 || channel >= kNumChannels) return;
    if (bandIndex < 0 || bandIndex >= kBandsPerChannel) return;
    std::lock_guard<std::mutex> lock(mUiMutex);
    mBandParams[channel][bandIndex] = params;
    publishSnapshotLocked();
}

void StereoNeonDsp::setPreampDb(float gainDb) noexcept {
    std::lock_guard<std::mutex> lock(mUiMutex);
    mUiPreampDb = std::clamp(gainDb, -24.0f, 24.0f);
    publishSnapshotLocked();
}

void StereoNeonDsp::setMasterBypass(bool bypass) noexcept {
    std::lock_guard<std::mutex> lock(mUiMutex);
    mUiBypass = bypass;
    publishSnapshotLocked();
}

void StereoNeonDsp::setLimiterEnabled(bool enabled) noexcept {
    std::lock_guard<std::mutex> lock(mUiMutex);
    mUiLimiter = enabled;
    publishSnapshotLocked();
}

void StereoNeonDsp::setCompressorParams(const CompressorParams& params) noexcept {
    std::lock_guard<std::mutex> lock(mUiMutex);
    mUiCompParams = params;
    publishSnapshotLocked();
}

void StereoNeonDsp::resetStates() noexcept {
    mPendingReset.store(true, std::memory_order_release);
}

void StereoNeonDsp::publishSnapshotLocked() noexcept {
    // Seqlock 寫入開始（轉為奇數表示寫入中）
    mConfigSeq.fetch_add(1, std::memory_order_release);

    const double sr = mSampleRate.load(std::memory_order_relaxed);
    for (int ch = 0; ch < kNumChannels; ++ch) {
        for (int b = 0; b < kBandsPerChannel; ++b) {
            mSharedSnapshot.coeffs[ch][b] = BiquadCoeffs::compute(mBandParams[ch][b], sr);
        }
    }
    mSharedSnapshot.comp = mUiCompParams;
    mSharedSnapshot.preampLinear = std::pow(10.0f, mUiPreampDb / 20.0f);
    mSharedSnapshot.bypass = mUiBypass;
    mSharedSnapshot.limiterEnabled = mUiLimiter;

    // Seqlock 寫入完成（轉為偶數表示快照一致）
    mConfigSeq.fetch_add(1, std::memory_order_release);
}

void StereoNeonDsp::syncAudioThreadIfNeeded() noexcept {
    if (mPendingReset.exchange(false, std::memory_order_acquire)) {
        mChannels[0].reset();
        mChannels[1].reset();
        mCompressor.reset();
    }

    const uint32_t seq1 = mConfigSeq.load(std::memory_order_acquire);
    if (seq1 == mAudioObservedSeq || (seq1 & 1u) != 0u) {
        // 無變更，或 UI 正在寫入（下一回 ~2ms callback 再讀取，絕不阻塞 Audio Thread）
        return;
    }

    const ControlSnapshot localSnap = mSharedSnapshot;
    std::atomic_thread_fence(std::memory_order_acquire);
    const uint32_t seq2 = mConfigSeq.load(std::memory_order_relaxed);
    if (seq1 != seq2) {
        return;
    }

    const bool isFirstInit = (mAudioObservedSeq == 0);
    mChannels[0].applyCoeffs(localSnap.coeffs[0], isFirstInit);
    mChannels[1].applyCoeffs(localSnap.coeffs[1], isFirstInit);
    mCompressor.configure(localSnap.comp, mSampleRate.load(std::memory_order_relaxed));
    mTargetPreamp = localSnap.preampLinear;
    if (isFirstInit) {
        mCurrentPreamp = mTargetPreamp;
    }
    mAudioBypass = localSnap.bypass;
    mAudioLimiter = localSnap.limiterEnabled;
    mAudioObservedSeq = seq1;
}

void StereoNeonDsp::processInterleavedStereo(float* interleavedBuffer, int32_t numFrames) noexcept {
    if (numFrames <= 0 || interleavedBuffer == nullptr) return;

    enableFlushToZero();
    syncAudioThreadIfNeeded();

    alignas(16) float leftBuf[kMaxChunkFrames];
    alignas(16) float rightBuf[kMaxChunkFrames];

    float peakL = 0.0f;
    float peakR = 0.0f;

    int32_t offset = 0;
    while (offset < numFrames) {
        const int32_t chunk = std::min(kMaxChunkFrames, numFrames - offset);
        float* ptr = interleavedBuffer + (offset * 2);

        // 1. De-interleave Stereo -> Planar L/R (NEON vld2q_f32 一次拆解 4 組立體聲)
        int32_t i = 0;
#if DSP_HAS_NEON
        for (; i + 4 <= chunk; i += 4) {
            const float32x4x2_t lr = vld2q_f32(ptr + i * 2);
            vst1q_f32(leftBuf + i, lr.val[0]);
            vst1q_f32(rightBuf + i, lr.val[1]);
        }
#endif
        for (; i < chunk; ++i) {
            leftBuf[i] = ptr[i * 2];
            rightBuf[i] = ptr[i * 2 + 1];
        }

        if (!mAudioBypass) {
            // 2. Preamp 平滑套用
            const float preampStep = (mTargetPreamp - mCurrentPreamp) / static_cast<float>(chunk);
            if (std::abs(preampStep) > 1e-6f) {
                for (int32_t n = 0; n < chunk; ++n) {
                    mCurrentPreamp += preampStep;
                    leftBuf[n] *= mCurrentPreamp;
                    rightBuf[n] *= mCurrentPreamp;
                }
                mCurrentPreamp = mTargetPreamp;
            } else if (std::abs(mCurrentPreamp - 1.0f) > 1e-5f) {
                int32_t n = 0;
#if DSP_HAS_NEON
                const float32x4_t vGain = vdupq_n_f32(mCurrentPreamp);
                for (; n + 4 <= chunk; n += 4) {
                    vst1q_f32(leftBuf + n, vmulq_f32(vld1q_f32(leftBuf + n), vGain));
                    vst1q_f32(rightBuf + n, vmulq_f32(vld1q_f32(rightBuf + n), vGain));
                }
#endif
                for (; n < chunk; ++n) {
                    leftBuf[n] *= mCurrentPreamp;
                    rightBuf[n] *= mCurrentPreamp;
                }
            }

            // 3. 雙聲道獨立 16-Band ARM NEON IIR 運算
            mChannels[0].processBlock(leftBuf, chunk);
            mChannels[1].processBlock(rightBuf, chunk);

            // 3.5 立體聲連偵 Soft-Knee Compressor（含平行混音與即時 GR 偵測）
            mCompressor.processBlock(leftBuf, rightBuf, chunk);

            // 4. 向量化軟限幅 (Soft-Clip Limiter) 防止高增益削波失真
            if (mAudioLimiter) {
                int32_t n = 0;
#if DSP_HAS_NEON
                for (; n + 4 <= chunk; n += 4) {
                    vst1q_f32(leftBuf + n, neonSoftClip(vld1q_f32(leftBuf + n)));
                    vst1q_f32(rightBuf + n, neonSoftClip(vld1q_f32(rightBuf + n)));
                }
#endif
                for (; n < chunk; ++n) {
                    leftBuf[n] = scalarSoftClip(leftBuf[n]);
                    rightBuf[n] = scalarSoftClip(rightBuf[n]);
                }
            }
        }

        // 5. 峰值電平統計 + Re-interleave 寫回 Oboe 緩衝區 (NEON vst2q_f32)
        i = 0;
#if DSP_HAS_NEON
        float32x4_t vPeakL = vdupq_n_f32(peakL);
        float32x4_t vPeakR = vdupq_n_f32(peakR);
        for (; i + 4 <= chunk; i += 4) {
            const float32x4_t vL = vld1q_f32(leftBuf + i);
            const float32x4_t vR = vld1q_f32(rightBuf + i);
            vPeakL = vmaxq_f32(vPeakL, vabsq_f32(vL));
            vPeakR = vmaxq_f32(vPeakR, vabsq_f32(vR));
            float32x4x2_t outLr;
            outLr.val[0] = vL;
            outLr.val[1] = vR;
            vst2q_f32(ptr + i * 2, outLr);
        }
        alignas(16) float pL[4], pR[4];
        vst1q_f32(pL, vPeakL);
        vst1q_f32(pR, vPeakR);
        peakL = std::max({pL[0], pL[1], pL[2], pL[3]});
        peakR = std::max({pR[0], pR[1], pR[2], pR[3]});
#endif
        for (; i < chunk; ++i) {
            peakL = std::max(peakL, std::abs(leftBuf[i]));
            peakR = std::max(peakR, std::abs(rightBuf[i]));
            ptr[i * 2] = leftBuf[i];
            ptr[i * 2 + 1] = rightBuf[i];
        }

        // 寫入即時頻譜分析環形緩衝區 (每 4 sample 降採樣取樣，覆蓋 20Hz~20kHz 視覺頻譜)
        for (int32_t s = 0; s < chunk; ++s) {
            mFftRing[mFftWritePos] = 0.5f * (leftBuf[s] + rightBuf[s]);
            mFftWritePos = (mFftWritePos + 1) & (kFftSize - 1);
            if (++mFftHopCounter >= 256) {
                mFftHopCounter = 0;
                updateSpectrumIfReady();
            }
        }

        offset += chunk;
    }

    // 輕量級峰值平滑衰減供 UI 顯示
    const float prevL = mLeftPeak.load(std::memory_order_relaxed);
    const float prevR = mRightPeak.load(std::memory_order_relaxed);
    mLeftPeak.store(std::max(peakL, prevL * 0.85f), std::memory_order_relaxed);
    mRightPeak.store(std::max(peakR, prevR * 0.85f), std::memory_order_relaxed);
}

void StereoNeonDsp::computeFrequencyResponseDb(int channel,
                                               const float* frequenciesHz,
                                               float* outGainDb,
                                               int32_t count) const noexcept {
    if (channel < 0 || channel >= kNumChannels || !frequenciesHz || !outGainDb || count <= 0) {
        return;
    }
    std::lock_guard<std::mutex> lock(mUiMutex);
    const auto& snap = mSharedSnapshot;
    const double sr = mSampleRate.load(std::memory_order_relaxed);
    const double preampDb = snap.bypass ? 0.0 : 20.0 * std::log10(std::max<double>(snap.preampLinear, 1e-6));

    for (int32_t i = 0; i < count; ++i) {
        if (snap.bypass) {
            outGainDb[i] = 0.0f;
            continue;
        }
        double totalMagSq = 1.0;
        const double f = static_cast<double>(frequenciesHz[i]);
        for (int b = 0; b < kBandsPerChannel; ++b) {
            totalMagSq *= snap.coeffs[channel][b].magnitudeSquaredAt(f, sr);
        }
        const double db = 10.0 * std::log10(std::max(totalMagSq, 1e-12)) + preampDb;
        outGainDb[i] = static_cast<float>(std::clamp(db, -48.0, 36.0));
    }
}

void StereoNeonDsp::computeSingleBandResponseDb(int channel,
                                                int bandIndex,
                                                const float* frequenciesHz,
                                                float* outGainDb,
                                                int32_t count) const noexcept {
    if (channel < 0 || channel >= kNumChannels ||
        bandIndex < 0 || bandIndex >= kBandsPerChannel ||
        !frequenciesHz || !outGainDb || count <= 0) {
        return;
    }
    std::lock_guard<std::mutex> lock(mUiMutex);
    const auto& snap = mSharedSnapshot;
    const double sr = mSampleRate.load(std::memory_order_relaxed);
    const auto& coeff = snap.coeffs[channel][bandIndex];

    for (int32_t i = 0; i < count; ++i) {
        if (snap.bypass) {
            outGainDb[i] = 0.0f;
            continue;
        }
        const double magSq = coeff.magnitudeSquaredAt(static_cast<double>(frequenciesHz[i]), sr);
        const double db = 10.0 * std::log10(std::max(magSq, 1e-12));
        outGainDb[i] = static_cast<float>(std::clamp(db, -48.0, 36.0));
    }
}

void StereoNeonDsp::updateSpectrumIfReady() noexcept {
    // 原地 Radix-2 128-point FFT (Hann 窗函數)，無記憶體配置、CPU 佔用 < 0.02%
    constexpr float kTwoPi = 6.28318530717958647692f;
    float re[kFftSize];
    float im[kFftSize];

    for (int i = 0; i < kFftSize; ++i) {
        const int idx = (mFftWritePos + i) & (kFftSize - 1);
        const float win = 0.5f * (1.0f - std::cos(kTwoPi * static_cast<float>(i) / static_cast<float>(kFftSize - 1)));
        re[i] = mFftRing[idx] * win;
        im[i] = 0.0f;
    }

    // Bit-reversal permutation
    int j = 0;
    for (int i = 1; i < kFftSize; ++i) {
        int bit = kFftSize >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        if (i < j) {
            std::swap(re[i], re[j]);
            std::swap(im[i], im[j]);
        }
    }

    // Cooley-Tukey Butterfly
    for (int len = 2; len <= kFftSize; len <<= 1) {
        const float ang = -kTwoPi / static_cast<float>(len);
        const float wlenRe = std::cos(ang);
        const float wlenIm = std::sin(ang);
        for (int i = 0; i < kFftSize; i += len) {
            float wRe = 1.0f;
            float wIm = 0.0f;
            const int half = len >> 1;
            for (int k = 0; k < half; ++k) {
                const float uRe = re[i + k];
                const float uIm = im[i + k];
                const float vRe = re[i + k + half] * wRe - im[i + k + half] * wIm;
                const float vIm = re[i + k + half] * wIm + im[i + k + half] * wRe;
                re[i + k] = uRe + vRe;
                im[i + k] = uIm + vIm;
                re[i + k + half] = uRe - vRe;
                im[i + k + half] = uIm - vIm;
                const float nextWRe = wRe * wlenRe - wIm * wlenIm;
                wIm = wRe * wlenIm + wIm * wlenRe;
                wRe = nextWRe;
            }
        }
    }

    constexpr float kNorm = 2.0f / static_cast<float>(kFftSize);
    for (int b = 0; b < kSpectrumBins; ++b) {
        const float mag = std::sqrt(re[b] * re[b] + im[b] * im[b]) * kNorm;
        const float db = 20.0f * std::log10(std::max(mag, 1e-5f));
        const float prev = mSpectrumDb[b].load(std::memory_order_relaxed);
        const float smooth = (db > prev) ? (prev * 0.35f + db * 0.65f) : (prev * 0.82f + db * 0.18f);
        mSpectrumDb[b].store(smooth, std::memory_order_relaxed);
    }
}

void StereoNeonDsp::copySpectrumDb(float* outBins, int32_t count) const noexcept {
    if (!outBins || count <= 0) return;
    const int n = std::min<int>(count, kSpectrumBins);
    for (int i = 0; i < n; ++i) {
        outBins[i] = mSpectrumDb[i].load(std::memory_order_relaxed);
    }
}

} // namespace dsp
