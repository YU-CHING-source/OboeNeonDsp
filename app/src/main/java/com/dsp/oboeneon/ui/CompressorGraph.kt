package com.dsp.oboeneon.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsp.oboeneon.dsp.CompressorConfig
import kotlin.math.log10
import kotlin.math.max

/**
 * FabFilter Pro-C 2 風格動態壓縮轉移曲線與即時 Gain Reduction (GR) 電平表
 */
@Composable
fun CompressorTransferGraph(
    config: CompressorConfig,
    inputPeakLinear: Float,
    gainReductionDb: Float,
    modifier: Modifier = Modifier
) {
    val accent = if (config.enabled) Color(0xFFF97316) else Color(0xFF64748B)
    val inputDb = if (inputPeakLinear > 1e-5f) (20f * log10(inputPeakLinear)).coerceIn(-60f, 0f) else -60f

    fun computeOutputDb(inDb: Float): Float {
        if (!config.enabled) return inDb
        val t = config.thresholdDb
        val r = config.ratio.coerceAtLeast(1f)
        val w = config.kneeDb.coerceAtLeast(0f)
        val over = inDb - t
        val slope = (1f / r) - 1f
        val gr = when {
            w > 1e-4f && over > -w * 0.5f && over < w * 0.5f -> {
                val x = over + w * 0.5f
                slope * x * x / (2f * w)
            }
            over >= w * 0.5f -> slope * over
            else -> 0f
        }
        val wetOut = inDb + gr + config.makeupDb
        return inDb * (1f - config.mix) + wetOut * config.mix
    }

    Box(
        modifier = modifier
            .background(Color(0xFF121318), RoundedCornerShape(10.dp))
            .border(1.dp, Color(0xFF252834), RoundedCornerShape(10.dp))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 10.dp, top = 10.dp, bottom = 18.dp, end = 26.dp)
        ) {
            val w = size.width
            val h = size.height

            fun dbToX(db: Float): Float = ((db.coerceIn(-60f, 0f) + 60f) / 60f) * w
            fun dbToY(db: Float): Float = h * (1f - ((db.coerceIn(-60f, 0f) + 60f) / 60f))

            // 網格 (-48, -36, -24, -12 dB)
            val steps = floatArrayOf(-48f, -36f, -24f, -12f)
            for (d in steps) {
                val x = dbToX(d)
                val y = dbToY(d)
                drawLine(Color(0xFF1E212C), Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                drawLine(Color(0xFF1E212C), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }

            // 1:1 虛線基準線
            drawLine(
                color = Color(0xFF334155),
                start = Offset(0f, h),
                end = Offset(w, 0f),
                strokeWidth = 1.2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
            )

            // Threshold 十字線
            val tx = dbToX(config.thresholdDb)
            drawLine(
                color = accent.copy(alpha = 0.35f),
                start = Offset(tx, 0f),
                end = Offset(tx, h),
                strokeWidth = 1.2f
            )

            // Soft-Knee 轉移曲線與陰影區
            val curve = Path()
            val shade = Path()
            val samples = 96
            for (i in 0..samples) {
                val d = -60f + (i.toFloat() / samples) * 60f
                val outD = computeOutputDb(d)
                val x = dbToX(d)
                val y = dbToY(outD)
                if (i == 0) {
                    curve.moveTo(x, y)
                    shade.moveTo(x, dbToY(d))
                    shade.lineTo(x, y)
                } else {
                    curve.lineTo(x, y)
                    shade.lineTo(x, y)
                }
            }
            shade.lineTo(w, 0f)
            shade.close()

            drawPath(shade, color = accent.copy(alpha = 0.16f))
            drawPath(curve, color = accent.copy(alpha = 0.32f), style = Stroke(width = 6f, cap = StrokeCap.Round))
            drawPath(curve, color = accent, style = Stroke(width = 2.8f, cap = StrokeCap.Round))

            // 拐點圓點 (Threshold)
            val ty = dbToY(computeOutputDb(config.thresholdDb))
            drawCircle(accent.copy(alpha = 0.25f), radius = 12f, center = Offset(tx, ty))
            drawCircle(accent, radius = 5f, center = Offset(tx, ty))

            // 即時輸入/輸出訊號光點
            if (inputDb > -59f) {
                val lx = dbToX(inputDb)
                val ly = dbToY(computeOutputDb(inputDb))
                drawCircle(Color(0x554ADE80), radius = 11f, center = Offset(lx, ly))
                drawCircle(Color(0xFF4ADE80), radius = 4.5f, center = Offset(lx, ly))
            }
        }

        // 右側 Pro-C 2 經典由上往下紅色 Gain Reduction (GR) 表 (0 -> -24 dB)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(top = 10.dp, bottom = 18.dp, end = 6.dp)
                .width(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("GR", color = Color(0xFFEF4444), fontSize = 8.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Spacer(modifier = Modifier.height(2.dp))
            Canvas(modifier = Modifier.width(8.dp).weight(1f)) {
                drawRect(Color(0xFF1D202A), Offset.Zero, size)
                val grMag = max(0f, -gainReductionDb).coerceIn(0f, 24f)
                val fillH = (grMag / 24f) * size.height
                if (fillH > 1f) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0xFFF5B82E), Color(0xFFF97316), Color(0xFFEF4444))
                        ),
                        topLeft = Offset.Zero,
                        size = Size(size.width, fillH)
                    )
                }
            }
        }

        // 左上即時 GR 與比率讀數
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .background(Color(0xCC1B1E28), RoundedCornerShape(6.dp))
                .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (config.enabled) "COMP ON" else "COMP OFF",
                color = accent,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "GR ${String.format("%.1f", gainReductionDb)} dB · ${String.format("%.1f", config.ratio)}:1",
                color = Color(0xFFE2E8F0),
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        // 底部 X 軸標示
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 10.dp, end = 26.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("-60", "-48", "-36", "-24", "-12", "0 dB").forEach { lbl ->
                Text(lbl, color = Color(0xFF64748B), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
