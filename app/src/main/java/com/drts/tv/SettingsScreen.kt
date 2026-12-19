package com.drts.tv

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private fun fmtUpd(ms: Long): String =
    if (ms > 0) SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ms)) else "не загружался"

/** Настройки: разделы слева (Плейлист и EPG / Оформление / Помощь), карточки справа. */
@Composable
fun SettingsScreen(model: AppModel, onBack: () -> Unit, onAdd: () -> Unit) {
    val focus = remember { FocusRequester() }
    var section by remember { mutableIntStateOf(0) }
    var row by remember { mutableIntStateOf(0) }
    var sub by remember { mutableIntStateOf(0) }
    var inRail by remember { mutableStateOf(false) }
    var win by remember { mutableStateOf<String?>(null) }   // "playlists" | "epg" | "epg_custom"
    var confirmDel by remember { mutableStateOf<Long?>(null) }
    var showHelp by remember { mutableStateOf(false) }

    val sections = listOf(
        "Плейлист и EPG" to "источники, обновление",
        "Оформление" to "часы, тема",
        "Помощь" to "кнопки пульта",
    )
    val rows: List<String> = when (section) {
        0 -> listOf("pl", "add", "epg", "period", "autostart", "check")
        1 -> listOf("clock", "theme")
        else -> listOf("help")
    }

    fun periodCycle(dir: Int) {
        val opts = listOf(1, 3, 6, 12, 24, 0)
        val i = opts.indexOf(model.epgPeriodHours).let { if (it < 0) 0 else it }
        model.setEpgPeriod(opts[((i + dir) % opts.size + opts.size) % opts.size])
    }

    fun ok() {
        when (rows.getOrNull(row) ?: return) {
            "pl" -> if (sub == 1) model.active?.let { model.sync(it) } else win = "playlists"
            "add" -> onAdd()
            "epg" -> if (sub == 1) model.refreshEpg() else win = "epg"
            "period" -> periodCycle(1)
            "autostart" -> model.toggleAutoStart()
            "check" -> win = "check"
            "clock" -> model.cycleClock(1)
            "theme" -> {}
            "help" -> showHelp = true
        }
    }

    LaunchedEffect(Unit) { focus.requestFocus() }
    DisposableEffect(win, showHelp) {
        val token = BackHub.push {
            when {
                showHelp -> showHelp = false
                win == "epg_custom" -> win = "epg"
                win != null -> win = null
                else -> onBack()
            }
        }
        onDispose { BackHub.remove(token) }
    }
    LaunchedEffect(section) { row = 0; sub = 0; inRail = false }
    LaunchedEffect(win) { if (win == null) { try { focus.requestFocus() } catch (_: Exception) {} } }

    val plLast = model.playlists.firstOrNull { it.id == model.active?.id }?.updatedAt ?: 0L
    val chCount = model.groupStats.total
    val grpCount = model.groupStats.perGroup.size
    val epgDesc = EPG_SOURCES.firstOrNull { it.key == model.epgSource }?.desc ?: ""

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(C.Bg, C.Bg2)))
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (win != null || showHelp) return@onPreviewKeyEvent false
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (inRail) {
                            section = (section - 1 + sections.size) % sections.size
                        } else if (row == 0) inRail = true else { row -= 1; sub = 0 }
                        confirmDel = null
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (inRail) section = (section + 1) % sections.size
                        else if (row < rows.lastIndex) { row += 1; sub = 0 }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (sub == 1) sub = 0
                        else if (!inRail) {
                            when (rows.getOrNull(row)) {
                                "period" -> periodCycle(-1)
                                "clock" -> model.cycleClock(-1)
                                "autostart" -> model.toggleAutoStart()
                                else -> inRail = true
                            }
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (inRail) { inRail = false; true }
                        else {
                            when (rows.getOrNull(row)) {
                                "pl", "epg" -> sub = 1
                                "period" -> periodCycle(1)
                                "clock" -> model.cycleClock(1)
                                "autostart" -> model.toggleAutoStart()
                                else -> {}
                            }
                            true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                        if (inRail) inRail = false else ok()
                        true
                    }
                    else -> false
                }
            }
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 26.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(14.dp))
                Text("Настройки", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(C.Border))
            Spacer(Modifier.height(14.dp))

            Row(Modifier.fillMaxSize()) {
                // ---------- разделы ----------
                Column(Modifier.width(300.dp)) {
                    sections.forEachIndexed { i, (name, sub2) ->
                        val on = i == section
                        val railFocus = inRail && on
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (on) C.Panel2 else C.Panel)
                                .then(if (railFocus) Modifier.border(2.dp, C.Accent, RoundedCornerShape(12.dp)) else Modifier)
                                .padding(horizontal = 18.dp, vertical = 11.dp)
                        ) {
                            Text(
                                name,
                                color = if (on) C.Text else C.Text2,
                                fontSize = 17.sp,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(sub2, color = C.Text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Spacer(Modifier.width(22.dp))

                // ---------- карточки раздела ----------
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    when (section) {
                        0 -> {
                            GroupTitle("Плейлист")
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                SettingCard(
                                    modifier = Modifier.weight(1f),
                                    title = model.active?.let {
                                        "${it.name} · ${it.kind} · активный"
                                    } ?: "Плейлист не выбран",
                                    hint = model.active?.let { "$chCount каналов · $grpCount групп · обновлён ${fmtUpd(plLast)}" }
                                        ?: "выберите или добавьте плейлист",
                                    focused = !inRail && row == 0 && sub == 0,
                                )
                                Spacer(Modifier.width(8.dp))
                                IconButtonCard(focused = !inRail && row == 0 && sub == 1, title = "Обновить плейлист")
                            }
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth(),
                                title = "Добавить плейлист…",
                                hint = "файл .m3u/.m3u8 или ссылка (вставка из буфера, мастер по частям)",
                                focused = !inRail && row == 1,
                                trailing = "OK",
                            )

                            Spacer(Modifier.height(16.dp))
                            GroupTitle("Телепрограмма")
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                SettingCard(
                                    modifier = Modifier.weight(1f),
                                    title = "Источник · ${model.epgSourceTitle()}",
                                    hint = (if (epgDesc.isNotEmpty()) "$epgDesc · " else "") + "обновлён ${fmtUpd(model.epgUpdatedAt)}",
                                    focused = !inRail && row == 2 && sub == 0,
                                    trailing = "изменить ›",
                                )
                                Spacer(Modifier.width(8.dp))
                                IconButtonCard(focused = !inRail && row == 2 && sub == 1, title = "Обновить телепрограмму")
                            }
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth(),
                                title = "Обновлять автоматически",
                                hint = "последнее обновление ${fmtUpd(model.epgUpdatedAt)}",
                                focused = !inRail && row == 3,
                                trailing = "◄ " + (if (model.epgPeriodHours == 0) "вручную" else "каждые ${model.epgPeriodHours} ч") + " ►",
                            )

                            Spacer(Modifier.height(16.dp))
                            GroupTitle("Запуск")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth(),
                                title = "Запускать последний канал при старте",
                                focused = !inRail && row == 4,
                                trailing = if (model.autoStartLast) "вкл" else "выкл",
                            )

                            Spacer(Modifier.height(16.dp))
                            GroupTitle("Каналы")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth(),
                                title = "Проверка каналов",
                                hint = "пройти по всем каналам и найти нерабочие (поток + первый сегмент)",
                                focused = !inRail && row == 5,
                                trailing = "OK",
                            )
                        }
                        1 -> {
                            GroupTitle("Экран")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth(),
                                title = "Часы на экране воспроизведения",
                                hint = "правый верхний угол",
                                focused = !inRail && row == 0,
                                trailing = "◄ ${CLOCK_MODES.getOrElse(model.clockMode) { CLOCK_MODES[1] }} ►",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth(),
                                title = "Тема оформления",
                                hint = "стиль гида и плеера",
                                focused = !inRail && row == 1,
                                trailing = "Тёмная",
                            )
                        }
                        else -> {
                            GroupTitle("Пульт")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth(),
                                title = "Кнопки пульта в плеере и в гиде",
                                hint = "OK / BACK / ▲▼ / ◄► — полная подсказка",
                                focused = !inRail && row == 0,
                                trailing = "OK",
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "▲▼ — раздел / строка   ◄► — раздел или значение   OK — открыть   BACK — назад",
                        color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp
                    )
                }
            }
        }

        // ---------- окна ----------
        when (win) {
            "playlists" -> PlaylistsWindow(
                model = model,
                confirmDel = confirmDel,
                onConfirm = { confirmDel = it },
                onAdd = { win = null; onAdd() },
                onClose = { win = null; confirmDel = null },
                onPicked = { win = null; confirmDel = null },
            )
            "epg" -> EpgWindow(
                model = model,
                onCustom = { win = "epg_custom" },
                onClose = { win = null },
            )
            "epg_custom" -> EpgCustomWindow(model, onClose = { win = "epg" })
            "check" -> CheckWindow(model, onClose = { win = null })
        }
        if (showHelp) RemoteHelpOverlay()
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text.uppercase(Locale("ru")),
        color = C.Text2, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 2.dp, bottom = 6.dp)
    )
}

