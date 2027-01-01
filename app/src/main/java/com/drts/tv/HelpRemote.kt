package com.drts.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember

/** Пункт справки: плашка клавиши, пояснение и кнопки пульта для подсветки. */
data class HelpRow(val keys: String, val text: String, val btn: Set<String>)

/** Подпись привязки кнопки, как она задана в «Настройки → Управление». */
fun bindText(b: String?): String = when (b) {
    "left" -> "◄"
    "left:long" -> "◄ (долгое)"
    "right" -> "►"
    "right:long" -> "► (долгое)"
    "up" -> "▲"
    "up:long" -> "▲ (долгое)"
    "down" -> "▼"
    "down:long" -> "▼ (долгое)"
    "ok" -> "OK"
    "ok:long" -> "удерж. OK"
    else -> "не назначено"
}

/** Кнопки схемы пульта для подсветки по значению привязки. */
fun bindBtns(b: String?): Set<String> = when {
    b == null || b == "none" -> emptySet()
    b.startsWith("left") -> setOf("left")
    b.startsWith("right") -> setOf("right")
    b.startsWith("up") -> setOf("up")
    b.startsWith("down") -> setOf("down")
    b.startsWith("ok") -> setOf("ok")
    else -> emptySet()
}

private val BIND_HINTS = mapOf(
    "chlist" to "список каналов (◄ — группы, OK/► — каналы группы)",
    "guide" to "гид программ (звук не прерывается)",
    "ok" to "инфо канала (двойное OK — настройки)",
    "detail" to "подробная информация о передаче",
    "historyUp" to "предыдущий канал по истории",
    "historyDown" to "следующий канал по истории",
    "favorites" to "избранное (формируется на основе ваших просмотров)",
    "watchlist" to "список «Посмотреть» (фильмы на потом)",
)

/** Пункты справки «ПЛЕЕР»: переназначаемые кнопки — как настроено, затем постоянные. */
fun helpPlayerRows(binds: Map<String, String>): List<HelpRow> {
    val out = ArrayList<HelpRow>()
    BIND_ACTIONS.forEach { a ->
        val v = binds[a.key] ?: a.def
        if (v == "none") return@forEach
        out += HelpRow(bindText(v), BIND_HINTS[a.key] ?: a.label, bindBtns(v))
    }
    out += HelpRow("OK", "в плашке перемотки — пуск / пауза", setOf("ok"))
    out += HelpRow("◄ ►", "из инфо-плашки — плашка перемотки", setOf("left", "right"))
    out += HelpRow("◄ ►", "в перемотке — шаг ±10 с (удержание — быстрее)", setOf("left", "right"))
    out += HelpRow("▲", "в инфо-плашке — подробное описание передачи", setOf("up"))
    out += HelpRow("▼", "в перемотке — назад к инфо-плашке", setOf("down"))
    out += HelpRow("двойное OK", "настройки", setOf("ok"))
    out += HelpRow("BACK", "закрыть список / инфо / описание · в архиве — вернуться в эфир", setOf("back"))
    out += HelpRow("долгий BACK", "выход из приложения", setOf("back"))
    return out
}

private val HELP_GUIDE_ROWS = listOf(
    HelpRow("↑ ↓", "канал (в списке передач — передача)", setOf("up", "down")),
    HelpRow("►", "к передачам выбранного канала", setOf("right")),
    HelpRow("◄ ►", "влево / вправо: категории → каналы → передачи", setOf("left")),
    HelpRow("OK", "смотреть канал · архивную передачу — из архива", setOf("ok")),
    HelpRow("удерж. OK", "подробное описание передачи", setOf("ok")),
    HelpRow("BACK", "закрыть гид (к плееру)", setOf("back")),
)

/** Все пункты справки одним списком (индекс = позиция выделения). */
fun helpFlat(binds: Map<String, String>): List<HelpRow> = helpPlayerRows(binds) + HELP_GUIDE_ROWS

/** Справка по кнопкам пульта с рисунком пульта Mi TV / Mi Box (Android TV). */
@Composable
fun RemoteHelpOverlay(
    osdA: Float = 1f, sel: Int = -1, binds: Map<String, String> = emptyMap(),
    preset: RemotePreset = REMOTE_PRESETS[0]
) {
    // списки и подсветка не пересобираются на каждое перемещение выделения
    val groups = remember(binds) { listOf("ПЛЕЕР" to helpPlayerRows(binds), "ГИД (телегид)" to HELP_GUIDE_ROWS) }
    val flat = remember(groups) { groups.flatMap { it.second } }
    val hl = remember(flat, sel) { flat.getOrNull(sel)?.btn ?: emptySet() }
    val sc = rememberScrollState()
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 26.dp.toPx() }.toInt()
    val viewH = with(androidx.compose.ui.platform.LocalDensity.current) { 520.dp.toPx() }.toInt()
    // на 720p часть строк не помещалась — держим выделение в видимой области
    LaunchedEffect(sel, rowPx) {
        if (sel < 0) return@LaunchedEffect
        val target = (sel * rowPx - viewH / 2 + rowPx).coerceIn(0, sc.maxValue)
        sc.animateScrollTo(target)
    }
    // как остальные OSD-плашки: снизу, радиус 14 dp, фон панели с прозрачностью OSD, без затемнения экрана
    Box(
        Modifier.fillMaxSize().padding(bottom = 76.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Row(
            Modifier
                .wrapContentSize(Alignment.BottomCenter)
                .padding(horizontal = 24.dp)
                .clip(Ui.shape(14.dp)).background(C.Panel.copy(alpha = 0.90f * osdA))
                .border(1.dp, C.Border, Ui.shape(14.dp))
                .padding(horizontal = 26.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(sc)) {
                var idx = 0
                groups.forEachIndexed { gi, (title, rows) ->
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
                    "Справка по кнопкам пульта · BACK / OK — закрыть",
                    color = C.Text2.copy(alpha = 0.6f), fontSize = 12.sp
                )
            }
            Spacer(Modifier.width(34.dp))
            TvRemote(hl, preset)
        }
    }
}

