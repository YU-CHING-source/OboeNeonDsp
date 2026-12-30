package com.dsp.oboeneon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import com.dsp.oboeneon.dsp.NativeDspBridge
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
 * FabFilter Pro-Q 4 橫式寬螢幕單頁介面（sensorLandscape）：
 * - 頂部超薄 34dp 導覽列：Oboe•Q16 | [EQ | YouTube | DSP | 串流] | 即時延遲 + Bypass + Limiter
 * - EQ 主頁：上半部全寬大型互動頻響圖 + 下半部三欄式 Pro-Q 橫向控制台（濾波器 | 4 旋鈕 | 16 頻段矩陣），
 *   100% 單畫面呈現、完全無需捲動！
 * - YouTube / DSP / 串流頁皆為寬螢幕最佳化排版，且從 YouTube 切回 EQ 時音樂持續播放不中斷。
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
            .displayCutoutPadding()
            .navigationBarsPadding()
    ) {
        // 1. 頂部超薄寬螢幕多選項列
        LandscapeTopBar(
            state = state,
            onSelectTab = viewModel::selectTab,
            onToggleBypass = viewModel::toggleMasterBypass,
            onToggleLimiter = viewModel::toggleLimiter
        )

        // 2. 主畫面容器：YouTube WebView 保持於底層存活，切換至 EQ 調音時音樂不中斷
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
                        TopTab.EQ -> ProQLandscapeEqPage(state = state, viewModel = viewModel)
                        TopTab.COMP -> ProCLandscapeCompPage(state = state, viewModel = viewModel)
                        TopTab.DSP -> DspLandscapePage(
                            state = state,
                            viewModel = viewModel,
                            onRequestExternalCapture = onRequestExternalCapture,
                            onStopExternalCapture = onStopExternalCapture,
                            onToggleYouTubeSystemDsp = onToggleYouTubeSystemDsp,
                            onLaunchYouTubeApp = onLaunchYouTubeApp
                        )
                        TopTab.STREAM -> StreamingLandscapePage(state = state, viewModel = viewModel)
                        TopTab.YOUTUBE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun LandscapeTopBar(
    state: DspUiState,
    onSelectTab: (TopTab) -> Unit,
    onToggleBypass: () -> Unit,
    onToggleLimiter: () -> Unit
) {
    val tel = state.telemetry
    val latColor = if (tel.latencyMillis in 0.1f..10.0f) Color(0xFF4ADE80) else ProQGold

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF191B22))
            .border(width = 0.5.dp, color = BorderSubtle)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 品牌
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Oboe", color = Color(0xFFCBD5E1), fontSize = 12.sp, fontWeight = FontWeight.Light)
            Text("•Q16", color = ProQGold, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
        }

        // 中央 5 個頂部頁籤 (EQ / Comp / YouTube / DSP / 串流)
        Row(
            modifier = Modifier
                .widthIn(min = 270.dp, max = 420.dp)
                .weight(1f)
                .background(Color(0xFF111218), RoundedCornerShape(7.dp))
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            TopTab.entries.forEach { tab ->
                val selected = state.selectedTab == tab
                val accent = when (tab) {
                    TopTab.YOUTUBE -> Color(0xFFEF4444)
                    TopTab.COMP -> Color(0xFFF97316)
                    else -> ProQGold
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (selected) accent.copy(alpha = 0.24f) else Color.Transparent)
                        .border(
                            width = if (selected) 1.dp else 0.dp,
                            color = if (selected) accent.copy(alpha = 0.75f) else Color.Transparent,
                            shape = RoundedCornerShape(5.dp)
                        )
                        .clickable { onSelectTab(tab) }
                        .padding(vertical = 4.dp),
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

        // 右側即時遙測與快捷鍵
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${tel.sampleRate / 1000.0}k · ${String.format("%.1f", tel.latencyMillis)}ms",
                color = latColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = if (tel.isNeonActive) "NEON" else "CPU",
                color = if (tel.isNeonActive) ProQCyan else Color(0xFF94A3B8),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            MiniPillButton(
                text = if (state.masterBypass) "BYPASS" else "ACTIVE",
                active = !state.masterBypass,
                activeColor = if (state.masterBypass) Color(0xFFEF4444) else Color(0xFF4ADE80),
                onClick = onToggleBypass
            )
            MiniPillButton(
                text = if (state.limiterEnabled) "LIM" else "LIM OFF",
                active = state.limiterEnabled,
                activeColor = ProQGold,
                onClick = onToggleLimiter
            )
        }
    }
}

