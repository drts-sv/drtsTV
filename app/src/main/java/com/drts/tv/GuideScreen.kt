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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drts.tv.data.Archive
import com.drts.tv.data.Channel
import com.drts.tv.data.Program
import kotlinx.coroutines.Job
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
    onClose: () -> Unit = {},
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
    var detailFresh by remember { mutableStateOf(false) }
    var guideReady by remember { mutableStateOf(false) }
    var okSwallow by remember { mutableStateOf(false) }
    var holdJob by remember { mutableStateOf<Job?>(null) }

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
        // при смене группы список каналов обновляется сразу; точки — только при первой загрузке
        programs = model.loadPrograms(windowStart, windowEnd)
        guideReady = true
    }
    // Программа, которая идёт сейчас на играющем канале — остаётся на подложке,
    // даже если в списке выделен другой канал / другая группа.
    var playProg by remember { mutableStateOf<Program?>(null) }
    LaunchedEffect(now, model.lastChannelId, model.epgVersion) {
        val id = model.lastChannelId
        playProg = if (id > 0) model.currentProgram(id, now) else null
    }
    LaunchedEffect(channels.size) {
        if (selCh > channels.lastIndex) selCh = channels.lastIndex.coerceAtLeast(0)
        selProg = 0
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    // Короткий BACK: закрывает окна и сам гид — возврат на экран воспроизведения.
    // Долгий BACK завершает приложение (MainActivity).
    DisposableEffect(Unit) {
        val token = BackHub.push {
            when {
                detail != null -> detail = null
                groupOpen -> groupOpen = false
                area == Area.GRID -> area = Area.LIST
                else -> onClose()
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
    // при переходе по группам список каналов обновляется сразу (без ожидания OK)
    LaunchedEffect(groupOpen, groupSel) {
        if (!groupOpen) return@LaunchedEffect
        val v = groupOptions.getOrNull(groupSel)?.value ?: return@LaunchedEffect
        val lc = model.lastChannel
        val lcName = lc?.name
        val chs = model.setGroupChannels(v)
        val byId = chs.indexOfFirst { it.id == lc?.id }
        val byName = if (byId >= 0) byId else chs.indexOfFirst { it.name == lcName }
        selCh = if (byName >= 0) byName else 0
        selProg = 0
        area = Area.LIST
        listState.scrollToItem((selCh - 1).coerceAtLeast(0))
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
            .background(Brush.verticalGradient(listOf(C.Bg.copy(alpha = 0.80f), C.Bg2.copy(alpha = 0.84f))))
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
                    } else if (isOk) {
                        if (detailFresh) detailFresh = false else detail = null
                    }
                    return@onPreviewKeyEvent true
                }
                // OK, которым выбрали группу: его KeyUp не должен запускать воспроизведение канала
                if (isOk && okSwallow) {
                    if (ev.type != KeyEventType.KeyDown) okSwallow = false
                    return@onPreviewKeyEvent true
                }
                if (isOk && !groupOpen && (area == Area.GRID || area == Area.LIST)) {
                    val rc = ev.nativeKeyEvent.repeatCount
                    if (ev.type == KeyEventType.KeyDown) {
                        if (rc == 0) {
                            // не полагаемся на автоповторы пульта: таймер от первого нажатия
                            centerLongFired = false
                            holdJob?.cancel()
                            holdJob = scope.launch {
                                delay(550)
                                if (!centerLongFired) {
                                    centerLongFired = true
                                    (if (area == Area.GRID) selSlots.getOrNull(selProg)?.prog else selSlots.firstOrNull { now in it.start until it.end }?.prog)
                                        ?.let { detail = it; detailFresh = true }
                                }
                            }
                        }
                        return@onPreviewKeyEvent true
                    } else {
                        holdJob?.cancel(); holdJob = null
                        val held = centerLongFired
                        centerLongFired = false
                        if (held) {
                            // карточка уже открыта удержанием; если программы нет — открыть сейчас
                            if (detail == null) {
                                (if (area == Area.GRID) selSlots.getOrNull(selProg)?.prog else selSlots.firstOrNull { now in it.start until it.end }?.prog)
                                    ?.let { detail = it; detailFresh = true }
                            }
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
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { groupOpen = false; true }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                            okSwallow = true
                            groupOpen = false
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
                        KeyEvent.KEYCODE_DPAD_LEFT -> { groupOpen = true; true }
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
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
            // ---------- шапка ----------
            Row(
                Modifier.fillMaxWidth().height(46.dp).padding(start = 20.dp, end = 26.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("drtsTV", color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.width(18.dp))
                val groupLabel = when (model.groupId) {
                    null -> "Все каналы"
                    -1L -> "★ Избранное"
                    else -> model.groups.firstOrNull { it.id == model.groupId }?.name ?: "Все каналы"
                }
                Text(groupLabel, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(10.dp))
                Text("${channels.size} кан.", color = C.Text2, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                Text(fmtTime(now), color = C.Text2, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }

            // ---------- предпросмотр выделенной передачи ----------
            val pvSlot = selSlots.firstOrNull { now in it.start until it.end }
            val pvProg: Program? = if (area == Area.GRID) selSlots.getOrNull(selProg)?.prog else pvSlot?.prog
            val infoProg: Program? = pvProg ?: playProg
            val infoChName: String = if (pvProg != null) (sel?.name ?: "") else (model.lastChannel?.name ?: sel?.name ?: "")
            val pvLeft: String = infoProg?.let { p ->
                when {
                    now in p.start until p.end -> {
                        val m = ((p.end - now) / 60_000L).toInt()
                        if (m < 1) "завершается" else "$m мин"
                    }
                    p.start > now -> "через ${((p.start - now) / 60_000L).toInt().coerceAtLeast(1)} мин"
                    else -> "завершена"
                }
            } ?: ""
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 26.dp).height(148.dp),
                verticalAlignment = Alignment.Top
            ) {
                // крупный логотип канала и название
                Column(
                    Modifier.width(264.dp).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Logo(sel?.logo.orEmpty(), 56.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        sel?.name ?: "",
                        color = C.Text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.width(22.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            infoProg?.title?.ifBlank { "Без названия" } ?: infoChName.ifBlank { "Нет программы" },
                            color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (infoProg != null && infoProg.end <= now) {
                            Spacer(Modifier.width(12.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(99.dp))
                                    .background(C.Accent.copy(alpha = 0.18f))
                                    .border(1.dp, C.Accent.copy(alpha = 0.45f), RoundedCornerShape(99.dp))
                                    .padding(horizontal = 10.dp, vertical = 3.dp)
                            ) {
                                Text("АРХИВ · OK — смотреть", color = Color(0xFF7CC4FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (infoProg != null) {
                            Text(fmtTimeRange(infoProg.start, infoProg.end), color = Color(0xFFD5DDE6), fontSize = 15.sp)
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.width(42.dp).height(2.dp).background(Color.White.copy(alpha = 0.32f)))
                            Spacer(Modifier.width(10.dp))
                            Text(pvLeft, color = Color(0xFFD5DDE6), fontSize = 15.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            listOfNotNull(infoChName.ifBlank { null }, sel?.num?.let { "· $it" }).joinToString(" "),
                            color = C.Text2, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (sel?.favorite == true) {
                            Spacer(Modifier.width(8.dp))
                            Text("★", color = Color(0xFFFFD166), fontSize = 15.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val pvDesc = infoProg?.desc.orEmpty().replace('\n', ' ')
                    Text(
                        pvDesc.ifBlank { "Описание передачи недоступно" },
                        color = Color(0xFFB9C4CF), fontSize = 14.sp, lineHeight = 19.sp,
                        maxLines = 3, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            // ---------- линейка времени ----------
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(30.dp)) {
                if (groupOpen) Spacer(Modifier.weight(0.22f))
                Box(Modifier.weight(0.30f), contentAlignment = Alignment.CenterStart) {
                    Text("${fmtDate(now)}, ${fmtTime(now)}", color = Color(0xFFDCE4EC), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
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

            // ---------- сетка (+ список групп слева, когда он открыт) ----------
            Row(Modifier.fillMaxWidth().weight(1f)) {
            if (groupOpen) {
                LazyColumn(
                    state = groupScroll,
                    modifier = Modifier.weight(0.22f).fillMaxHeight().padding(start = 12.dp, top = 4.dp)
                ) {
                    itemsIndexed(groupOptions) { i, opt ->
                        val selected = i == groupSel
                        val activeGroup = opt.value?.let { it == model.groupId } ?: (model.groupId == null)
                        val cnt: Int? = when (val v = opt.value) {
                            null -> model.groupStats.total
                            -1L -> model.groupStats.favorites
                            else -> model.groupStats.perGroup[v]
                        }
                        Row(
                            Modifier.fillMaxWidth().height(78.dp).padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) C.Panel2.copy(alpha = 0.72f) else Color(0x00000000))
                                    .padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier
                                        .width(3.dp).fillMaxHeight().padding(vertical = 6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (selected) C.Accent else Color.Transparent)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    opt.title,
                                    color = if (selected) C.Text else if (activeGroup) C.Accent else C.Text,
                                    fontSize = 14.sp,
                                    fontWeight = if (selected || activeGroup) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (cnt != null && cnt > 0) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        cnt.toString(),
                                        color = C.Text2,
                                        fontSize = 12.sp, fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
            ) {
                if (channels.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(top = 110.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Каналов пока нет", color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "Плейлист не загрузился — «Обновить плейлист» в настройках (в плеере двойное OK → Параметры)",
                                    color = C.Text2, fontSize = 14.sp,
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
                        val playing = ch.id == model.lastChannelId
                        Row(
                            Modifier
                                .weight(0.30f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSel) C.Panel2.copy(alpha = 0.72f) else Color(0x00000000))
                                .padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .width(3.dp).fillMaxHeight().padding(vertical = 6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (isSel) C.Accent else Color.Transparent)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                ch.num.toString(),
                                color = C.Text2,
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(26.dp)
                            )
                            Logo(ch.logo, 40.dp)
                            Spacer(Modifier.width(9.dp))
                            Text(
                                ch.name,
                                color = if (playing) Color(0xFF7CC4FF) else C.Text,
                                fontSize = 16.sp,
                                fontWeight = if (isSel || playing) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (ch.favorite) {
                                Spacer(Modifier.width(4.dp))
                                Text("★", color = Color(0xFFFFD166), fontSize = 13.sp)
                            }
                            if (playing) {
                                Spacer(Modifier.width(5.dp))
                                Text("▶", color = C.Accent, fontSize = 12.sp)
                            }
                            if (Archive.available(ch)) {
                                Spacer(Modifier.width(5.dp))
                                Text("◔", color = C.Text2.copy(alpha = 0.8f), fontSize = 13.sp)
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
                                    Modifier.fillMaxSize().background(C.Panel.copy(alpha = 0.70f)),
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
                                                .graphicsLayer {
                                                    val sc = if (focused) 1.02f else 1f
                                                    scaleX = sc; scaleY = sc
                                                }
                                                .clip(RoundedCornerShape(11.dp))
                                                .background(
                                                    when {
                                                        focused -> Color(0xFF4A5E74)
                                                        cur -> Color(0xFF33465A)
                                                        past -> C.Panel.copy(alpha = 0.42f)
                                                        else -> C.Panel.copy(alpha = 0.78f)
                                                    }
                                                )
                                                .border(
                                                    if (focused) 2.dp else 1.dp,
                                                    when {
                                                        focused -> Color(0xFFF2F7FC)
                                                        cur -> C.Accent.copy(alpha = 0.35f)
                                                        else -> C.Border
                                                    },
                                                    RoundedCornerShape(11.dp)
                                                )
                                        ) {
                                            // слишком узкая плашка — выводим только время
                                            val narrow = dur < 96.dp
                                            Column(Modifier.fillMaxSize().padding(horizontal = if (narrow) 4.dp else 10.dp, vertical = 6.dp)) {
                                                if (narrow) {
                                                    Spacer(Modifier.weight(1f))
                                                } else {
                                                    Text(
                                                        slot.prog.title.ifBlank { "Без названия" },
                                                        color = if (past) C.Text2 else C.Text,
                                                        fontSize = 15.sp,
                                                        fontWeight = if (cur) FontWeight.SemiBold else FontWeight.Normal,
                                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                        lineHeight = 17.sp,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (past && !narrow && Archive.available(ch)) {
                                                        Text("АРХИВ", color = C.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                        Spacer(Modifier.weight(1f))
                                                    }
                                                    Text(
                                                        if (narrow) fmtTime(slot.start) else fmtTimeRange(slot.start, slot.end),
                                                        color = C.Text2, fontSize = if (narrow) 10.sp else 11.sp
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

                // линия «сейчас» поверх сетки
                if (viewportPx > 0) {
                    val dd = density.density
                    val xPx = 12f * dd + viewportPx * (0.30f / 0.70f) + 6f * dd +
                            ((now - windowStart) / 60000f) * minuteDp * dd - scrollPx
                    if (xPx > 30f * dd) {
                        Box(
                            Modifier
                                .offset { IntOffset(xPx.toInt(), 0) }
                                .width(1.dp).fillMaxHeight()
                                .background(Color.White.copy(alpha = 0.45f))
                        )
                        Box(
                            Modifier
                                .offset { IntOffset(xPx.toInt() - 3, 4) }
                                .size(7.dp).clip(RoundedCornerShape(4.dp))
                                .background(Color.White)
                        )
                    }
                }
            }
            }

            // ---------- подсказка ----------
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 26.dp, bottom = 8.dp), horizontalArrangement = Arrangement.End) {
                Text(
                    "OK — смотреть · удерж. OK — описание · ↑↓ — канал · ◄ — категории · ► — передачи · BACK — плеер",
                    color = C.Text2.copy(alpha = 0.46f), fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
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

        // гид ещё формируется (загрузка программ) — три точки, сам гид не показываем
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

private data class GroupOption(val title: String, val value: Long?)
