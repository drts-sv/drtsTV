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

/** Справка по кнопкам пульта с рисунком пульта Xiaomi (наложение поверх настроек). */
@Composable
fun RemoteHelpOverlay() {
    Box(
        Modifier.fillMaxSize().background(C.Scrim).padding(horizontal = 32.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Panel)
                .border(1.dp, C.Border, RoundedCornerShape(18.dp)).padding(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            XiaomiRemote()
            Spacer(Modifier.width(28.dp))
            Column(Modifier.weight(1f)) {
                Text("Кнопки пульта", color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(9.dp))
                HelpBlock(
                    "ГИД (телегид)",
                    listOf(
                        "↑ ↓" to "выбор канала",
                        "►" to "передачи выбранного канала",
                        "OK" to "смотреть канал",
                        "удерж. OK" to "подробное описание передачи",
                        "BACK" to "категории каналов и настройки",
                    )
                )
                Spacer(Modifier.height(9.dp))
                HelpBlock(
                    "ПЛЕЕР",
                    listOf(
                        "↑ ↓" to "переключение канала (вперёд / назад)",
                        "►" to "список каналов",
                        "◄" to "гид программ (звук не прерывается)",
                        "OK" to "показать / скрыть информацию",
                        "удерж. OK" to "подробное описание передачи",
                        "0–9" to "номер канала",
                        "BACK" to "закрыть список / инфо",
                        "долгий BACK" to "выход из приложения",
                    )
                )
                Spacer(Modifier.height(10.dp))
                Text("OK / BACK — закрыть", color = C.Text2.copy(alpha = 0.6f), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun HelpBlock(title: String, rows: List<Pair<String, String>>) {
    Text(title, color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(4.dp))
    rows.forEach { (k, v) ->
        Row(Modifier.padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                k,
                color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .width(88.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(C.Panel2)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
            Spacer(Modifier.width(12.dp))
            Text(v, color = C.Text2, fontSize = 12.sp)
        }
    }
}

/** Схема пульта Xiaomi: питание, круг D-pad с OK, BACK / HOME / MENU, громкость и цифры. */
@Composable
private fun XiaomiRemote() {
    val body = Color(0xFF23272D)
    Column(
        Modifier
            .width(182.dp)
            .clip(RoundedCornerShape(40.dp))
            .background(body)
            .border(2.dp, C.Border, RoundedCornerShape(46.dp))
            .padding(vertical = 12.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // питание (красная кнопка сверху)
        Box(Modifier.fillMaxWidth().padding(end = 16.dp), contentAlignment = Alignment.CenterEnd) {
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(Color(0xFF5A1E1E)),
                contentAlignment = Alignment.Center
            ) { Text("P", color = Color(0xFFFF6B6B), fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(6.dp))
        // круг D-pad: стрелки + OK
        Box(
            Modifier.size(126.dp).clip(CircleShape).background(Color(0xFF181B20)),
            contentAlignment = Alignment.Center
        ) {
            Text("▲", color = C.Accent, fontSize = 18.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp))
            Text("▼", color = C.Accent, fontSize = 18.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp))
            Text("◄", color = C.Accent, fontSize = 18.sp, modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp))
            Text("►", color = C.Accent, fontSize = 18.sp, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp))
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(C.Accent),
                contentAlignment = Alignment.Center
            ) { Text("OK", color = C.OnAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(9.dp))
        // три круглые кнопки: BACK, HOME, MENU
        Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            RemoteButton("◄", "BACK")
            RemoteButton("⌂", "HOME")
            RemoteButton("☰", "МЕНЮ")
        }
        Spacer(Modifier.height(9.dp))
        // громкость
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xFF181B20)).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
        ) {
            Text("−", color = C.Text2, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("громкость", color = C.Text2.copy(alpha = 0.7f), fontSize = 10.sp)
            Text("+", color = C.Text2, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        // цифры
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("1", "2", "3").forEach { Digit(it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("4", "5", "6").forEach { Digit(it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("7", "8", "9").forEach { Digit(it) }
            }
            Digit("0")
        }
    }
}

@Composable
private fun RemoteButton(symbol: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF181B20)),
            contentAlignment = Alignment.Center
        ) { Text(symbol, color = C.Accent, fontSize = 13.sp) }
        Spacer(Modifier.height(3.dp))
        Text(label, color = C.Text2, fontSize = 9.sp)
    }
}

@Composable
private fun Digit(d: String) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF181B20)),
        contentAlignment = Alignment.Center
    ) { Text(d, color = C.Text2, fontSize = 11.sp, fontWeight = FontWeight.Medium) }
}