@Composable
private fun HelpRowView(r: HelpRow, sel: Boolean) {
    Row(
        Modifier
            .clip(Ui.shape(8.dp))
            .background(if (sel) C.Accent.copy(alpha = 0.20f) else Color.Transparent)
            .then(if (sel) Modifier.border(1.dp, C.Accent, Ui.shape(8.dp)) else Modifier)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            r.keys,
            color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier
                .width(108.dp)
                .clip(Ui.shape(6.dp))
                .background(if (sel) C.Accent.copy(alpha = 0.35f) else C.Panel2)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(r.text, color = if (sel) C.Text else C.Text2, fontSize = 14.sp)
    }
}

/** Схема пульта для «Настройки → Управление» и справки — в зависимости от выбранной схемы. */
@Composable
fun RemoteScheme(hl: Set<String>, preset: RemotePreset = REMOTE_PRESETS[0]) { TvRemote(hl, preset) }

@Composable
private fun TvRemote(hl: Set<String>, p: RemotePreset) {
    val gtv = p.key.startsWith("gtv")
    val body = if (gtv) Color(0xFF23272C) else Color(0xFF1B1D21)
    val key = if (gtv) Color(0xFF14171B) else Color(0xFF0E1013)
    // края корпуса всегда скруглены — даже если в оформлении включены «прямые углы»
    val shape = RoundedCornerShape(if (gtv) 34.dp else 26.dp)
    Column(
        Modifier
            .width(112.dp)
            .clip(shape)
            .background(body)
            .border(2.dp, C.Border, shape)
            .padding(vertical = 13.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (gtv) {
            // Google TV: питание и микрофон в одном ряду
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PowerBtn(hl)
                MicBtn(hl, key)
            }
        } else {
            // Mi TV: питание сверху, микрофон под ним
            PowerBtn(hl)
            Spacer(Modifier.height(5.dp))
            MicBtn(hl, key)
        }
        Spacer(Modifier.height(8.dp))
        Dpad(hl, body)
        if (p.digits) {
            Spacer(Modifier.height(8.dp))
            NumPad(key)
        }
        Spacer(Modifier.height(10.dp))
        val navKeys = if (gtv) listOf("back", "home") else listOf("menu", "back", "home")
        Box(contentAlignment = Alignment.Center) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                navKeys.forEach { k ->
                    val sym = when (k) {
                        "menu" -> "☰"
                        "back" -> "←"
                        else -> if (gtv) "⌂" else "○"
                    }
                    RemoteButton(sym, 26)
                }
            }
            BtnRowGlow(hl, navKeys)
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
        Text(
            if (gtv) "Google TV" else "mi",
            color = C.Text2.copy(alpha = 0.45f), fontSize = if (gtv) 9.sp else 12.sp, fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PowerBtn(hl: Set<String>) {
    Halo(26.dp, "power" in hl) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(Color(0xFF4E1B1B)), contentAlignment = Alignment.Center) {
            PowerIcon(Color(0xFFFF7A6B), 15.dp)
        }
    }
}

@Composable
private fun MicBtn(hl: Set<String>, key: Color) {
    Halo(26.dp, "mic" in hl) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(key), contentAlignment = Alignment.Center) {
            Text("🎙", color = Color(0xFF4FA3FF), fontSize = 12.sp)
        }
    }
}

/** Круглый D-pad с центральной кнопкой OK. */
@Composable
private fun Dpad(hl: Set<String>, body: Color) {
    val key = Color(0xFF0E1013)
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
        DpadGlow(hl)
    }
}

/** Цифровой блок 3×4 (1–9, 0) — для схем с цифрами. */
@Composable
private fun NumPad(key: Color) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("0"))
    Column(verticalArrangement = Arrangement.spacedBy(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                r.forEach { d ->
                    Box(
                        Modifier.size(26.dp).clip(CircleShape).background(key),
                        contentAlignment = Alignment.Center
                    ) { Text(d, color = C.Accent.copy(alpha = 0.85f), fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }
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

/** Ореолы на ряду навигационных кнопок (рисуются поверх, размер ряда не меняют). */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.BtnRowGlow(hl: Set<String>, keys: List<String>) {
    if (hl.none { it in keys }) return
    androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
        // кнопки 26 dp с зазором 8 dp → шаг 34 dp, центр первой — 13 dp
        val totalDp = keys.size * 26f + (keys.size - 1) * 8f
        val u = this.size.width / totalDp
        val cy = this.size.height / 2f
        val rad = 16f * u
        keys.forEachIndexed { i, k ->
            if (k !in hl) return@forEachIndexed
            val cx = (i * 34f + 13f) * u
            drawCircle(
                brush = androidx.compose.ui.graphics.Brush.radialGradient(
                    listOf(C.Accent.copy(alpha = 0.90f), C.Accent.copy(alpha = 0.25f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(cx, cy), radius = rad
                ),
                radius = rad, center = androidx.compose.ui.geometry.Offset(cx, cy)
            )
        }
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
