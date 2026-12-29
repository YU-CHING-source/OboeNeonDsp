package com.dsp.oboeneon.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.dsp.oboeneon.dsp.BandConfig
import kotlin.math.ln

/**
 * 即時 16-Band 對數頻率響應圖表 (20Hz ~ 20kHz, -24dB ~ +24dB)
 * 同時繪製左聲道 (Cyan) 與右聲道 (Amber) 合成響應曲線，並標示當前編輯中的頻段節點。
 */
@Composable
fun FrequencyResponseGraph(
    leftResponseDb: FloatArray,
    rightResponseDb: FloatArray,
    activeBand: BandConfig,
    channelMode: ChannelMode,
    modifier: Modifier = Modifier
) {
    val gridFreqs = floatArrayOf(50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f)
    val gridDb = floatArrayOf(-18f, -12f, -6f, 0f, 6f, 12f, 18f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(185.dp)
            .background(Color(0xFF0B1120), RoundedCornerShape(12.dp))
            .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(12.dp))
            .padding(8.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(169.dp)) {
            val w = size.width
            val h = size.height
            val minLog = ln(20.0)
            val maxLog = ln(20000.0)
            val minDb = -24f
            val maxDb = 24f

            fun freqToX(f: Float): Float {
                val clamped = f.coerceIn(20f, 20000f).toDouble()
                return (((ln(clamped) - minLog) / (maxLog - minLog)) * w).toFloat()
            }

            fun dbToY(db: Float): Float {
                val norm = ((db.coerceIn(minDb, maxDb) - minDb) / (maxDb - minDb))
                return h * (1f - norm)
            }

            // 垂直頻率格線
            for (f in gridFreqs) {
                val x = freqToX(f)
                drawLine(
                    color = Color(0xFF1E293B),
                    start = Offset(x, 0f),
                    end = Offset(x, h),
                    strokeWidth = 1f
                )
            }

            // 水平 dB 格線 (0dB 加亮)
            for (db in gridDb) {
                val y = dbToY(db)
                drawLine(
                    color = if (db == 0f) Color(0xFF475569) else Color(0xFF1E293B),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = if (db == 0f) 2f else 1f
                )
            }

            fun drawCurve(resp: FloatArray, color: Color, strokeWidth: Float) {
                if (resp.size < 2) return
                val path = Path()
                for (i in resp.indices) {
                    val x = (i.toFloat() / (resp.size - 1)) * w
                    val y = dbToY(resp[i])
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }

            // 右聲道曲線 (Amber)
            if (channelMode != ChannelMode.LINKED) {
                drawCurve(rightResponseDb, Color(0xFFF59E0B), if (channelMode == ChannelMode.RIGHT) 4f else 2f)
            }
            // 左聲道 / 連動曲線 (Cyan)
            drawCurve(leftResponseDb, Color(0xFF38BDF8), if (channelMode == ChannelMode.RIGHT) 2f else 4f)

            // 標示目前選中 Band 的頻率與增益節點
            val nodeX = freqToX(activeBand.frequencyHz)
            val nodeY = if (activeBand.type.usesGain) dbToY(activeBand.gainDb) else dbToY(0f)
            val nodeColor = if (channelMode == ChannelMode.RIGHT) Color(0xFFF59E0B) else Color(0xFF38BDF8)

            drawLine(
                color = nodeColor.copy(alpha = 0.35f),
                start = Offset(nodeX, 0f),
                end = Offset(nodeX, h),
                strokeWidth = 1.5f
            )
            drawCircle(
                color = nodeColor.copy(alpha = 0.25f),
                radius = 16f,
                center = Offset(nodeX, nodeY)
            )
            drawCircle(
                color = if (activeBand.enabled) nodeColor else Color(0xFF64748B),
                radius = 7f,
                center = Offset(nodeX, nodeY)
            )
        }
    }
}
