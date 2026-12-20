package com.drts.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Пункт справки: плашка клавиши, пояснение и кнопки пульта для подсветки. */
data class HelpRow(val keys: String, val text: String, val btn: Set<String>)

val HELP_GROUPS: List<Pair<String, List<HelpRow>>> = listOf(
    "ПЛЕЕР" to listOf(
        HelpRow("↑ ↓", "канал по истории просмотров", setOf("up", "down")),
        HelpRow("►", "список каналов (переназначается)", setOf("right")),
        HelpRow("► (долгое)", "избранное — чаще всего просматриваемые (до 10)", setOf("right")),
        HelpRow("список: ◄ / OK", "◄ — группы (↑↓ выбор, OK или ► — каналы группы)", setOf("left", "ok")),
        HelpRow("◄ (долгое)", "гид программ (звук не прерывается)", setOf("left")),
        HelpRow("OK", "показать / скрыть информацию", setOf("ok")),
        HelpRow("двойное OK", "подсказка по кнопкам и параметры", setOf("ok")),
        HelpRow("удерж. OK", "подробное описание передачи", setOf("ok")),
        HelpRow("0–9", "номер канала", emptySet()),
        HelpRow("Настройки → Управление", "любая кнопка на любое действие", emptySet()),
        HelpRow("BACK", "закрыть список / инфо / описание", setOf("back")),
        HelpRow("архив: ▲ ◄ ►", "▲ — плашка перемотки, ◄ назад / ► вперёд (шаг — в «Управление»), ☰ — гид, BACK — эфир", setOf("up", "left", "right")),
        HelpRow("долгий BACK", "выход из приложения", setOf("back")),
    ),
    "ГИД (телегид)" to listOf(
        HelpRow("↑ ↓", "выбор канала", setOf("up", "down")),
        HelpRow("►", "передачи выбранного канала", setOf("right")),
        HelpRow("OK", "смотреть канал", setOf("ok")),
        HelpRow("удерж. OK", "подробное описание передачи", setOf("ok")),
        HelpRow("◄", "категории (группы) каналов", setOf("left")),
        HelpRow("BACK", "закрыть гид (к плееру)", setOf("back")),
    ),
)

/** Все пункты справки одним списком (индекс = позиция выделения). */
val HELP_FLAT: List<HelpRow> = HELP_GROUPS.flatMap { it.second }

/** Справка по кнопкам пульта с рисунком пульта Mi TV / Mi Box (Android TV). */
@Composable
fun RemoteHelpOverlay(osdA: Float = 1f, sel: Int = -1) {
    val hl = HELP_FLAT.getOrNull(sel)?.btn ?: emptySet()
    // как остальные OSD-плашки: снизу, радиус 14 dp, фон панели с прозрачностью OSD, без затемнения экрана
    Box(
        Modifier.fillMaxSize().padding(bottom = 76.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Row(
            Modifier
                .wrapContentSize(Alignment.BottomCenter)
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(14.dp)).background(C.Panel.copy(alpha = 0.90f * osdA))
                .border(1.dp, C.Border, RoundedCornerShape(14.dp))
                .padding(horizontal = 26.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                var idx = 0
                HELP_GROUPS.forEachIndexed { gi, (title, rows) ->
                    if (gi > 0) Spacer(Modifier.height(8.dp))
                    Text(title, color = C.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    rows.forEach { r ->
                        HelpRowView(r, sel = sel == idx)
                        idx += 1
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "↑↓ — выбор пункта · ◄► — Параметры / Закрыть · OK — нажать · BACK — закрыть",
                    color = C.Text2.copy(alpha = 0.6f), fontSize = 12.sp
                )
            }
            Spacer(Modifier.width(34.dp))
            MiTvRemote(hl)
        }
    }
}

@Composable
private fun HelpRowView(r: HelpRow, sel: Boolean) {
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (sel) C.Accent.copy(alpha = 0.20f) else Color.Transparent)
            .then(if (sel) Modifier.border(1.dp, C.Accent, RoundedCornerShape(8.dp)) else Modifier)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            r.keys,
            color = if (sel) C.Text else C.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier
                .width(108.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (sel) C.Accent.copy(alpha = 0.35f) else C.Panel2)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(r.text, color = if (sel) C.Text else C.Text2, fontSize = 14.sp)
    }
}

