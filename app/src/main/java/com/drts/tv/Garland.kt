package com.drts.tv

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Новогодняя гирлянда в верхней части экрана: провод провисает дугами,
 * лампочки светятся и мягко мерцают. Декоративная, фокус не забирает.
 */
@Composable
fun GarlandStrip(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "garland")
    val t by transition.animateFloat(
        initialValue = 0f, targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "twinkle",
    )

    val bulbs = listOf(
        Color(0xFFFF4D4D), Color(0xFFFFD24D), Color(0xFF4DFF88), Color(0xFF4DA6FF),
        Color(0xFFFF6FD8), Color(0xFFFFF4D0), Color(0xFFFF8A3D), Color(0xFF5FE8FF),
    )

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val top = h * 0.10f
        val sag = h * 0.52f
        val segs = 3
        val segW = w / segs

        // Провод: дуги с провисом между тремя точками крепления.
        val wire = Path()
        wire.moveTo(0f, top)
        for (s in 0 until segs) {
            val x0 = segW * s
            val x1 = segW * (s + 1)
            wire.quadraticBezierTo(
                (x0 + x1) / 2f, top + sag * 1.9f,
                x1, top,
            )
        }
        drawPath(
            wire,
            color = Color(0xFF0A0E12).copy(alpha = 0.92f),
            style = Stroke(width = h * 0.035f, cap = StrokeCap.Round),
        )

        // Лампочки: шаг по горизонтали, высота считается по той же дуге провиса.
        val n = (w / 34.dp.toPx()).toInt().coerceIn(12, 32)
        for (i in 0 until n) {
            val fx = (i + 0.5f) / n
            val seg = (fx * segs).toInt().coerceAtMost(segs - 1)
            val u = (fx * segs).toFloat() - seg
            // Парабола провиса: 4u(1-u), максимум 1 в середине сегмента.
            val dip = 4f * u * (1f - u)
            val x = fx * w
            val y = top + sag * (dip * 0.92f) + h * 0.16f

            val base = bulbs[i % bulbs.size]
            val phase = i * 0.9f
            val k = (0.78f + 0.22f * sin(t + phase)).coerceIn(0f, 1f)
            val r = h * 0.115f

            // Большой мягкий ореол (боке).
            val glowR = h * 0.70f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(base.copy(alpha = 0.26f * k), base.copy(alpha = 0.08f * k), Color.Transparent),
                    center = Offset(x, y),
                    radius = glowR,
                ),
                radius = glowR,
                center = Offset(x, y),
            )

            // Яркое ядро лампочки.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.95f * k), base.copy(alpha = 0.95f * k), base.copy(alpha = 0.55f * k)),
                    center = Offset(x, y),
                    radius = r * 1.15f,
                ),
                radius = r,
                center = Offset(x, y),
            )

            // Патрон-держатель под проводом.
            drawLine(
                color = Color(0xFF0A0E12),
                start = Offset(x, y - r * 2.1f),
                end = Offset(x, y - r * 1.05f),
                strokeWidth = h * 0.045f,
                cap = StrokeCap.Round,
            )
        }

        // Пара дальних размытых огоньков для глубины, как на фото.
        for (j in 0 until 4) {
            val x = w * (0.12f + 0.27f * j)
            val y = h * (0.24f + 0.05f * ((j % 2) * 2 - 1))
            val c = bulbs[(j * 2 + 1) % bulbs.size]
            val rr = h * (0.28f + 0.06f * (j % 2))
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(c.copy(alpha = 0.18f + 0.08f * sin(t + j)), Color.Transparent),
                    center = Offset(x, y),
                    radius = rr,
                ),
                radius = rr,
                center = Offset(x, y),
            )
        }
    }
}

/** Удобная обёртка: полоса гирлянды на всю ширину заданной высоты. */
@Composable
fun GarlandBand(heightDp: Int = 46) {
    GarlandStrip(Modifier.fillMaxWidth().height(heightDp.dp))
}
