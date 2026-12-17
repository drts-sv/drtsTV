package com.drts.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Настройки: плейлисты (выбрать/обновить/удалить) + добавление. */
@Composable
fun SettingsScreen(model: AppModel, onBack: () -> Unit, onAdd: () -> Unit) {
    val focus = remember { FocusRequester() }
    var sel by remember { mutableIntStateOf(0) }
    var confirmDeleteId by remember { mutableStateOf<Long?>(null) }
    var showHelp by remember { mutableStateOf(false) }

    val playlists = model.playlists
    // пункты меню: 0..n-1 — плейлисты, дальше — действия
    val actionBase = playlists.size
    val periodIdx = actionBase + 4
    val epgNowIdx = actionBase + 5
    val clockIdx = actionBase + 6
    val epgSrcIdx = actionBase + 7
    val autoStartIdx = actionBase + 8
    val helpIdx = actionBase + 9
    val items = remember(playlists, model.epgPeriodHours, model.clockMode, model.epgSource, model.autoStartLast) {
        buildList<String> {
            playlists.forEach { p ->
                val mark = if (p.id == model.active?.id) "  • активный" else ""
                val upd = if (p.updatedAt > 0) SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(p.updatedAt)) else "не загружен"
                add("${p.name}   (${p.kind}, обновлён $upd)$mark")
            }
            add("Обновить плейлист")
            add("Добавить плейлист…")
            add("Удалить плейлист")
            add("Закрыть настройки (к плееру)")
            add("Период обновления программы:  " + if (model.epgPeriodHours == 0) "вручную" else "каждые ${model.epgPeriodHours} ч")
            add("Обновить телепрограмму сейчас")
            add("Часы на экране воспроизведения:  " + CLOCK_MODES.getOrElse(model.clockMode) { CLOCK_MODES[1] })
            add("EPG-список:  " + (EPG_SOURCES.firstOrNull { it.key == model.epgSource }?.label ?: model.epgSource))
            add("Запускать последний канал при старте:  " + if (model.autoStartLast) "вкл" else "выкл")
            add("Помощь: кнопки пульта")
        }
    }
    fun cycleEpgSource(dir: Int) {
        val i = EPG_SOURCES.indexOfFirst { it.key == model.epgSource }.coerceAtLeast(0)
        val next = EPG_SOURCES[((i + dir) % EPG_SOURCES.size + EPG_SOURCES.size) % EPG_SOURCES.size]
        if (next.key != model.epgSource) model.chooseEpgSource(next.key)
    }
    fun cyclePeriod(dir: Int) {
        val opts = listOf(1, 3, 6, 12, 24, 0)
        val i = opts.indexOf(model.epgPeriodHours).let { if (it < 0) 0 else it }
        model.setEpgPeriod(opts[((i + dir) % opts.size + opts.size) % opts.size])
    }

    LaunchedEffect(Unit) { focus.requestFocus() }

    DisposableEffect(showHelp) {
        val token = BackHub.push { if (showHelp) showHelp = false else onBack() }
        onDispose { BackHub.remove(token) }
    }
    LaunchedEffect(playlists.size) { if (sel > items.lastIndex) sel = items.lastIndex.coerceAtLeast(0) }
    val listScroll = rememberLazyListState()
    LaunchedEffect(sel, items.size) { listScroll.animateScrollToItem(sel.coerceIn(0, items.lastIndex.coerceAtLeast(0))) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(C.Bg, C.Bg2)))
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (showHelp) {
                    if (ev.type == KeyEventType.KeyDown) {
                        val c = ev.nativeKeyEvent.keyCode
                        if (c == KeyEvent.KEYCODE_DPAD_CENTER || c == KeyEvent.KEYCODE_ENTER || c == KeyEvent.KEYCODE_BUTTON_A) showHelp = false
                    }
                    return@onPreviewKeyEvent true
                }
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> { sel = (sel - 1).coerceAtLeast(0); confirmDeleteId = null; true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { sel = (sel + 1).coerceAtMost(items.lastIndex); confirmDeleteId = null; true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (sel == periodIdx) cyclePeriod(-1) else if (sel == clockIdx) model.cycleClock(-1) else if (sel == epgSrcIdx) cycleEpgSource(-1) else if (sel == autoStartIdx) model.toggleAutoStart()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (sel == periodIdx) cyclePeriod(1) else if (sel == clockIdx) model.cycleClock(1) else if (sel == epgSrcIdx) cycleEpgSource(1) else if (sel == autoStartIdx) model.toggleAutoStart()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                        val pl = playlists.getOrNull(sel)
                        when {
                            pl != null -> { model.loadPlaylist(pl); onBack(); true }
                            sel == actionBase -> { model.active?.let { model.sync(it) }; true }
                            sel == actionBase + 1 -> { onAdd(); true }
                            sel == actionBase + 2 -> {
                                val target = model.active
                                if (target == null) { true }
                                else if (confirmDeleteId == target.id) {
                                    confirmDeleteId = null
                                    model.deletePlaylist(target)
                                    true
                                } else { confirmDeleteId = target.id; true }
                            }
                            sel == actionBase + 3 -> { onBack(); true }
                            sel == periodIdx -> { cyclePeriod(1); true }
                            sel == epgNowIdx -> { model.refreshEpg(); true }
                            sel == clockIdx -> { model.cycleClock(1); true }
                            sel == epgSrcIdx -> { cycleEpgSource(1); true }
                            sel == autoStartIdx -> { model.toggleAutoStart(); true }
                            sel == helpIdx -> { showHelp = true; true }
                            else -> true
                        }
                    }
                    else -> false
                }
            }
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 32.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(16.dp))
                Text("Настройки", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(18.dp))
            Text("Плейлисты", color = C.Text2, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))

            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listScroll) {
                itemsIndexed(items) { i, label ->
                    val focused = i == sel
                    val isAction = i >= actionBase
                    val isDelete = i == actionBase + 2
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                when {
                                    focused && isDelete -> Color(0xFF7A1F1F)
                                    focused -> C.Accent
                                    else -> C.Panel
                                }
                            )
                            .then(if (focused) Modifier.border(2.dp, if (isDelete) Color(0xFFFF6B6B) else C.Accent, RoundedCornerShape(10.dp)) else Modifier)
                            .padding(horizontal = 18.dp, vertical = 13.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when {
                                    isDelete && confirmDeleteId != null -> "Нажмите OK ещё раз, чтобы УДАЛИТЬ «${model.active?.name ?: ""}»"
                                    else -> label
                                },
                                color = when {
                                    focused -> if (isDelete) Color.White else C.OnAccent
                                    isAction -> C.Text2
                                    else -> C.Text
                                },
                                fontSize = 17.sp,
                                fontWeight = if (focused || !isAction) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "↑↓ — выбор   OK — действие   ←→ — изменить значение   BACK — назад",
                color = C.Text2.copy(alpha = 0.6f), fontSize = 12.sp
            )
        }
        if (showHelp) RemoteHelpOverlay()
    }
}
