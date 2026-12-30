#include "OboeDspEngine.h"

#include <android/log.h>
#include <algorithm>
#include <cmath>

namespace audio {

namespace {
constexpr const char* kTag = "OboeDspEngine";
constexpr double kTwoPi = 6.28318530717958647692;
} // namespace

OboeDspEngine::OboeDspEngine() = default;

OboeDspEngine::~OboeDspEngine() {
    stop();
}

bool OboeDspEngine::start() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    if (mRunning.load(std::memory_order_acquire) && mStream) {
        return true;
    }
    return openAndStartStreamLocked();
}

void OboeDspEngine::stop() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    mRunning.store(false, std::memory_order_release);
    if (mStream) {
        mStream->stop();
        mStream->close();
        mStream.reset();
    }
    mRingBuffer.clear();
}

bool OboeDspEngine::openAndStartStreamLocked() {
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
           ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
           ->setSharingMode(oboe::SharingMode::Exclusive)
           ->setFormat(oboe::AudioFormat::Float)
           ->setChannelCount(oboe::ChannelCount::Stereo)
           ->setUsage(oboe::Usage::Media)
           ->setContentType(oboe::ContentType::Music)
           ->setDataCallback(this)
           ->setErrorCallback(this);

    oboe::Result result = builder.openStream(mStream);
    if (result != oboe::Result::OK || !mStream) {
        __android_log_print(ANDROID_LOG_ERROR, kTag,
                            "Failed to open Oboe stream: %s", oboe::convertToText(result));
        return false;
    }

    const int32_t sampleRate = mStream->getSampleRate();
    const int32_t burst = std::max(1, mStream->getFramesPerBurst());
    mSampleRate.store(sampleRate, std::memory_order_relaxed);
    mFramesPerBurst.store(burst, std::memory_order_relaxed);

    // 將緩衝區鎖定在 2 * framesPerBurst（典型 48kHz / 96~192 burst -> 延遲約 4ms ~ 8ms）
    mStream->setBufferSizeInFrames(burst * 2);

    // 同步取樣率至 16-Band NEON DSP 並重算全部濾波器係數
    mDsp.setSampleRate(static_cast<double>(sampleRate));
    mDsp.resetStates();

    result = mStream->requestStart();
    if (result != oboe::Result::OK) {
        __android_log_print(ANDROID_LOG_ERROR, kTag,
                            "Failed to start Oboe stream: %s", oboe::convertToText(result));
        mStream->close();
        mStream.reset();
        return false;
    }

    mRunning.store(true, std::memory_order_release);
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "Oboe started | API=%s Sharing=%s SR=%dHz Burst=%d Buf=%d NEON=%d",
                        oboe::convertToText(mStream->getAudioApi()),
                        oboe::convertToText(mStream->getSharingMode()),
                        sampleRate,
                        burst,
                        mStream->getBufferSizeInFrames(),
                        dsp::StereoNeonDsp::isNeonCompiled() ? 1 : 0);
    return true;
}

uint32_t OboeDspEngine::writePcmInterleaved(const float* data, uint32_t numFrames) noexcept {
    return mRingBuffer.write(data, numFrames);
}

void OboeDspEngine::flushRingBuffer() noexcept {
    mRingBuffer.clear();
    mDsp.resetStates();
}

oboe::DataCallbackResult OboeDspEngine::onAudioReady(oboe::AudioStream* /*audioStream*/,
                                                     void* audioData,
                                                     int32_t numFrames) {
    auto* out = static_cast<float*>(audioData);
    const auto mode = static_cast<TestSignalMode>(mTestSignalMode.load(std::memory_order_acquire));

    if (mode != TestSignalMode::Off) {
        generateTestSignal(out, numFrames);
    } else {
        mRingBuffer.read(out, static_cast<uint32_t>(numFrames));
    }

    // 執行雙聲道 16-Band ARM NEON SIMD IIR 處理
    mDsp.processInterleavedStereo(out, numFrames);

    return oboe::DataCallbackResult::Continue;
}

void OboeDspEngine::onErrorAfterClose(oboe::AudioStream* /*audioStream*/, oboe::Result error) {
    if (error == oboe::Result::ErrorDisconnected && mRunning.load(std::memory_order_acquire)) {
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "Audio device changed (BT/USB/Headset), rebuilding Oboe stream...");
        std::lock_guard<std::mutex> lock(mStreamMutex);
        mStream.reset();
        openAndStartStreamLocked();
    }
}