@Composable
private fun SettingCard(
    modifier: Modifier,
    title: String,
    hint: String? = null,
    focused: Boolean,
    trailing: String? = null,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (focused) C.Panel2 else C.Panel)
            .then(if (focused) Modifier.border(2.dp, C.Accent, RoundedCornerShape(12.dp)) else Modifier)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (focused) C.Text else C.Text,
                fontSize = 17.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (hint != null) {
                Text(
                    hint, color = C.Text2, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            Text(trailing, color = C.Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun IconButtonCard(focused: Boolean, title: String) {
    Box(
        Modifier
            .size(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (focused) C.Panel2 else C.Panel)
            .then(if (focused) Modifier.border(2.dp, C.Accent, RoundedCornerShape(12.dp)) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        RefreshGlyph(if (focused) C.Accent else C.Text2, 22.dp)
    }
}

/** Иконка «обновить» — дуга со стрелкой (без шрифтовых символов). */
@Composable
fun RefreshGlyph(color: Color, size: Dp = 22.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.minDimension
        val sw = w * 0.14f
        val r = w * 0.32f
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        drawArc(
            color = color,
            startAngle = -60f, sweepAngle = 300f, useCenter = false,
            topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2f, r * 2f),
            style = Stroke(sw, cap = StrokeCap.Round)
        )
        // наконечник стрелки на конце дуги
        val a = Math.toRadians(-60.0)
        val end = Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
        val tx = -sin(a).toFloat()   // направление по касательной (против часовой — к началу дуги)
        val ty = cos(a).toFloat()
        val nx = -ty
        val ny = tx
        val len = w * 0.26f
        val p1 = Offset(end.x - tx * len + nx * len * 0.55f, end.y - ty * len + ny * len * 0.55f)
        val p2 = Offset(end.x - tx * len - nx * len * 0.55f, end.y - ty * len - ny * len * 0.55f)
        val path = Path().apply {
            moveTo(end.x + tx * len * 0.25f, end.y + ty * len * 0.25f)
            lineTo(p1.x, p1.y)
            lineTo(p2.x, p2.y)
            close()
        }
        drawPath(path, color)
    }
}

/** Окно: список плейлистов — выбрать, удалить, добавить. */
@Composable
private fun PlaylistsWindow(
    model: AppModel,
    confirmDel: Long?,
    onConfirm: (Long?) -> Unit,
    onAdd: () -> Unit,
    onClose: () -> Unit,
    onPicked: () -> Unit,
) {
    val activeFr = remember { FocusRequester() }
    val playlists = model.playlists
    val act = model.active
    LaunchedEffect(Unit) {
        delay(150)
        try { activeFr.requestFocus() } catch (_: Exception) {}
    }

    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(900.dp)
                .heightIn(max = 660.dp)
                .clip(RoundedCornerShape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, RoundedCornerShape(16.dp))
                .padding(horizontal = 26.dp, vertical = 20.dp)
        ) {
            Text("Плейлисты", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                playlists.forEachIndexed { i, p ->
                    val on = p.id == act?.id
                    WinRow(
                        title = p.name + if (on) "  · активный" else "",
                        hint = "${p.kind} · обновлён ${fmtUpd(p.updatedAt)}" +
                            if (p.url.isNotBlank()) " · " + maskUrl(p.url) else "",
                        trailing = if (on) "✓" else null,
                        focusRequester = if (on || (act == null && i == 0)) activeFr else null,
                        onClick = { model.loadPlaylist(p); onPicked() },
                    )
                }
                WinRow(
                    title = "Добавить плейлист…",
                    hint = "файл .m3u/.m3u8 или ссылка",
                    trailing = "›",
                    focusRequester = if (playlists.isEmpty()) activeFr else null,
                    onClick = onAdd,
                )
                WinRow(
                    title = if (act != null && confirmDel == act.id) "Нажмите ещё раз — УДАЛИТЬ «${act.name}»"
                    else "Удалить активный плейлист",
                    hint = act?.name ?: "",
                    danger = true,
                    onClick = {
                        if (act == null) return@WinRow
                        if (confirmDel == act.id) { onConfirm(null); model.deletePlaylist(act) } else onConfirm(act.id)
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("↑↓ — выбор   OK — действие   BACK — закрыть", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}

private fun maskUrl(u: String): String {
    if (u.startsWith("file:")) return u
    val parts = u.split("/").toMutableList()
    return parts.joinToString("/") { seg ->
        if (seg.length >= 12 && seg.any { it.isDigit() }) seg.take(4) + "…" else seg
    }
}

/** Окно: выбор источника телепрограммы. */
@Composable
private fun EpgWindow(model: AppModel, onCustom: () -> Unit, onClose: () -> Unit) {
    val curFr = remember { FocusRequester() }
    val curIdx = EPG_SOURCES.indexOfFirst { it.key == model.epgSource }.coerceAtLeast(0)
    LaunchedEffect(Unit) {
        delay(150)
        try { curFr.requestFocus() } catch (_: Exception) {}
    }

    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(980.dp)
                .heightIn(max = 660.dp)
                .clip(RoundedCornerShape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, RoundedCornerShape(16.dp))
                .padding(horizontal = 26.dp, vertical = 20.dp)
        ) {
            Text("Источник телепрограммы", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                EPG_SOURCES.forEachIndexed { i, src ->
                    val desc = if (src.key == "custom" && model.epgCustom.isNotBlank()) model.epgCustom else src.desc
                    WinRow(
                        title = src.label + if (src.key == "epg2") "  ·  по умолчанию" else "",
                        hint = desc,
                        trailing = if (src.key == model.epgSource) "✓" else if (src.key == "custom") "OK" else null,
                        focusRequester = if (i == curIdx) curFr else null,
                        onClick = {
                            if (src.key == "custom") onCustom() else { model.chooseEpgSource(src.key); onClose() }
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("↑↓ — выбор   OK — применить   BACK — закрыть", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}

/** Окно: свой адрес XMLTV. */
@Composable
private fun EpgCustomWindow(model: AppModel, onClose: () -> Unit) {
    var url by remember { mutableStateOf(model.epgCustom) }
    var err by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val cb = LocalClipboardManager.current
    LaunchedEffect(Unit) {
        delay(150)
        try { focus.requestFocus() } catch (_: Exception) {}
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = C.Text, unfocusedTextColor = C.Text,
        focusedBorderColor = C.Accent, unfocusedBorderColor = C.Border,
        cursorColor = C.Accent,
        focusedContainerColor = C.Panel, unfocusedContainerColor = C.Panel,
        focusedPlaceholderColor = C.Text2, unfocusedPlaceholderColor = C.Text2,
    )

    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(900.dp)
                .clip(RoundedCornerShape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, RoundedCornerShape(16.dp))
                .padding(horizontal = 26.dp, vertical = 20.dp)
        ) {
            Text("Свой источник телепрограммы", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("Адрес XMLTV (http://… или https://…), .xml или .xml.gz", color = C.Text2, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = url, onValueChange = { url = it; err = null },
                singleLine = true, colors = fieldColors, shape = RoundedCornerShape(10.dp),
                placeholder = { Text("http://epg.one/epg2.xml") },
                modifier = Modifier.focusRequester(focus).fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WinButton("Вставить из буфера") {
                    val t = cb.getText()?.text?.trim().orEmpty()
                    if (t.isNotEmpty()) url = t
                }
                Spacer(Modifier.width(10.dp))
                WinButton("Сохранить и обновить", primary = true) {
                    val u = url.trim()
                    if (!u.startsWith("http://") && !u.startsWith("https://")) err = "Адрес должен начинаться с http:// или https://"
                    else { model.applyEpgCustom(u); onClose() }
                }
                Spacer(Modifier.width(10.dp))
                WinButton("Отмена") { onClose() }
                Spacer(Modifier.width(14.dp))
                err?.let { Text(it, color = Color(0xFFFF6B6B), fontSize = 13.sp) }
            }
        }
    }
}

/** Окно: проверка каналов — прогон потоков (плейлист + первый сегмент), список нерабочих. */
@Composable
private fun CheckWindow(model: AppModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var done by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var okN by remember { mutableIntStateOf(0) }
    var bad by remember { mutableStateOf<List<ChannelCheck.Bad>>(emptyList()) }
    var job by remember { mutableStateOf<Job?>(null) }
    val startFr = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(150)
        try { startFr.requestFocus() } catch (_: Exception) {}
    }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    fun start() {
        if (running) return
        val list = model.channels
        if (list.isEmpty()) return
        started = true; running = true; done = 0; okN = 0; bad = emptyList(); total = list.size
        val ua = model.streamUa()
        job = scope.launch {
            try {
                ChannelCheck.run(list, ua) { d, t, o, b -> done = d; total = t; okN = o; bad = b }
            } finally {
                running = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(1040.dp)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, RoundedCornerShape(16.dp))
                .padding(horizontal = 26.dp, vertical = 20.dp)
        ) {
            Text("Проверка каналов", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    !started -> "Каждый канал: запрос плейлиста и первого сегмента (16 потоков, таймаут 5 с). " +
                        "Всего каналов: ${model.channels.size}. UA: ${model.streamUa()}"
                    running -> "Проверено $done из $total · работают $okN · не отвечают ${bad.size}"
                    else -> "Готово: проверено $total · работают $okN · не отвечают ${bad.size}"
                },
                color = C.Text2, fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.Panel)) {
                val frac = if (total > 0) done.toFloat() / total else 0f
                Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).fillMaxHeight().background(C.Accent))
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    bad.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize()) {
                        items(bad) { b ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    b.name, color = C.Text, fontSize = 15.sp,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(b.reason, color = Color(0xFFFF9B9B), fontSize = 13.sp)
                            }
                        }
                    }
                    running -> Text("Ищем нерабочие каналы…", color = C.Text2, fontSize = 14.sp)
                    started -> Text("Все каналы отвечают", color = Color(0xFF7BE08C), fontSize = 14.sp)
                    else -> Text("Нажмите «Начать проверку»", color = C.Text2, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WinButton(
                    text = when { running -> "Остановить"; started -> "Повторить"; else -> "Начать проверку" },
                    primary = true,
                    focusRequester = startFr,
                ) {
                    if (running) { job?.cancel(); running = false } else start()
                }
                Spacer(Modifier.width(10.dp))
                WinButton("Закрыть") { onClose() }
                Spacer(Modifier.width(14.dp))
                Text("BACK — закрыть (идёт в фоне, пока окно открыто)", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
            }
        }
    }
}

/** Строка окна: фокусируется и активируется пультом сама (clickable = фокус + OK). */
@Composable
private fun WinRow(
    title: String,
    hint: String = "",
    trailing: String? = null,
    danger: Boolean = false,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) C.Panel else Color.Transparent)
            .then(
                when {
                    focused && danger -> Modifier.border(2.dp, Color(0xFFFF6B6B), RoundedCornerShape(10.dp))
                    focused -> Modifier.border(2.dp, C.Accent, RoundedCornerShape(10.dp))
                    else -> Modifier
                }
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .onFocusChanged { focused = it.isFocused }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (focused && danger) Color(0xFFFF9B9B) else C.Text,
                fontSize = 16.sp, fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (hint.isNotEmpty()) {
                Text(hint, color = C.Text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            Text(trailing, color = if (trailing == "✓") Color(0xFF7BE08C) else C.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun WinButton(
    text: String,
    primary: Boolean = false,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(RoundedCornerShape(10.dp))
            .background(if (primary) C.Accent else C.Panel)
            .then(if (focused) Modifier.border(2.dp, if (primary) Color.White else C.Accent, RoundedCornerShape(10.dp)) else Modifier)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .onFocusChanged { focused = it.isFocused }
            .padding(horizontal = 18.dp, vertical = 11.dp),
    ) {
        Text(text, color = if (primary) C.OnAccent else C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
