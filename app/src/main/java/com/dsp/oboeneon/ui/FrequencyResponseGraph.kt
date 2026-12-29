package com.dsp.oboeneon.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsp.oboeneon.dsp.BandConfig
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10

private val BAND_PALETTE = listOf(
    Color(0xFF4ADE80), // Emerald
    Color(0xFF38BDF8), // Cyan
    Color(0xFFF5B82E), // Pro-Q Gold
    Color(0xFFA78BFA), // Violet
    Color(0xFFFB7185), // Rose
    Color(0xFF2DD4BF), // Teal
    Color(0xFFF97316), // Orange
    Color(0xFF60A5FA)  // Sky
)

fun bandColorFor(index: Int): Color = BAND_PALETTE[index % BAND_PALETTE.size]

/**
 * FabFilter Pro-Q 4 風格互動式 16-Band 頻響圖：
 * - 深炭黑對數網格 (20Hz ~ 20kHz, -24dB ~ +24dB)
 * - 背景即時白色半透明 FFT 頻譜線
 * - 選中頻段半透明彩色區域填色 + 暖金色總合成曲線
 * - 可直接點擊選擇任意 16 顆節點、直接拖曳調整頻率與增益、雙擊歸零
 * - 右緣內建 Pro-Q 風格立體聲垂直電平表 (綠 -> 黃 -> 紅)
 */
