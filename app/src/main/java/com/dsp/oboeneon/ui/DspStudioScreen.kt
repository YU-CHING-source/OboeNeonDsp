package com.dsp.oboeneon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsp.oboeneon.dsp.FilterType
import com.dsp.oboeneon.dsp.TestSignalMode
import com.dsp.oboeneon.streaming.StreamingPlayerManager
import com.dsp.oboeneon.youtube.YouTubeWebPlayer
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10

@Composable
fun DspStudioScreen(
    viewModel: DspViewModel,
    onRequestExternalCapture: () -> Unit,
    onStopExternalCapture: () -> Unit,
    onToggleYouTubeSystemDsp: (enable: Boolean, useGlobalMix: Boolean) -> Unit,
    onLaunchYouTubeApp: (packageName: String) -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F172A))
            .verticalScroll(scrollState)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 標題與 Oboe / ARM NEON 超低延遲遙測列
        TelemetryHeader(state)

        // 2. 即時 16-Band 對數頻響圖
        FrequencyResponseGraph(
            leftResponseDb = state.leftResponseDb,
            rightResponseDb = state.rightResponseDb,
            activeBand = state.activeBand,
            channelMode = state.channelMode
        )

        // 2.5 YouTube / YouTube Music 專屬音效連線面板（支援官方 App 背景 DSP 與內建播放器）
        YouTubeIntegrationPanel(
            state = state,
            onToggleSystemDsp = onToggleYouTubeSystemDsp,
            onLaunchYouTubeApp = onLaunchYouTubeApp,
            onToggleEmbeddedYouTube = viewModel::toggleEmbeddedYouTube
        )

        if (state.showEmbeddedYouTube) {
            YouTubeWebPlayer(
                leftBands = state.leftBands,
                rightBands = state.rightBands,
                preampDb = state.preampDb,
                masterBypass = state.masterBypass,
                limiterEnabled = state.limiterEnabled
            )
        }

        // 3. 串流輸入源 & 測試訊號面板
        StreamingSourcePanel(
            state = state,
            onUrlChange = viewModel::updateStreamUrl,
            onPlayUrl = viewModel::playStreamUrl,
            onTogglePlayPause = viewModel::toggleStreamPlayPause,
            onTestSignalChange = viewModel::setTestSignalMode,
            onStartCapture = onRequestExternalCapture,
            onStopCapture = onStopExternalCapture
        )

        // 4. 聲道模式、Preamp、Limiter、Bypass 與預設組
        GlobalControlPanel(
            state = state,
            onChannelMode = viewModel::selectChannelMode,
            onPreampChange = viewModel::setPreampDb,
            onToggleBypass = viewModel::toggleMasterBypass,
            onToggleLimiter = viewModel::toggleLimiter,
            onApplyPreset = viewModel::applyPreset
        )

        // 5. 16-Band 頻段選擇條
        val bands = if (state.channelMode == ChannelMode.RIGHT) state.rightBands else state.leftBands
        Text(
            text = "16-Band IIR (${state.channelMode.label})",
            color = Color(0xFFE2E8F0),
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(bands) { band ->
                val selected = band.index == state.selectedBandIndex
                FilterChip(
                    selected = selected,
                    onClick = { viewModel.selectBand(band.index) },
                    label = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("B${band.index + 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(formatFreqShort(band.frequencyHz), fontSize = 10.sp)
                            Text(band.type.shortLabel, fontSize = 9.sp, color = Color(0xFF94A3B8))
                        }
                    }
                )
            }
        }

        // 6. 選中 Band 詳細濾波器參數編輯卡 (6 種 IIR 濾波器)
        BandEditorCard(
            band = state.activeBand,
            onUpdate = viewModel::updateActiveBand
        )

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun TelemetryHeader(state: DspUiState) {
    val tel = state.telemetry
    val latencyColor = if (tel.latencyMillis in 0.1f..10.0f) Color(0xFF10B981) else Color(0xFFF59E0B)
    val apiLabel = if (tel.isAAudio) {
        if (tel.isExclusive) "AAudio Excl" else "AAudio Shared"
    } else "OpenSL ES"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1E293B), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "OBOE NEON 16-BAND DSP",
                color = Color(0xFFF8FAFC),
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = if (tel.isNeonActive) "ARM NEON SIMD ON" else "SCALAR FALLBACK",
                color = if (tel.isNeonActive) Color(0xFF38BDF8) else Color(0xFFF59E0B),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("$apiLabel | ${tel.sampleRate / 1000.0}kHz", color = Color(0xFFCBD5E1), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text("延遲: ${String.format("%.1f", tel.latencyMillis)} ms", color = latencyColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text("Burst:${tel.framesPerBurst} XRun:${tel.xRunCount}", color = Color(0xFF94A3B8), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }

        // L / R 即時電平表
        PeakMeterBar("L", tel.leftPeak, Color(0xFF38BDF8))
        PeakMeterBar("R", tel.rightPeak, Color(0xFFF59E0B))
    }
}