/**
 * 橫式寬螢幕 FabFilter Pro-Q 4 主畫面（單畫面完整呈現，零捲動）
 * - 上半部 (weight 1f)：全寬互動式頻響圖 + 即時 FFT 頻譜 + 垂直電平表
 * - 下半部 (112dp)：左（頻段步進 + 6 種濾波器）｜ 中（FREQ / 大 GAIN / Q / OUT 旋鈕）｜ 右（2x8 16 頻段矩陣 + 預設）
 */
@Composable
private fun ProQLandscapeEqPage(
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
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // 上半部：全寬 Pro-Q 4 觸控頻響圖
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
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        // 下半部：Pro-Q 4 橫向三欄控制台
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(114.dp)
                .background(
                    brush = Brush.verticalGradient(listOf(Color(0xFF212430), Color(0xFF161820))),
                    shape = RoundedCornerShape(12.dp)
                )
                .border(1.dp, Color(0xFF323646), RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左欄 (28%)：頻段切換、單段開關、聲道/AB + 2x3 濾波器類型矩陣
            Column(
                modifier = Modifier
                    .weight(0.28f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MiniPillButton("◀") { viewModel.stepBand(-1) }
                        Text(
                            text = "B${active.index + 1}",
                            color = activeColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                        MiniPillButton("▶") { viewModel.stepBand(1) }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        MiniPillButton(
                            text = if (active.enabled) "ON" else "OFF",
                            active = active.enabled,
                            activeColor = Color(0xFF4ADE80)
                        ) { viewModel.updateActiveBand { it.copy(enabled = !it.enabled) } }

                        MiniPillButton(
                            text = state.channelMode.shortLabel,
                            active = state.channelMode != ChannelMode.LINKED,
                            activeColor = if (state.channelMode == ChannelMode.RIGHT) ProQCyan else ProQGold
                        ) { viewModel.cycleChannelMode() }

                        MiniPillButton(
                            text = state.activeAbSlot,
                            active = state.activeAbSlot == "B",
                            activeColor = ProQGold
                        ) { viewModel.toggleAbSlot() }
                    }
                }

                // 6 種 IIR 濾波器 (2 列 x 3 欄)
                val types = FilterType.entries
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (row in 0..1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            for (col in 0..2) {
                                val type = types[row * 3 + col]
                                val sel = active.type == type
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(if (sel) activeColor.copy(alpha = 0.28f) else Color(0xFF121318))
                                        .border(
                                            1.dp,
                                            if (sel) activeColor else BorderSubtle,
                                            RoundedCornerShape(5.dp)
                                        )
                                        .clickable { viewModel.updateActiveBand { it.copy(type = type) } }
                                        .padding(vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = type.shortLabel,
                                        color = if (sel) Color.White else Color(0xFF94A3B8),
                                        fontSize = 9.5.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 中欄 (44%)：Pro-Q 4 核心金屬旋鈕群 (FREQ / 中央大 GAIN / Q / OUT)
            Row(
                modifier = Modifier
                    .weight(0.44f)
                    .fillMaxHeight()
                    .background(Color(0x55121318), RoundedCornerShape(10.dp))
                    .border(0.5.dp, Color(0xFF282C3A), RoundedCornerShape(10.dp))
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProQKnob(
                    label = "FREQ",
                    valueText = formatFreqCompact(active.frequencyHz),
                    normalizedValue = freqNorm,
                    accentColor = activeColor,
                    knobSize = 54.dp,
                    onValueChange = { pos ->
                        val hz = exp(minLogF + pos * (maxLogF - minLogF)).toFloat()
                        viewModel.updateActiveBand { it.copy(frequencyHz = hz) }
                    },
                    onDoubleTapReset = {
                        viewModel.updateActiveBand { it.copy(frequencyHz = NativeDspBridge.DEFAULT_FREQS[active.index]) }
                    }
                )

                ProQKnob(
                    label = "GAIN",
                    valueText = if (active.type.usesGain) String.format("%+.1fdB", active.gainDb) else "--",
                    normalizedValue = gainNorm,
                    accentColor = ProQGold,
                    knobSize = 66.dp,
                    centerZero = true,
                    enabled = active.type.usesGain,
                    onValueChange = { pos ->
                        viewModel.updateActiveBand { it.copy(gainDb = (pos * 36f) - 18f) }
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
                    knobSize = 54.dp,
                    onValueChange = { pos ->
                        viewModel.updateActiveBand { it.copy(q = exp(minLogQ + pos * (maxLogQ - minLogQ)).toFloat()) }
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
                    knobSize = 48.dp,
                    onValueChange = { pos -> viewModel.setPreampDb((pos * 30f) - 18f) },
                    onDoubleTapReset = { viewModel.setPreampDb(0f) }
                )
            }

            // 右欄 (28%)：2x8 16-Band 快選矩陣 + 快捷預設
            Column(
                modifier = Modifier
                    .weight(0.28f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (row in 0..1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            for (col in 0..7) {
                                val idx = row * 8 + col
                                val b = state.activeBands[idx]
                                val isSel = idx == state.selectedBandIndex
                                val c = bandColorFor(idx)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(27.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (isSel) c.copy(alpha = 0.30f) else Color(0xFF121318))
                                        .border(
                                            width = if (isSel) 1.dp else 0.5.dp,
                                            color = if (isSel) c else BorderSubtle,
                                            shape = RoundedCornerShape(4.dp)
                                        )
                                        .clickable { viewModel.selectBand(idx) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = "${idx + 1}",
                                            color = if (isSel) Color.White else if (b.enabled) Color(0xFF94A3B8) else Color(0xFF475569),
                                            fontSize = 8.5.sp,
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
                    }
                }

                // 快捷預設列
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    listOf("Flat" to "Flat", "Harman" to "Harman", "StudioHPF" to "Notch", "LR_Room" to "L/R").forEach { (id, lbl) ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color(0xFF121318))
                                .border(0.5.dp, BorderSubtle, RoundedCornerShape(5.dp))
                                .clickable { viewModel.applyPreset(id) }
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(lbl, color = Color(0xFFCBD5E1), fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 橫式寬螢幕 FabFilter Pro-C 2 風格立體聲壓縮器介面（單頁免捲動）
 * - 左側 (42%)：即時軟拐點轉移曲線 + 即時訊號點 + 紅色 Gain Reduction 電平表
 * - 右側 (58%)：COMP 開關 + 4 組預設 + 7 顆金屬旋鈕 (THRESH / RATIO / ATTACK / RELEASE / KNEE / MAKEUP / MIX)
 */
@Composable
private fun ProCLandscapeCompPage(
    state: DspUiState,
    viewModel: DspViewModel
) {
    val c = state.compressor
    val compOrange = Color(0xFFF97316)

    val threshNorm = ((c.thresholdDb + 48f) / 48f).coerceIn(0f, 1f)
    val ratioNorm = ((ln(c.ratio.coerceIn(1f, 20f).toDouble()) - ln(1.0)) / (ln(20.0) - ln(1.0))).toFloat()
    val attackNorm = ((ln(c.attackMs.coerceIn(0.1f, 100f).toDouble()) - ln(0.1)) / (ln(100.0) - ln(0.1))).toFloat()
    val releaseNorm = ((ln(c.releaseMs.coerceIn(10f, 1000f).toDouble()) - ln(10.0)) / (ln(1000.0) - ln(10.0))).toFloat()
    val kneeNorm = (c.kneeDb / 18f).coerceIn(0f, 1f)
    val makeupNorm = ((c.makeupDb + 6f) / 30f).coerceIn(0f, 1f)
    val mixNorm = c.mix.coerceIn(0f, 1f)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 左欄：Pro-C 2 轉移曲線與即時 GR 電平表
        CompressorTransferGraph(
            config = c,
            inputPeakLinear = kotlin.math.max(state.telemetry.leftPeak, state.telemetry.rightPeak),
            gainReductionDb = state.telemetry.compressorGrDb,
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight()
        )

        // 右欄：旋鈕控制台 + 預設列
        Column(
            modifier = Modifier
                .weight(0.58f)
                .fillMaxHeight()
                .background(
                    brush = Brush.verticalGradient(listOf(Color(0xFF212430), Color(0xFF161820))),
                    shape = RoundedCornerShape(12.dp)
                )
                .border(1.dp, Color(0xFF323646), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 頂列：壓縮器總開關 + 4 組錄音室預設
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MiniPillButton(
                    text = if (c.enabled) "COMPRESSOR ON" else "COMPRESSOR OFF",
                    active = c.enabled,
                    activeColor = compOrange
                ) { viewModel.updateCompressor { it.copy(enabled = !it.enabled) } }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MiniPillButton("Vocal") { viewModel.applyCompressorPreset("Vocal") }
                    MiniPillButton("Bus Glue") { viewModel.applyCompressorPreset("BusGlue") }
                    MiniPillButton("Punchy") { viewModel.applyCompressorPreset("Punchy") }
                    MiniPillButton("Broadcast") { viewModel.applyCompressorPreset("Broadcast") }
                }
            }

            // 第一排 4 顆主旋鈕：THRESH / RATIO / ATTACK / RELEASE
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProQKnob(
                    label = "THRESH",
                    valueText = String.format("%.1fdB", c.thresholdDb),
                    normalizedValue = threshNorm,
                    accentColor = compOrange,
                    knobSize = 64.dp,
                    onValueChange = { p -> viewModel.updateCompressor { it.copy(thresholdDb = p * 48f - 48f) } },
                    onDoubleTapReset = { viewModel.updateCompressor { it.copy(thresholdDb = -18f) } }
                )

                ProQKnob(
                    label = "RATIO",
                    valueText = String.format("%.1f:1", c.ratio),
                    normalizedValue = ratioNorm,
                    accentColor = ProQGold,
                    knobSize = 64.dp,
                    onValueChange = { p ->
                        val r = exp(ln(1.0) + p * (ln(20.0) - ln(1.0))).toFloat()
                        viewModel.updateCompressor { it.copy(ratio = r) }
                    },
                    onDoubleTapReset = { viewModel.updateCompressor { it.copy(ratio = 4.0f) } }
                )

                ProQKnob(
                    label = "ATTACK",
                    valueText = String.format("%.1fms", c.attackMs),
                    normalizedValue = attackNorm,
                    accentColor = ProQCyan,
                    knobSize = 58.dp,
                    onValueChange = { p ->
                        val ms = exp(ln(0.1) + p * (ln(100.0) - ln(0.1))).toFloat()
                        viewModel.updateCompressor { it.copy(attackMs = ms) }
                    },
                    onDoubleTapReset = { viewModel.updateCompressor { it.copy(attackMs = 10f) } }
                )

                ProQKnob(
                    label = "RELEASE",
                    valueText = String.format("%.0fms", c.releaseMs),
                    normalizedValue = releaseNorm,
                    accentColor = ProQCyan,
                    knobSize = 58.dp,
                    onValueChange = { p ->
                        val ms = exp(ln(10.0) + p * (ln(1000.0) - ln(10.0))).toFloat()
                        viewModel.updateCompressor { it.copy(releaseMs = ms) }
                    },
                    onDoubleTapReset = { viewModel.updateCompressor { it.copy(releaseMs = 120f) } }
                )
            }

            // 第二排 3 顆輔助旋鈕：KNEE / MAKEUP / MIX (平行壓縮) + 即時狀態格
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProQKnob(
                    label = "KNEE",
                    valueText = String.format("%.1fdB", c.kneeDb),
                    normalizedValue = kneeNorm,
                    accentColor = Color(0xFFA78BFA),
                    knobSize = 56.dp,
                    onValueChange = { p -> viewModel.updateCompressor { it.copy(kneeDb = p * 18f) } },
                    onDoubleTapReset = { viewModel.updateCompressor { it.copy(kneeDb = 6f) } }
                )

                ProQKnob(
                    label = "MAKEUP",
                    valueText = String.format("%+.1fdB", c.makeupDb),
                    normalizedValue = makeupNorm,
                    accentColor = Color(0xFF4ADE80),
                    knobSize = 60.dp,
                    onValueChange = { p -> viewModel.updateCompressor { it.copy(makeupDb = p * 30f - 6f) } },
                    onDoubleTapReset = { viewModel.updateCompressor { it.copy(makeupDb = 0f) } }
                )

                ProQKnob(
                    label = "MIX",
                    valueText = "${(c.mix * 100).toInt()}%",
                    normalizedValue = mixNorm,
                    accentColor = ProQGold,
                    knobSize = 56.dp,
                    onValueChange = { p -> viewModel.updateCompressor { it.copy(mix = p) } },
                    onDoubleTapReset = { viewModel.updateCompressor { it.copy(mix = 1f) } }
                )

                Column(
                    modifier = Modifier
                        .background(Color(0xFF121318), RoundedCornerShape(8.dp))
                        .border(0.5.dp, BorderSubtle, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text("GAIN RED.", color = Color(0xFF8C92A4), fontSize = 8.5.sp, fontFamily = FontFamily.Monospace)
                    Text(
                        text = String.format("%.1f dB", state.telemetry.compressorGrDb),
                        color = if (state.telemetry.compressorGrDb < -0.2f) Color(0xFFEF4444) else Color(0xFF4ADE80),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text("雙擊旋鈕歸零", color = Color(0xFF64748B), fontSize = 8.sp)
                }
            }
        }
    }
}

/**
 * 橫式寬螢幕 YouTube 專屬播放分頁（切回 EQ 調音時背景持續播放）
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
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceDock, RoundedCornerShape(7.dp))
                .border(0.5.dp, BorderSubtle, RoundedCornerShape(7.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                MiniPillButton(
                    text = if (yt.enabled) "官方YT DSP:開" else "官方YT DSP:關",
                    active = yt.enabled,
                    activeColor = Color(0xFF4ADE80)
                ) { onToggleSystemDsp(!yt.enabled, yt.useGlobalMix) }

                MiniPillButton("開啟官方 YouTube") {
                    if (!yt.enabled) onToggleSystemDsp(true, true)
                    onLaunchYouTubeApp("com.google.android.youtube")
                }
                MiniPillButton("YT Music") {
                    if (!yt.enabled) onToggleSystemDsp(true, true)
                    onLaunchYouTubeApp("com.google.android.apps.youtube.music")
                }
            }

            MiniPillButton(
                text = "切回 EQ 邊播邊調",
                active = true,
                activeColor = ProQGold,
                onClick = onJumpToEq
            )
        }

        YouTubeWebPlayer(
            leftBands = state.leftBands,
            rightBands = state.rightBands,
            compressor = state.compressor,
            preampDb = state.preampDb,
            masterBypass = state.masterBypass,
            limiterEnabled = state.limiterEnabled,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * 橫式雙欄 DSP 控制台（單畫面免捲動）
 */
@Composable
private fun DspLandscapePage(
    state: DspUiState,
    viewModel: DspViewModel,
    onRequestExternalCapture: () -> Unit,
    onStopExternalCapture: () -> Unit,
    onToggleYouTubeSystemDsp: (enable: Boolean, useGlobalMix: Boolean) -> Unit,
    onLaunchYouTubeApp: (packageName: String) -> Unit
) {
    val tel = state.telemetry
    val yt = state.youTubeSession

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 左欄：Oboe NEON 遙測 + 內建測試訊號 + 預設組
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StudioCard("Google Oboe + ARM NEON 引擎遙測", Modifier.weight(1f)) {
                val apiName = if (tel.isAAudio) {
                    if (tel.isExclusive) "AAudio Exclusive" else "AAudio Shared"
                } else "OpenSL ES"
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("$apiName · ${tel.sampleRate / 1000.0}kHz", color = Color(0xFFE2E8F0), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Text(
                        text = if (tel.isNeonActive) "ARM NEON SIMD ON" else "SCALAR",
                        color = if (tel.isNeonActive) ProQCyan else ProQGold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("即時延遲: ${String.format("%.2f", tel.latencyMillis)} ms", color = Color(0xFF4ADE80), fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Text("Burst:${tel.framesPerBurst} · Buf:${tel.bufferSizeFrames} · XRun:${tel.xRunCount}", color = Color(0xFF94A3B8), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }

            StudioCard("內建測試訊號 (直通 Oboe NEON)", Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    TestSignalMode.entries.forEach { mode ->
                        MiniPillButton(
                            text = mode.label,
                            active = state.testSignalMode == mode,
                            activeColor = ProQGold
                        ) { viewModel.setTestSignalMode(mode) }
                    }
                }
            }

            StudioCard("預設曲線與 A/B (目前 Slot ${state.activeAbSlot})", Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MiniPillButton("Flat") { viewModel.applyPreset("Flat") }
                    MiniPillButton("Harman") { viewModel.applyPreset("Harman") }
                    MiniPillButton("HPF/LPF/Notch") { viewModel.applyPreset("StudioHPF") }
                    MiniPillButton("L/R 獨立駐波") { viewModel.applyPreset("LR_Room") }
                }
            }
        }

        // 右欄：官方 YouTube 背景 DSP + 外部擷取
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StudioCard("官方 YouTube / YT Music 背景系統級 DSP (免 Root)", Modifier.weight(1.3f)) {
                Text(yt.statusMessage, color = Color(0xFFCBD5E1), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { onToggleYouTubeSystemDsp(!yt.enabled, yt.useGlobalMix) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (yt.enabled) Color(0xFFDC2626) else Color(0xFFEF4444)
                        )
                    ) {
                        Text(if (yt.enabled) "停用系統 DSP" else "啟用系統 DSP", fontSize = 11.sp)
                    }
                    OutlinedButton(
                        onClick = { onLaunchYouTubeApp("com.google.android.youtube") },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) { Text("YouTube", fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = { onLaunchYouTubeApp("com.google.android.apps.youtube.music") },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) { Text("YT Music", fontSize = 11.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MiniPillButton("全域混音(推薦)", yt.useGlobalMix, ProQGold) { onToggleYouTubeSystemDsp(yt.enabled, true) }
                    MiniPillButton("僅追蹤 Session", !yt.useGlobalMix, ProQCyan) { onToggleYouTubeSystemDsp(yt.enabled, false) }
                }
            }

            StudioCard("Android 10+ 外部 App 擷取 (AudioPlaybackCapture)", Modifier.weight(1f)) {
                Text("擷取支援平台 (瀏覽器串流 / SoundCloud / 音樂 App) 浮點 PCM 直通 Oboe NEON。", color = Color(0xFF94A3B8), fontSize = 10.5.sp)
                MiniPillButton(
                    text = if (state.isCapturingExternal) "停止擷取外部音訊" else "開始擷取外部音訊",
                    active = state.isCapturingExternal,
                    activeColor = Color(0xFFEF4444)
                ) {
                    if (state.isCapturingExternal) onStopExternalCapture() else onRequestExternalCapture()
                }
            }
        }
    }
}

/**
 * 橫式雙欄直連串流分頁 (ExoPlayer -> Oboe NEON)
 */
@Composable
private fun StreamingLandscapePage(
    state: DspUiState,
    viewModel: DspViewModel
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioCard("Hi-Res 串流網址連線 (${state.streamStatus})", Modifier.weight(1f).fillMaxHeight()) {
            OutlinedTextField(
                value = state.streamUrl,
                onValueChange = viewModel::updateStreamUrl,
                singleLine = true,
                label = { Text("HLS / DASH / FLAC / Icecast URL", fontSize = 11.sp) },
                modifier = Modifier.fillMaxWidth(),
                textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 11.5.sp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.playStreamUrl(state.streamUrl) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = ProQGold, contentColor = Color.Black)
                ) {
                    Text("連線播放 (Oboe NEON)", fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                }
                OutlinedButton(onClick = viewModel::toggleStreamPlayPause) {
                    Text(if (state.isStreamPlaying) "暫停" else "播放", fontSize = 11.5.sp)
                }
            }
        }

        StudioCard("內建高音質串流測試電台", Modifier.weight(1f).fillMaxHeight()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StreamingPlayerManager.BUILTIN_STREAMS.forEach { preset ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color(0xFF13151C))
                            .border(0.5.dp, BorderSubtle, RoundedCornerShape(7.dp))
                            .clickable { viewModel.playStreamUrl(preset.url) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(preset.title, color = Color(0xFFF8FAFC), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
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
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SurfaceDock, RoundedCornerShape(10.dp))
            .border(0.5.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, color = ProQGold, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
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
            .clip(RoundedCornerShape(5.dp))
            .background(if (active) activeColor.copy(alpha = 0.22f) else Color(0xFF121318))
            .border(
                1.dp,
                if (active) activeColor.copy(alpha = 0.8f) else BorderSubtle,
                RoundedCornerShape(5.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (active) Color.White else Color(0xFF94A3B8),
            fontSize = 9.5.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }
}

private fun formatFreqCompact(hz: Float): String =
    if (hz >= 1000f) String.format("%.2fk", hz / 1000f) else String.format("%.0fHz", hz)
