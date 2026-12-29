package com.dsp.oboeneon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.dsp.oboeneon.dsp.FilterType
import com.dsp.oboeneon.dsp.TestSignalMode
import com.dsp.oboeneon.streaming.StreamingPlayerManager
import com.dsp.oboeneon.youtube.YouTubeWebPlayer
import kotlin.math.exp
import kotlin.math.ln

private val BgObsidian = Color(0xFF141519)
private val SurfaceDock = Color(0xFF1B1D26)
private val BorderSubtle = Color(0xFF2B2E3B)
private val ProQGold = Color(0xFFF5B82E)
private val ProQCyan = Color(0xFF38BDF8)

/**
 * FabFilter Pro-Q 4 單頁式手機介面：
 * - 頂部多選項切換列：EQ | YouTube | DSP | 串流 + 即時延遲狀態
 * - EQ 主分頁 100% 單畫面呈現（無需捲動）：大型觸控頻響圖 + 16 頻段快選 + 6 種濾波器 + Pro-Q 旋鈕控制台
 * - YouTube 分頁於切換至 EQ 調音時在背景保持播放不中斷
 */
@Composable
fun DspStudioScreen(
    viewModel: DspViewModel,
    onRequestExternalCapture: () -> Unit,
    onStopExternalCapture: () -> Unit,
    onToggleYouTubeSystemDsp: (enable: Boolean, useGlobalMix: Boolean) -> Unit,
    onLaunchYouTubeApp: (packageName: String) -> Unit
) {
    val state by viewModel.uiState.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgObsidian)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. 頂部 Pro-Q 4 風格分頁列 (EQ / YouTube / DSP / 串流)
        TopTabHeader(
            state = state,
            onSelectTab = viewModel::selectTab
        )

        // 2. 主畫面容器：YouTube WebView 掛載於底層，切換至 EQ 調音時音樂不中斷
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
        ) {
            if (state.youtubeMounted) {
                YouTubeTabPage(
                    state = state,
                    onToggleSystemDsp = onToggleYouTubeSystemDsp,
                    onLaunchYouTubeApp = onLaunchYouTubeApp,
                    onJumpToEq = { viewModel.selectTab(TopTab.EQ) },
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(if (state.selectedTab == TopTab.YOUTUBE) 2f else 0f)
                )
            }

            if (state.selectedTab != TopTab.YOUTUBE) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(BgObsidian)
                        .zIndex(1f)
                ) {
                    when (state.selectedTab) {
                        TopTab.EQ -> ProQMainEqPage(state = state, viewModel = viewModel)
                        TopTab.DSP -> DspControlPage(
                            state = state,
                            viewModel = viewModel,
                            onRequestExternalCapture = onRequestExternalCapture,
                            onStopExternalCapture = onStopExternalCapture,
                            onToggleYouTubeSystemDsp = onToggleYouTubeSystemDsp,
                            onLaunchYouTubeApp = onLaunchYouTubeApp
                        )
                        TopTab.STREAM -> StreamingPage(state = state, viewModel = viewModel)
                        TopTab.YOUTUBE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun TopTabHeader(
    state: DspUiState,
    onSelectTab: (TopTab) -> Unit
) {
    val tel = state.telemetry
    val latColor = if (tel.latencyMillis in 0.1f..10.0f) Color(0xFF4ADE80) else ProQGold

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF191B22))
            .border(width = 0.5.dp, color = BorderSubtle)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Pro-Q4 風格品牌標誌
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Oboe",
                color = Color(0xFFCBD5E1),
                fontSize = 12.sp,
                fontWeight = FontWeight.Light,
                fontFamily = FontFamily.SansSerif
            )
            Text(
                text = "•Q16",
                color = ProQGold,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
        }

        // 頂部多選項切換頁籤
        Row(
            modifier = Modifier
                .weight(1f)
                .background(Color(0xFF111218), RoundedCornerShape(8.dp))
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            TopTab.entries.forEach { tab ->
                val selected = state.selectedTab == tab
                val accent = if (tab == TopTab.YOUTUBE) Color(0xFFEF4444) else ProQGold
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (selected) accent.copy(alpha = 0.22f) else Color.Transparent)
                        .border(
                            width = if (selected) 1.dp else 0.dp,
                            color = if (selected) accent.copy(alpha = 0.7f) else Color.Transparent,
                            shape = RoundedCornerShape(6.dp)
                        )
                        .clickable { onSelectTab(tab) }
                        .padding(vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tab.label,
                        color = if (selected) Color.White else Color(0xFF8C92A4),
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        // 即時延遲與 NEON 微型狀態膠囊
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "${String.format("%.1f", tel.latencyMillis)}ms",
                color = latColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = if (tel.isNeonActive) "NEON" else "CPU",
                color = if (tel.isNeonActive) ProQCyan else Color(0xFF94A3B8),
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/**
 * 單畫面 Pro-Q 4 主 EQ 介面（零捲動，一屏掌控 16 頻段與全部 6 種濾波器）
 */
@Composable
private fun ProQMainEqPage(
    state: DspUiState,
    viewModel: DspViewModel
) {
    val active = state.activeBand
    val activeColor = bandColorFor(active.index)

    val minLogF = ln(20.0)
    val maxLogF = ln(20000.0)
    val freqNorm = ((ln(active.frequencyHz.coerceIn(20f, 20000f).toDouble()) - minLogF) / (maxLogF - minLogF)).toFloat()

    val minLogQ = ln(0.1)
    val maxLogQ = ln(16.0)
    val qNorm = ((ln(active.q.coerceIn(0.1f, 16f).toDouble()) - minLogQ) / (maxLogQ - minLogQ)).toFloat()

    val gainNorm = ((active.gainDb.coerceIn(-18f, 18f) + 18f) / 36f)
    val preampNorm = ((state.preampDb.coerceIn(-18f, 12f) + 18f) / 30f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // 1. 大型 Pro-Q 4 觸控互動頻響圖 (佔畫面約 52%)
        FrequencyResponseGraph(
            leftResponseDb = state.leftResponseDb,
            rightResponseDb = state.rightResponseDb,
            activeBandResponseDb = state.activeBandResponseDb,
            spectrumDb = state.spectrumDb,
            bands = state.activeBands,
            activeBand = active,
            channelMode = state.channelMode,
            leftPeak = state.telemetry.leftPeak,
            rightPeak = state.telemetry.rightPeak,
            sampleRate = state.telemetry.sampleRate,
            onSelectBand = viewModel::selectBand,
            onDragActiveBand = { hz, gain ->
                viewModel.updateActiveBand { b ->
                    b.copy(
                        frequencyHz = hz,
                        gainDb = if (b.type.usesGain) gain else b.gainDb
                    )
                }
            },
            onResetActiveBandGain = {
                viewModel.updateActiveBand { it.copy(gainDb = 0f) }
            },
            modifier = Modifier.weight(1.15f)
        )

        // 2. 16-Band 超精簡發光圓點選擇條 (單排橫向，一指快速切換)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceDock, RoundedCornerShape(8.dp))
                .border(0.5.dp, BorderSubtle, RoundedCornerShape(8.dp))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            state.activeBands.forEach { b ->
                val isSel = b.index == state.selectedBandIndex
                val c = bandColorFor(b.index)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp)
                        .padding(horizontal = 1.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (isSel) c.copy(alpha = 0.28f) else Color.Transparent)
                        .border(
                            width = if (isSel) 1.dp else 0.dp,
                            color = if (isSel) c else Color.Transparent,
                            shape = RoundedCornerShape(5.dp)
                        )
                        .clickable { viewModel.selectBand(b.index) },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${b.index + 1}",
                            color = if (isSel) Color.White else if (b.enabled) Color(0xFF94A3B8) else Color(0xFF475569),
                            fontSize = 9.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                            fontFamily = FontFamily.Monospace
                        )
                        Box(
                            modifier = Modifier
                                .size(3.5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (!b.enabled) Color(0xFF334155)
                                    else if (kotlin.math.abs(b.gainDb) > 0.2f || !b.type.usesGain) c
                                    else c.copy(alpha = 0.35f)
                                )
                        )
                    }
                }
            }
        }

        // 3. 6 種濾波器類型選擇列 (Peak / Lo-Shf / Hi-Shf / LPF / HPF / Notch)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilterType.entries.forEach { type ->
                val sel = active.type == type
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (sel) activeColor.copy(alpha = 0.24f) else SurfaceDock)
                        .border(
                            1.dp,
                            if (sel) activeColor else BorderSubtle,
                            RoundedCornerShape(6.dp)
                        )
                        .clickable { viewModel.updateActiveBand { it.copy(type = type) } }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = type.shortLabel,
                        color = if (sel) Color.White else Color(0xFF94A3B8),
                        fontSize = 10.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        // 4. Pro-Q 4 經典弧形浮動旋鈕控制台 (FREQ / 中央大 GAIN / Q / PREAMP + 底部快捷列)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    brush = Brush.verticalGradient(listOf(Color(0xFF212430), Color(0xFF161820))),
                    shape = RoundedCornerShape(14.dp)
                )
                .border(1.dp, Color(0xFF323646), RoundedCornerShape(14.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 控制台頂列：< B1/16 > + 單頻段開關 + Stereo/L/R + A/B 比較
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MiniPillButton("◀") { viewModel.stepBand(-1) }
                    Text(
                        text = "Band ${active.index + 1}/16",
                        color = activeColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    MiniPillButton("▶") { viewModel.stepBand(1) }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MiniPillButton(
                        text = if (active.enabled) "ON" else "OFF",
                        active = active.enabled,
                        activeColor = Color(0xFF4ADE80)
                    ) {
                        viewModel.updateActiveBand { it.copy(enabled = !it.enabled) }
                    }
                    MiniPillButton(
                        text = state.channelMode.shortLabel,
                        active = state.channelMode != ChannelMode.LINKED,
                        activeColor = if (state.channelMode == ChannelMode.RIGHT) ProQCyan else ProQGold
                    ) {
                        viewModel.cycleChannelMode()
                    }
                    MiniPillButton(
                        text = "A/B:${state.activeAbSlot}",
                        active = state.activeAbSlot == "B",
                        activeColor = ProQGold
                    ) {
                        viewModel.toggleAbSlot()
                    }
                }
            }

            // 核心 4 旋鈕列：FREQ | 大 GAIN | Q | PREAMP
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProQKnob(
                    label = "FREQ",
                    valueText = formatFreqCompact(active.frequencyHz),
                    normalizedValue = freqNorm,
                    accentColor = activeColor,
                    knobSize = 62.dp,
                    onValueChange = { pos ->
                        val hz = exp(minLogF + pos * (maxLogF - minLogF)).toFloat()
                        viewModel.updateActiveBand { it.copy(frequencyHz = hz) }
                    },
                    onDoubleTapReset = {
                        val defHz = com.dsp.oboeneon.dsp.NativeDspBridge.DEFAULT_FREQS[active.index]
                        viewModel.updateActiveBand { it.copy(frequencyHz = defHz) }
                    }
                )

                ProQKnob(
                    label = "GAIN",
                    valueText = if (active.type.usesGain) String.format("%+.1fdB", active.gainDb) else "--",
                    normalizedValue = gainNorm,
                    accentColor = ProQGold,
                    knobSize = 78.dp,
                    centerZero = true,
                    enabled = active.type.usesGain,
                    onValueChange = { pos ->
                        val g = (pos * 36f) - 18f
                        viewModel.updateActiveBand { it.copy(gainDb = g) }
                    },
                    onDoubleTapReset = {
                        viewModel.updateActiveBand { it.copy(gainDb = 0f) }
                    }
                )

                ProQKnob(
                    label = "Q",
                    valueText = String.format("%.2f", active.q),
                    normalizedValue = qNorm,
                    accentColor = ProQCyan,
                    knobSize = 62.dp,
                    onValueChange = { pos ->
                        val qVal = exp(minLogQ + pos * (maxLogQ - minLogQ)).toFloat()
                        viewModel.updateActiveBand { it.copy(q = qVal) }
                    },
                    onDoubleTapReset = {
                        viewModel.updateActiveBand { it.copy(q = 1.414f) }
                    }
                )

                ProQKnob(
                    label = "OUT",
                    valueText = String.format("%+.1fdB", state.preampDb),
                    normalizedValue = preampNorm,
                    accentColor = Color(0xFF4ADE80),
                    knobSize = 54.dp,
                    centerZero = false,
                    onValueChange = { pos ->
                        viewModel.setPreampDb((pos * 30f) - 18f)
                    },
                    onDoubleTapReset = {
                        viewModel.setPreampDb(0f)
                    }
                )
            }

            // 底部超精簡 Pro-Q 狀態列：Bypass / Limiter / 預設快速切換
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MiniPillButton(
                        text = if (state.masterBypass) "BYPASS" else "ACTIVE",
                        active = !state.masterBypass,
                        activeColor = if (state.masterBypass) Color(0xFFEF4444) else Color(0xFF4ADE80)
                    ) { viewModel.toggleMasterBypass() }

                    MiniPillButton(
                        text = if (state.limiterEnabled) "LIMIT ON" else "LIMIT OFF",
                        active = state.limiterEnabled,
                        activeColor = ProQGold
                    ) { viewModel.toggleLimiter() }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MiniPillButton("Flat") { viewModel.applyPreset("Flat") }
                    MiniPillButton("Harman") { viewModel.applyPreset("Harman") }
                    MiniPillButton("L/R") { viewModel.applyPreset("LR_Room") }
                }
            }
        }
    }
}