@Composable
fun FrequencyResponseGraph(
    leftResponseDb: FloatArray,
    rightResponseDb: FloatArray,
    activeBandResponseDb: FloatArray,
    spectrumDb: FloatArray,
    bands: List<BandConfig>,
    activeBand: BandConfig,
    channelMode: ChannelMode,
    leftPeak: Float,
    rightPeak: Float,
    sampleRate: Int,
    onSelectBand: (Int) -> Unit,
    onDragActiveBand: (freqHz: Float, gainDb: Float) -> Unit,
    onResetActiveBandGain: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentBands by rememberUpdatedState(bands)
    val currentActive by rememberUpdatedState(activeBand)
    val currentOnSelect by rememberUpdatedState(onSelectBand)
    val currentOnDrag by rememberUpdatedState(onDragActiveBand)
    val currentOnReset by rememberUpdatedState(onResetActiveBandGain)

    val gridFreqs = floatArrayOf(50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f)
    val gridDb = floatArrayOf(-18f, -12f, -6f, 0f, 6f, 12f, 18f)
    val minLog = ln(20.0)
    val maxLog = ln(20000.0)
    val minDb = -24f
    val maxDb = 24f

    val activeAccent = bandColorFor(activeBand.index)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF121318), RoundedCornerShape(10.dp))
            .border(1.dp, Color(0xFF252834), RoundedCornerShape(10.dp))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 6.dp, top = 6.dp, bottom = 18.dp, end = 16.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { tap ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            var bestIdx = currentActive.index
                            var bestDist = Float.MAX_VALUE
                            currentBands.forEach { b ->
                                val bx = (((ln(b.frequencyHz.coerceIn(20f, 20000f).toDouble()) - minLog) / (maxLog - minLog)) * w).toFloat()
                                val by = h * (1f - ((if (b.type.usesGain) b.gainDb else 0f).coerceIn(minDb, maxDb) - minDb) / (maxDb - minDb))
                                val d = hypot(tap.x - bx, tap.y - by)
                                if (d < bestDist) {
                                    bestDist = d
                                    bestIdx = b.index
                                }
                            }
                            if (bestDist < 95f) {
                                currentOnSelect(bestIdx)
                            }
                        },
                        onDoubleTap = {
                            currentOnReset()
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { start ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            var bestIdx = currentActive.index
                            var bestDist = Float.MAX_VALUE
                            currentBands.forEach { b ->
                                val bx = (((ln(b.frequencyHz.coerceIn(20f, 20000f).toDouble()) - minLog) / (maxLog - minLog)) * w).toFloat()
                                val by = h * (1f - ((if (b.type.usesGain) b.gainDb else 0f).coerceIn(minDb, maxDb) - minDb) / (maxDb - minDb))
                                val d = hypot(start.x - bx, start.y - by)
                                if (d < bestDist) {
                                    bestDist = d
                                    bestIdx = b.index
                                }
                            }
                            if (bestDist < 90f && bestIdx != currentActive.index) {
                                currentOnSelect(bestIdx)
                            }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val xNorm = (change.position.x / w).coerceIn(0f, 1f)
                            val yNorm = (change.position.y / h).coerceIn(0f, 1f)
                            val hz = exp(minLog + xNorm * (maxLog - minLog)).toFloat()
                            val gain = (maxDb - yNorm * (maxDb - minDb)).coerceIn(-18f, 18f)
                            currentOnDrag(hz, gain)
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height

            fun freqToX(f: Float): Float {
                val c = f.coerceIn(20f, 20000f).toDouble()
                return (((ln(c) - minLog) / (maxLog - minLog)) * w).toFloat()
            }

            fun dbToY(db: Float): Float {
                val norm = (db.coerceIn(minDb, maxDb) - minDb) / (maxDb - minDb)
                return h * (1f - norm)
            }

            val zeroY = dbToY(0f)

            // 1. 垂直對數頻率格線
            for (f in gridFreqs) {
                val x = freqToX(f)
                drawLine(Color(0xFF1E212C), Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
            }

            // 2. 水平 dB 格線 (0dB 為 Pro-Q 青灰基準線)
            for (db in gridDb) {
                val y = dbToY(db)
                drawLine(
                    color = if (db == 0f) Color(0xFF2E4D5C) else Color(0xFF1E212C),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = if (db == 0f) 1.6f else 1f
                )
            }

            // 3. 背景即時半透明白灰 FFT 頻譜線 (Pro-Q Analyzer)
            if (spectrumDb.size > 2) {
                val specPath = Path()
                val specFill = Path()
                val nyquist = (sampleRate / 2f).coerceAtLeast(20000f)
                var started = false
                var firstX = 0f
                var lastX = w
                for (bin in 1 until spectrumDb.size) {
                    val binFreq = (bin.toFloat() / spectrumDb.size.toFloat()) * nyquist
                    if (binFreq < 20f || binFreq > 20000f) continue
                    val x = freqToX(binFreq)
                    val normMag = ((spectrumDb[bin] + 85f) / 85f).coerceIn(0f, 1f)
                    val y = h * (1f - normMag * 0.92f)
                    if (!started) {
                        specPath.moveTo(x, y)
                        specFill.moveTo(x, h)
                        specFill.lineTo(x, y)
                        firstX = x
                        started = true
                    } else {
                        specPath.lineTo(x, y)
                        specFill.lineTo(x, y)
                    }
                    lastX = x
                }
                if (started) {
                    specFill.lineTo(lastX, h)
                    specFill.close()
                    drawPath(
                        path = specFill,
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0x22CBD5E1), Color(0x04CBD5E1))
                        )
                    )
                    drawPath(
                        path = specPath,
                        color = Color(0x55E2E8F0),
                        style = Stroke(width = 1.4f, cap = StrokeCap.Round)
                    )
                }
            }

            // 4. 選中頻段的 Pro-Q 半透明彩色響應色塊
            if (activeBand.enabled && activeBandResponseDb.size >= 2) {
                val fillPath = Path()
                val strokePath = Path()
                fillPath.moveTo(0f, zeroY)
                for (i in activeBandResponseDb.indices) {
                    val x = (i.toFloat() / (activeBandResponseDb.size - 1)) * w
                    val y = dbToY(activeBandResponseDb[i])
                    fillPath.lineTo(x, y)
                    if (i == 0) strokePath.moveTo(x, y) else strokePath.lineTo(x, y)
                }
                fillPath.lineTo(w, zeroY)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    color = activeAccent.copy(alpha = 0.24f)
                )
                drawPath(
                    path = strokePath,
                    color = activeAccent.copy(alpha = 0.65f),
                    style = Stroke(width = 1.6f)
                )
            }

            // 5. 主合成 EQ 曲線（Pro-Q 招牌暖金色 #F5B82E；右聲道獨立時為青色 #38BDF8）
            fun drawMasterCurve(resp: FloatArray, color: Color, width: Float) {
                if (resp.size < 2) return
                val curve = Path()
                val glowFill = Path()
                glowFill.moveTo(0f, zeroY)
                for (i in resp.indices) {
                    val x = (i.toFloat() / (resp.size - 1)) * w
                    val y = dbToY(resp[i])
                    glowFill.lineTo(x, y)
                    if (i == 0) curve.moveTo(x, y) else curve.lineTo(x, y)
                }
                glowFill.lineTo(w, zeroY)
                glowFill.close()

                drawPath(glowFill, color = color.copy(alpha = 0.10f))
                drawPath(curve, color = color.copy(alpha = 0.30f), style = Stroke(width = width * 2.5f, cap = StrokeCap.Round))
                drawPath(curve, color = color, style = Stroke(width = width, cap = StrokeCap.Round))
            }

            if (channelMode != ChannelMode.LINKED) {
                drawMasterCurve(rightResponseDb, Color(0xFF38BDF8), if (channelMode == ChannelMode.RIGHT) 3.4f else 1.8f)
            }
            drawMasterCurve(leftResponseDb, Color(0xFFF5B82E), if (channelMode == ChannelMode.RIGHT) 1.8f else 3.4f)

            // 6. 繪製全部 16 顆頻段節點
            bands.forEach { b ->
                val bx = freqToX(b.frequencyHz)
                val by = if (b.type.usesGain) dbToY(b.gainDb) else zeroY
                val c = bandColorFor(b.index)
                val isSel = b.index == activeBand.index

                if (isSel) {
                    drawLine(c.copy(alpha = 0.35f), Offset(bx, 0f), Offset(bx, h), strokeWidth = 1.2f)
                    drawCircle(c.copy(alpha = 0.28f), radius = 18f, center = Offset(bx, by))
                    drawCircle(Color(0xFF121318), radius = 9.5f, center = Offset(bx, by))
                    drawCircle(if (b.enabled) c else Color(0xFF64748B), radius = 7.5f, center = Offset(bx, by))
                    drawCircle(Color.White, radius = 2.4f, center = Offset(bx, by))
                } else {
                    val isModified = !b.enabled || kotlin.math.abs(b.gainDb) > 0.15f || !b.type.usesGain
                    drawCircle(
                        color = if (b.enabled) c.copy(alpha = if (isModified) 0.9f else 0.45f) else Color(0xFF475569),
                        radius = if (isModified) 5.5f else 3.8f,
                        center = Offset(bx, by)
                    )
                }
            }
        }

        // 右緣 Pro-Q 風格狹長立體聲垂直電平表
        VerticalStereoMeter(
            leftPeak = leftPeak,
            rightPeak = rightPeak,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(top = 8.dp, bottom = 20.dp, end = 4.dp)
                .width(8.dp)
        )

        // 左上浮動即時參數讀數膠囊
        val freqText = if (activeBand.frequencyHz >= 1000f) {
            String.format("%.2fkHz", activeBand.frequencyHz / 1000f)
        } else {
            String.format("%.0fHz", activeBand.frequencyHz)
        }
        val gainText = if (activeBand.type.usesGain) {
            String.format("%+.1fdB", activeBand.gainDb)
        } else activeBand.type.shortLabel

        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .background(Color(0xCC1B1E28), RoundedCornerShape(6.dp))
                .border(1.dp, activeAccent.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "B${activeBand.index + 1}",
                color = activeAccent,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "${activeBand.type.shortLabel} · $freqText · $gainText · Q ${String.format("%.2f", activeBand.q)}",
                color = Color(0xFFE2E8F0),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        // 右上量程標示 (Pro-Q 風格 ±24 dB)
        Text(
            text = "±24 dB",
            color = Color(0xFF64748B),
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 6.dp, end = 18.dp)
        )

        // 底部對數頻率刻度文字
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 10.dp, end = 20.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("20", "50", "100", "200", "500", "1k", "2k", "5k", "10k", "20k").forEach { lbl ->
                Text(lbl, color = Color(0xFF64748B), fontSize = 8.5.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
private fun VerticalStereoMeter(
    leftPeak: Float,
    rightPeak: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barW = (size.width - 2f) / 2f
        fun drawBar(x: Float, peak: Float) {
            val db = if (peak > 1e-5f) (20f * log10(peak)).coerceIn(-60f, 0f) else -60f
            val norm = ((db + 60f) / 60f).coerceIn(0f, 1f)
            drawRect(Color(0xFF1D202A), Offset(x, 0f), Size(barW, size.height))
            val fillH = size.height * norm
            if (fillH > 1f) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0xFFEF4444), Color(0xFFF5B82E), Color(0xFF4ADE80)),
                        startY = 0f,
                        endY = size.height
                    ),
                    topLeft = Offset(x, size.height - fillH),
                    size = Size(barW, fillH)
                )
            }
        }
        drawBar(0f, leftPeak)
        drawBar(barW + 2f, rightPeak)
    }
}
