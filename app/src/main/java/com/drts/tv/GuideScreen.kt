package com.drts.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drts.tv.data.Archive
import com.drts.tv.data.Channel
import com.drts.tv.data.Program
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** GROUPS — категории слева, LIST — каналы, GRID — передачи выбранного канала. */
private enum class Area { GROUPS, LIST, GRID }

/** Передача, обрезанная по выбранным суткам. */
private data class Slot(val prog: Program, val start: Long, val end: Long)

private fun slotsFor(progs: List<Program>?, windowStart: Long, windowEnd: Long): List<Slot> {
    if (progs == null) return emptyList()
    val out = ArrayList<Slot>(progs.size)
    for (p in progs) {
        val s = maxOf(p.start, windowStart)
        val e = minOf(p.end, windowEnd)
        if (e > s) out += Slot(p, s, e)
    }
    return out
}

private data class GroupOption(val title: String, val value: Long?)

/**
 * Телегид в три колонки: категории → каналы → передачи на сутки.
 * ► — вправо (группы → каналы → передачи), ◄ — влево обратно.
 * Удержание ◄ / ► — сутки назад (до 3 дней) / к сегодня. OK — смотреть, удержание OK — описание.
 */
@Composable
fun GuideScreen(
    model: AppModel,
    onPlay: (Channel, Program?, Boolean) -> Unit,
    onClose: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val progState = rememberLazyListState()
    val groupScroll = rememberLazyListState()

    val groupOptions = remember(model.groups, model.playlists, model.groupId) {
        buildList<GroupOption> {
            add(GroupOption("Все каналы", null))
            add(GroupOption("★ Избранное", -1L))
            model.groups.forEach { add(GroupOption(it.name, it.id)) }
        }
    }

    var area by remember { mutableStateOf(Area.GRID) }
    var groupSel by remember {
        mutableIntStateOf(groupOptions.indexOfFirst { it.value == model.groupId }.coerceAtLeast(0))
    }
    var selCh by remember { mutableIntStateOf(-1) }
    var programs by remember { mutableStateOf<List<Program>>(emptyList()) }
    // курсор в колонке передач; ставится на текущую передачу при загрузке списка передач
    var selProg by remember { mutableIntStateOf(0) }
    var digitBuf by remember { mutableStateOf("") }
    var digitJob by remember { mutableStateOf<Job?>(null) }
    var detail by remember { mutableStateOf<Program?>(null) }
    val detailScroll = rememberScrollState()
    val detailStep = with(LocalDensity.current) { 140.dp.toPx() }
    LaunchedEffect(detail) { if (detail != null) detailScroll.scrollTo(0) }
    var centerLongFired by remember { mutableStateOf(false) }
    // OK, нажатый в этом окне: отпускание OK после выбора категории/закрытия описания
    // не должно запускать канал
    var okDown by remember { mutableStateOf(false) }
    var detailFresh by remember { mutableStateOf(false) }
    var guideReady by remember { mutableStateOf(false) }
    var holdJob by remember { mutableStateOf<Job?>(null) }

    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    // окно списка передач: 3 суток назад (архив) … 2 суток вперёд
    val windowStart = dayStart(now) - 3 * 86_400_000L
    val windowEnd = dayStart(now) + 2 * 86_400_000L
    val refTime = now

    val channels = model.channels
    val sel = channels.getOrNull(selCh.coerceIn(0, (channels.size - 1).coerceAtLeast(0)))

    // старт: один раз выделяем текущий канал (когда список уже загружен)
    var chInit by remember { mutableStateOf(false) }
    LaunchedEffect(channels.size) {
        if (!chInit && channels.isNotEmpty()) {
            chInit = true
            val i = channels.indexOfFirst { it.id == model.lastChannelId }
            selCh = if (i >= 0) i else 0
        }
    }

    LaunchedEffect(sel?.id, windowStart, model.epgVersion) {
        val chId = sel?.id ?: return@LaunchedEffect
        programs = emptyList()
        val loaded = model.loadChannelPrograms(chId, windowStart, windowEnd)
        programs = loaded
        guideReady = true
        // курсор — на передачу, которая идёт сейчас (а не на первую в окне),
        // и список сразу прокручивается к ней (после кадра, чтобы LazyColumn получил новые строки)
        val slots = slotsFor(loaded, windowStart, windowEnd)
        val w = System.currentTimeMillis()
        val cur = slots.indexOfFirst { w in it.start until it.end }
        val idx = (if (cur >= 0) cur else slots.indexOfFirst { it.end > w }.let { if (it >= 0) it else 0 })
            .coerceIn(0, slots.lastIndex.coerceAtLeast(0))
        selProg = idx
        if (slots.isNotEmpty()) {
            withFrameNanos { }
            progState.scrollToItem((idx - 2).coerceAtLeast(0).coerceAtMost(slots.lastIndex))
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    DisposableEffect(Unit) {
        val token = BackHub.push {
            when {
                detail != null -> detail = null
                else -> onClose()
            }
        }
        onDispose { BackHub.remove(token) }
    }

    val selSlots = remember(programs, windowStart, windowEnd) {
        slotsFor(programs, windowStart, windowEnd)
    }


    fun gridIndexForNow(): Int {
        val w = refTime
        val i = selSlots.indexOfFirst { w in it.start until it.end }
        return if (i >= 0) i else selSlots.indexOfFirst { it.end > w }.let { if (it >= 0) it else 0 }
    }

    // прокрутка списка каналов вслед за выделением
    LaunchedEffect(selCh) {
        if (selCh >= 0 && channels.isNotEmpty()) listState.animateScrollToItem((selCh - 2).coerceAtLeast(0))
    }
    LaunchedEffect(groupSel, groupOptions.size) {
        groupScroll.animateScrollToItem(groupSel.coerceIn(0, groupOptions.lastIndex.coerceAtLeast(0)))
    }
    // прокрутка передач вслед за выделением (дальний прыжок — сразу, без долгой анимации)
    LaunchedEffect(selProg, area, selSlots.size, sel?.id) {
        if (area == Area.GRID && selSlots.isNotEmpty()) {
            val target = (selProg - 2).coerceAtLeast(0).coerceAtMost(selSlots.lastIndex)
            if (kotlin.math.abs(target - progState.firstVisibleItemIndex) > 5) progState.scrollToItem(target)
            else progState.animateScrollToItem(target)
        }
    }

    LaunchedEffect(groupSel) {
        // value == null — это «Все каналы», а не «ничего не выбрано»
        val opt = groupOptions.getOrNull(groupSel) ?: return@LaunchedEffect
        val chs = model.setGroupChannels(opt.value)
        val idx = chs.indexOfFirst { it.id == model.lastChannelId }.let { if (it >= 0) it else 0 }
        selCh = idx
    }

    fun selectChannel(idx: Int) {
        val n = channels.size
        if (n == 0) return
        val clamped = idx.coerceIn(0, n - 1)
        if (clamped != selCh) selCh = clamped
    }

    fun jumpByDigits(digit: Int) {
        digitBuf = (if (digitBuf.length >= 4) "" else digitBuf) + digit
        digitJob?.cancel()
        val want = digitBuf.toIntOrNull() ?: return
        val idx = channels.indexOfFirst { it.num == want }
        if (idx >= 0) {
            selCh = idx
            area = Area.LIST
        }
        digitJob = scope.launch {
            delay(1600)
            digitBuf = ""
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(C.Bg.copy(alpha = 0.96f), C.Bg2.copy(alpha = 0.96f))))
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                val code = ev.nativeKeyEvent.keyCode
                val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A

                // ---------- описание передачи по длинному OK ----------
                if (detail != null) {
                    if (ev.type == KeyEventType.KeyDown) {
                        if (isOk) okDown = true
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> scope.launch { detailScroll.animateScrollBy(detailStep) }
                            KeyEvent.KEYCODE_DPAD_UP -> scope.launch { detailScroll.animateScrollBy(-detailStep) }
                            // ◄ / ► — пометить передачу в список «Посмотреть» (снять пометку)
                            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
                                if (ev.nativeKeyEvent.repeatCount == 0) detail?.let { model.toggleWatchLater(it.title) }
                            KeyEvent.KEYCODE_BACK -> detail = null
                        }
                    } else if (isOk) {
                        if (!okDown) return@onPreviewKeyEvent true
                        okDown = false
                        if (detailFresh) detailFresh = false else detail = null
                    }
                    return@onPreviewKeyEvent true
                }
                // ---------- OK: воспроизведение / описание (только в каналах и передачах) ----------
                if (isOk && area != Area.GROUPS) {
                    val rc = ev.nativeKeyEvent.repeatCount
                    if (ev.type == KeyEventType.KeyDown) {
                        if (rc == 0) {
                            okDown = true
                            centerLongFired = false
                            holdJob?.cancel()
                            holdJob = scope.launch {
                                delay(900)
                                if (!centerLongFired) {
                                    centerLongFired = true
                                    (if (area == Area.GRID) selSlots.getOrNull(selProg)?.prog
                                        else selSlots.firstOrNull { refTime in it.start until it.end }?.prog)
                                        ?.let { detail = it; detailFresh = true }
                                }
                            }
                        }
                        return@onPreviewKeyEvent true
                    } else {
                        if (!okDown) return@onPreviewKeyEvent true
                        okDown = false
                        holdJob?.cancel(); holdJob = null
                        val held = centerLongFired
                        centerLongFired = false
                        if (held) {
                            if (detail == null) {
                                (if (area == Area.GRID) selSlots.getOrNull(selProg)?.prog
                                    else selSlots.firstOrNull { refTime in it.start until it.end }?.prog)
                                    ?.let { detail = it; detailFresh = true }
                            }
                        } else if (area == Area.GRID) {
                            val ch = sel
                            val slot = selSlots.getOrNull(selProg)
                            if (ch != null) {
                                if (slot == null) {
                                    onPlay(ch, null, false)
                                } else if (slot.end <= System.currentTimeMillis()) {
                                    val depthMs = ch.catchupDays.coerceAtLeast(1).toLong() * 86_400_000L
                                    val inDepth = System.currentTimeMillis() - slot.prog.start <= depthMs
                                    if (Archive.available(ch) && inDepth) onPlay(ch, slot.prog, true)
                                    else if (Archive.available(ch)) model.syncError = "Передача глубже архива канала (${ch.catchupDays} дн.)"
                                    else model.syncError = "У канала нет архива"
                                } else {
                                    onPlay(ch, slot.prog, false)
                                }
                            }
                        } else {
                            sel?.let { onPlay(it, null, false) }
                        }
                        return@onPreviewKeyEvent true
                    }
                }
                // ---------- ◄ ►: навигация между колонками ----------
                // важно: повторные (repeatCount>0) KeyDown от удержанной кнопки игнорируем —
                // иначе гид, открытый долгим ◄, сразу «уезжает» из передач в каналы
                if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                    if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                        area = when (area) {
                            Area.GRID -> Area.LIST
                            Area.LIST -> Area.GROUPS
                            Area.GROUPS -> Area.GROUPS
                        }
                    } else {
                        area = when (area) {
                            Area.GROUPS -> Area.LIST
                            Area.LIST -> {
                                if (selSlots.isNotEmpty()) selProg = gridIndexForNow()
                                Area.GRID
                            }
                            Area.GRID -> Area.GRID
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                // ---------- цифры: прыжок по номеру канала ----------
                if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                    jumpByDigits(code - KeyEvent.KEYCODE_0)
                    return@onPreviewKeyEvent true
                }
                when (code) {
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                        selectChannel(selCh + 1); return@onPreviewKeyEvent true
                    }
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                        selectChannel(selCh - 1); return@onPreviewKeyEvent true
                    }
                }

                when (area) {
                    Area.GROUPS -> when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> { groupSel = (groupSel - 1).coerceAtLeast(0); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { groupSel = (groupSel + 1).coerceAtMost(groupOptions.lastIndex); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            area = Area.LIST; true
                        }
                        KeyEvent.KEYCODE_MENU -> { area = Area.LIST; true }
                        else -> false
                    }
                    Area.LIST -> when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> { selectChannel(selCh - 1); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { selectChannel(selCh + 1); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { area = Area.GRID; true }
                        KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_M -> {
                            sel?.let { model.toggleFavorite(it) }
                            true
                        }
                        else -> false
                    }
                    Area.GRID -> when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (selSlots.isNotEmpty()) selProg = (selProg - 1).coerceIn(0, selSlots.lastIndex)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (selSlots.isNotEmpty()) selProg = (selProg + 1).coerceIn(0, selSlots.lastIndex)
                            true
                        }
                        else -> false
                    }
                }
            }
    ) {
        Column(Modifier.fillMaxSize()) {
            // ---------- гирлянда над шапкой ----------
            GarlandBand(46)
            // ---------- шапка ----------
            Row(
                Modifier.fillMaxWidth().height(48.dp).padding(start = 20.dp, end = 22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("drtsTV", color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.width(16.dp))
                val groupLabel = when (model.groupId) {
                    null -> "Все каналы"
                    -1L -> "★ Избранное"
                    else -> model.groups.firstOrNull { it.id == model.groupId }?.name ?: "Все каналы"
                }
                Text(groupLabel, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(10.dp))
                Text("${channels.size} кан.", color = C.Text2, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Text(fmtTime(now), color = C.Text2, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }

            Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 10.dp)) {
                // ---------- категории (группы) ----------
                LazyColumn(
                    state = groupScroll,
                    modifier = Modifier.weight(0.18f).fillMaxHeight().padding(end = 6.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    itemsIndexed(groupOptions) { i, opt ->
                        val focused = area == Area.GROUPS && i == groupSel
                        val activeGroup = opt.value?.let { it == model.groupId } ?: (model.groupId == null)
                        val cnt: Int? = when (val v = opt.value) {
                            null -> model.groupStats.total
                            -1L -> model.groupStats.favorites
                            else -> model.groupStats.perGroup[v]
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 1.dp)
                                .clip(Ui.shape(9.dp))
                                .background(
                                    when {
                                        focused -> C.Panel2.copy(alpha = 0.85f)
                                        else -> Color.Transparent
                                    }
                                )
                                .height(36.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.width(3.dp).fillMaxHeight()
                                    .background(if (focused) C.Accent else Color.Transparent)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                opt.title,
                                color = if (activeGroup) C.Accent else if (focused) C.Text else C.Text2,
                                fontSize = 13.sp,
                                fontWeight = if (activeGroup || focused) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (cnt != null && cnt > 0) {
                                Spacer(Modifier.width(4.dp))
                                Text(cnt.toString(), color = C.Text2, fontSize = 11.sp)
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                }

                // ---------- каналы ----------
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(0.30f).fillMaxHeight().padding(end = 6.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    if (channels.isEmpty()) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(top = 90.dp), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Каналов пока нет", color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "Плейлист не загрузился — «Обновить плейлист» в настройках (в плеере двойное OK)",
                                        color = C.Text2, fontSize = 13.sp
                                    )
                                }
                            }
                        }
                    }
                    itemsIndexed(channels, key = { _, ch -> ch.id }) { idx, ch ->
                        val cur = idx == selCh
                        val focused = area == Area.LIST && cur
                        val playing = ch.id == model.lastChannelId
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 1.dp)
                                .clip(Ui.shape(10.dp))
                                .background(
                                    when {
                                        focused -> C.Panel2.copy(alpha = 0.85f)
                                        else -> Color.Transparent
                                    }
                                )
                                .height(42.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.width(3.dp).fillMaxHeight()
                                    .background(if (focused) C.Accent else Color.Transparent)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                ch.num.toString(),
                                color = C.Text2,
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(22.dp)
                            )
                            Logo(ch.logo, 26.dp)
                            Spacer(Modifier.width(7.dp))
                            Text(
                                ch.name,
                                color = if (playing) Color(0xFF7CC4FF) else C.Text,
                                fontSize = if (focused) 14.sp else 13.sp,
                                fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (ch.favorite) {
                                Text("★", color = Color(0xFFFFD166), fontSize = 11.sp)
                                Spacer(Modifier.width(3.dp))
                            }
                            if (playing) {
                                Text("▶", color = C.Accent, fontSize = 11.sp)
                                Spacer(Modifier.width(3.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                }

                // ---------- передачи выбранного канала ----------
                Column(Modifier.weight(0.52f).fillMaxHeight()) {
                    Row(
                        Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Logo(sel?.logo.orEmpty(), 34.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                sel?.name ?: "",
                                color = C.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "Сегодня, ${fmtDate(now)} · передач: ${selSlots.size}",
                                color = C.Text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (sel != null && Archive.available(sel)) {
                            ArchiveIcon(14.dp, C.Text2.copy(alpha = 0.85f))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "архив: ${if (sel.catchupDays > 0) "${sel.catchupDays} дн." else "${sel.archiveMinutes / 60} ч"}",
                                color = C.Text2, fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text("список: 3 суток назад … вперёд", color = C.Text2.copy(alpha = 0.6f), fontSize = 11.sp)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(C.Border))
                    Spacer(Modifier.height(6.dp))

                    if (selSlots.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                if (programs.isEmpty()) "Нет программы передач" else "Нет данных на этот день",
                                color = C.Text2.copy(alpha = 0.7f), fontSize = 15.sp
                            )
                        }
                    } else {
                        LazyColumn(
                            state = progState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(end = 4.dp, bottom = 6.dp)
                        ) {
                            itemsIndexed(selSlots) { pi, slot ->
                                val p = slot.prog
                                val cur = now in slot.start until slot.end
                                val past = slot.end <= now
                                val focused = area == Area.GRID && pi == selProg
                                val hasArch = past && sel != null && Archive.inWindow(sel!!, slot.end, now)
                                val day = dayStart(slot.start)
                                val newDay = pi == 0 || day != dayStart(selSlots[pi - 1].start)
                                if (newDay) {
                                    val dLabel = when (day) {
                                        dayStart(now) -> "Сегодня"
                                        dayStart(now) - 86_400_000L -> "Вчера"
                                        else -> fmtDate(day)
                                    }
                                    Row(
                                        Modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(dLabel, color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.width(8.dp))
                                        Box(Modifier.weight(1f).height(1.dp).background(C.Border))
                                    }
                                }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .clip(Ui.shape(11.dp))
                                        .background(
                                            when {
                                                focused -> Color(0xFF1A2836)
                                                past -> C.Panel.copy(alpha = 0.42f)
                                                else -> C.Panel.copy(alpha = 0.80f)
                                            }
                                        )
                                        .then(if (focused) Modifier.border(2.dp, C.Accent, Ui.shape(11.dp)) else Modifier)
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.width(56.dp)) {
                                        Text(
                                            fmtTime(slot.start),
                                            color = if (past) C.Text2 else C.Text,
                                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                                        )
                                        Text(fmtTime(slot.end), color = C.Text2, fontSize = 11.sp)
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            p.title.ifBlank { "Без названия" },
                                            color = if (past) C.Text2 else C.Text,
                                            fontSize = 15.sp, fontWeight = if (cur) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                        val d = p.desc.replace('\n', ' ').trim()
                                        if (d.isNotEmpty()) {
                                            Text(
                                                d,
                                                color = C.Text2, fontSize = 12.sp, lineHeight = 15.sp,
                                                maxLines = 2, overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (cur) {
                                            val frac = ((now - slot.start).toFloat() / (slot.end - slot.start).toFloat())
                                                .coerceIn(0f, 1f)
                                            Spacer(Modifier.height(5.dp))
                                            Box(Modifier.fillMaxWidth().height(4.dp).clip(Ui.shape(2.dp)).background(C.Border)) {
                                                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(C.Accent))
                                            }
                                        }
                                    }
                                    if (hasArch || cur) {
                                        Spacer(Modifier.width(8.dp))
                                        if (cur) {
                                            Box(
                                                Modifier.clip(Ui.shape(99.dp)).background(C.Accent.copy(alpha = 0.22f))
                                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                            ) { Text("СЕЙЧАС", color = C.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                        } else {
                                            Box(
                                                Modifier.clip(Ui.shape(99.dp))
                                                    .background(C.Accent.copy(alpha = 0.14f))
                                                    .border(1.dp, C.Accent.copy(alpha = 0.4f), Ui.shape(99.dp))
                                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                            ) { Text("АРХИВ", color = Color(0xFF7CC4FF), fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---------- подсказка ----------
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 22.dp, top = 4.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    when (area) {
                        Area.GROUPS -> "▲▼ — категории · ► — к каналам"
                        Area.LIST -> "▲▼ — каналы · ► — передачи · ◄ — категории · OK — смотреть"
                        Area.GRID -> "▲▼ — передачи · OK — смотреть (архив тоже) · удерж. OK — описание · ◄ — каналы"
                    },
                    color = C.Text2.copy(alpha = 0.55f), fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text("BACK — плеер", color = C.Text2.copy(alpha = 0.55f), fontSize = 12.sp)
            }
        }

        detail?.let { prog ->
            ProgramDetailDialog(
                prog, sel?.name, now, detailScroll,
                marked = model.isWatchLater(prog.title),
                onToggleMark = { model.toggleWatchLater(prog.title) }
            )
        }

        if (digitBuf.isNotEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Text(
                    digitBuf,
                    color = C.Text, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(top = 56.dp)
                        .clip(Ui.shape(12.dp))
                        .background(C.Panel)
                        .padding(horizontal = 24.dp, vertical = 4.dp)
                )
            }
        }

        if (!guideReady) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(C.Bg.copy(alpha = 0.96f), C.Bg2.copy(alpha = 0.96f)))),
                contentAlignment = Alignment.Center
            ) { Dots() }
        }
    }
}