/**
 * YouTube 專屬分頁（可切換官方背景 DSP 或直接內建播放，切回 EQ 時音樂持續不中斷）
 */
@Composable
private fun YouTubeTabPage(
    state: DspUiState,
    onToggleSystemDsp: (enable: Boolean, useGlobalMix: Boolean) -> Unit,
    onLaunchYouTubeApp: (packageName: String) -> Unit,
    onJumpToEq: () -> Unit,
    modifier: Modifier = Modifier
) {
    val yt = state.youTubeSession
    Column(
        modifier = modifier
            .background(BgObsidian)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceDock, RoundedCornerShape(8.dp))
                .border(0.5.dp, BorderSubtle, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                MiniPillButton(
                    text = if (yt.enabled) "官方YT DSP:開" else "官方YT DSP:關",
                    active = yt.enabled,
                    activeColor = Color(0xFF4ADE80)
                ) { onToggleSystemDsp(!yt.enabled, yt.useGlobalMix) }

                MiniPillButton("開官方YT") {
                    if (!yt.enabled) onToggleSystemDsp(true, true)
                    onLaunchYouTubeApp("com.google.android.youtube")
                }
                MiniPillButton("YT Music") {
                    if (!yt.enabled) onToggleSystemDsp(true, true)
                    onLaunchYouTubeApp("com.google.android.apps.youtube.music")
                }
            }

            MiniPillButton(
                text = "回 EQ 調音",
                active = true,
                activeColor = ProQGold,
                onClick = onJumpToEq
            )
        }

        // 全高度內建 YouTube 播放器（支援登入與即時 16-Band IIR 同步）
        YouTubeWebPlayer(
            leftBands = state.leftBands,
            rightBands = state.rightBands,
            preampDb = state.preampDb,
            masterBypass = state.masterBypass,
            limiterEnabled = state.limiterEnabled,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * DSP 引擎、系統 Session、外部擷取與測試訊號分頁（單頁免捲動）
 */
@Composable
private fun DspControlPage(
    state: DspUiState,
    viewModel: DspViewModel,
    onRequestExternalCapture: () -> Unit,
    onStopExternalCapture: () -> Unit,
    onToggleYouTubeSystemDsp: (enable: Boolean, useGlobalMix: Boolean) -> Unit,
    onLaunchYouTubeApp: (packageName: String) -> Unit
) {
    val tel = state.telemetry
    val yt = state.youTubeSession

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Google Oboe + ARM NEON 引擎狀態
        StudioCard("Google Oboe + ARM NEON 引擎遙測") {
            val apiName = if (tel.isAAudio) {
                if (tel.isExclusive) "AAudio Exclusive" else "AAudio Shared"
            } else "OpenSL ES"
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("$apiName · ${tel.sampleRate / 1000.0}kHz", color = Color(0xFFE2E8F0), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text(
                    text = if (tel.isNeonActive) "ARM NEON SIMD ON" else "SCALAR",
                    color = if (tel.isNeonActive) ProQCyan else ProQGold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("即時延遲: ${String.format("%.2f", tel.latencyMillis)} ms", color = Color(0xFF4ADE80), fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                Text("Burst: ${tel.framesPerBurst} · Buf: ${tel.bufferSizeFrames} · XRun: ${tel.xRunCount}", color = Color(0xFF94A3B8), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }

        // 2. 官方 YouTube / YT Music 系統級背景 DSP
        StudioCard("官方 YouTube / 串流 App 背景 DSP (免 Root)") {
            Text(yt.statusMessage, color = Color(0xFFCBD5E1), fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { onToggleYouTubeSystemDsp(!yt.enabled, yt.useGlobalMix) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (yt.enabled) Color(0xFFDC2626) else Color(0xFFEF4444)
                    )
                ) {
                    Text(if (yt.enabled) "停用系統 DSP" else "啟用系統 DSP", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { onLaunchYouTubeApp("com.google.android.youtube") }) {
                    Text("YouTube", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { onLaunchYouTubeApp("com.google.android.apps.youtube.music") }) {
                    Text("YT Music", fontSize = 12.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MiniPillButton("全域混音(推薦)", yt.useGlobalMix, ProQGold) { onToggleYouTubeSystemDsp(yt.enabled, true) }
                MiniPillButton("僅追蹤 Session", !yt.useGlobalMix, ProQCyan) { onToggleYouTubeSystemDsp(yt.enabled, false) }
                MiniPillButton(
                    text = if (state.isCapturingExternal) "停止擷取" else "PlaybackCapture 擷取",
                    active = state.isCapturingExternal,
                    activeColor = Color(0xFFEF4444)
                ) {
                    if (state.isCapturingExternal) onStopExternalCapture() else onRequestExternalCapture()
                }
            }
        }

        // 3. 專業預設曲線 & A/B 比對
        StudioCard("預設曲線與 A/B 比較 (目前: Slot ${state.activeAbSlot})") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MiniPillButton("Flat 重置") { viewModel.applyPreset("Flat") }
                MiniPillButton("Harman 目標") { viewModel.applyPreset("Harman") }
                MiniPillButton("HPF/LPF/Notch") { viewModel.applyPreset("StudioHPF") }
                MiniPillButton("L/R 獨立駐波") { viewModel.applyPreset("LR_Room") }
            }
        }

        // 4. 內建測試訊號產生器（免網路即時驗收 6 種 IIR 濾波器）
        StudioCard("內建測試訊號 (直接經由 Oboe NEON 輸出)") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TestSignalMode.entries.forEach { mode ->
                    MiniPillButton(
                        text = mode.label,
                        active = state.testSignalMode == mode,
                        activeColor = ProQGold
                    ) { viewModel.setTestSignalMode(mode) }
                }
            }
        }
    }
}

/**
 * 直連無損串流分頁 (ExoPlayer HLS / DASH / FLAC / Icecast -> Oboe NEON)
 */
@Composable
private fun StreamingPage(
    state: DspUiState,
    viewModel: DspViewModel
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        StudioCard("Hi-Res 串流播放器 (${state.streamStatus})") {
            OutlinedTextField(
                value = state.streamUrl,
                onValueChange = viewModel::updateStreamUrl,
                singleLine = true,
                label = { Text("HLS / DASH / FLAC / Icecast URL", fontSize = 11.sp) },
                modifier = Modifier.fillMaxWidth(),
                textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 12.sp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.playStreamUrl(state.streamUrl) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = ProQGold, contentColor = Color.Black)
                ) {
                    Text("連線播放 (Oboe NEON)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                OutlinedButton(onClick = viewModel::toggleStreamPlayPause) {
                    Text(if (state.isStreamPlaying) "暫停" else "播放", fontSize = 12.sp)
                }
            }
        }

        StudioCard("內建高音質串流測試電台") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StreamingPlayerManager.BUILTIN_STREAMS.forEach { preset ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF13151C))
                            .border(0.5.dp, BorderSubtle, RoundedCornerShape(8.dp))
                            .clickable { viewModel.playStreamUrl(preset.url) }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(preset.title, color = Color(0xFFF8FAFC), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(preset.subtitle, color = Color(0xFF94A3B8), fontSize = 10.sp)
                        }
                        Text("▶ 播放", color = ProQGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SurfaceDock, RoundedCornerShape(10.dp))
            .border(0.5.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, color = ProQGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun MiniPillButton(
    text: String,
    active: Boolean = false,
    activeColor: Color = ProQGold,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) activeColor.copy(alpha = 0.22f) else Color(0xFF121318))
            .border(
                1.dp,
                if (active) activeColor.copy(alpha = 0.8f) else BorderSubtle,
                RoundedCornerShape(6.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (active) Color.White else Color(0xFF94A3B8),
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }
}

private fun formatFreqCompact(hz: Float): String =
    if (hz >= 1000f) String.format("%.2fk", hz / 1000f) else String.format("%.0fHz", hz)
