package com.drts.tv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drts.tv.data.Channel
import com.drts.tv.data.Group
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Редактор каналов и групп: скрыть/показать, переставить, переименовать группу,
 * избранное. Скрытые позиции хранятся в БД (hidden) и переживают обновление плейлиста
 * (переносятся по имени канала/группы).
 */
@Composable
fun ChannelEditorScreen(model: AppModel, onBack: () -> Unit) {
    val sc = rememberCoroutineScope()
    val pl = model.active

    var groups by remember { mutableStateOf<List<Group>>(emptyList()) }
    var all by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var gSel by remember { mutableIntStateOf(0) }
    var cSel by remember { mutableIntStateOf(0) }
    var pane by remember { mutableIntStateOf(0) }        // 0 — группы, 1 — каналы
    var win by remember { mutableStateOf<String?>(null) } // "g_menu" | "c_menu" | "g_rename"
    var winSel by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }

    val focus = remember { FocusRequester() }
    var rootFocus by remember { mutableStateOf(false) }
    var okLock by remember { mutableStateOf(0L) }
    val gList = rememberLazyListState()
    val cList = rememberLazyListState()

    val channels = remember(all, groups, gSel) {
        val gid = groups.getOrNull(gSel)?.id ?: -1L
        // -1 — служебная группа «Избранное»: каналы попадают туда автоматически по звёздочке
        if (gid == -1L) all.filter { it.favorite } else all.filter { it.groupId == gid }
    }
    // счётчики групп одним проходом по каналам (раньше O(групп × каналов) на каждый элемент)
    val groupCounts = remember(all, groups) {
        val m = HashMap<Long, Int>()
        for (ch in all) if (!ch.hidden) m[ch.groupId] = (m[ch.groupId] ?: 0) + 1
        m[-1L] = all.count { it.favorite }
        m
    }
    val g = groups.getOrNull(gSel)
    val c = channels.getOrNull(cSel)
    val gMenu = if (g?.id == -1L) listOf(
        "Открыть каналы",
        "Отмена",
    ) else listOf(
        if (g?.hidden == true) "Показать группу" else "Скрыть группу",
        "Переименовать группу",
        "Выше",
        "Ниже",
        "Открыть каналы",
        "Отмена",
    )
    val cMenu = listOf(
        if (c?.hidden == true) "Показать канал" else "Скрыть канал",
        if (c?.favorite == true) "Убрать из избранного" else "В избранное",
        "Выше",
        "Ниже",
        "Отмена",
    )

    // загрузка / перезагрузка после правок
    LaunchedEffect(pl?.id, tick) {
        val p = pl ?: return@LaunchedEffect
        val keepG = groups.getOrNull(gSel)?.id
        val keepC = channels.getOrNull(cSel)?.id
        val (gg, cc) = withContext(Dispatchers.IO) {
            model.db.groups(p.id, includeHidden = true) to model.db.channels(p.id, null, includeHidden = true)
        }
        // сверху всегда группа «Избранное» (id -1): подборка избранных каналов плейлиста
        val full = listOf(Group(-1L, p.id, "★ Избранное", -1, false)) + gg
        groups = full
        all = cc
        // индекс — в том же списке, что показывается (со служебной группой), иначе выбор съезжал
        gSel = if (keepG != null) full.indexOfFirst { it.id == keepG }.let { if (it < 0) 0 else it } else 0
        val gid = full.getOrNull(gSel)?.id ?: -1L
        val list = if (gid == -1L) cc.filter { it.favorite } else cc.filter { it.groupId == gid }
        cSel = if (keepC != null) list.indexOfFirst { it.id == keepC }.let { if (it < 0) 0 else it } else 0
        model.refreshChannels()
    }
    LaunchedEffect(pane, gSel, groups.size) {
        if (pane == 0) runCatching { gList.animateScrollToItem(gSel.coerceIn(0, (groups.size - 1).coerceAtLeast(0))) }
    }
    LaunchedEffect(pane, cSel, channels.size) {
        if (pane == 1) runCatching { cList.animateScrollToItem(cSel.coerceIn(0, (channels.size - 1).coerceAtLeast(0))) }
    }

    LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: Exception) {} }
    LaunchedEffect(rootFocus, win) {
        if (rootFocus && win == null) return@LaunchedEffect
        repeat(40) {
            if (rootFocus && win == null) return@LaunchedEffect
            if (win == null) try { focus.requestFocus() } catch (_: Exception) {}
            delay(250)
        }
    }
    DisposableEffect(Unit) {
        val token = BackHub.push {
            if (win != null) win = null else onBack()
        }
        onDispose { BackHub.remove(token) }
    }

    fun edit(block: suspend () -> Unit) {
        sc.launch {
            val err = runCatching { withContext(Dispatchers.IO) { block() } }.exceptionOrNull()
            if (err != null) model.syncError = "Не удалось сохранить: ${err.message ?: err.javaClass.simpleName}"
            tick++
        }
    }

    fun winCount(): Int = when (win) {
        "g_menu" -> gMenu.size
        "c_menu" -> cMenu.size
        "g_rename" -> 0
        else -> 0
    }
    fun winOk() {
        // состояние читаем в момент действия: пока меню было открыто, списки могли обновиться
        val gg = groups.getOrNull(gSel)
        val cc = channels.getOrNull(cSel)
        when (win) {
            "g_menu" -> {
                val act = gMenu.getOrNull(winSel).orEmpty()
                win = null
                when (act) {
                    "Показать группу", "Скрыть группу" -> if (gg != null && gg.id != -1L) edit { model.db.setGroupHidden(gg.id, !gg.hidden) }
                    "Переименовать группу" -> if (gg != null && gg.id != -1L) { win = "g_rename" }
                    "Выше" -> if (gg != null && gg.id != -1L) edit { model.db.moveGroup(gg, true) }
                    "Ниже" -> if (gg != null && gg.id != -1L) edit { model.db.moveGroup(gg, false) }
                    "Открыть каналы" -> pane = 1
                }
            }
            "c_menu" -> {
                val idx = winSel
                win = null
                when (idx) {
                    0 -> if (cc != null) edit { model.db.setChannelHidden(cc.id, !cc.hidden) }
                    1 -> if (cc != null) edit { model.db.setFavorite(cc.id, !cc.favorite) }
                    2 -> if (cc != null) edit { model.db.moveChannel(cc, true) }
                    3 -> if (cc != null) edit { model.db.moveChannel(cc, false) }
                    else -> {}
                }
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(C.Bg)
            .onFocusChanged { rootFocus = it.isFocused }
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (win == "g_rename") return@onPreviewKeyEvent false
                val code = ev.nativeKeyEvent.keyCode
                val w = win
                if (w != null) {
                    if (code == KeyEvent.KEYCODE_BACK) {
                        if (ev.type == KeyEventType.KeyDown) win = null
                        return@onPreviewKeyEvent true
                    }
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    val n = winCount()
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> winSel = (winSel - 1 + n) % n
                        KeyEvent.KEYCODE_DPAD_DOWN -> winSel = (winSel + 1) % n
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                            val now = SystemClock.uptimeMillis()
                            if (now < okLock) return@onPreviewKeyEvent true
                            okLock = now + 300
                            winOk()
                        }
                        else -> return@onPreviewKeyEvent false
                    }
                    return@onPreviewKeyEvent true
                }
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (pane == 0) { gSel = (gSel - 1).coerceAtLeast(0); cSel = 0 }
                        else cSel = (cSel - 1).coerceAtLeast(0)
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (pane == 0) {
                            gSel = (gSel + 1).coerceAtMost((groups.size - 1).coerceAtLeast(0)); cSel = 0
                        } else cSel = (cSel + 1).coerceAtMost((channels.size - 1).coerceAtLeast(0))
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                        val now = SystemClock.uptimeMillis()
                        if (now < okLock) return@onPreviewKeyEvent true
                        okLock = now + 300
                        win = if (pane == 0) { if (g != null) "g_menu" else null } else { if (c != null) "c_menu" else null }
                        winSel = 0
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (pane == 0 && g != null) pane = 1
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (pane == 1) pane = 0
                    // BACK раньше съедался этим обработчиком и не доходил до выхода с экрана
                    KeyEvent.KEYCODE_BACK -> if (pane == 1) pane = 0 else onBack()
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 44.dp, vertical = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(14.dp))
                Text("Каналы и группы", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(
                    (pl?.name ?: "") + " · групп ${groups.count { it.id != -1L }}, каналов ${all.size}",
                    color = C.Text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.weight(1f)) {
                // ---- группы ----
                Column(Modifier.width(360.dp).fillMaxHeight()) {
                    Text("Группы", color = if (pane == 0) C.Accent else C.Text2, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(Modifier.weight(1f), state = gList) {
                        itemsIndexed(groups, key = { _, it -> it.id }) { i, gr ->
                            val on = pane == 0 && i == gSel
                            val cnt = groupCounts[gr.id] ?: 0
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clip(Ui.shape(10.dp))
                                    .background(if (on) C.PanelHi else C.Panel)
                                    .then(if (on) Modifier.border(2.dp, C.Accent, Ui.shape(10.dp)) else Modifier)
                                    .padding(horizontal = 14.dp, vertical = 9.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        gr.name,
                                        color = if (gr.hidden) C.Text2 else C.Text,
                                        fontSize = 16.sp,
                                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (gr.hidden) "скрыта" else "$cnt",
                                        color = if (gr.hidden) Color(0xFFFF9B9B) else C.Text2, fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(16.dp))
                // ---- каналы выбранной группы ----
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Text(
                        (g?.name ?: "—") + if (g?.hidden == true) "  (группа скрыта)" else "",
                        color = if (pane == 1) C.Accent else C.Text2, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    if (channels.isEmpty()) {
                        Text("В группе нет каналов", color = C.Text2, fontSize = 15.sp)
                    }
                    if (g?.id == -1L && channels.isEmpty()) {
                        Text("Звёздочкой ★ в меню канала — каналы попадают сюда автоматически", color = C.Text2, fontSize = 13.sp)
                    }
                    LazyColumn(Modifier.weight(1f), state = cList) {
                        itemsIndexed(channels, key = { _, it -> it.id }) { i, ch ->
                            val on = pane == 1 && i == cSel
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                                    .clip(Ui.shape(8.dp))
                                    .background(if (on) C.PanelHi else C.Panel)
                                    .then(if (on) Modifier.border(2.dp, C.Accent, Ui.shape(8.dp)) else Modifier)
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${ch.num}",
                                    color = if (on) C.Accent else C.Text2, fontSize = 12.sp,
                                    modifier = Modifier.width(44.dp), maxLines = 1
                                )
                                Text(
                                    ch.name,
                                    color = if (ch.hidden) C.Text2 else C.Text,
                                    fontSize = 16.sp,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (ch.favorite) {
                                    Spacer(Modifier.width(8.dp))
                                    Text("★", color = C.Accent, fontSize = 14.sp)
                                }
                                if (ch.hidden) {
                                    Spacer(Modifier.width(8.dp))
                                    Text("скрыт", color = Color(0xFFFF9B9B), fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "▲▼ — выбор   ◄► — группы/каналы   OK — меню (скрыть/показать, выше/ниже, избранное, переименовать)   BACK — назад",
                color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }

        // ---- окна ----
        when (win) {
            "g_menu" -> Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
                Column(
                    Modifier
                        .width(620.dp)
                        .clip(Ui.shape(16.dp)).background(C.Panel2)
                        .border(1.dp, C.Border, Ui.shape(16.dp))
                        .padding(horizontal = 24.dp, vertical = 16.dp)
                ) {
                    Text(g?.name ?: "Группа", color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(10.dp))
                    gMenu.forEachIndexed { i, t ->
                        WinRow(
                            title = t,
                            hint = when (i) {
                                0 -> "влияет на все списки: гид, меню каналов"
                                1 -> "своё название для этой группы"
                                2, 3 -> "порядок групп в списке каналов"
                                else -> ""
                            },
                            focused = winSel == i
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("↑↓ — выбор   OK — выполнить   BACK — назад", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
                }
            }
            "c_menu" -> Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
                Column(
                    Modifier
                        .width(620.dp)
                        .clip(Ui.shape(16.dp)).background(C.Panel2)
                        .border(1.dp, C.Border, Ui.shape(16.dp))
                        .padding(horizontal = 24.dp, vertical = 16.dp)
                ) {
                    Text(c?.name ?: "Канал", color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(10.dp))
                    cMenu.forEachIndexed { i, t ->
                        WinRow(
                            title = t,
                            hint = when (i) {
                                0 -> "скрытый канал не показывается в списках и гиде"
                                1 -> "★ — быстрый доступ из меню групп"
                                2, 3 -> "порядок каналов внутри группы"
                                else -> ""
                            },
                            focused = winSel == i
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("↑↓ — выбор   OK — выполнить   BACK — назад", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
                }
            }
            "g_rename" -> RenameGroupWindow(
                initial = g?.name ?: "",
                onSave = { name ->
                    val gg = g
                    win = null
                    if (gg != null && name.isNotBlank() && name != gg.name) edit { model.db.renameGroup(gg.id, name.trim()) }
                },
                onCancel = { win = null },
            )
        }
    }
}

@Composable
private fun RenameGroupWindow(initial: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    var gotFocus by remember { mutableStateOf(false) }
    grabFocus(focus, gotFocus)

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
                .width(760.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text("Переименовать группу", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                singleLine = true, colors = fieldColors, shape = Ui.shape(10.dp),
                modifier = Modifier.onFocusChanged { gotFocus = it.isFocused }.focusRequester(focus).fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WinButton("Сохранить", primary = true) { onSave(name) }
                Spacer(Modifier.width(10.dp))
                WinButton("Отмена") { onCancel() }
            }
        }
    }
}
