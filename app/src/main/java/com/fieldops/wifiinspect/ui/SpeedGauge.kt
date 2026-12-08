package com.fieldops.wifiinspect.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate

/**
 * 半圆测速表。
 *
 * 分六层画，由下到上：径向渐变扇形 → 外圈细弧 → 细密刻度 → 轨道与进度弧 →
 * 起点圆环 → 水滴指针。
 *
 * 两个实现上的取巧：
 * - **刻度不用循环画**。90 根刻度就是一条虚线弧，`dashPathEffect` 的实线/间隔
 *   两个数字决定了密度，调参比循环省事得多。
 * - **指针画在水平方向再旋转**。这样 Path 只需算一次，旋转角度由
 *   `180 - 180 * fraction` 决定，避免每帧重算贝塞尔控制点。
 *
 * @param value 当前速度（Mbps），指针会平滑跟随
 * @param active 测试进行中。进行中用更短的动画时长，指针响应更跟手
 */
@Composable
fun SpeedGauge(
    value: Double,
    active: Boolean,
    modifier: Modifier = Modifier,
    maxValue: Double = 100.0
) {
    val scheme = MaterialTheme.colorScheme
    val maxF = maxValue.toFloat().coerceAtLeast(1f)
    val animated by animateFloatAsState(
        targetValue = value.coerceIn(0.0, maxValue).toFloat(),
        animationSpec = tween(durationMillis = if (active) 320 else 700),
        label = "gauge"
    )
    val fraction = (animated / maxF).coerceIn(0f, 1f)

    Canvas(modifier.fillMaxWidth().aspectRatio(1.72f)) {
        val center = Offset(size.width / 2f, size.height * 0.84f)
        val radius = minOf(size.width / 2f, size.height * 0.84f) * 0.90f

        val outerR = radius * 1.04f
        val trackR = radius * 0.92f
        val tickR = radius * 0.78f

        // 1. 扇形底：圆心浓、边缘淡，给仪表盘一点"能量场"的感觉
        val fan = Path().apply {
            moveTo(center.x, center.y)
            arcTo(Rect(center, trackR), 180f, 180f, false)
            close()
        }
        drawPath(
            path = fan,
            brush = Brush.radialGradient(
                colors = listOf(
                    scheme.primary.copy(alpha = 0.16f),
                    scheme.primary.copy(alpha = 0.01f)
                ),
                center = center,
                radius = trackR
            )
        )

        // 2. 外圈细弧
        drawArc(
            color = scheme.primary.copy(alpha = 0.28f),
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(center.x - outerR, center.y - outerR),
            size = Size(outerR * 2, outerR * 2),
            style = Stroke(width = radius * 0.010f)
        )

        // 3. 细密刻度
        drawArc(
            color = scheme.primary.copy(alpha = 0.45f),
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(center.x - tickR, center.y - tickR),
            size = Size(tickR * 2, tickR * 2),
            style = Stroke(
                width = radius * 0.075f,
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(radius * 0.011f, radius * 0.024f)
                )
            )
        )

        // 4. 轨道 + 进度弧
        val trackW = radius * 0.020f
        drawArc(
            color = scheme.outline.copy(alpha = 0.16f),
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(center.x - trackR, center.y - trackR),
            size = Size(trackR * 2, trackR * 2),
            style = Stroke(width = trackW, cap = StrokeCap.Round)
        )
        if (fraction > 0.002f) {
            drawArc(
                color = scheme.primary,
                startAngle = 180f,
                sweepAngle = 180f * fraction,
                useCenter = false,
                topLeft = Offset(center.x - trackR, center.y - trackR),
                size = Size(trackR * 2, trackR * 2),
                style = Stroke(width = trackW, cap = StrokeCap.Round)
            )
        }

        // 5. 量程起点的小圆环
        val start = Offset(center.x - trackR, center.y)
        drawCircle(
            color = scheme.primary,
            radius = radius * 0.028f,
            center = start,
            style = Stroke(width = radius * 0.011f)
        )
        drawCircle(color = scheme.primary, radius = radius * 0.010f, center = start)

        // 6. 水滴指针：先在水平方向画好，再整体旋转到目标角度
        rotate(degrees = -(180f - 180f * fraction), pivot = center) {
            val tipX = center.x + radius * 0.62f
            val bulge = radius * 0.062f
            val needle = Path().apply {
                moveTo(tipX, center.y)
                cubicTo(
                    center.x + radius * 0.40f, center.y + bulge,
                    center.x + radius * 0.12f, center.y + bulge,
                    center.x, center.y
                )
                cubicTo(
                    center.x + radius * 0.12f, center.y - bulge,
                    center.x + radius * 0.40f, center.y - bulge,
                    tipX, center.y
                )
                close()
            }
            drawPath(path = needle, color = scheme.primary)
            drawCircle(color = scheme.primary, radius = radius * 0.042f, center = center)
            drawCircle(color = scheme.surface, radius = radius * 0.017f, center = center)
        }
    }
}
