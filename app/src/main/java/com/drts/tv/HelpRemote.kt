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

/** Справка по кнопкам пульта с рисунком пульта Mi TV / Mi Box (Android TV). */
@Composable
fun RemoteHelpOverlay(osdA: Float = 1f) {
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
                HelpBlock(
                    "ПЛЕЕР",
                    listOf(
                        "↑ ↓" to "канал по истории просмотров",
                        "►" to "список каналов (переназначается)",
                        "► (долгое)" to "избранное — чаще всего просматриваемые (до 10)",
                        "список: ◄ / OK" to "◄ — группы (↑↓ выбор, OK или ► — каналы группы)",
                        "◄ (долгое)" to "гид программ (звук не прерывается)",
                        "OK" to "показать / скрыть информацию",
                        "двойное OK" to "подсказка по кнопкам и параметры",
                        "удерж. OK" to "подробное описание передачи",
                        "0–9" to "номер канала",
                        "Настройки → Управление" to "любая кнопка на любое действие",
                        "BACK" to "закрыть список / инфо / описание",
                        "архив: ▲ ◄ ►" to "▲ — плашка перемотки, ◄ назад / ► вперёд (шаг — в «Управление»), ☰ — гид, BACK — эфир",
                        "долгий BACK" to "выход из приложения",
                    )
                )
                Spacer(Modifier.height(8.dp))
                HelpBlock(
                    "ГИД (телегид)",
                    listOf(
                        "↑ ↓" to "выбор канала",
                        "►" to "передачи выбранного канала",
                        "OK" to "смотреть канал",
                        "удерж. OK" to "подробное описание передачи",
                        "◄" to "категории (группы) каналов",
                        "BACK" to "закрыть гид (к плееру)",
                    )
                )
                Spacer(Modifier.height(8.dp))
                Text("← → — выбор кнопки · OK — нажать · BACK — закрыть", color = C.Text2.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            Spacer(Modifier.width(34.dp))
            MiTvRemote()
        }
    }
}

@Composable
private fun HelpBlock(title: String, rows: List<Pair<String, String>>) {
    Text(title, color = C.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(4.dp))
    rows.forEach { (k, v) ->
        Row(Modifier.padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                k,
                color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .width(108.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(C.Panel2)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
            Spacer(Modifier.width(12.dp))
            Text(v, color = C.Text2, fontSize = 14.sp)
        }
    }
}

/** Схема пульта Mi TV (по фото): питание, микрофон, круглый D-pad, mi / BACK / HOME, громкость. */
@Composable
private fun MiTvRemote() {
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
        Box(Modifier.size(26.dp).clip(CircleShape).background(Color(0xFF4E1B1B)), contentAlignment = Alignment.Center) {
            PowerIcon(Color(0xFFFF7A6B), 15.dp)
        }
        Spacer(Modifier.height(5.dp))
        // микрофон (синий)
        Box(Modifier.size(24.dp).clip(CircleShape).background(key), contentAlignment = Alignment.Center) {
            Text("🎙", color = Color(0xFF4FA3FF), fontSize = 11.sp)
        }
        Spacer(Modifier.height(8.dp))
        // круг D-pad с центральной кнопкой
        Box(
            Modifier.size(94.dp).clip(CircleShape).background(key).border(1.dp, C.Border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text("▲", color = C.Accent.copy(alpha = 0.65f), fontSize = 11.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp))
            Text("▼", color = C.Accent.copy(alpha = 0.65f), fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp))
            Text("◄", color = C.Accent.copy(alpha = 0.65f), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp))
            Text("►", color = C.Accent.copy(alpha = 0.65f), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp))
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(body).border(1.dp, C.Border, CircleShape),
                contentAlignment = Alignment.Center
            ) { Text("OK", color = C.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(10.dp))
        // ряд: МЕНЮ · BACK · HOME
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RemoteButton("☰")
            RemoteButton("←")
            RemoteButton("○")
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
private fun RemoteButton(symbol: String, label: String = "") {
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF181B20)),
        contentAlignment = Alignment.Center
    ) { Text(symbol, color = C.Accent, fontSize = 13.sp) }
}

@Composable
private fun Digit(d: String) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF181B20)),
        contentAlignment = Alignment.Center
    ) { Text(d, color = C.Text2, fontSize = 11.sp, fontWeight = FontWeight.Medium) }
}
