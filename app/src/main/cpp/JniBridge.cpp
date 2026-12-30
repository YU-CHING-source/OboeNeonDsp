#include <jni.h>
#include <memory>
#include <vector>

#include "audio/OboeDspEngine.h"

namespace {
std::unique_ptr<audio::OboeDspEngine> gEngine;
} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeStartEngine(JNIEnv* /*env*/, jobject /*thiz*/) {
    if (!gEngine) {
        gEngine = std::make_unique<audio::OboeDspEngine>();
    }
    return gEngine->start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeStopEngine(JNIEnv* /*env*/, jobject /*thiz*/) {
    if (gEngine) {
        gEngine->stop();
    }
}

JNIEXPORT jint JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeGetSampleRate(JNIEnv* /*env*/, jobject /*thiz*/) {
    return gEngine ? gEngine->getSampleRate() : 48000;
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeFlushAudio(JNIEnv* /*env*/, jobject /*thiz*/) {
    if (gEngine) {
        gEngine->flushRingBuffer();
    }
}

/**
 * Zero-Copy DirectByteBuffer 寫入介面：
 * ExoPlayer / AudioPlaybackCapture 直接將交錯立體聲 float32 PCM 填入 DirectByteBuffer，
 * JNI 透過 GetDirectBufferAddress 零複製送入 Oboe Lock-Free RingBuffer。
 */
JNIEXPORT jint JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeWritePcmDirect(
    JNIEnv* env, jobject /*thiz*/, jobject directFloatBuffer, jint numFrames) {
    if (!gEngine || !directFloatBuffer || numFrames <= 0) return 0;
    auto* ptr = static_cast<const float*>(env->GetDirectBufferAddress(directFloatBuffer));
    if (!ptr) return 0;
    return static_cast<jint>(gEngine->writePcmInterleaved(ptr, static_cast<uint32_t>(numFrames)));
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeSetBandParams(
    JNIEnv* /*env*/, jobject /*thiz*/,
    jint channel, jint bandIndex, jboolean enabled,
    jint filterType, jfloat freqHz, jfloat q, jfloat gainDb) {
    if (!gEngine) return;
    dsp::BandParams p;
    p.enabled = (enabled == JNI_TRUE);
    p.type = static_cast<dsp::FilterType>(filterType);
    p.frequencyHz = freqHz;
    p.q = q;
    p.gainDb = gainDb;
    gEngine->dsp().setBandParams(channel, bandIndex, p);
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeSetPreampDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jfloat gainDb) {
    if (gEngine) gEngine->dsp().setPreampDb(gainDb);
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeSetMasterBypass(
    JNIEnv* /*env*/, jobject /*thiz*/, jboolean bypass) {
    if (gEngine) gEngine->dsp().setMasterBypass(bypass == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeSetLimiterEnabled(
    JNIEnv* /*env*/, jobject /*thiz*/, jboolean enabled) {
    if (gEngine) gEngine->dsp().setLimiterEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeSetCompressorParams(
    JNIEnv* /*env*/, jobject /*thiz*/,
    jboolean enabled, jfloat thresholdDb, jfloat ratio,
    jfloat attackMs, jfloat releaseMs, jfloat kneeDb,
    jfloat makeupDb, jfloat mix) {
    if (!gEngine) return;
    dsp::CompressorParams p;
    p.enabled = (enabled == JNI_TRUE);
    p.thresholdDb = thresholdDb;
    p.ratio = ratio;
    p.attackMs = attackMs;
    p.releaseMs = releaseMs;
    p.kneeDb = kneeDb;
    p.makeupDb = makeupDb;
    p.mix = mix;
    gEngine->dsp().setCompressorParams(p);
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeSetTestSignalMode(
    JNIEnv* /*env*/, jobject /*thiz*/, jint mode) {
    if (gEngine) {
        gEngine->setTestSignalMode(static_cast<audio::TestSignalMode>(mode));
    }
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeComputeResponseDb(
    JNIEnv* env, jobject /*thiz*/,
    jint channel, jfloatArray freqsHz, jfloatArray outDb) {
    if (!gEngine || !freqsHz || !outDb) return;
    const jsize count = env->GetArrayLength(freqsHz);
    if (count <= 0 || env->GetArrayLength(outDb) < count) return;

    jfloat* freqs = env->GetFloatArrayElements(freqsHz, nullptr);
    jfloat* db = env->GetFloatArrayElements(outDb, nullptr);
    if (freqs && db) {
        gEngine->dsp().computeFrequencyResponseDb(channel, freqs, db, count);
    }
    if (freqs) env->ReleaseFloatArrayElements(freqsHz, freqs, JNI_ABORT);
    if (db) env->ReleaseFloatArrayElements(outDb, db, 0);
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeComputeSingleBandResponseDb(
    JNIEnv* env, jobject /*thiz*/,
    jint channel, jint bandIndex, jfloatArray freqsHz, jfloatArray outDb) {
    if (!gEngine || !freqsHz || !outDb) return;
    const jsize count = env->GetArrayLength(freqsHz);
    if (count <= 0 || env->GetArrayLength(outDb) < count) return;

    jfloat* freqs = env->GetFloatArrayElements(freqsHz, nullptr);
    jfloat* db = env->GetFloatArrayElements(outDb, nullptr);
    if (freqs && db) {
        gEngine->dsp().computeSingleBandResponseDb(channel, bandIndex, freqs, db, count);
    }
    if (freqs) env->ReleaseFloatArrayElements(freqsHz, freqs, JNI_ABORT);
    if (db) env->ReleaseFloatArrayElements(outDb, db, 0);
}

JNIEXPORT void JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeGetSpectrumDb(
    JNIEnv* env, jobject /*thiz*/, jfloatArray outBins) {
    if (!gEngine || !outBins) return;
    const jsize count = env->GetArrayLength(outBins);
    if (count <= 0) return;
    jfloat* bins = env->GetFloatArrayElements(outBins, nullptr);
    if (bins) {
        gEngine->dsp().copySpectrumDb(bins, count);
        env->ReleaseFloatArrayElements(outBins, bins, 0);
    }
}

/**
 * 回傳引擎即時遙測陣列 [sampleRate, framesPerBurst, bufferFrames, xruns, latencyMs,
 *                      isAAudio, isExclusive, isNeonActive, leftPeak, rightPeak, compGrDb]
 */
JNIEXPORT jfloatArray JNICALL
Java_com_dsp_oboeneon_dsp_NativeDspBridge_nativeGetTelemetry(JNIEnv* env, jobject /*thiz*/) {
    jfloatArray arr = env->NewFloatArray(11);
    if (!arr) return nullptr;

    float values[11] = {48000.f, 192.f, 384.f, 0.f, 0.f, 0.f, 0.f,
                        dsp::StereoNeonDsp::isNeonCompiled() ? 1.f : 0.f, 0.f, 0.f, 0.f};

    if (gEngine) {
        const auto t = gEngine->getTelemetry();
        values[0] = static_cast<float>(t.sampleRate);
        values[1] = static_cast<float>(t.framesPerBurst);
        values[2] = static_cast<float>(t.bufferSizeFrames);
        values[3] = static_cast<float>(t.xRunCount);
        values[4] = static_cast<float>(t.latencyMillis);
        values[5] = t.isAAudio ? 1.0f : 0.0f;
        values[6] = t.isExclusive ? 1.0f : 0.0f;
        values[7] = t.isNeonActive ? 1.0f : 0.0f;
        values[8] = t.leftPeak;
        values[9] = t.rightPeak;
        values[10] = t.compressorGrDb;
    }

    env->SetFloatArrayRegion(arr, 0, 11, values);
    return arr;
}

} // extern "C"