/** Схема пульта Mi TV: питание, микрофон, круглый D-pad, mi / BACK / HOME, громкость. */
@Composable
private fun MiTvRemote(hl: Set<String>) {
    val body = Color(0xFF1B1D21)
    val key = Color(0xFF0E1013)
    Column(
        Modifier
            .width(112.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(body)
            .border(2.dp, C.Border, RoundedCornerShape(30.dp))
            .padding(vertical = 13.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // питание (красное)
        Halo(26.dp, hl.any { it == "power" }) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(Color(0xFF4E1B1B)), contentAlignment = Alignment.Center) {
                PowerIcon(Color(0xFFFF7A6B), 15.dp)
            }
        }
        Spacer(Modifier.height(5.dp))
        // микрофон (синий)
        Halo(26.dp, "mic" in hl) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(key), contentAlignment = Alignment.Center) {
                Text("🎙", color = Color(0xFF4FA3FF), fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        // круг D-pad с центральной кнопкой
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(94.dp).clip(CircleShape).background(key).border(1.dp, C.Border, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("▲", color = if ("up" in hl) C.Text else C.Accent.copy(alpha = 0.65f), fontSize = 11.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp))
                Text("▼", color = if ("down" in hl) C.Text else C.Accent.copy(alpha = 0.65f), fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp))
                Text("◄", color = if ("left" in hl) C.Text else C.Accent.copy(alpha = 0.65f), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp))
                Text("►", color = if ("right" in hl) C.Text else C.Accent.copy(alpha = 0.65f), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp))
                Halo(40.dp, "ok" in hl) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(body).border(if ("ok" in hl) 2.dp else 1.dp, if ("ok" in hl) C.Accent else C.Border, CircleShape),
                        contentAlignment = Alignment.Center
                    ) { Text("OK", color = C.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                }
            }
            // ореолы на направлениях D-pad
            DpadGlow(hl)
        }
        Spacer(Modifier.height(10.dp))
        // ряд: МЕНЮ · BACK · HOME
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Halo(26.dp, "menu" in hl) { RemoteButton("☰", 26) }
            Halo(26.dp, "back" in hl) { RemoteButton("←", 26) }
            Halo(26.dp, "home" in hl) { RemoteButton("○", 26) }
        }
        Spacer(Modifier.height(10.dp))
        // вертикальная клавиша громкости
        Column(
            Modifier.width(30.dp).clip(RoundedCornerShape(15.dp)).background(key),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("+", color = C.Text2, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 5.dp))
            Spacer(Modifier.height(16.dp))
            Text("−", color = C.Text2, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 5.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text("mi", color = C.Text2.copy(alpha = 0.45f), fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** Светящийся ореол вокруг выделенной кнопки: фиксированный размер, чтобы схема не «прыгала». */
@Composable
private fun Halo(size: androidx.compose.ui.unit.Dp, on: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.size(size + 12.dp), contentAlignment = Alignment.Center) {
        if (on) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val r = this.size.minDimension / 2f
                drawCircle(
                    brush = androidx.compose.ui.graphics.Brush.radialGradient(
                        listOf(C.Accent.copy(alpha = 0.85f), C.Accent.copy(alpha = 0.22f), Color.Transparent),
                        center = center, radius = r
                    ),
                    radius = r, center = center
                )
            }
        }
        content()
    }
}

/** Ореолы на стрелках D-pad (▲ ▼ ◄ ►), вынесены в слой поверх круга. */
@Composable
private fun DpadGlow(hl: Set<String>) {
    if (hl.none { it == "up" || it == "down" || it == "left" || it == "right" }) return
    androidx.compose.foundation.Canvas(Modifier.size(94.dp)) {
        val d = this.size.minDimension
        val c = center
        val off = d * 0.30f
        val rad = d * 0.17f
        fun glow(x: Float, y: Float) {
            drawCircle(
                brush = androidx.compose.ui.graphics.Brush.radialGradient(
                    listOf(C.Accent.copy(alpha = 0.90f), C.Accent.copy(alpha = 0.25f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(x, y), radius = rad
                ),
                radius = rad, center = androidx.compose.ui.geometry.Offset(x, y)
            )
        }
        if ("up" in hl) glow(c.x, c.y - off)
        if ("down" in hl) glow(c.x, c.y + off)
        if ("left" in hl) glow(c.x - off, c.y)
        if ("right" in hl) glow(c.x + off, c.y)
    }
}

/** Иконка питания: разомкнутое кольцо + вертикальная черта сверху (без шрифтовых глифов). */
@Composable
private fun PowerIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.minDimension
        val sw = w * 0.11f
        val r = w * 0.34f
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f + w * 0.05f
        drawArc(
            color = color, startAngle = -60f, sweepAngle = 300f, useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(cx - r, cy - r),
            size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = sw,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        )
        drawLine(
            color = color,
            start = androidx.compose.ui.geometry.Offset(cx, cy - r * 1.5f),
            end = androidx.compose.ui.geometry.Offset(cx, cy - r * 0.1f),
            strokeWidth = sw,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

@Composable
private fun RemoteButton(symbol: String, size: Int = 26) {
    // тот же размер, что у круглых кнопок питания/микрофона
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Color(0xFF181B20)),
        contentAlignment = Alignment.Center
    ) { Text(symbol, color = C.Accent, fontSize = 12.sp) }
}
