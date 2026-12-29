package com.dsp.oboeneon.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dsp.oboeneon.dsp.BandConfig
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

enum class ChannelMode(val label: String) {
    LINKED("L+R 連動"),
    LEFT("左聲道 (L)"),
    RIGHT("右聲道 (R)")
}

data class DspUiState(
    val engineRunning: Boolean = false,
    val telemetry: EngineTelemetry = EngineTelemetry(),
    val channelMode: ChannelMode = ChannelMode.LINKED,
    val selectedBandIndex: Int = 0,
    val leftBands: List<BandConfig> = NativeDspBridge.createDefaultBands(),
    val rightBands: List<BandConfig> = NativeDspBridge.createDefaultBands(),
    val preampDb: Float = 0f,
    val masterBypass: Boolean = false,
    val limiterEnabled: Boolean = true,
    val testSignalMode: TestSignalMode = TestSignalMode.OFF,
    val streamUrl: String = StreamingPlayerManager.BUILTIN_STREAMS.first().url,
    val isStreamPlaying: Boolean = false,
    val streamStatus: String = "待命",
    val isCapturingExternal: Boolean = false,
    val youTubeSession: YouTubeSessionState = YouTubeSessionState(),
    val showEmbeddedYouTube: Boolean = false,
    val leftResponseDb: FloatArray = FloatArray(GRAPH_POINTS),
    val rightResponseDb: FloatArray = FloatArray(GRAPH_POINTS)
) {
    val activeBand: BandConfig
        get() = if (channelMode == ChannelMode.RIGHT) {
            rightBands[selectedBandIndex]
        } else {
            leftBands[selectedBandIndex]
        }

    companion object {
        const val GRAPH_POINTS = 160

        val GRAPH_FREQS_HZ: FloatArray = FloatArray(GRAPH_POINTS) { i ->
            // 對數座標：20 Hz -> 20,000 Hz
            val t = i.toDouble() / (GRAPH_POINTS - 1).toDouble()
            (20.0 * (20000.0 / 20.0).pow(t)).toFloat()
        }
    }
}

class DspViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(DspUiState())
    val uiState: StateFlow<DspUiState> = _uiState.asStateFlow()

    private val streamingManager = StreamingPlayerManager(application.applicationContext)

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

        // 15Hz 輕量輪詢引擎遙測 (延遲 ms、XRun、L/R Peak 電平)
        viewModelScope.launch {
            while (isActive) {
                val tel = NativeDspBridge.getTelemetry()
                _uiState.update {
                    it.copy(
                        telemetry = tel,
                        isCapturingExternal = PlaybackCaptureService.isCapturing.get()
                    )
                }
                delay(66L)
            }
        }
    }

    fun selectChannelMode(mode: ChannelMode) {
        _uiState.update { it.copy(channelMode = mode) }
    }

    fun selectBand(index: Int) {
        _uiState.update { it.copy(selectedBandIndex = index.coerceIn(0, 15)) }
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
        NativeDspBridge.setPreampDb(gainDb)
        _uiState.update { it.copy(preampDb = gainDb) }
        refreshFrequencyResponses()
    }

    fun toggleMasterBypass() {
        val next = !_uiState.value.masterBypass
        NativeDspBridge.setMasterBypass(next)
        _uiState.update { it.copy(masterBypass = next) }
        refreshFrequencyResponses()
    }

    fun toggleEmbeddedYouTube() {
        val next = !_uiState.value.showEmbeddedYouTube
        if (next) {
            streamingManager.stop()
            NativeDspBridge.setTestSignalMode(TestSignalMode.OFF)
        }
        _uiState.update {
            it.copy(
                showEmbeddedYouTube = next,
                testSignalMode = if (next) TestSignalMode.OFF else it.testSignalMode
            )
        }
    }

    fun toggleLimiter() {
        val next = !_uiState.value.limiterEnabled
        NativeDspBridge.setLimiterEnabled(next)
        _uiState.update { it.copy(limiterEnabled = next) }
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
            "Flat" -> {
                preamp = 0f
            }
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
                // 展示雙聲道獨立 16-Band IIR 空間駐波校正能力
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
        val lResp = NativeDspBridge.computeResponseDb(0, DspUiState.GRAPH_FREQS_HZ)
        val rResp = NativeDspBridge.computeResponseDb(1, DspUiState.GRAPH_FREQS_HZ)
        _uiState.update { it.copy(leftResponseDb = lResp, rightResponseDb = rResp) }
        syncSystemSessionDsp()
    }

    private fun syncSystemSessionDsp() {
        val s = _uiState.value
        SystemSessionDspManager.syncFromNativeDsp(
            preampDb = s.preampDb,
            bypass = s.masterBypass,
            limiterEnabled = s.limiterEnabled
        )
    }

    override fun onCleared() {
        streamingManager.release()
        NativeDspBridge.stopEngine()
        super.onCleared()
    }
}
