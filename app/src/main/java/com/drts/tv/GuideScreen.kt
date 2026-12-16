package com.drts.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drts.tv.data.Archive
import com.drts.tv.data.Channel
import com.drts.tv.data.Program
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Area { LIST, GRID }

/** Срез программы по окну сетки. */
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

@Composable
fun GuideScreen(
    model: AppModel,
    onPlay: (Channel, Program?, Boolean) -> Unit,
    onSettings: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var groupOpen by remember { mutableStateOf(false) }
    var groupSel by remember { mutableIntStateOf(0) }
    var area by remember { mutableStateOf(Area.LIST) }
    var selCh by remember { mutableIntStateOf(0) }
    var selProg by remember { mutableIntStateOf(0) }
    var programs by remember { mutableStateOf<Map<Long, List<Program>>>(emptyMap()) }
    var digitBuf by remember { mutableStateOf("") }
    var digitJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var detail by remember { mutableStateOf<Program?>(null) }
    val detailScroll = rememberScrollState()
    val detailStep = with(LocalDensity.current) { 140.dp.toPx() }
    LaunchedEffect(detail) { if (detail != null) detailScroll.scrollTo(0) }
    var centerAt by remember { mutableStateOf(0L) }
    var centerLongFired by remember { mutableStateOf(false) }

    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    val density = LocalDensity.current
    val minuteDp = 3.0f
    val windowStart = hourFloor(now) - 3_600_000
    val windowEnd = windowStart + 5 * 3_600_000L
    var viewportPx by remember { mutableIntStateOf(0) }
    var scrollPx by remember { mutableIntStateOf(0) }
    val contentWidthDp = ((windowEnd - windowStart) / 60000f) * minuteDp

    val channels = model.channels
    val sel = channels.getOrNull(selCh.coerceIn(0, (channels.size - 1).coerceAtLeast(0)))

    LaunchedEffect(channels, windowStart, model.epgVersion) {
        programs = model.loadPrograms(windowStart, windowEnd)
    }
    LaunchedEffect(channels.size) {
        if (selCh > channels.lastIndex) selCh = channels.lastIndex.coerceAtLeast(0)
        selProg = 0
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    // Короткий BACK: панель/фокус/настройки. Долгий BACK завершает приложение (MainActivity).
    DisposableEffect(Unit) {
        val token = BackHub.push {
            when {
                detail != null -> detail = null
                groupOpen -> groupOpen = false
                area == Area.GRID -> area = Area.LIST
                else -> groupOpen = true
            }
        }
        onDispose { BackHub.remove(token) }
    }

    // автопрокрутка к выбранному каналу, когда он вне видимой области
    LaunchedEffect(selCh) {
        val info = listState.layoutInfo.visibleItemsInfo
        if (info.isEmpty()) return@LaunchedEffect
        val first = info.first().index
        val last = info.last().index
        if (selCh < first + 1 || selCh > last - 1) {
            listState.animateScrollToItem((selCh - 1).coerceAtLeast(0))
        }
    }

    val selSlots = remember(programs, sel?.id, windowStart, windowEnd) {
        slotsFor(sel?.id?.let { programs[it] }, windowStart, windowEnd)
    }

    fun xFor(ms: Long): Float = ((ms - windowStart) / 60000f) * minuteDp * density.density
    fun followSelection() {
        val slot = selSlots.getOrNull(selProg) ?: return
        val l = xFor(slot.start)
        val r = xFor(slot.end)
        val margin = 30f * density.density
        val maxScroll = (contentWidthDp * density.density - viewportPx).coerceAtLeast(0f)
        var s = scrollPx.toFloat()
        if (l - margin < s) s = l - margin
        if (r + margin > s + viewportPx) s = r + margin - viewportPx
        scrollPx = s.coerceIn(0f, maxScroll).toInt()
    }
    LaunchedEffect(selCh, selProg, area, selSlots) {
        if (area == Area.GRID) followSelection()
    }

    val groupOptions = remember(model.groups, model.playlists, model.groupId) {
        buildList<GroupOption> {
            add(GroupOption("Все каналы", null))
            add(GroupOption("★ Избранное", -1L))
            model.groups.forEach { add(GroupOption(it.name, it.id)) }
            add(GroupOption("— Обновить плейлист", -2L))
            add(GroupOption("— Настройки", -3L))
        }
    }
    LaunchedEffect(groupOpen) {
        if (groupOpen) {
            groupSel = groupOptions.indexOfFirst { it.value == model.groupId }.coerceAtLeast(0)
        }
    }
    val groupScroll = rememberLazyListState()
    LaunchedEffect(groupSel, groupOpen) {
        if (groupOpen) groupScroll.animateScrollToItem(groupSel.coerceIn(0, (groupOptions.lastIndex).coerceAtLeast(0)))
    }

    fun selectChannel(idx: Int) {
        val n = channels.size
        if (n == 0) return
        val clamped = idx.coerceIn(0, n - 1)
        if (clamped != selCh) {
            selCh = clamped
            selProg = 0
        }
    }

    fun jumpByDigits(digit: Int) {
        digitBuf = (if (digitBuf.length >= 3) "" else digitBuf) + digit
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

    fun gridIndexForNow(): Int {
        val w = System.currentTimeMillis()
        val i = selSlots.indexOfFirst { w in it.start until it.end }
        return if (i >= 0) i else selSlots.indexOfFirst { it.end > w }.let { if (it >= 0) it else 0 }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(C.Bg, C.Bg2)))
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                val code = ev.nativeKeyEvent.keyCode
                val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A
                // ---------- описание программы по длинному OK ----------
                if (detail != null) {
                    if (ev.type == KeyEventType.KeyDown) {
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> scope.launch { detailScroll.animateScrollBy(detailStep) }
                            KeyEvent.KEYCODE_DPAD_UP -> scope.launch { detailScroll.animateScrollBy(-detailStep) }
                            KeyEvent.KEYCODE_BACK -> detail = null
                        }
                    } else if (isOk) detail = null
                    return@onPreviewKeyEvent true
                }
                if (isOk && !groupOpen && (area == Area.GRID || area == Area.LIST)) {
                    if (ev.type == KeyEventType.KeyDown) {
                        // время начала удержания — только по первому KeyDown, автоповторы его не сдвигают
                        if (ev.nativeKeyEvent.repeatCount == 0) centerAt = ev.nativeKeyEvent.eventTime
                        return@onPreviewKeyEvent true
                    } else {
                        val held = centerAt != 0L && ev.nativeKeyEvent.eventTime - centerAt >= 550
                        centerAt = 0L
                        if (held) {
                            (if (area == Area.GRID) selSlots.getOrNull(selProg)?.prog else selSlots.firstOrNull { now in it.start until it.end }?.prog)?.let { detail = it }
                        } else if (area == Area.GRID) {
                            val ch = sel
                            val slot = selSlots.getOrNull(selProg)
                            if (ch != null) {
                                if (slot == null) {
                                    onPlay(ch, null, false)
                                } else if (slot.end <= System.currentTimeMillis()) {
                                    if (Archive.available(ch)) onPlay(ch, slot.prog, true)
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
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                // ---------- панель групп ----------
                if (groupOpen) {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> { groupSel = (groupSel - 1).coerceAtLeast(0); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { groupSel = (groupSel + 1).coerceAtMost(groupOptions.lastIndex); true }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                            when (val v = groupOptions.getOrNull(groupSel)?.value) {
                                null -> model.setGroup(null)
                                -1L -> model.setGroup(-1L)
                                -2L -> model.active?.let { model.sync(it) }
                                -3L -> { groupOpen = false; onSettings() }
                                else -> v?.let { model.setGroup(it) }
                            }
                            groupOpen = false
                            selCh = 0
                            true
                        }
                        else -> false
                    }.let { return@onPreviewKeyEvent it }
                }

                // ---------- цифры: прыжок по номеру канала ----------
                if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                    jumpByDigits(code - KeyEvent.KEYCODE_0)
                    return@onPreviewKeyEvent true
                }
                when (code) {
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                        selectChannel(selCh + 1); area = Area.LIST; return@onPreviewKeyEvent true
                    }
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                        selectChannel(selCh - 1); area = Area.LIST; return@onPreviewKeyEvent true
                    }
                }

                when (area) {
                    Area.LIST -> when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> { selectChannel(selCh - 1); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { selectChannel(selCh + 1); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (selSlots.isNotEmpty()) { selProg = gridIndexForNow(); area = Area.GRID }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> false
                        KeyEvent.KEYCODE_MENU -> { groupOpen = true; true }
                        KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_M -> {
                            sel?.let { model.toggleFavorite(it) }
                            true
                        }
                        else -> false
                    }
                    Area.GRID -> when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (selProg <= 0) area = Area.LIST else selProg--
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (selProg < selSlots.lastIndex) selProg++
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> { selectChannel(selCh - 1); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { selectChannel(selCh + 1); true }
                        else -> false
                    }
                }
            }
    ) {
        Column(Modifier.fillMaxSize()) {
            // ---------- шапка ----------
            Row(
                Modifier.fillMaxWidth().height(68.dp).padding(start = 48.dp, end = 48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("drtsTV", color = C.Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(28.dp))
                val groupLabel = when (model.groupId) {
                    null -> "Все каналы"
                    -1L -> "★ Избранное"
                    else -> model.groups.firstOrNull { it.id == model.groupId }?.name ?: "Все каналы"
                }
                Text(
                    groupLabel,
                    color = C.Text, fontSize = 17.sp, fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.width(16.dp))
                Text("${channels.size} кан.", color = C.Text2, fontSize = 15.sp)
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(fmtTime(now), color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                    Text(fmtDate(now), color = C.Text2, fontSize = 13.sp)
                }
            }

            // ---------- линейка времени ----------
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(34.dp)) {
                Spacer(Modifier.weight(0.30f))
                Box(Modifier.weight(0.70f).fillMaxHeight().clipToBounds()) {
                    Row(Modifier.offset { IntOffset(-scrollPx, 0) }) {
                        for (i in 0..5) {
                            Box(Modifier.width((60f * minuteDp).dp)) {
                                Text(fmtTime(windowStart + i * 3_600_000L), color = C.Text2, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }

            // ---------- сетка ----------
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
            ) {
                if (channels.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(top = 110.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Каналов пока нет", color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "BACK → «Обновить плейлист», если плейлист не загрузился",
                                    color = C.Text2, fontSize = 15.sp
                                )
                            }
                        }
                    }
                }
                itemsIndexed(channels, key = { _, ch -> ch.id }) { idx, ch ->
                    val isSel = idx == selCh
                    val chSlots = remember(programs[ch.id], windowStart, windowEnd) {
                        slotsFor(programs[ch.id], windowStart, windowEnd)
                    }
                    Row(
                        Modifier.fillMaxWidth().height(78.dp).padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // --- канал ---
                        Row(
                            Modifier
                                .weight(0.30f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSel) C.Panel2 else Color(0x00000000))
                                .then(
                                    if (isSel)
                                        Modifier.border(
                                            2.dp,
                                            if (isSel && (area == Area.LIST || area == Area.GRID) && idx == selCh) C.Accent.copy(alpha = if (area == Area.LIST) 0.9f else 0.35f) else Color.Transparent,
                                            RoundedCornerShape(10.dp)
                                        )
                                    else Modifier
                                )
                                .padding(end = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .width(4.dp).fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(if (isSel) C.Accent else Color.Transparent)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                ch.num.toString(),
                                color = if (isSel) C.Text else C.Text2,
                                fontSize = 15.sp,
                                modifier = Modifier.width(34.dp)
                            )
                            Logo(ch.logo, 46.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        ch.name,
                                        color = C.Text,
                                        fontSize = 17.sp,
                                        fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (ch.favorite) {
                                        Spacer(Modifier.width(6.dp))
                                        Text("★", color = C.Accent, fontSize = 14.sp)
                                    }
                                }
                                val cur = chSlots.firstOrNull { now in it.start until it.end }
                                Text(
                                    cur?.prog?.title ?: "",
                                    color = C.Text2, fontSize = 13.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(Modifier.width(6.dp))

                        // --- программы ---
                        Box(
                            Modifier
                                .weight(0.70f).fillMaxHeight()
                                .clip(RoundedCornerShape(10.dp))
                                .onSizeChanged { viewportPx = it.width }
                        ) {
                            if (chSlots.isEmpty()) {
                                Box(
                                    Modifier.fillMaxSize().background(C.Panel),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        if (programs.isEmpty()) "Нет программы передач" else "Нет данных",
                                        color = C.Text2.copy(alpha = 0.6f), fontSize = 14.sp,
                                        modifier = Modifier.padding(start = 16.dp)
                                    )
                                }
                            } else {
                                Row(
                                    Modifier
                                        .offset { IntOffset(-scrollPx, 0) }
                                        .width(contentWidthDp.dp)
                                        .fillMaxHeight()
                                ) {
                                    var cursor = windowStart
                                    chSlots.forEachIndexed { pi, slot ->
                                        if (slot.start > cursor) {
                                            Spacer(Modifier.width((((slot.start - cursor) / 60000f) * minuteDp).dp))
                                        }
                                        val dur = (((slot.end - slot.start) / 60000f) * minuteDp).dp
                                        val cur = now in slot.start until slot.end
                                        val past = slot.end <= now
                                        val focused = idx == selCh && area == Area.GRID && pi == selProg
                                        Box(
                                            Modifier
                                                .width(dur)
                                                .fillMaxHeight()
                                                .padding(horizontal = 2.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(
                                                    when {
                                                        focused -> C.PanelHi
                                                        cur -> C.PanelHi
                                                        past -> C.Panel.copy(alpha = 0.55f)
                                                        else -> C.Panel
                                                    }
                                                )
                                                .border(
                                                    2.dp,
                                                    when {
                                                        focused -> C.Accent
                                                        cur -> C.Accent.copy(alpha = 0.45f)
                                                        else -> C.Border
                                                    },
                                                    RoundedCornerShape(8.dp)
                                                )
                                        ) {
                                            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp)) {
                                                Text(
                                                    slot.prog.title.ifBlank { "Без названия" },
                                                    color = if (past) C.Text2 else C.Text,
                                                    fontSize = 15.sp,
                                                    fontWeight = if (cur) FontWeight.SemiBold else FontWeight.Normal,
                                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                    lineHeight = 17.sp,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (past && Archive.available(ch)) {
                                                        Text("АРХИВ", color = C.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                        Spacer(Modifier.weight(1f))
                                                    }
                                                    Text(
                                                        fmtTimeRange(slot.start, slot.end),
                                                        color = C.Text2, fontSize = 11.sp
                                                    )
                                                }
                                                if (cur) {
                                                    val frac = ((now - slot.start).toFloat() / (slot.end - slot.start).toFloat()).coerceIn(0f, 1f)
                                                    Box(
                                                        Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(C.Border)
                                                    ) {
                                                        Box(
                                                            Modifier.fillMaxWidth(frac).fillMaxHeight().background(C.Accent)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        cursor = slot.end
                                    }
                                    if (cursor < windowEnd) {
                                        Spacer(Modifier.width((((windowEnd - cursor) / 60000f) * minuteDp).dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---------- инфо-панель ----------
            val infoProg: Program? = when {
                area == Area.GRID -> selSlots.getOrNull(selProg)?.prog
                else -> selSlots.firstOrNull { now in it.start until it.end }?.prog
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .height(92.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(C.Panel.copy(alpha = 0.92f))
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        infoProg?.title ?: sel?.name ?: "",
                        color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    val sub = buildString {
                        sel?.let { append(it.name) }
                        infoProg?.let { append("  ·  "); append(fmtTimeRange(it.start, it.end)) }
                        if (infoProg != null && infoProg.end <= now) append("  ·  архив")
                    }
                    Text(sub, color = C.Text2, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val desc = infoProg?.desc.orEmpty()
                    if (desc.isNotBlank()) {
                        Text(desc, color = C.Text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(20.dp))
                Text("OK — смотреть · удерж. OK — описание · ↑↓ — канал · BACK — группы/настройки · ► — передачи", color = C.Text2.copy(alpha = 0.55f), fontSize = 12.sp)
            }
            Spacer(Modifier.height(18.dp))
        }

        // ---------- панель групп поверх ----------
        if (groupOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(C.Scrim)
            ) {
                Column(
                    Modifier
                        .padding(start = 48.dp, top = 84.dp, bottom = 24.dp)
                        .width(360.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(C.Panel)
                        .border(1.dp, C.Border, RoundedCornerShape(14.dp))
                ) {
                    Text(
                        "Категории",
                        color = C.Text2, fontSize = 13.sp,
                        modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 8.dp)
                    )
                    LazyColumn(state = groupScroll, modifier = Modifier.fillMaxWidth().weight(1f)) {
                        itemsIndexed(groupOptions) { i, opt ->
                            val selected = i == groupSel
                            val activeGroup = opt.value?.let { it == model.groupId } ?: (model.groupId == null)
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) C.Accent else Color.Transparent)
                                    .padding(horizontal = 14.dp, vertical = 11.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        opt.title,
                                        color = when {
                                            opt.value != null && opt.value < 0 -> if (selected) C.OnAccent else C.Text2
                                            selected -> C.OnAccent
                                            activeGroup -> C.Accent
                                            else -> C.Text
                                        },
                                        fontSize = 17.sp,
                                        fontWeight = if (activeGroup || selected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (activeGroup && opt.value != null && opt.value >= 0) {
                                        Text("•", color = C.Accent, fontSize = 18.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        detail?.let { prog -> ProgramDetailDialog(prog, sel?.name, now, detailScroll) }

        if (digitBuf.isNotEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Text(
                    digitBuf,
                    color = C.Text, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(top = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(C.Panel)
                        .padding(horizontal = 24.dp, vertical = 4.dp)
                )
            }
        }
    }
}

private data class GroupOption(val title: String, val value: Long?)
