package com.dsp.oboeneon.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dsp.oboeneon.dsp.BandConfig
import com.dsp.oboeneon.dsp.CompressorConfig
import com.dsp.oboeneon.dsp.EngineTelemetry
import com.dsp.oboeneon.dsp.FilterType
import com.dsp.oboeneon.dsp.NativeDspBridge
import com.dsp.oboeneon.dsp.TestSignalMode
import com.dsp.oboeneon.streaming.PlaybackCaptureService
import com.dsp.oboeneon.streaming.StreamingPlayerManager
import com.dsp.oboeneon.youtube.SystemSessionDspManager
import com.dsp.oboeneon.youtube.YouTubeSessionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.pow

enum class TopTab(val label: String) {
    EQ("EQ"),
    COMP("Comp"),
    YOUTUBE("YouTube"),
    DSP("DSP"),
    STREAM("串流")
}

enum class ChannelMode(val label: String, val shortLabel: String) {
    LINKED("L+R 連動", "Stereo"),
    LEFT("左聲道 (L)", "Left"),
    RIGHT("右聲道 (R)", "Right")
}

private data class EqSlotSnapshot(
    val leftBands: List<BandConfig>,
    val rightBands: List<BandConfig>,
    val preampDb: Float
)

data class DspUiState(
    val selectedTab: TopTab = TopTab.EQ,
    val youtubeMounted: Boolean = false,
    val activeAbSlot: String = "A",
    val engineRunning: Boolean = false,
    val telemetry: EngineTelemetry = EngineTelemetry(),
    val channelMode: ChannelMode = ChannelMode.LINKED,
    val selectedBandIndex: Int = 2,
    val leftBands: List<BandConfig> = NativeDspBridge.createDefaultBands(),
    val rightBands: List<BandConfig> = NativeDspBridge.createDefaultBands(),
    val compressor: CompressorConfig = CompressorConfig(),
    val preampDb: Float = 0f,
    val masterBypass: Boolean = false,
    val limiterEnabled: Boolean = true,
    val testSignalMode: TestSignalMode = TestSignalMode.OFF,
    val streamUrl: String = StreamingPlayerManager.BUILTIN_STREAMS.first().url,
    val isStreamPlaying: Boolean = false,
    val streamStatus: String = "待命",
    val isCapturingExternal: Boolean = false,
    val youTubeSession: YouTubeSessionState = YouTubeSessionState(),
    val leftResponseDb: FloatArray = FloatArray(GRAPH_POINTS),
    val rightResponseDb: FloatArray = FloatArray(GRAPH_POINTS),
    val activeBandResponseDb: FloatArray = FloatArray(GRAPH_POINTS),
    val spectrumDb: FloatArray = FloatArray(64) { -90f }
) {
    val activeBands: List<BandConfig>
        get() = if (channelMode == ChannelMode.RIGHT) rightBands else leftBands

    val activeBand: BandConfig
        get() = activeBands[selectedBandIndex]

    companion object {
        const val GRAPH_POINTS = 160

        val GRAPH_FREQS_HZ: FloatArray = FloatArray(GRAPH_POINTS) { i ->
            val t = i.toDouble() / (GRAPH_POINTS - 1).toDouble()
            (20.0 * (20000.0 / 20.0).pow(t)).toFloat()
        }
    }
}

class DspViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(DspUiState())
    val uiState: StateFlow<DspUiState> = _uiState.asStateFlow()

    private val streamingManager = StreamingPlayerManager(application.applicationContext)

    private var slotA = EqSlotSnapshot(
        NativeDspBridge.createDefaultBands(),
        NativeDspBridge.createDefaultBands(),
        0f
    )
    private var slotB = EqSlotSnapshot(
        NativeDspBridge.createDefaultBands(),
        NativeDspBridge.createDefaultBands(),
        0f
    )

    init {
        val started = NativeDspBridge.startEngine()
        _uiState.update { it.copy(engineRunning = started) }

        streamingManager.initialize { isPlaying, status ->
            _uiState.update { it.copy(isStreamPlaying = isPlaying, streamStatus = status) }
        }

        syncAllBandsToNative()
        refreshFrequencyResponses()

        // 監聽 YouTube / 外部串流系統級 AudioSession 狀態
        viewModelScope.launch {
            SystemSessionDspManager.state.collect { ytState ->
                _uiState.update { it.copy(youTubeSession = ytState) }
            }
        }

        // 20Hz 輕量輪詢引擎遙測 (延遲 ms、XRun、L/R Peak 電平、64-bin FFT 即時頻譜)
        viewModelScope.launch {
            while (isActive) {
                val tel = NativeDspBridge.getTelemetry()
                val spec = NativeDspBridge.getSpectrumDb(64)
                _uiState.update {
                    it.copy(
                        telemetry = tel,
                        spectrumDb = spec,
                        isCapturingExternal = PlaybackCaptureService.isCapturing.get()
                    )
                }
                delay(50L)
            }
        }
    }

    fun selectTab(tab: TopTab) {
        _uiState.update {
            it.copy(
                selectedTab = tab,
                youtubeMounted = it.youtubeMounted || tab == TopTab.YOUTUBE
            )
        }
    }

    fun toggleAbSlot() {
        val state = _uiState.value
        val currentSnap = EqSlotSnapshot(state.leftBands, state.rightBands, state.preampDb)
        val nextSlot: String
        val loadSnap: EqSlotSnapshot

        if (state.activeAbSlot == "A") {
            slotA = currentSnap
            nextSlot = "B"
            loadSnap = slotB
        } else {
            slotB = currentSnap
            nextSlot = "A"
            loadSnap = slotA
        }

        _uiState.update {
            it.copy(
                activeAbSlot = nextSlot,
                leftBands = loadSnap.leftBands,
                rightBands = loadSnap.rightBands,
                preampDb = loadSnap.preampDb
            )
        }
        NativeDspBridge.setPreampDb(loadSnap.preampDb)
        syncAllBandsToNative()
        refreshFrequencyResponses()
    }

    fun selectChannelMode(mode: ChannelMode) {
        _uiState.update { it.copy(channelMode = mode) }
        refreshFrequencyResponses()
    }

    fun cycleChannelMode() {
        val next = when (_uiState.value.channelMode) {
            ChannelMode.LINKED -> ChannelMode.LEFT
            ChannelMode.LEFT -> ChannelMode.RIGHT
            ChannelMode.RIGHT -> ChannelMode.LINKED
        }
        selectChannelMode(next)
    }

    fun selectBand(index: Int) {
        _uiState.update { it.copy(selectedBandIndex = index.coerceIn(0, 15)) }
        refreshFrequencyResponses()
    }

    fun stepBand(delta: Int) {
        val next = (_uiState.value.selectedBandIndex + delta + 16) % 16
        selectBand(next)
    }

    fun updateActiveBand(transform: (BandConfig) -> BandConfig) {
        val state = _uiState.value
        val idx = state.selectedBandIndex
        val updated = transform(state.activeBand)

        val newLeft = state.leftBands.toMutableList()
        val newRight = state.rightBands.toMutableList()

        when (state.channelMode) {
            ChannelMode.LINKED -> {
                newLeft[idx] = updated
                newRight[idx] = updated
                NativeDspBridge.setBandParams(0, updated)
                NativeDspBridge.setBandParams(1, updated)
            }
            ChannelMode.LEFT -> {
                newLeft[idx] = updated
                NativeDspBridge.setBandParams(0, updated)
            }
            ChannelMode.RIGHT -> {
                newRight[idx] = updated
                NativeDspBridge.setBandParams(1, updated)
            }
        }

        _uiState.update { it.copy(leftBands = newLeft, rightBands = newRight) }
        refreshFrequencyResponses()
    }

    fun setPreampDb(gainDb: Float) {
        val clamped = gainDb.coerceIn(-18f, 12f)
        NativeDspBridge.setPreampDb(clamped)
        _uiState.update { it.copy(preampDb = clamped) }
        refreshFrequencyResponses()
    }

    fun toggleMasterBypass() {
        val next = !_uiState.value.masterBypass
        NativeDspBridge.setMasterBypass(next)
        _uiState.update { it.copy(masterBypass = next) }
        refreshFrequencyResponses()
    }

    fun toggleLimiter() {
        val next = !_uiState.value.limiterEnabled
        NativeDspBridge.setLimiterEnabled(next)
        _uiState.update { it.copy(limiterEnabled = next) }
        syncSystemSessionDsp()
    }

    fun updateCompressor(transform: (CompressorConfig) -> CompressorConfig) {
        val updated = transform(_uiState.value.compressor)
        NativeDspBridge.setCompressor(updated)
        _uiState.update { it.copy(compressor = updated) }
        syncSystemSessionDsp()
    }

    fun applyCompressorPreset(name: String) {
        val preset = when (name) {
            "Vocal" -> CompressorConfig(
                enabled = true, thresholdDb = -20f, ratio = 3.5f,
                attackMs = 8f, releaseMs = 90f, kneeDb = 8f, makeupDb = 3.0f, mix = 1.0f
            )
            "BusGlue" -> CompressorConfig(
                enabled = true, thresholdDb = -16f, ratio = 2.0f,
                attackMs = 25f, releaseMs = 180f, kneeDb = 10f, makeupDb = 1.5f, mix = 1.0f
            )
            "Punchy" -> CompressorConfig(
                enabled = true, thresholdDb = -24f, ratio = 6.0f,
                attackMs = 18f, releaseMs = 70f, kneeDb = 4f, makeupDb = 4.5f, mix = 0.65f
            )
            "Broadcast" -> CompressorConfig(
                enabled = true, thresholdDb = -22f, ratio = 8.0f,
                attackMs = 2f, releaseMs = 140f, kneeDb = 6f, makeupDb = 5.0f, mix = 1.0f
            )
            else -> CompressorConfig(enabled = false)
        }
        NativeDspBridge.setCompressor(preset)
        _uiState.update { it.copy(compressor = preset) }
        syncSystemSessionDsp()
    }

    fun setTestSignalMode(mode: TestSignalMode) {
        if (mode != TestSignalMode.OFF) {
            streamingManager.stop()
        }
        NativeDspBridge.setTestSignalMode(mode)
        _uiState.update { it.copy(testSignalMode = mode) }
    }

    fun updateStreamUrl(url: String) {
        _uiState.update { it.copy(streamUrl = url) }
    }

    fun playStreamUrl(url: String = _uiState.value.streamUrl) {
        NativeDspBridge.setTestSignalMode(TestSignalMode.OFF)
        _uiState.update { it.copy(streamUrl = url, testSignalMode = TestSignalMode.OFF) }
        streamingManager.playUrl(url)
    }

    fun toggleStreamPlayPause() {
        NativeDspBridge.setTestSignalMode(TestSignalMode.OFF)
        _uiState.update { it.copy(testSignalMode = TestSignalMode.OFF) }
        streamingManager.togglePlayPause()
    }

    fun applyPreset(name: String) {
        val base = NativeDspBridge.createDefaultBands().toMutableList()
        var rightCustom: MutableList<BandConfig>? = null
        var preamp = 0f

        when (name) {
            "Flat" -> preamp = 0f
            "Harman" -> {
                preamp = -4.5f
                base[0] = base[0].copy(type = FilterType.HIGH_PASS, frequencyHz = 22f, q = 0.707f, gainDb = 0f)
                base[2] = base[2].copy(type = FilterType.LOW_SHELF, frequencyHz = 85f, q = 0.707f, gainDb = 4.5f)
                base[5] = base[5].copy(type = FilterType.PEAKING, frequencyHz = 240f, q = 1.2f, gainDb = -1.8f)
                base[10] = base[10].copy(type = FilterType.PEAKING, frequencyHz = 3000f, q = 1.4f, gainDb = 2.8f)
                base[14] = base[14].copy(type = FilterType.HIGH_SHELF, frequencyHz = 11000f, q = 0.707f, gainDb = 1.5f)
            }
            "StudioHPF" -> {
                preamp = -2.0f
                base[0] = base[0].copy(type = FilterType.HIGH_PASS, frequencyHz = 35f, q = 0.707f, gainDb = 0f)
                base[7] = base[7].copy(type = FilterType.NOTCH, frequencyHz = 60f, q = 8.0f, gainDb = 0f)
                base[11] = base[11].copy(type = FilterType.NOTCH, frequencyHz = 4200f, q = 6.0f, gainDb = 0f)
                base[15] = base[15].copy(type = FilterType.LOW_PASS, frequencyHz = 16500f, q = 0.707f, gainDb = 0f)
            }
            "LR_Room" -> {
                preamp = -3.0f
                val left = base.toMutableList()
                val right = base.toMutableList()
                left[2] = left[2].copy(type = FilterType.PEAKING, frequencyHz = 68f, q = 4.5f, gainDb = -7.5f)
                left[4] = left[4].copy(type = FilterType.PEAKING, frequencyHz = 142f, q = 3.2f, gainDb = 3.5f)
                right[3] = right[3].copy(type = FilterType.PEAKING, frequencyHz = 92f, q = 5.0f, gainDb = -8.5f)
                right[6] = right[6].copy(type = FilterType.PEAKING, frequencyHz = 360f, q = 2.4f, gainDb = -3.0f)
                rightCustom = right
                for (i in 0 until 16) base[i] = left[i]
            }
        }

        val leftList = base.toList()
        val rightList = rightCustom?.toList() ?: leftList

        _uiState.update {
            it.copy(
                leftBands = leftList,
                rightBands = rightList,
                preampDb = preamp,
                channelMode = if (rightCustom != null) ChannelMode.LEFT else ChannelMode.LINKED
            )
        }
        NativeDspBridge.setPreampDb(preamp)
        syncAllBandsToNative()
        refreshFrequencyResponses()
    }

    private fun syncAllBandsToNative() {
        val state = _uiState.value
        for (i in 0 until 16) {
            NativeDspBridge.setBandParams(0, state.leftBands[i])
            NativeDspBridge.setBandParams(1, state.rightBands[i])
        }
    }

    private fun refreshFrequencyResponses() {
        val state = _uiState.value
        val lResp = NativeDspBridge.computeResponseDb(0, DspUiState.GRAPH_FREQS_HZ)
        val rResp = NativeDspBridge.computeResponseDb(1, DspUiState.GRAPH_FREQS_HZ)
        val ch = if (state.channelMode == ChannelMode.RIGHT) 1 else 0
        val singleResp = NativeDspBridge.computeSingleBandResponseDb(
            ch,
            state.selectedBandIndex,
            DspUiState.GRAPH_FREQS_HZ
        )
        _uiState.update {
            it.copy(
                leftResponseDb = lResp,
                rightResponseDb = rResp,
                activeBandResponseDb = singleResp
            )
        }
        syncSystemSessionDsp()
    }

    private fun syncSystemSessionDsp() {
        val s = _uiState.value
        SystemSessionDspManager.syncFromNativeDsp(
            preampDb = s.preampDb,
            bypass = s.masterBypass,
            limiterEnabled = s.limiterEnabled,
            compressor = s.compressor
        )
    }

    override fun onCleared() {
        streamingManager.release()
        NativeDspBridge.stopEngine()
        super.onCleared()
    }
}
