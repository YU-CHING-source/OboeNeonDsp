package com.dsp.oboeneon.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

/**
 * FabFilter Pro-Q 4 風格金屬旋鈕控制項
 * - 上下或左右拖曳平滑調整數值 (0f..1f)
 * - 雙擊快速重設至預設值 (如 0.0 dB / Q=1.41)
 * - 支援中心歸零雙向發光環 (centerZero = true，用於 GAIN / PREAMP)
 */
@Composable
fun ProQKnob(
    label: String,
    valueText: String,
    normalizedValue: Float,
    accentColor: Color,
    onValueChange: (Float) -> Unit,
    onDoubleTapReset: () -> Unit,
    modifier: Modifier = Modifier,
    knobSize: Dp = 62.dp,
    centerZero: Boolean = false,
    enabled: Boolean = true
) {
    val currentVal by rememberUpdatedState(normalizedValue.coerceIn(0f, 1f))
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnReset by rememberUpdatedState(onDoubleTapReset)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .size(knobSize)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(onDoubleTap = { currentOnReset() })
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        // 向上/向右拖曳增加數值，靈敏度適合手機單指精調
                        val delta = (-dragAmount.y + dragAmount.x * 0.5f) / 260f
                        currentOnChange((currentVal + delta).coerceIn(0f, 1f))
                    }
                }
        ) {
            val strokeW = size.minDimension * 0.085f
            val pad = strokeW * 1.1f
            val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
            val topLeft = Offset(pad, pad)
            val startAngle = 135f
            val totalSweep = 270f

            // 外圈底軌
            drawArc(
                color = Color(0xFF282B36),
                startAngle = startAngle,
                sweepAngle = totalSweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )

            val activeColor = if (enabled) accentColor else Color(0xFF475569)

            // 發光進度環（雙向歸零或單向累積）
            if (centerZero) {
                val centerAngle = startAngle + totalSweep * 0.5f
                val sweep = (currentVal - 0.5f) * totalSweep
                drawArc(
                    color = activeColor,
                    startAngle = centerAngle,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            } else {
                drawArc(
                    color = activeColor,
                    startAngle = startAngle,
                    sweepAngle = currentVal * totalSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            }

            // 旋鈕金屬本體
            val radius = (size.minDimension * 0.5f) - strokeW * 1.9f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF343846), Color(0xFF1A1C24), Color(0xFF111218)),
                    center = Offset(center.x - radius * 0.25f, center.y - radius * 0.25f),
                    radius = radius * 1.5f
                ),
                radius = radius,
                center = center
            )
            drawCircle(
                color = Color(0xFF3E4354),
                radius = radius,
                center = center,
                style = Stroke(width = 1.2f)
            )

            // 指針刻度線
            val angleDeg = startAngle + currentVal * totalSweep
            val angleRad = Math.toRadians(angleDeg.toDouble())
            val innerR = radius * 0.35f
            val outerR = radius * 0.85f
            val p1 = Offset(
                center.x + (cos(angleRad) * innerR).toFloat(),
                center.y + (sin(angleRad) * innerR).toFloat()
            )
            val p2 = Offset(
                center.x + (cos(angleRad) * outerR).toFloat(),
                center.y + (sin(angleRad) * outerR).toFloat()
            )
            drawLine(
                color = if (enabled) activeColor else Color(0xFF64748B),
                start = p1,
                end = p2,
                strokeWidth = 3f,
                cap = StrokeCap.Round
            )
        }

        Text(
            text = label,
            color = Color(0xFF8C92A4),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
        Text(
            text = valueText,
            color = if (enabled) Color(0xFFF1F5F9) else Color(0xFF64748B),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold
        )
    }
}
