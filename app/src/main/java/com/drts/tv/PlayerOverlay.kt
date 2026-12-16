package com.drts.tv

import android.view.KeyEvent
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.drts.tv.data.Archive
import com.drts.tv.data.Channel
import com.drts.tv.data.Net
import com.drts.tv.data.Program
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class PlayTarget(
    val channel: Channel,
    val program: Program? = null,
    val archive: Boolean = false,
)

private fun candidates(model: AppModel, ch: Channel, prog: Program?): List<String> {
    val pl = model.active ?: return listOf(ch.streamUrl)
    if (prog != null) {
        val a = Archive.urls(pl, ch, prog)
        if (a.isNotEmpty()) return a
    }
    val out = linkedSetOf(ch.streamUrl)
    if (ch.streamUrl.contains(".m3u8")) out += ch.streamUrl.replace(".m3u8", ".ts")
    return out.toList()
}

@Composable
fun PlayerOverlay(model: AppModel, initial: PlayTarget, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    var channel by remember { mutableStateOf(initial.channel) }
    LaunchedEffect(channel.id) { model.setLastChannel(channel.id, channel.name) }
    var archiveProg by remember { mutableStateOf(if (initial.archive) initial.program else null) }
    var urls by remember { mutableStateOf<List<String>>(emptyList()) }
    var urlIdx by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var osd by remember { mutableStateOf(true) }
    var listOpen by remember { mutableStateOf(false) }
    var listSel by remember { mutableIntStateOf(0) }
    var digits by remember { mutableStateOf("") }
    var detailProg by remember { mutableStateOf<Program?>(null) }
    val detailScroll = rememberScrollState()
    val detailStep = with(LocalDensity.current) { 140.dp.toPx() }
    LaunchedEffect(detailProg) { if (detailProg != null) detailScroll.scrollTo(0) }
    var centerAt by remember { mutableStateOf(0L) }
    var centerFired by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val player = remember { model.ensurePlayer() }

    fun load(ch: Channel, prog: Program?) {
        channel = ch
        archiveProg = prog
        val cands = candidates(model, ch, prog)
        urls = cands
        urlIdx = 0
        error = null
        if (cands.isEmpty()) {
            error = "Нет ссылки на поток"
            return
        }
        player.setMediaItem(MediaItem.fromUri(cands[0]))
        player.prepare()
        player.playWhenReady = true
        osd = true
    }

    fun switchBy(delta: Int) {
        val list = model.channels
        if (list.isEmpty()) return
        val cur = list.indexOfFirst { it.id == channel.id }
        val next = ((cur + delta) % list.size + list.size) % list.size
        val ch = list[next]
        if (ch.id != channel.id) load(ch, null)
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                // пробуем следующий вариант ссылки (для архива их несколько)
                if (urlIdx + 1 < urls.size) {
                    urlIdx += 1
                    error = null
                    player.setMediaItem(MediaItem.fromUri(urls[urlIdx]))
                    player.prepare()
                    player.playWhenReady = true
                } else {
                    error = e.errorCodeName + ": " + (e.message ?: "ошибка потока")
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            // плеер не release(): при уходе в гид звук продолжает играть
        }
    }

    LaunchedEffect(initial.channel.id) {
        load(initial.channel, archiveProg)
        focus.requestFocus()
    }

    // Короткий BACK: список → OSD → выход в гид. Долгий BACK завершает приложение.
    DisposableEffect(Unit) {
        val token = BackHub.push {
            when {
                detailProg != null -> detailProg = null
                listOpen -> listOpen = false
                osd -> osd = false
                else -> onClose()
            }
        }
        onDispose { BackHub.remove(token) }
    }

    // текущая и следующая передача
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(20_000); value = System.currentTimeMillis() }
    }
    var curProg by remember { mutableStateOf<Program?>(initial.program) }
    var nextProg by remember { mutableStateOf<Program?>(null) }
    LaunchedEffect(channel.id, archiveProg?.start, now) {
        if (archiveProg != null) {
            curProg = archiveProg
            nextProg = null
        } else {
            curProg = model.currentProgram(channel.id, now)
            nextProg = model.nextProgram(channel.id, now)
        }
    }

    // автоскрытие OSD
    LaunchedEffect(osd, channel.id, listOpen) {
        if (osd && !listOpen) {
            delay(5000)
            osd = false
        }
    }

    // быстрый список каналов: превью при переключении
    LaunchedEffect(listOpen, listSel) {
        if (listOpen) {
            delay(280)
            model.channels.getOrNull(listSel)?.let { ch ->
                if (ch.id != channel.id) load(ch, null)
            }
        }
    }
    LaunchedEffect(listOpen) {
        if (listOpen) {
            val i = model.channels.indexOfFirst { it.id == channel.id }
            if (i >= 0) { listSel = i; listState.scrollToItem(i.coerceAtLeast(0)) } else listSel = 0
        }
    }
    LaunchedEffect(listSel, listOpen) {
        if (listOpen) {
            val info = listState.layoutInfo.visibleItemsInfo
            if (info.isNotEmpty()) {
                val first = info.first().index
                val last = info.last().index
                if (listSel <= first || listSel >= last - 1) {
                    listState.animateScrollToItem((listSel - 2).coerceAtLeast(0))
                }
            }
        }
    }
    LaunchedEffect(digits) {
        if (digits.isNotEmpty()) {
            delay(1600)
            digits = ""
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                val code = ev.nativeKeyEvent.keyCode
                val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A
                // открыта карточка описания — ↑↓ прокручивают, OK закрывает (по отпусканию)
                if (detailProg != null) {
                    if (ev.type == KeyEventType.KeyDown) {
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> scope.launch { detailScroll.animateScrollBy(detailStep) }
                            KeyEvent.KEYCODE_DPAD_UP -> scope.launch { detailScroll.animateScrollBy(-detailStep) }
                        }
                    } else if (isOk) detailProg = null
                    return@onPreviewKeyEvent true
                }
                // длинное OK — описание передачи, короткое — показать/скрыть OSD
                if (isOk && !listOpen) {
                    if (ev.type == KeyEventType.KeyDown) {
                        // время начала удержания — только по первому KeyDown, автоповторы его не сдвигают
                        if (ev.nativeKeyEvent.repeatCount == 0) centerAt = ev.nativeKeyEvent.eventTime
                        return@onPreviewKeyEvent true
                    } else {
                        val held = centerAt != 0L && ev.nativeKeyEvent.eventTime - centerAt >= 550
                        centerAt = 0L
                        if (held) curProg?.let { detailProg = it } else osd = !osd
                        return@onPreviewKeyEvent true
                    }
                }
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                // ---------- быстрый список ----------
                if (listOpen) {
                    return@onPreviewKeyEvent when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> { listSel = (listSel - 1).coerceAtLeast(0); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { listSel = (listSel + 1).coerceAtMost(model.channels.lastIndex); true }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> { listOpen = false; true }
                        else -> false
                    }
                }

                if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                    digits = (if (digits.length >= 3) "" else digits) + (code - KeyEvent.KEYCODE_0)
                    digits.toIntOrNull()?.let { want ->
                        val idx = model.channels.indexOfFirst { it.num == want }
                        if (idx >= 0) load(model.channels[idx], null)
                    }
                    return@onPreviewKeyEvent true
                }

                when (code) {
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { switchBy(1); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { switchBy(-1); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_DPAD_UP -> { switchBy(-1); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { switchBy(1); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { listOpen = true; return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { onClose(); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_INFO -> { osd = true; return@onPreviewKeyEvent true }
                }
                false
            }
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    // не перехватываем фокус и клавиши: пульт должен доходить до Compose-обработчика
                    isFocusable = false
                    isFocusableInTouchMode = false
                    isClickable = false
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { view -> view.player = player },
            onRelease = { view -> view.player = null },
            modifier = Modifier.fillMaxSize()
        )

        // ---------- отключаемые часы в правом верхнем углу ----------
        if (model.clockMode != 0) {
            Box(Modifier.fillMaxSize().padding(top = 14.dp, end = 18.dp), contentAlignment = Alignment.TopEnd) {
                val t = fmtTime(now)
                when (model.clockMode) {
                    2 -> Text(
                        t,
                        color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.78f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                    3 -> Box {
                        // белые часы с тёмной обводкой, без фона
                        val base = TextStyle(color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                        Text(t, style = base.copy(drawStyle = Stroke(width = 6f, join = StrokeJoin.Round)), color = Color.Black)
                        Text(t, style = base, color = Color.White)
                    }
                    else -> Text(
                        t,
                        color = Color.White.copy(alpha = 0.92f), fontSize = 20.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.42f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // ---------- карточка описания передачи (длинное OK) ----------
        detailProg?.let { prog -> ProgramDetailDialog(prog, channel.name, now, detailScroll) }

        // ---------- OSD ----------
        if (osd && !listOpen) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                        .height(112.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(C.Panel.copy(alpha = 0.90f))
                        .border(1.dp, C.Border, RoundedCornerShape(14.dp))
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        channel.num.toString().padStart(3, '0'),
                        color = C.Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(14.dp))
                    Logo(channel.logo, 56.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                channel.name, color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                            )
                            if (archiveProg != null) {
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    "АРХИВ",
                                    color = C.OnAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(C.Accent)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            if (channel.favorite) {
                                Spacer(Modifier.width(8.dp))
                                Text("★", color = C.Accent, fontSize = 15.sp)
                            }
                        }
                        val p = curProg
                        if (p != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${fmtTimeRange(p.start, p.end)}   ${p.title.ifBlank { "Без названия" }}",
                                    color = C.Text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (archiveProg == null) {
                                val frac = ((now - p.start).toFloat() / (p.end - p.start).toFloat()).coerceIn(0f, 1f)
                                Spacer(Modifier.height(5.dp))
                                Box(
                                    Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.Border)
                                ) {
                                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(C.Accent))
                                }
                                val np = nextProg
                                if (np != null) {
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        "Далее: ${np.title} (${fmtTime(np.start)})",
                                        color = C.Text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        } else {
                            Text(
                                if (error != null) "Ошибка: $error" else "Загрузка потока…",
                                color = if (error != null) Color(0xFFFF6B6B) else C.Text2,
                                fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(fmtTime(now), color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                        Text("OK — инфо · удерж. OK — описание · ► список · ◄ гид", color = C.Text2.copy(alpha = 0.6f), fontSize = 11.sp)
                    }
                }
            }
        } else if (!osd && !listOpen && error != null) {
            Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.TopCenter) {
                Text(
                    "Ошибка: $error",
                    color = Color(0xFFFF6B6B), fontSize = 15.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(C.Panel.copy(alpha = 0.9f))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }

        // ---------- быстрый список каналов ----------
        if (listOpen) {
            Row(Modifier.fillMaxSize()) {
                // превью слева: что играет сейчас
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Column(
                        Modifier
                            .width(320.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(C.Panel.copy(alpha = 0.92f))
                            .border(1.dp, C.Border, RoundedCornerShape(14.dp))
                            .padding(18.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                channel.num.toString().padStart(3, '0'),
                                color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(10.dp))
                            Logo(channel.logo, 40.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(channel.name, color = C.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            curProg?.title ?: "Нет программы передач",
                            color = C.Text, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        curProg?.let {
                            Text(fmtTimeRange(it.start, it.end), color = C.Text2, fontSize = 13.sp)
                        }
                    }
                }
                // список справа
                Column(
                    Modifier
                        .width(420.dp)
                        .fillMaxHeight()
                        .background(C.Panel.copy(alpha = 0.94f))
                        .padding(vertical = 20.dp)
                ) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(model.channels, key = { _, ch -> ch.id }) { i, ch ->
                            val focused = i == listSel
                            val playing = ch.id == channel.id
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (focused) C.Accent else Color.Transparent)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    ch.num.toString(),
                                    color = if (focused) C.OnAccent else C.Text2, fontSize = 14.sp,
                                    modifier = Modifier.width(38.dp)
                                )
                                Text(
                                    ch.name,
                                    color = if (focused) C.OnAccent else C.Text,
                                    fontSize = 16.sp,
                                    fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (playing) Text("●", color = if (focused) C.OnAccent else C.Accent, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        if (digits.isNotEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Text(
                    digits,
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
