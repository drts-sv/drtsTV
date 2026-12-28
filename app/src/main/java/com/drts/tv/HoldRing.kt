package com.drts.tv

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Круглый прогресс долгого нажатия: кольцо заполняется, пока кнопка зажата,
 * внутри — пиктограмма действия, которое сработает по завершении.
 * BACK (выход) ведёт MainActivity через [BackHub.holdAt], остальные долгие
 * нажатия — через [HoldRing.show] / [HoldRing.hide].
 */
object HoldRing {
    var action by mutableStateOf<String?>(null)
    var startedAt by mutableLongStateOf(0L)
    var durMs by mutableLongStateOf(480L)

    fun show(act: String, dur: Long = 480L) {
        action = act
        durMs = dur
        startedAt = SystemClock.uptimeMillis()
    }

    fun hide() {
        action = null
        startedAt = 0L
    }

    fun label(act: String): String = when (act) {
        "exit" -> "Удерживайте BACK для выхода"
        "favorites" -> "Избранное"
        "guide" -> "Гид передач"
        "info" -> "Плашка канала"
        "ok" -> "Плашка канала"
        "detail" -> "Описание передачи"
        "chlist" -> "Список каналов"
        "historyUp", "historyDown" -> "История каналов"
        "watchlist" -> "Посмотреть"
        else -> ""
    }
}

/** Глобальный слой колец удержания: показывается поверх любого экрана. */
@Composable
fun LongPressRingOverlay() {
    val backAt = BackHub.holdAt
    // кольцо выхода — только когда удерживают BACK и в плеере нет открытых окон
    val exiting = backAt != 0L && BackHub.canExit
    val act = if (exiting) "exit" else if (backAt == 0L) HoldRing.action else null
    val at = if (exiting) backAt else HoldRing.startedAt
    val dur = if (exiting) BackHub.HOLD_MS else HoldRing.durMs
    if (act == null || at == 0L) return
    val big = act == "exit"
    // прогресс считаем напрямую от времени нажатия — кольцо всегда точно совпадает с таймером
    var tick by remember(act, at) { mutableLongStateOf(at) }
    LaunchedEffect(act, at) {
        while (true) {
            tick = SystemClock.uptimeMillis()
            if (tick - at >= dur + 40L) break
            delay(16)
        }
    }
    val prog = ((tick - at).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
    // первые 1/3 времени удержания кольцо не показываем
    if (prog < 1f / 3f) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val ringSize = if (big) 104.dp else 84.dp
            Box(Modifier.size(ringSize), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.minDimension
                    val sw = w * 0.085f
                    val r = (w - sw) / 2f
                    val c = Offset(size.width / 2f, size.height / 2f)
                    drawCircle(Color(0xFF22303F), r, c, style = Stroke(sw))
                    drawArc(
                        color = C.Accent,
                        startAngle = -90f,
                        sweepAngle = 360f * prog,
                        useCenter = false,
                        topLeft = Offset(c.x - r, c.y - r),
                        size = Size(r * 2f, r * 2f),
                        style = Stroke(sw, cap = StrokeCap.Round)
                    )
                }
                ActionGlyph(act, C.Text, if (big) 40.dp else 32.dp)
            }
            val lbl = HoldRing.label(act)
            if (lbl.isNotEmpty()) {
                CaptionAccent(lbl, 18.sp, Modifier.padding(top = 12.dp))
            }
        }
    }
}

/** Подпись без плашки: цвет акцента с тонкой тёмной обводкой — читается на любом фоне. */
@Composable
fun CaptionAccent(text: String, fontSize: androidx.compose.ui.unit.TextUnit = 18.sp, modifier: Modifier = Modifier) {
    Box(modifier) {
        Text(
            text,
            style = TextStyle(
                drawStyle = Stroke(width = 4f),
                shadow = Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 2f), 8f)
            ),
            color = Color(0xFF0B0D10),
            fontSize = fontSize, fontWeight = FontWeight.SemiBold
        )
        Text(
            text,
            color = C.Accent,
            fontSize = fontSize, fontWeight = FontWeight.SemiBold
        )
    }
}

