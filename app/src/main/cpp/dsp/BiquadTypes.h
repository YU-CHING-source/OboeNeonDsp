#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace dsp {

constexpr int kNumChannels = 2;
constexpr int kBandsPerChannel = 16;
constexpr int kBandsPerGroup = 4;
constexpr int kGroupsPerChannel = kBandsPerChannel / kBandsPerGroup; // 4 NEON groups

enum class FilterType : int32_t {
    Peaking   = 0,
    LowShelf  = 1,
    HighShelf = 2,
    LowPass   = 3,
    HighPass  = 4,
    Notch     = 5
};

struct BandParams {
    bool enabled = true;
    FilterType type = FilterType::Peaking;
    float frequencyHz = 1000.0f;
    float q = 1.414f;
    float gainDb = 0.0f;
};

struct BiquadCoeffs {
    float b0 = 1.0f;
    float b1 = 0.0f;
    float b2 = 0.0f;
    float a1 = 0.0f;
    float a2 = 0.0f;

    static constexpr BiquadCoeffs identity() noexcept {
        return {1.0f, 0.0f, 0.0f, 0.0f, 0.0f};
    }

    /**
     * 使用雙精度 (double) 計算 RBJ Audio EQ Cookbook 係數，避免低頻 (20Hz@96kHz) 發生浮點數精準度流失。
     */
    static BiquadCoeffs compute(const BandParams& p, double sampleRate) noexcept {
        if (!p.enabled || sampleRate <= 0.0) {
            return identity();
        }

        constexpr double kPi = 3.14159265358979323846;
        const double maxFreq = sampleRate * 0.48;
        const double freq = std::clamp(static_cast<double>(p.frequencyHz), 10.0, maxFreq);
        const double q = std::clamp(static_cast<double>(p.q), 0.05, 24.0);
        const double gainDb = std::clamp(static_cast<double>(p.gainDb), -24.0, 24.0);

        const double omega = 2.0 * kPi * freq / sampleRate;
        const double sn = std::sin(omega);
        const double cs = std::cos(omega);
        const double alpha = sn / (2.0 * q);
        const double A = std::pow(10.0, gainDb / 40.0);

        double b0 = 1.0, b1 = 0.0, b2 = 0.0;
        double a0 = 1.0, a1 = 0.0, a2 = 0.0;

        switch (p.type) {
            case FilterType::Peaking: {
                if (std::abs(gainDb) < 1e-4) {
                    return identity();
                }
                b0 = 1.0 + alpha * A;
                b1 = -2.0 * cs;
                b2 = 1.0 - alpha * A;
                a0 = 1.0 + alpha / A;
                a1 = -2.0 * cs;
                a2 = 1.0 - alpha / A;
                break;
            }
            case FilterType::LowShelf: {
                if (std::abs(gainDb) < 1e-4) {
                    return identity();
                }
                const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) - (A - 1.0) * cs + twoSqrtAAlpha);
                b1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * cs);
                b2 = A * ((A + 1.0) - (A - 1.0) * cs - twoSqrtAAlpha);
                a0 = (A + 1.0) + (A - 1.0) * cs + twoSqrtAAlpha;
                a1 = -2.0 * ((A - 1.0) + (A + 1.0) * cs);
                a2 = (A + 1.0) + (A - 1.0) * cs - twoSqrtAAlpha;
                break;
            }
            case FilterType::HighShelf: {
                if (std::abs(gainDb) < 1e-4) {
                    return identity();
                }
                const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) + (A - 1.0) * cs + twoSqrtAAlpha);
                b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cs);
                b2 = A * ((A + 1.0) + (A - 1.0) * cs - twoSqrtAAlpha);
                a0 = (A + 1.0) - (A - 1.0) * cs + twoSqrtAAlpha;
                a1 = 2.0 * ((A - 1.0) - (A + 1.0) * cs);
                a2 = (A + 1.0) - (A - 1.0) * cs - twoSqrtAAlpha;
                break;
            }
            case FilterType::LowPass: {
                const double oneMinusCs = 1.0 - cs;
                b0 = oneMinusCs * 0.5;
                b1 = oneMinusCs;
                b2 = oneMinusCs * 0.5;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cs;
                a2 = 1.0 - alpha;
                break;
            }
            case FilterType::HighPass: {
                const double onePlusCs = 1.0 + cs;
                b0 = onePlusCs * 0.5;
                b1 = -onePlusCs;
                b2 = onePlusCs * 0.5;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cs;
                a2 = 1.0 - alpha;
                break;
            }
            case FilterType::Notch: {
                b0 = 1.0;
                b1 = -2.0 * cs;
                b2 = 1.0;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cs;
                a2 = 1.0 - alpha;
                break;
            }
        }

        const double invA0 = 1.0 / a0;
        return {
            static_cast<float>(b0 * invA0),
            static_cast<float>(b1 * invA0),
            static_cast<float>(b2 * invA0),
            static_cast<float>(a1 * invA0),
            static_cast<float>(a2 * invA0)
        };
    }

    /**
     * 半角數值穩定公式計算 |H(e^jw)|^2，供 UI 即時繪製 16-Band 頻率響應曲線
     */
    double magnitudeSquaredAt(double freqHz, double sampleRate) const noexcept {
        constexpr double kPi = 3.14159265358979323846;
        const double w = 2.0 * kPi * freqHz / sampleRate;
        const double sinHalf = std::sin(0.5 * w);
        const double phi = sinHalf * sinHalf;

        const double B0 = b0, B1 = b1, B2 = b2;
        const double A1 = a1, A2 = a2;

        const double numSum = B0 + B1 + B2;
        const double denSum = 1.0 + A1 + A2;

        const double num = numSum * numSum
            - 4.0 * (B0 * B1 + 4.0 * B0 * B2 + B1 * B2) * phi
            + 16.0 * B0 * B2 * phi * phi;

        const double den = denSum * denSum
            - 4.0 * (A1 + 4.0 * A2 + A1 * A2) * phi
            + 16.0 * A2 * phi * phi;

        return (den > 1e-30) ? std::max(num / den, 1e-12) : 1.0;
    }
};

} // namespace dsp