void OboeDspEngine::generateTestSignal(float* interleavedStereo, int32_t numFrames) noexcept {
    const auto mode = static_cast<TestSignalMode>(mTestSignalMode.load(std::memory_order_relaxed));
    const double sr = static_cast<double>(mSampleRate.load(std::memory_order_relaxed));

    switch (mode) {
        case TestSignalMode::PinkNoise: {
            // Paul Kellet 7-stage Pink Noise 濾波器（全頻段測試 EQ 最佳訊源）
            for (int32_t i = 0; i < numFrames; ++i) {
                mRngState = mRngState * 1664525u + 1013904223u;
                const float white = (static_cast<int32_t>(mRngState) / 2147483648.0f) * 0.25f;

                mPinkB[0] = 0.99886f * mPinkB[0] + white * 0.0555179f;
                mPinkB[1] = 0.99332f * mPinkB[1] + white * 0.0750759f;
                mPinkB[2] = 0.96900f * mPinkB[2] + white * 0.1538520f;
                mPinkB[3] = 0.86650f * mPinkB[3] + white * 0.3104856f;
                mPinkB[4] = 0.55000f * mPinkB[4] + white * 0.5329522f;
                mPinkB[5] = -0.7616f * mPinkB[5] - white * 0.0168980f;
                const float pink = (mPinkB[0] + mPinkB[1] + mPinkB[2] + mPinkB[3]
                                  + mPinkB[4] + mPinkB[5] + mPinkB[6] + white * 0.5362f) * 0.11f;
                mPinkB[6] = white * 0.115926f;

                interleavedStereo[i * 2] = pink;
                interleavedStereo[i * 2 + 1] = pink;
            }
            break;
        }
        case TestSignalMode::DualTone: {
            const double inc1 = kTwoPi * 220.0 / sr;
            const double inc2 = kTwoPi * 1000.0 / sr;
            for (int32_t i = 0; i < numFrames; ++i) {
                const float s = static_cast<float>(0.18 * std::sin(mTonePhase1)
                                                 + 0.18 * std::sin(mTonePhase2));
                mTonePhase1 += inc1;
                mTonePhase2 += inc2;
                if (mTonePhase1 >= kTwoPi) mTonePhase1 -= kTwoPi;
                if (mTonePhase2 >= kTwoPi) mTonePhase2 -= kTwoPi;
                interleavedStereo[i * 2] = s;
                interleavedStereo[i * 2 + 1] = s;
            }
            break;
        }
        case TestSignalMode::LogSweep: {
            // 20Hz -> 20kHz 8 秒對數掃頻（驗證 LPF/HPF/Notch 截止點）
            constexpr double kDurationSec = 8.0;
            constexpr double kStartHz = 20.0;
            constexpr double kEndHz = 20000.0;
            const double logRatio = std::log(kEndHz / kStartHz);
            const double dt = 1.0 / sr;
            for (int32_t i = 0; i < numFrames; ++i) {
                const double norm = mSweepTimeSec / kDurationSec;
                const double freq = kStartHz * std::exp(logRatio * norm);
                const float s = static_cast<float>(0.22 * std::sin(mSweepPhase));
                mSweepPhase += kTwoPi * freq * dt;
                if (mSweepPhase >= kTwoPi) mSweepPhase -= kTwoPi;
                mSweepTimeSec += dt;
                if (mSweepTimeSec >= kDurationSec) {
                    mSweepTimeSec = 0.0;
                }
                interleavedStereo[i * 2] = s;
                interleavedStereo[i * 2 + 1] = s;
            }
            break;
        }
        case TestSignalMode::Off:
        default:
            break;
    }
}

EngineTelemetry OboeDspEngine::getTelemetry() const noexcept {
    EngineTelemetry t;
    t.sampleRate = mSampleRate.load(std::memory_order_relaxed);
    t.framesPerBurst = mFramesPerBurst.load(std::memory_order_relaxed);
    t.isNeonActive = dsp::StereoNeonDsp::isNeonCompiled();
    t.leftPeak = mDsp.getLeftPeakLinear();
    t.rightPeak = mDsp.getRightPeakLinear();
    t.compressorGrDb = mDsp.getCompressorGrDb();

    std::shared_ptr<oboe::AudioStream> stream;
    {
        std::lock_guard<std::mutex> lock(mStreamMutex);
        stream = mStream;
    }
    if (stream) {
        t.bufferSizeFrames = stream->getBufferSizeInFrames();
        t.isAAudio = (stream->getAudioApi() == oboe::AudioApi::AAudio);
        t.isExclusive = (stream->getSharingMode() == oboe::SharingMode::Exclusive);

        auto xruns = stream->getXRunCount();
        if (xruns) t.xRunCount = xruns.value();

        auto latency = stream->calculateLatencyMillis();
        if (latency) {
            t.latencyMillis = latency.value();
        } else if (t.sampleRate > 0) {
            t.latencyMillis = (static_cast<double>(t.bufferSizeFrames) * 1000.0) / t.sampleRate;
        }
    }
    return t;
}

} // namespace audio