@Composable
private fun PeakMeterBar(label: String, peakLinear: Float, color: Color) {
    val db = if (peakLinear > 1e-5f) (20f * log10(peakLinear)).coerceIn(-60f, 0f) else -60f
    val progress = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.weight(1f).height(6.dp),
            color = if (db > -1.5f) Color(0xFFEF4444) else color,
            trackColor = Color(0xFF0F172A)
        )
        Text("${String.format("%5.1f", db)} dB", color = Color(0xFF94A3B8), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun YouTubeIntegrationPanel(
    state: DspUiState,
    onToggleSystemDsp: (enable: Boolean, useGlobalMix: Boolean) -> Unit,
    onLaunchYouTubeApp: (packageName: String) -> Unit,
    onToggleEmbeddedYouTube: () -> Unit
) {
    val yt = state.youTubeSession
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1E293B), RoundedCornerShape(12.dp))
            .border(
                1.dp,
                if (yt.enabled || state.showEmbeddedYouTube) Color(0xFFEF4444) else Color(0xFF334155),
                RoundedCornerShape(12.dp)
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "YouTube / YT Music 音效連線",
                color = Color(0xFFF8FAFC),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            Text(
                text = if (yt.enabled) "已連線" else "待命",
                color = if (yt.enabled) Color(0xFF10B981) else Color(0xFF94A3B8),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Text(
            text = "${yt.statusMessage} (${yt.activeAppName})",
            color = Color(0xFFCBD5E1),
            fontSize = 11.sp
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onToggleSystemDsp(!yt.enabled, yt.useGlobalMix) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (yt.enabled) Color(0xFFDC2626) else Color(0xFFEF4444)
                )
            ) {
                Text(
                    if (yt.enabled) "關閉官方 YouTube DSP" else "啟用官方 YouTube DSP",
                    fontSize = 12.sp
                )
            }

            OutlinedButton(onClick = onToggleEmbeddedYouTube) {
                Text(
                    if (state.showEmbeddedYouTube) "收合內建 YT" else "內建 YT 播放器",
                    fontSize = 12.sp
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = yt.useGlobalMix,
                onClick = { onToggleSystemDsp(yt.enabled, true) },
                label = { Text("全域混音(推薦)", fontSize = 11.sp) }
            )
            FilterChip(
                selected = !yt.useGlobalMix,
                onClick = { onToggleSystemDsp(yt.enabled, false) },
                label = { Text("僅追蹤 Session", fontSize = 11.sp) }
            )
            AssistChip(
                onClick = {
                    if (!yt.enabled) onToggleSystemDsp(true, true)
                    onLaunchYouTubeApp("com.google.android.youtube")
                },
                label = { Text("開啟 YouTube", fontSize = 11.sp) }
            )
            AssistChip(
                onClick = {
                    if (!yt.enabled) onToggleSystemDsp(true, true)
                    onLaunchYouTubeApp("com.google.android.apps.youtube.music")
                },
                label = { Text("YT Music", fontSize = 11.sp) }
            )
        }
    }
}

@Composable
private fun StreamingSourcePanel(
    state: DspUiState,
    onUrlChange: (String) -> Unit,
    onPlayUrl: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onTestSignalChange: (TestSignalMode) -> Unit,
    onStartCapture: () -> Unit,
    onStopCapture: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1E293B), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("串流來源 / 外部 App 擷取 (${state.streamStatus})", color = Color(0xFFE2E8F0), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)

        OutlinedTextField(
            value = state.streamUrl,
            onValueChange = onUrlChange,
            singleLine = true,
            label = { Text("HLS / DASH / FLAC / Icecast URL", fontSize = 11.sp) },
            modifier = Modifier.fillMaxWidth(),
            textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 12.sp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onPlayUrl(state.streamUrl) }, modifier = Modifier.weight(1f)) {
                Text("連線串流", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onTogglePlayPause) {
                Text(if (state.isStreamPlaying) "暫停" else "播放", fontSize = 12.sp)
            }
            Button(
                onClick = { if (state.isCapturingExternal) onStopCapture() else onStartCapture() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.isCapturingExternal) Color(0xFFDC2626) else Color(0xFF0284C7)
                )
            ) {
                Text(if (state.isCapturingExternal) "停止擷取" else "擷取外部App", fontSize = 12.sp)
            }
        }

        // 快速串流電台預設
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(StreamingPlayerManager.BUILTIN_STREAMS) { preset ->
                AssistChip(
                    onClick = { onPlayUrl(preset.url) },
                    label = { Text(preset.title, fontSize = 11.sp) }
                )
            }
        }

        // 內建測試訊號（免網路即時試聽 6 種濾波器）
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(TestSignalMode.entries) { mode ->
                FilterChip(
                    selected = state.testSignalMode == mode,
                    onClick = { onTestSignalChange(mode) },
                    label = { Text(mode.label, fontSize = 11.sp) }
                )
            }
        }
    }
}

