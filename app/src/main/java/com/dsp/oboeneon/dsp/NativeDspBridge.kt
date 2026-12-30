package com.dsp.oboeneon.dsp

import java.nio.ByteBuffer

enum class FilterType(val nativeId: Int, val shortLabel: String, val usesGain: Boolean) {
    PEAKING(0, "Peak", true),
    LOW_SHELF(1, "Lo-Shf", true),
    HIGH_SHELF(2, "Hi-Shf", true),
    LOW_PASS(3, "LPF", false),
    HIGH_PASS(4, "HPF", false),
    NOTCH(5, "Notch", false)
}

enum class TestSignalMode(val nativeId: Int, val label: String) {
    OFF(0, "串流輸入"),
    PINK_NOISE(1, "粉紅噪音"),
    DUAL_TONE(2, "雙音 (220/1k)"),
    LOG_SWEEP(3, "對數掃頻")
}

data class BandConfig(
    val index: Int,
    val enabled: Boolean = true,
    val type: FilterType = FilterType.PEAKING,
    val frequencyHz: Float = 1000f,
    val q: Float = 1.414f,
    val gainDb: Float = 0f
)

data class CompressorConfig(
    val enabled: Boolean = false,
    val thresholdDb: Float = -18f,
    val ratio: Float = 4.0f,
    val attackMs: Float = 10f,
    val releaseMs: Float = 120f,
    val kneeDb: Float = 6f,
    val makeupDb: Float = 0f,
    val mix: Float = 1.0f
)

data class EngineTelemetry(
    val sampleRate: Int = 48000,
    val framesPerBurst: Int = 192,
    val bufferSizeFrames: Int = 384,
    val xRunCount: Int = 0,
    val latencyMillis: Float = 0f,
    val isAAudio: Boolean = false,
    val isExclusive: Boolean = false,
    val isNeonActive: Boolean = false,
    val leftPeak: Float = 0f,
    val rightPeak: Float = 0f,
    val compressorGrDb: Float = 0f
)

/**
 * Kotlin <-> C++ (Google Oboe + ARM NEON SIMD) JNI 橋接單例
 */
object NativeDspBridge {

    val DEFAULT_FREQS = floatArrayOf(
        25f, 40f, 63f, 100f,
        160f, 250f, 400f, 630f,
        1000f, 1600f, 2500f, 4000f,
        6300f, 10000f, 14000f, 18000f
    )

    init {
        System.loadLibrary("oboeneondsp")
    }

    fun startEngine(): Boolean = nativeStartEngine()
    fun stopEngine() = nativeStopEngine()
    fun getSampleRate(): Int = nativeGetSampleRate()
    fun flushAudio() = nativeFlushAudio()

    fun writePcmDirect(directStereoFloatBuffer: ByteBuffer, numFrames: Int): Int {
        require(directStereoFloatBuffer.isDirect) { "Buffer must be allocated with ByteBuffer.allocateDirect" }
        return nativeWritePcmDirect(directStereoFloatBuffer, numFrames)
    }

    fun setBandParams(channel: Int, config: BandConfig) {
        nativeSetBandParams(
            channel = channel,
            bandIndex = config.index,
            enabled = config.enabled,
            filterType = config.type.nativeId,
            freqHz = config.frequencyHz,
            q = config.q,
            gainDb = config.gainDb
        )
    }

    fun setPreampDb(gainDb: Float) = nativeSetPreampDb(gainDb)
    fun setMasterBypass(bypass: Boolean) = nativeSetMasterBypass(bypass)
    fun setLimiterEnabled(enabled: Boolean) = nativeSetLimiterEnabled(enabled)
    fun setCompressor(config: CompressorConfig) {
        nativeSetCompressorParams(
            enabled = config.enabled,
            thresholdDb = config.thresholdDb,
            ratio = config.ratio,
            attackMs = config.attackMs,
            releaseMs = config.releaseMs,
            kneeDb = config.kneeDb,
            makeupDb = config.makeupDb,
            mix = config.mix
        )
    }
    fun setTestSignalMode(mode: TestSignalMode) = nativeSetTestSignalMode(mode.nativeId)

    fun computeResponseDb(channel: Int, freqsHz: FloatArray): FloatArray {
        val out = FloatArray(freqsHz.size)
        nativeComputeResponseDb(channel, freqsHz, out)
        return out
    }

    fun computeSingleBandResponseDb(channel: Int, bandIndex: Int, freqsHz: FloatArray): FloatArray {
        val out = FloatArray(freqsHz.size)
        nativeComputeSingleBandResponseDb(channel, bandIndex, freqsHz, out)
        return out
    }

    fun getSpectrumDb(binCount: Int = 64): FloatArray {
        val out = FloatArray(binCount) { -90f }
        nativeGetSpectrumDb(out)
        return out
    }

    fun getTelemetry(): EngineTelemetry {
        val arr = nativeGetTelemetry() ?: return EngineTelemetry()
        return EngineTelemetry(
            sampleRate = arr[0].toInt(),
            framesPerBurst = arr[1].toInt(),
            bufferSizeFrames = arr[2].toInt(),
            xRunCount = arr[3].toInt(),
            latencyMillis = arr[4],
            isAAudio = arr[5] > 0.5f,
            isExclusive = arr[6] > 0.5f,
            isNeonActive = arr[7] > 0.5f,
            leftPeak = arr[8],
            rightPeak = arr[9],
            compressorGrDb = if (arr.size > 10) arr[10] else 0f
        )
    }

    fun createDefaultBands(): List<BandConfig> = DEFAULT_FREQS.mapIndexed { idx, freq ->
        BandConfig(
            index = idx,
            enabled = true,
            type = when (idx) {
                0 -> FilterType.LOW_SHELF
                15 -> FilterType.HIGH_SHELF
                else -> FilterType.PEAKING
            },
            frequencyHz = freq,
            q = if (idx == 0 || idx == 15) 0.707f else 1.414f,
            gainDb = 0f
        )
    }

    private external fun nativeStartEngine(): Boolean
    private external fun nativeStopEngine()
    private external fun nativeGetSampleRate(): Int
    private external fun nativeFlushAudio()
    private external fun nativeWritePcmDirect(directFloatBuffer: ByteBuffer, numFrames: Int): Int
    private external fun nativeSetBandParams(
        channel: Int,
        bandIndex: Int,
        enabled: Boolean,
        filterType: Int,
        freqHz: Float,
        q: Float,
        gainDb: Float
    )
    private external fun nativeSetPreampDb(gainDb: Float)
    private external fun nativeSetMasterBypass(bypass: Boolean)
    private external fun nativeSetLimiterEnabled(enabled: Boolean)
    private external fun nativeSetCompressorParams(
        enabled: Boolean,
        thresholdDb: Float,
        ratio: Float,
        attackMs: Float,
        releaseMs: Float,
        kneeDb: Float,
        makeupDb: Float,
        mix: Float
    )
    private external fun nativeSetTestSignalMode(mode: Int)
    private external fun nativeComputeResponseDb(channel: Int, freqsHz: FloatArray, outDb: FloatArray)
    private external fun nativeComputeSingleBandResponseDb(channel: Int, bandIndex: Int, freqsHz: FloatArray, outDb: FloatArray)
    private external fun nativeGetSpectrumDb(outBins: FloatArray)
    private external fun nativeGetTelemetry(): FloatArray?
}