/** Пиктограмма действия внутри кольца. */
@Composable
fun ActionGlyph(act: String, color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.minDimension
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val sw = w * 0.1f
        when (act) {
            "exit" -> {
                // символ питания: разомкнутая сверху дуга + вертикальная черта
                val r = w * 0.38f
                drawArc(
                    color, startAngle = -52f, sweepAngle = 284f, useCenter = false,
                    topLeft = Offset(cx - r, cy - r + w * 0.04f), size = Size(r * 2f, r * 2f),
                    style = Stroke(sw, cap = StrokeCap.Round)
                )
                drawLine(
                    color, Offset(cx, cy - w * 0.42f), Offset(cx, cy - w * 0.02f),
                    sw, cap = StrokeCap.Round
                )
            }
            "favorites" -> {
                val rOut = w * 0.46f
                val rIn = w * 0.19f
                val path = Path()
                for (i in 0 until 10) {
                    val ang = (-90f + i * 36f) * Math.PI.toFloat() / 180f
                    val rr = if (i % 2 == 0) rOut else rIn
                    val x = cx + rr * kotlin.math.cos(ang)
                    val y = cy + rr * kotlin.math.sin(ang)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                drawPath(path, color)
            }
            "guide" -> {
                val l = cx - w * 0.38f
                val t = cy - w * 0.28f
                val bw = w * 0.76f
                val bh = w * 0.7f
                drawRoundRect(
                    color, Offset(l, t), Size(bw, bh), style = Stroke(sw)
                )
                drawLine(color, Offset(l, t + bh * 0.3f), Offset(l + bw, t + bh * 0.3f), sw)
                drawLine(color, Offset(cx - w * 0.18f, t - w * 0.12f), Offset(cx - w * 0.18f, t + w * 0.06f), sw, cap = StrokeCap.Round)
                drawLine(color, Offset(cx + w * 0.18f, t - w * 0.12f), Offset(cx + w * 0.18f, t + w * 0.06f), sw, cap = StrokeCap.Round)
            }
            "info", "ok", "detail" -> {
                val r = w * 0.4f
                drawCircle(color, r, Offset(cx, cy), style = Stroke(sw))
                drawLine(color, Offset(cx, cy - w * 0.14f), Offset(cx, cy + w * 0.24f), sw, cap = StrokeCap.Round)
                drawCircle(color, sw * 0.72f, Offset(cx, cy - w * 0.3f))
            }
            "chlist" -> {
                for (i in -1..1) {
                    val y = cy + i * w * 0.28f
                    drawLine(color, Offset(cx - w * 0.38f, y), Offset(cx + w * 0.38f, y), sw, cap = StrokeCap.Round)
                }
            }
            "watchlist" -> {
                // глаз со зрачком и тремя ресничками — та же геометрия, что EyeIcon
                val ecy = cy + w * 0.06f
                val rx = w * 0.43f
                val ry = w * 0.29f
                val tl = Offset(cx - rx, ecy - ry)
                val sz2 = Size(rx * 2f, ry * 2f)
                drawArc(color, 180f, 180f, false, topLeft = tl, size = sz2, style = Stroke(sw, cap = StrokeCap.Round))
                drawArc(color, 0f, 180f, false, topLeft = tl, size = sz2, style = Stroke(sw, cap = StrokeCap.Round))
                drawCircle(color, ry * 0.46f, Offset(cx, ecy))
                val lash = w * 0.15f
                drawLine(color, Offset(cx, ecy - ry), Offset(cx, ecy - ry - lash), sw, cap = StrokeCap.Round)
                drawLine(color, Offset(cx - rx * 0.52f, ecy - ry * 0.80f), Offset(cx - rx * 0.68f, ecy - ry * 0.80f - lash), sw, cap = StrokeCap.Round)
                drawLine(color, Offset(cx + rx * 0.52f, ecy - ry * 0.80f), Offset(cx + rx * 0.68f, ecy - ry * 0.80f - lash), sw, cap = StrokeCap.Round)
            }
            "historyUp", "historyDown" -> {
                val r = w * 0.4f
                drawCircle(color, r, Offset(cx, cy), style = Stroke(sw))
                drawLine(color, Offset(cx, cy), Offset(cx, cy - r * 0.6f), sw, cap = StrokeCap.Round)
                drawLine(color, Offset(cx, cy), Offset(cx + r * 0.45f, cy + r * 0.2f), sw, cap = StrokeCap.Round)
            }
            else -> {
                drawCircle(color, w * 0.16f, Offset(cx, cy), style = Stroke(sw))
            }
        }
    }
}