@Composable
private fun GlobalControlPanel(
    state: DspUiState,
    onChannelMode: (ChannelMode) -> Unit,
    onPreampChange: (Float) -> Unit,
    onToggleBypass: () -> Unit,
    onToggleLimiter: () -> Unit,
    onApplyPreset: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1E293B), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ChannelMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.channelMode == mode,
                    onClick = { onChannelMode(mode) },
                    label = { Text(mode.label, fontSize = 11.sp) }
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !state.masterBypass,
                onClick = onToggleBypass,
                label = { Text(if (state.masterBypass) "DSP 已旁通" else "DSP 啟用中", fontSize = 11.sp) }
            )
            FilterChip(
                selected = state.limiterEnabled,
                onClick = onToggleLimiter,
                label = { Text("NEON 軟限幅", fontSize = 11.sp) }
            )
        }

        Text(
            "Preamp 前級增益: ${String.format("%+.1f", state.preampDb)} dB",
            color = Color(0xFFCBD5E1),
            fontSize = 12.sp
        )
        Slider(
            value = state.preampDb,
            onValueChange = onPreampChange,
            valueRange = -18f..12f
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val presets = listOf(
                "Flat" to "Flat 重置",
                "Harman" to "Harman 目標曲線",
                "StudioHPF" to "HPF/LPF/Notch 示範",
                "LR_Room" to "L/R 獨立駐波校正"
            )
            items(presets) { (id, title) ->
                AssistChip(
                    onClick = { onApplyPreset(id) },
                    label = { Text(title, fontSize = 11.sp) }
                )
            }
        }
    }
}

@Composable
private fun BandEditorCard(
    band: com.dsp.oboeneon.dsp.BandConfig,
    onUpdate: ((com.dsp.oboeneon.dsp.BandConfig) -> com.dsp.oboeneon.dsp.BandConfig) -> Unit
) {
    // 使用對數刻度滑桿控制頻率 (20Hz ~ 20kHz) 與 Q 值 (0.1 ~ 16.0)，操作手感與專業 DAW 一致
    val minLogF = ln(20.0)
    val maxLogF = ln(20000.0)
    val freqSliderPos = ((ln(band.frequencyHz.coerceIn(20f, 20000f).toDouble()) - minLogF) / (maxLogF - minLogF)).toFloat()

    val minLogQ = ln(0.1)
    val maxLogQ = ln(16.0)
    val qSliderPos = ((ln(band.q.coerceIn(0.1f, 16f).toDouble()) - minLogQ) / (maxLogQ - minLogQ)).toFloat()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1E293B), RoundedCornerShape(12.dp))
            .border(1.dp, Color(0xFF334155), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Band ${band.index + 1} 參數設定",
                color = Color(0xFFF8FAFC),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (band.enabled) "啟用" else "旁通", color = Color(0xFF94A3B8), fontSize = 12.sp)
                Spacer(modifier = Modifier.width(6.dp))
                Switch(
                    checked = band.enabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(enabled = checked) } }
                )
            }
        }

        // 6 種 IIR 濾波器類型切換：Peaking, Lo-shelf, Hi-shelf, LPF, HPF, Notch
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(FilterType.entries) { type ->
                FilterChip(
                    selected = band.type == type,
                    onClick = { onUpdate { it.copy(type = type) } },
                    label = { Text(type.shortLabel, fontSize = 12.sp) }
                )
            }
        }

        Text("中心頻率: ${formatFreqDetailed(band.frequencyHz)}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
        Slider(
            value = freqSliderPos,
            onValueChange = { pos ->
                val hz = exp(minLogF + pos * (maxLogF - minLogF)).toFloat()
                onUpdate { it.copy(frequencyHz = hz) }
            }
        )

        Text("品質因子 Q: ${String.format("%.2f", band.q)}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
        Slider(
            value = qSliderPos,
            onValueChange = { pos ->
                val qVal = exp(minLogQ + pos * (maxLogQ - minLogQ)).toFloat()
                onUpdate { it.copy(q = qVal) }
            }
        )

        val gainLabel = if (band.type.usesGain) {
            "增益 Gain: ${String.format("%+.1f", band.gainDb)} dB"
        } else {
            "增益 Gain: 不適用於 ${band.type.shortLabel}"
        }
        Text(gainLabel, color = if (band.type.usesGain) Color(0xFFCBD5E1) else Color(0xFF64748B), fontSize = 12.sp)
        Slider(
            value = band.gainDb,
            enabled = band.type.usesGain,
            onValueChange = { g -> onUpdate { it.copy(gainDb = g) } },
            valueRange = -18f..18f
        )
    }
}

private fun formatFreqShort(hz: Float): String =
    if (hz >= 1000f) String.format("%.1fk", hz / 1000f) else "${hz.toInt()}"

private fun formatFreqDetailed(hz: Float): String =
    if (hz >= 1000f) String.format("%.2f kHz", hz / 1000f) else String.format("%.1f Hz", hz)
