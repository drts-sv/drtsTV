package com.drts.tv

import android.view.KeyEvent
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.drts.tv.data.Archive
import com.drts.tv.data.Channel
import com.drts.tv.data.Net
import com.drts.tv.data.Program
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    // Второй вариант ссылки (.ts вместо .m3u8) пробовать не стоит: провайдер отдаёт его только
    // для отдельных источников, а у остальных он даёт 404/нечитаемый поток и лишние 1-2 с ожидания.
    return listOf(ch.streamUrl)
}

/** Понятный текст ошибки потока вместо кода ExoPlayer. */
/** Ошибка сетевого уровня (хост не отвечает/таймаут/обрыв) — повод сменить User-Agent потока. */
internal fun isNetError(e: PlaybackException): Boolean = when (e.errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    PlaybackException.ERROR_CODE_TIMEOUT,
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> true
    else -> false
}

internal fun friendlyStreamError(e: PlaybackException): String {
    val http = (e.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode
    return when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
            "Нет связи с сервером канала — проверьте интернет"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Сервер канала не отвечает — попробуйте позже"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> when (http) {
            404 -> "Канал сейчас не вещает (поток не найден, 404)"
            403 -> "Доступ к потоку закрыт (403) — проверьте подписку"
            502, 503, 504 -> "Сервер канала перегружен (ошибка $http) — попробуйте позже"
            null -> "Сервер канала вернул ошибку"
            else -> "Сервер канала вернул ошибку $http"
        }
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, PlaybackException.ERROR_CODE_IO_UNSPECIFIED ->
            "Поток недоступен — канал временно не вещает"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
            "Поток повреждён или в неподдерживаемом формате"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "Формат потока не поддерживается телевизором"
        PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ->
            "Поток отстал от эфира — нажмите OK для перезапуска"
        else -> "Канал недоступен — поток не получен"
    }
}

/**
 * Состояние плеера вынесено в класс: локальных переменных в PlayerOverlay было больше,
 * чем допускает верификатор ART (VerifyError на Android 9), теперь в методе один стейт.
 */
internal class PlayerState(initial: PlayTarget) {
    var channel by mutableStateOf(initial.channel)
    var archiveProg by mutableStateOf(if (initial.archive) initial.program else null)
    var urlIdx by mutableIntStateOf(0)
    var errorNet by mutableStateOf(false)   // ошибка сетевого уровня — сменить UA при повторе
    var retryN by mutableIntStateOf(0)
    var buffering by mutableStateOf(true)
    var archPos by mutableLongStateOf(0L)
    var archWin by mutableLongStateOf(0L)
    var archWinEnd by mutableLongStateOf(0L)
    var archOpenAt by mutableLongStateOf(0L)
    var archPosAt by mutableLongStateOf(0L)
    var archRefAt by mutableLongStateOf(0L)
    var archPaused by mutableStateOf(false)
    var archDur by mutableLongStateOf(0L)
    var osdTick by mutableIntStateOf(0)
    var seekOpen by mutableStateOf(false)
    var playingNow by mutableStateOf(true)
    var osd by mutableStateOf(true)
    var listOpen by mutableStateOf(false)
    var listSel by mutableIntStateOf(0)
    var listGroupOpen by mutableStateOf(false)
    var groupSel by mutableIntStateOf(0)
    var listLoading by mutableStateOf(false)
    var digits by mutableStateOf("")
    var helpOpen by mutableStateOf(false)
    var helpSel by mutableIntStateOf(1)
    var lastOkUp by mutableStateOf(0L)
    var histOpen by mutableStateOf(false)
    var histSel by mutableIntStateOf(0)
    var favOpen by mutableStateOf(false)
    var favSel by mutableIntStateOf(0)
    var backHint by mutableStateOf(false)
    var detailFresh by mutableStateOf(false)
    var centerAt by mutableStateOf(0L)
    var centerLongFired by mutableStateOf(false)
    var keyLongFired by mutableStateOf(false)
}

@Composable
fun PlayerOverlay(
    model: AppModel,
    initial: PlayTarget,
    active: Boolean = true,
    osdHidden: Boolean = false,   // видео играет, но OSD плеера скрыт (поверх — настройки)
    onOpenGuide: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onClose: () -> Unit = {},
) {
    val st = remember { PlayerState(initial) }
    with(st) {
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(channel.id) { model.setLastChannel(channel.id, channel.name) }
    // флаг для индикатора обновления телепрограммы: он ставится левее значка «архив», не поверх него
    LaunchedEffect(initial.archive, archiveProg != null) {
        model.archiveActive = archiveProg != null || initial.archive
    }
    DisposableEffect(Unit) { onDispose { model.archiveActive = false } }
    var urls by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var curProg by remember { mutableStateOf<Program?>(initial.program) }
    var seekJob by remember { mutableStateOf<Job?>(null) }
    var archJob by remember { mutableStateOf<Job?>(null) }
    var listGroupId by remember { mutableStateOf<Long?>(null) }
    var listChannels by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var listProgs by remember { mutableStateOf<Map<Long, Program>>(emptyMap()) }
    var detailProg by remember { mutableStateOf<Program?>(null) }
    var okJob by remember { mutableStateOf<Job?>(null) }
    var histItems by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var histProgs by remember { mutableStateOf<Map<Long, Program>>(emptyMap()) }
    var histJob by remember { mutableStateOf<Job?>(null) }
    var favItems by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var favProgs by remember { mutableStateOf<Map<Long, Program>>(emptyMap()) }
    var favJob by remember { mutableStateOf<Job?>(null) }
    var backHintJob by remember { mutableStateOf<Job?>(null) }
    // звёздочка избранного / лого обновляются, если канал правили в редакторе
    LaunchedEffect(model.channels) {
        model.channels.firstOrNull { it.id == channel.id }?.let { ch ->
            if (ch.favorite != channel.favorite || ch.logo != channel.logo || ch.name != channel.name) {
                channel = channel.copy(favorite = ch.favorite, logo = ch.logo, name = ch.name)
            }
        }
    }
    val detailScroll = rememberScrollState()
    val detailStep = with(LocalDensity.current) { 140.dp.toPx() }
    LaunchedEffect(detailProg) { if (detailProg != null) detailScroll.scrollTo(0) }
    var holdJob by remember { mutableStateOf<Job?>(null) }
    var keyJob by remember { mutableStateOf<Job?>(null) }
    var listJob by remember { mutableStateOf<Job?>(null) }
    val listState = rememberLazyListState()
    val groupState = rememberLazyListState()

    // пункты меню групп: null — все каналы, -1 — избранное, далее группы плейлиста
    // (список пересобирается только при смене состава групп/счётчиков, а не на каждую рекомпозицию)
    val groupEntries: List<Triple<Long?, String, Int>> = remember(model.groups, model.groupStats) {
        listOf(
            Triple<Long?, String, Int>(null, "Все каналы", model.groupStats.total),
            Triple<Long?, String, Int>(-1L, "Избранное", model.groupStats.favorites),
        ) + model.groups.map { g ->
            Triple<Long?, String, Int>(g.id, g.name, model.groupStats.perGroup[g.id] ?: 0)
        }
    }

    val player = remember { model.ensurePlayer() }

    /** Окно архива в m3u8: время первого и последнего сегмента (abs ms), …/<epoch>.ts */
    suspend fun fetchWindow(url: String): Pair<Long, Long>? = withContext(Dispatchers.IO) {
        try {
            val t = Net.getText(url, 8000)
            val ts = Regex("/(\\d{13})\\.ts").findAll(t).mapNotNull { it.groupValues[1].toLongOrNull() }.toList()
            if (ts.isEmpty()) null else ts.min() to (ts.max() + 10_000L)
        } catch (_: Throwable) {
            null
        }
    }

    /** Ссылки на архив с позиции absFrom (для текущей передачи конец обрезается по «сейчас»). */
    fun archiveCands(p: Program, absFrom: Long): List<String> {
        val pl = model.active ?: return emptyList()
        val end = p.end.coerceAtMost(System.currentTimeMillis() - 1000L)
        if (absFrom >= end - 1000L) return emptyList()
        return Archive.urls(pl, channel, p.copy(start = absFrom, end = end))
    }

    /** Открыть архивное окно ровно на нужном времени: окно архива всегда кончается на ~60 с позже utc,
     *  поэтому подгоняем utc, чтобы правый край окна (автостарт плеера) пришёлся на цель. */
    fun openArchiveWindow(p: Program, cands: List<String>, targetOff: Long) {
        archJob?.cancel()
        archJob = scope.launch {
            val abs = p.start + targetOff
            var u = cands[0]
            var w = fetchWindow(u)
            var tries = 0
            while (w != null && kotlin.math.abs(w.second - abs) > 4000L && tries < 3) {
                val c2 = archiveCands(p, abs + (abs - w.second))
                if (c2.isEmpty()) break
                u = c2[0]
                w = fetchWindow(u) ?: break
                tries++
            }
            if (archiveProg == null || archiveProg != p) return@launch
            archWin = w?.first ?: abs
            archWinEnd = w?.second ?: (abs + 60_000L)
            archOpenAt = System.currentTimeMillis()
            archPosAt = targetOff
            archRefAt = archOpenAt
            android.util.Log.d("drtsTV", "archiveWindow win=$archWin end=$archWinEnd target=$abs diff=${(w?.second ?: 0L) - abs} tries=$tries url=${u.take(160)}")
            archPos = targetOff
            archPaused = false
            urls = cands
            urlIdx = 0
            error = null
            buffering = true
            player.setMediaItem(MediaItem.fromUri(u))
            player.prepare()
            player.playWhenReady = true
        }
    }

    fun load(ch: Channel, prog: Program?, note: Boolean = true) {
        archJob?.cancel()
        seekJob?.cancel()
        if (ch.id != channel.id) { retryN = 0; errorNet = false }
        channel = ch
        archiveProg = prog
        seekOpen = false
        archWin = 0L
        archWinEnd = 0L
        archOpenAt = 0L
        archPos = 0L
        archPaused = false
        archDur = prog?.let { (it.end - it.start).coerceAtLeast(1L) } ?: 0L
        if (note) model.noteChannel(ch)
        val pl = model.active
        val archUrls = if (prog != null && pl != null) Archive.urls(pl, ch, prog) else emptyList()
        val cands = if (archUrls.isNotEmpty()) archUrls else candidates(model, ch, prog)
        urls = cands
        urlIdx = 0
        error = null
        buffering = true
        if (cands.isEmpty()) {
            buffering = false
            error = "Нет ссылки на поток"
            return
        }
        android.util.Log.d("drtsTV", "load ${ch.name} prog=${prog?.title} arch=${archUrls.isNotEmpty()} url=${cands[0].take(140)}")
        if (archUrls.isNotEmpty() && prog != null) {
            openArchiveWindow(prog, archUrls, 0L)
        } else {
            player.setMediaItem(MediaItem.fromUri(cands[0]))
            player.prepare()
            player.playWhenReady = true
        }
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

    /** ↑↓ — карточки истории каналов (от нового к старому), затем переключение на выбранный. */
    fun historyBrowse(delta: Int) {
        scope.launch {
            if (!histOpen) {
                // первое нажатие только открывает меню истории на текущем канале
                val items = model.historyList()
                if (items.isEmpty()) { switchBy(delta); return@launch }
                histItems = items
                histSel = items.indexOfFirst { it.id == channel.id }.coerceAtLeast(0)
                histOpen = true
                histProgs = emptyMap()
                scope.launch {
                    val m = model.currentPrograms(items.map { it.id }, System.currentTimeMillis())
                    if (histOpen) histProgs = m
                }
                histJob?.cancel()
                histJob = scope.launch {
                    delay(2500)
                    histOpen = false
                }
                return@launch
            }
            histSel = ((histSel + delta) % histItems.size + histItems.size) % histItems.size
            histJob?.cancel()
            histJob = scope.launch {
                delay(950)
                val ch = histItems.getOrNull(histSel)
                histOpen = false
                if (ch != null && ch.id != channel.id) load(ch, null)
            }
        }
    }

    /** Загрузить каналы и их текущие передачи для панели списка каналов. */
    fun loadList(gid: Long?) {
        listJob?.cancel()
        listLoading = true
        listJob = scope.launch {
            try {
                val chs = model.groupChannels(gid)
                val progs = model.currentPrograms(chs.map { it.id }, System.currentTimeMillis())
                android.util.Log.d("drtsTV", "chlist gid=$gid chs=${chs.size} progs=${progs.size}")
                listChannels = chs
                listProgs = progs
                val i = chs.indexOfFirst { it.id == channel.id }
                listSel = if (i >= 0) i else 0
                listLoading = false
            } catch (e: Throwable) {
                android.util.Log.w("drtsTV", "chlist error: ${e.message}")
                listLoading = false
            }
        }
    }

    /** Открыть список каналов: данные стартуют сразу, панель не мигает «пусто → загрузка → список». */
    fun openList() {
        listGroupOpen = false
        listChannels = emptyList()
        listProgs = emptyMap()
        val gid = if (channel.favorite && model.groupId == -1L) -1L else channel.groupId
        listGroupId = gid
        listOpen = true
        loadList(gid)
    }

    /** Выполнить действие, назначенное на кнопку пульта (Настройки → Управление). */
    /** «Избранное»: чаще всего просматриваемые каналы (до 10) — панель в стиле недавних. */
    fun openFavs() {
        scope.launch {
            val items = model.favoritesList()
            if (items.isEmpty()) return@launch
            favItems = items
            favSel = items.indexOfFirst { it.id == channel.id }.coerceAtLeast(0)
            favProgs = emptyMap()
            favOpen = true
            scope.launch {
                val m = model.currentPrograms(items.map { it.id }, System.currentTimeMillis())
                if (favOpen) favProgs = m
            }
            favJob?.cancel()
            favJob = scope.launch {
                delay(7000)
                favOpen = false
            }
        }
    }

    fun runAction(act: String) {
        when (act) {
            "chlist" -> openList()
            "favorites" -> openFavs()
            "guide" -> onOpenGuide()
            "historyUp" -> historyBrowse(-1)
            "historyDown" -> historyBrowse(1)
            "info" -> { osd = true; osdTick += 1 }
        }
    }

    /** Перемотка: в архиве — по позиции передачи, в эфире — вход в отложенный просмотр (архив с ~70 с назад). */
    fun seekBy(deltaMs: Long) {
        val nowMs = System.currentTimeMillis()
        // эфир: включаем «архив текущей передачи» (провайдер отдаёт архив не ближе ~60 с к эфиру)
        var p = archiveProg
        if (p == null) {
            val cp = curProg ?: return
            if (deltaMs > 0) return
            val liveOff = (nowMs - cp.start).coerceAtLeast(0L)
            // проверку — до перевода состояния в «архив»: иначе значок АРХИВ и пауза в архиве при живом потоке
            if (liveOff < 75_000L) return // передача только началась — архив ещё не отдаётся
            p = cp
            archiveProg = cp
            archDur = (cp.end - cp.start).coerceAtLeast(1L)
            archWin = 0L; archWinEnd = 0L; archOpenAt = 0L
            val targetLive = (liveOff - 70_000L).coerceAtLeast(0L)
            val tgt = cp.start + targetLive
            seekOpen = true; osd = true; osdTick += 1
            archPos = targetLive; archPosAt = targetLive; archRefAt = nowMs
            val cands = archiveCands(cp, tgt)
            android.util.Log.d("drtsTV", "timeshift enter targetLive=$targetLive cands=${cands.size}")
            if (cands.isNotEmpty()) openArchiveWindow(cp, cands, targetLive)
            return
        }
        val total = (p.end - p.start).coerceAtLeast(1000L)
        // у текущей передачи провайдер отдаёт архив не ближе ~70 с к эфиру; у прошедшей — до конца
        val maxOff = if (p.end > nowMs) ((nowMs - 70_000L - p.start)).coerceAtLeast(0L)
        else ((p.end - p.start) - 1000L).coerceAtLeast(0L)
        val cur = (if (archPaused) archPos else archPosAt + (nowMs - archRefAt)).coerceIn(0L, maxOff)
        // вперёд до live: у текущей передачи за пределом — возвращаемся на live-поток
        if (p.end > nowMs && cur + deltaMs >= maxOff) {
            seekOpen = false
            load(channel, null)
            return
        }
        val target = (cur + deltaMs).coerceIn(0L, maxOff.coerceAtMost((total - 1000L).coerceAtLeast(0L)))
        val absTarget = p.start + target
        seekJob?.cancel()
        archPos = target
        archPosAt = target
        archRefAt = nowMs
        seekOpen = true
        osd = true
        osdTick += 1
        // каждый сдвиг — новое окно архива с нужного времени (плейлист провайдера «живой»,
        // его MEDIA-SEQUENCE не растёт, поэтому seekTo внутри окна не надёжен)
        val cands = archiveCands(p, absTarget)
        android.util.Log.d("drtsTV", "seekBy d=$deltaMs cur=$cur target=$target reload=${cands.isNotEmpty()}")
        if (cands.isNotEmpty()) openArchiveWindow(p, cands, target)
        else {
            archPosAt = cur; archRefAt = nowMs; archPos = cur
        }
    }

    /** Пауза/продолжить (кнопка в плашке перемотки, OK). */
    fun togglePause() {
        val nowMs = System.currentTimeMillis()
        if (archiveProg != null) {
            if (player.playWhenReady) {
                // пауза: фиксируем позицию архива, часы и полоса замирают
                archPos = (archPosAt + (nowMs - archRefAt)).coerceIn(0L, (archDur - 1000L).coerceAtLeast(0L))
                archPosAt = archPos
                archRefAt = nowMs
                archPaused = true
            } else {
                archRefAt = nowMs
                archPosAt = archPos
                archPaused = false
            }
        }
        player.playWhenReady = !player.playWhenReady
        osdTick += 1
    }

    // позиция архива для полосы перемотки — по стенным часам (плейлист архива «живой», скользит 1:1).
    // Тикаем только пока видна инфо-плашка или плашка перемотки: в остальное время позиция
    // считается от archPosAt/archRefAt при следующем показе — без лишних рекомпозиций.
    LaunchedEffect(archiveProg, channel.id, osd || seekOpen, archPaused) {
        val p = archiveProg ?: return@LaunchedEffect
        if ((!osd && !seekOpen) || archPaused) return@LaunchedEffect
        val total = (p.end - p.start).coerceAtLeast(1L)
        val maxPos = (total - 1000L).coerceAtLeast(0L)
        while (true) {
            archDur = total
            val raw = archPosAt + (System.currentTimeMillis() - archRefAt)
            archPos = (raw / 1000L * 1000L).coerceIn(0L, maxPos)
            delay(1000)
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) { retryN = 0; errorNet = false }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playingNow = isPlaying
            }
            override fun onPlayerError(e: PlaybackException) {
                // пробуем следующий вариант ссылки (для архива их несколько)
                if (urlIdx + 1 < urls.size) {
                    urlIdx += 1
                    error = null
                    buffering = true
                    player.setMediaItem(MediaItem.fromUri(urls[urlIdx]))
                    player.prepare()
                    player.playWhenReady = true
                } else {
                    buffering = false
                    android.util.Log.w("drtsTV", "player error ${e.errorCodeName}: ${e.message}")
                    errorNet = isNetError(e)
                    error = friendlyStreamError(e)
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            // плеер не release(): при уходе в гид звук продолжает играть
        }
    }

    LaunchedEffect(initial.channel.id, initial.program?.start, initial.archive) {
        // выбор в гиде: тот же канал, но другая передача/архив — тоже перезагружаем
        if (initial.archive && initial.program != null) load(initial.channel, initial.program)
        else load(initial.channel, null)
    }
    // Фокус возвращается к плееру, когда закрываются окна поверх него.
    LaunchedEffect(active, osdHidden) { if (active && !osdHidden) focus.requestFocus() }

    // Авто-повтор: при ошибке потока пробуем снова (2 → 3 → 5 → 8 с). Если ошибка сетевая —
    // меняем User-Agent потока: провайдер выбирает edge-хост по UA, и один UA может попасть
    // на недоступный узел. Счётчик сбрасывается при успешном старте воспроизведения.
    LaunchedEffect(error, channel.id, archiveProg?.start, retryN) {
        if (error == null) return@LaunchedEffect
        val d = when (retryN) { 0 -> 2_000L; 1 -> 3_000L; 2 -> 5_000L; else -> 8_000L }
        delay(d)
        val ua = if (errorNet) model.cycleStreamUa() else null
        android.util.Log.d("drtsTV", "auto-retry ${channel.name} n=$retryN ua=$ua")
        val osdWas = osd
        retryN += 1
        load(channel, archiveProg, note = false)
        osd = osdWas
    }

    // Короткий BACK: закрываем окна поверх плеера (описание → список → OSD), сам плеер остаётся.
    DisposableEffect(Unit) {
        val token = BackHub.push {
            when {
                helpOpen -> helpOpen = false
                favOpen -> { favOpen = false; favJob?.cancel() }
                histOpen -> { histOpen = false; histJob?.cancel() }
                detailProg != null -> detailProg = null
                listOpen -> if (listGroupOpen) listGroupOpen = false else listOpen = false
                seekOpen -> { seekOpen = false; osd = false }
                osd -> osd = false
                archiveProg != null -> load(channel, null)
                else -> {
                    // закрывать нечего: подсказываем, как выйти из приложения
                    backHint = true
                    backHintJob?.cancel()
                    backHintJob = scope.launch { delay(2600); backHint = false }
                }
            }
        }
        onDispose { BackHub.remove(token) }
    }

    // текущая и следующая передача + часы; пока экран плеера закрыт (гид/настройки) — не тикаем
    val now by produceState(System.currentTimeMillis(), active) {
        if (!active) return@produceState
        while (true) { value = System.currentTimeMillis(); delay(20_000) }
    }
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
    LaunchedEffect(osd, channel.id, listOpen, osdTick, seekOpen) {
        if (osd && !listOpen && !seekOpen) {
            delay(5000)
            osd = false
        }
    }

    // быстрый список каналов: при открытии — группа играющего канала + её каналы и передачи
    // данные списка грузит loadList(); тут только прокрутка к текущему каналу после загрузки
    LaunchedEffect(listOpen, listLoading, listGroupId) {
        // только после загрузки данных (не на каждый шаг выбора — иначе список «перестраивается»)
        if (listOpen && !listLoading && listChannels.isNotEmpty()) {
            runCatching { listState.scrollToItem((listSel - 2).coerceAtLeast(0)) }
        }
    }
    LaunchedEffect(listGroupOpen, groupSel) {
        if (listGroupOpen) {
            val i = (groupSel - 3).coerceAtLeast(0)
            if (groupState.firstVisibleItemIndex != i) groupState.animateScrollToItem(i)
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
                // плашка перемотки — модальный режим: перемотка / пауза, выход только BACK
                if (seekOpen) {
                    if (ev.type == KeyEventType.KeyDown) {
                        when (code) {
                            KeyEvent.KEYCODE_BACK -> return@onPreviewKeyEvent false
                            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND,
                            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> seekBy(-model.seekSec * 1000L)
                            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                            KeyEvent.KEYCODE_MEDIA_NEXT -> seekBy(model.seekSec * 1000L)
                            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> togglePause()
                            // вниз — скрыть плашку перемотки и вернуть инфо-плашку
                            KeyEvent.KEYCODE_DPAD_DOWN -> { seekOpen = false; osd = true; osdTick += 1 }
                            else -> {}
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                if (backHint && ev.type == KeyEventType.KeyDown && code != KeyEvent.KEYCODE_BACK) backHint = false
                // открыта подсказка по кнопкам — ←→ переключают пункты, OK активирует, остальное игнорируем
                if (helpOpen) {
                    if (ev.type == KeyEventType.KeyDown) {
                        val n = helpFlat(model.binds).size
                        when (code) {
                            // ↑↓ — по пунктам справки (и дальше на кнопки внизу)
                            KeyEvent.KEYCODE_DPAD_UP -> helpSel = if (helpSel > 0) helpSel - 1 else n + 1
                            KeyEvent.KEYCODE_DPAD_DOWN -> helpSel = if (helpSel < n + 1) helpSel + 1 else 0
                            // ◄ — «Параметры», ► — «Закрыть»
                            // «Закрыть» в центре, «Параметры» справа: ◄ — закрыть, ► — параметры
                            KeyEvent.KEYCODE_DPAD_LEFT -> helpSel = n
                            KeyEvent.KEYCODE_DPAD_RIGHT -> helpSel = n + 1
                            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                                if (helpSel == n + 1) { helpOpen = false; onOpenSettings() }
                                else if (helpSel == n) helpOpen = false
                            }
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                // открыта карточка описания — ↑↓ прокручивают, OK закрывает (по отпусканию)
                if (detailProg != null) {
                    if (ev.type == KeyEventType.KeyDown) {
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> scope.launch { detailScroll.animateScrollBy(detailStep) }
                            KeyEvent.KEYCODE_DPAD_UP -> scope.launch { detailScroll.animateScrollBy(-detailStep) }
                        }
                    } else if (isOk) {
                        // карточка открыта удержанием — это отпускание той же кнопки, не закрываем
                        if (detailFresh) detailFresh = false else detailProg = null
                    }
                    return@onPreviewKeyEvent true
                }
                // ошибка потока: OK — повторить попытку
                if (error != null && isOk && !listOpen && !histOpen) {
                    if (ev.type == KeyEventType.KeyDown) load(channel, archiveProg)
                    return@onPreviewKeyEvent true
                }
                // длинное OK — описание передачи (карточка появляется во время удержания),
                // короткое — показать/скрыть OSD
                if (isOk && !listOpen) {
                    val rc = ev.nativeKeyEvent.repeatCount
                    if (ev.type == KeyEventType.KeyDown) {
                        if (rc == 0) {
                            // не полагаемся на автоповторы пульта: таймер от первого нажатия
                            centerLongFired = false
                            holdJob?.cancel()
                            holdJob = scope.launch {
                                delay(450)
                                if (!centerLongFired) {
                                    centerLongFired = true
                                    curProg?.let { detailProg = it; detailFresh = true }
                                }
                            }
                        }
                        return@onPreviewKeyEvent true
                    } else {
                        holdJob?.cancel(); holdJob = null
                        val held = centerLongFired
                        centerLongFired = false
                        if (!held) {
                            val t = ev.nativeKeyEvent.eventTime
                            if (lastOkUp != 0L && t - lastOkUp in 0..450) {
                                // двойное OK — подсказка по кнопкам пульта с пунктом «Параметры»;
                                // одиночное нажатие ещё не успело показать OSD
                                lastOkUp = 0L
                                okJob?.cancel(); okJob = null
                                helpSel = 0
                                helpOpen = true
                            } else {
                                lastOkUp = t
                                okJob?.cancel()
                                okJob = scope.launch {
                                    delay(430)
                                    lastOkUp = 0L
                                    osd = !osd
                                }
                            }
                        }
                        return@onPreviewKeyEvent true
                    }
                }
                // ---------- быстрый список: каналы / группы ----------
                if (listOpen) {
                    // OK: короткое — выбрать канал (или группу), длинное — описание передачи
                    if (isOk) {
                        val rc = ev.nativeKeyEvent.repeatCount
                        if (ev.type == KeyEventType.KeyDown) {
                            if (rc == 0) {
                                centerLongFired = false
                                holdJob?.cancel()
                                holdJob = scope.launch {
                                    delay(450)
                                    if (!centerLongFired) {
                                        centerLongFired = true
                                        val ch = listChannels.getOrNull(listSel)
                                        (ch?.let { listProgs[it.id] } ?: curProg)?.let {
                                            detailProg = it; detailFresh = true
                                        }
                                    }
                                }
                            }
                            return@onPreviewKeyEvent true
                        } else {
                            holdJob?.cancel(); holdJob = null
                            val held = centerLongFired
                            centerLongFired = false
                            if (!held && !listLoading) {
                                if (listGroupOpen) {
                                    val gid = groupEntries.getOrNull(groupSel)?.first
                                    listGroupOpen = false
                                    listGroupId = gid
                                    listChannels = emptyList()
                                    listProgs = emptyMap()
                                    listSel = 0
                                    loadList(gid)
                                } else {
                                    listOpen = false
                                    model.setGroup(listGroupId)
                                    listChannels.getOrNull(listSel)?.let { ch ->
                                        if (ch.id != channel.id) load(ch, null) else model.noteChannel(channel)
                                    }
                                }
                            }
                            return@onPreviewKeyEvent true
                        }
                    }
                    if (listLoading) return@onPreviewKeyEvent true
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (listGroupOpen) {
                        val n = groupEntries.size.coerceAtLeast(1)
                        return@onPreviewKeyEvent when (code) {
                            KeyEvent.KEYCODE_DPAD_UP -> { groupSel = (groupSel - 1 + n) % n; true }
                            KeyEvent.KEYCODE_DPAD_DOWN -> { groupSel = (groupSel + 1) % n; true }
                            // OK или ► — открываем каналы выбранной группы
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                val gid = groupEntries.getOrNull(groupSel)?.first
                                listGroupOpen = false
                                listGroupId = gid
                                listChannels = emptyList()
                                listProgs = emptyMap()
                                listSel = 0
                                loadList(gid)
                                true
                            }
                            // ◄ — закрыть меню групп, остаёмся на текущем списке
                            KeyEvent.KEYCODE_DPAD_LEFT -> { listGroupOpen = false; true }
                            else -> true
                        }
                    }
                    return@onPreviewKeyEvent when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> { listSel = (listSel - 1).coerceAtLeast(0); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            listSel = (listSel + 1).coerceAtMost((listChannels.size - 1).coerceAtLeast(0)); true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            groupSel = groupEntries.indexOfFirst { it.first == listGroupId }.coerceAtLeast(0)
                            listGroupOpen = true
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> true
                        else -> false
                    }
                }

                // «Избранное» (долгое ►): ↑↓ — выбор, OK — переключить, BACK/◄/► — закрыть
                if (favOpen) {
                    // отпускание и автоповтор удержанной кнопки не закрывают панель
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                    // любой шаг продлевает автозакрытие
                    favJob?.cancel()
                    favJob = scope.launch { delay(7000); if (favOpen) favOpen = false }
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> favSel = (favSel - 1).coerceAtLeast(0)
                        KeyEvent.KEYCODE_DPAD_DOWN -> favSel = (favSel + 1).coerceAtMost((favItems.size - 1).coerceAtLeast(0))
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                            val ch = favItems.getOrNull(favSel)
                            favOpen = false
                            favJob?.cancel()
                            if (ch != null && ch.id != channel.id) load(ch, null)
                        }
                        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { favOpen = false; favJob?.cancel() }
                        else -> {}
                    }
                    return@onPreviewKeyEvent true
                }

                // ---------- переназначаемые кнопки (Настройки → Управление) ----------
                val kname = when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> "left"
                    KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
                    KeyEvent.KEYCODE_DPAD_UP -> "up"
                    KeyEvent.KEYCODE_DPAD_DOWN -> "down"
                    KeyEvent.KEYCODE_MENU -> "menu"
                    KeyEvent.KEYCODE_GUIDE -> "guide"
                    KeyEvent.KEYCODE_INFO -> "info"
                    else -> null
                }
                if (kname != null) {
                    // ▲ при открытой плашке информации — плашка перемотки (закреплено, держится до BACK)
                    if (kname == "up" && osd) {
                        if (ev.type == KeyEventType.KeyDown) { seekOpen = true; osdTick += 1 }
                        return@onPreviewKeyEvent true
                    }
                    val sAct = model.bindFor(kname, false)
                    val lAct = model.bindFor(kname, true)
                    if (sAct != null || lAct != null) {
                        if (ev.type == KeyEventType.KeyDown) {
                            if (ev.nativeKeyEvent.repeatCount == 0) {
                                keyLongFired = false
                                if (lAct != null) {
                                    keyJob?.cancel()
                                    keyJob = scope.launch {
                                        delay(480)
                                        if (!keyLongFired) {
                                            keyLongFired = true
                                            android.util.Log.d("drtsTV", "key long $kname -> $lAct")
                                            runAction(lAct)
                                        }
                                    }
                                }
                                if (sAct != null && lAct == null) runAction(sAct)
                            }
                        } else {
                            keyJob?.cancel(); keyJob = null
                            val fired = keyLongFired
                            keyLongFired = false
                            if (!fired && sAct != null && lAct != null) runAction(sAct)
                        }
                        return@onPreviewKeyEvent true
                    }
                }

                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                // UP при открытой плашке информации (если ▲ переназначили) — всё равно плашка перемотки
                if (code == KeyEvent.KEYCODE_DPAD_UP && osd) {
                    seekOpen = true
                    return@onPreviewKeyEvent true
                }

                // архив: ☰/GUIDE — гид (если кнопки не переназначены); выход на эфир — BACK
                if (archiveProg != null) {
                    when (code) {
                        KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_GUIDE -> { onOpenGuide(); return@onPreviewKeyEvent true }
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
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { historyBrowse(-1); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { historyBrowse(1); return@onPreviewKeyEvent true }
                }
                false
            }
    ) {
        val frameMode = model.frameMode
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    resizeMode = when (frameMode) {
                        1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                        2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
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
            update = { view ->
                view.player = player
                view.resizeMode = when (frameMode) {
                    1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
            onRelease = { view -> view.player = null },
            modifier = Modifier.fillMaxSize()
        )

        // любое меню/окно/уход в гид — все плашки информации скрыты
        val menusOpen = !active || osdHidden || listOpen || helpOpen || histOpen || favOpen || detailProg != null || backHint

        // ---------- ожидание потока (загрузка/буферизация) ----------
        if (buffering && !menusOpen && error == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        channel.num.toString().padStart(3, '0') + "  " + channel.name,
                        color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Dots()
                }
            }
        }

        // ---------- отключаемые часы в правом верхнем углу ----------
        if (model.clockMode != 0 && !menusOpen) {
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
                        // белые часы с тонкой тёмной обводкой, слегка полупрозрачные, без фона
                        val base = TextStyle(color = Color.White.copy(alpha = 0.86f), fontSize = 20.sp, fontWeight = FontWeight.Medium)
                        Text(t, style = base.copy(drawStyle = Stroke(width = 2f, join = StrokeJoin.Round)), color = Color.Black.copy(alpha = 0.85f))
                        Text(t, style = base)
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

        // ---------- карточка описания передачи (длинное OK) — плавное появление ----------
        AnimatedVisibility(visible = detailProg != null, enter = fadeIn(tween(220)), exit = fadeOut(tween(150))) {
            detailProg?.let { prog -> ProgramDetailDialog(prog, channel.name, now, detailScroll, model.osdAlpha) }
        }

        // двойное OK — подсказка по кнопкам пульта (в стиле OSD-плашек) + вход в параметры
        FadePanel(visible = helpOpen, duration = 200) {
            Box(Modifier.fillMaxSize()) {
                RemoteHelpOverlay(model.osdAlpha, helpSel, model.binds)
                val hn = helpFlat(model.binds).size
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // «Закрыть» — точно по центру экрана, «Параметры» (только иконка) — справа от неё
                    Spacer(Modifier.width(46.dp))
                    HelpChip("Закрыть", helpSel == hn)
                    Text(
                        "⚙",
                        color = if (helpSel == hn + 1) C.OnAccent else C.Text,
                        fontSize = 18.sp,
                        modifier = Modifier
                            .width(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (helpSel == hn + 1) C.Accent else C.Panel)
                            .border(1.dp, if (helpSel == hn + 1) C.Accent else C.Border, RoundedCornerShape(12.dp))
                            .padding(vertical = 10.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }

        // ↑↓ — карточки истории каналов: текущий по центру, новее — сверху, старее — снизу.
        // «Избранное» (долгое ►) — в том же стиле, по статистике просмотров.
        val cardsOpen = histOpen || favOpen
        val cardsItems = if (favOpen) favItems else histItems
        val cardsProgs = if (favOpen) favProgs else histProgs
        val cardsSel = if (favOpen) favSel else histSel
        if (cardsOpen && cardsItems.isNotEmpty()) {
            val itemH = 88.dp
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f * model.osdAlpha)),
                contentAlignment = Alignment.Center
            ) {
                // крупный заголовок режима с иконкой: часы — недавнее, звезда — избранное
                Column(
                    Modifier.align(Alignment.TopCenter).padding(top = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (favOpen) StarIcon(C.Accent, 30.dp) else ClockIcon(C.Accent, 30.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (favOpen) "Избранное" else "Недавние",
                            color = C.Accent, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold
                        )
                    }
                    Text(
                        if (favOpen) "формируется на основе ваших просмотров"
                        else "история переключений каналов",
                        color = C.Text2.copy(alpha = 0.85f), fontSize = 13.sp
                    )
                }
                Box(Modifier.fillMaxSize().padding(top = 74.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.height(itemH * 5), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.offset(y = itemH * (2 - cardsSel) + 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        cardsItems.forEachIndexed { i, ch ->
                            val sel = i == cardsSel
                            Row(
                                Modifier.width(460.dp).height(itemH - 8.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (sel) C.Accent.copy(alpha = 0.94f) else C.Panel.copy(alpha = 0.72f * model.osdAlpha))
                                    .border(1.dp, if (sel) Color.Transparent else C.Border, RoundedCornerShape(16.dp))
                                    .padding(horizontal = 18.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(56.dp).clip(RoundedCornerShape(10.dp))
                                        .background(Color.Black.copy(alpha = 0.28f)),
                                    contentAlignment = Alignment.Center
                                ) { Logo(ch.logo, 46.dp) }
                                Spacer(Modifier.width(14.dp))
                                Text(
                                    ch.num.toString().padStart(3, '0'),
                                    color = if (sel) C.OnAccent.copy(alpha = 0.8f) else C.Text2, fontSize = 14.sp
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        ch.name,
                                        color = if (sel) C.OnAccent else C.Text,
                                        fontSize = 20.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    val hp = cardsProgs[ch.id]
                                    if (hp != null) {
                                        Text(
                                            hp.title.ifBlank { "Без названия" },
                                            color = if (sel) C.OnAccent.copy(alpha = 0.78f) else C.Text2,
                                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (ch.favorite) {
                                    Spacer(Modifier.width(8.dp))
                                    Text("★", color = if (sel) C.OnAccent else C.Accent, fontSize = 15.sp)
                                }
                            }
                        }
                    }
                }
                }
            }
        }

        // ---------- подсказка по BACK (по центру экрана) ----------
        FadePanel(visible = backHint) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(C.Panel.copy(alpha = 0.94f * model.osdAlpha))
                        .border(1.dp, C.Border, RoundedCornerShape(14.dp))
                        .padding(horizontal = 22.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BackGlyph(C.Accent, 24.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Для закрытия приложения удерживайте кнопку BACK",
                        color = C.Text, fontSize = 17.sp, fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // ---------- OSD и сообщение об ошибке ----------
        PlayerOsdPanel(
            channel = channel,
            curProg = curProg,
            nextProg = nextProg,
            archiveProg = archiveProg,
            archPos = archPos,
            archDur = archDur,
            now = now,
            error = error,
            show = osd && !menusOpen && !seekOpen,
            showErrorBanner = !osd && !menusOpen && error != null,
            osdA = model.osdAlpha,
        )

        // ---------- плашка перемотки (▲ в плашке инфо; держится до BACK) ----------
        FadePanel(visible = seekOpen && !menusOpen) {
            SeekPanel(
                channel = channel,
                archiveProg = archiveProg,
                curProg = curProg,
                now = now,
                archPos = archPos,
                archDur = archDur,
                playingNow = playingNow,
                osdA = model.osdAlpha,
                stepSec = model.seekSec,
            )
        }

        // ---------- быстрый список каналов: каналы с передачами, ◄ — группы ----------
        FadePanel(visible = listOpen) {
            ChannelListPanel(
                channel = channel,
                curProg = curProg,
                now = now,
                listChannels = listChannels,
                listSel = listSel,
                listProgs = listProgs,
                listLoading = listLoading,
                listGroupOpen = listGroupOpen,
                groupSel = groupSel,
                listGroupId = listGroupId,
                groupEntries = groupEntries,
                listState = listState,
                groupState = groupState,
                osdA = model.osdAlpha,
                listLeft = model.binds["chlist"]?.startsWith("left") == true,
            )
        }

        // значок «архив» — только иконка 38×38 в правом нижнем углу (значок обновления телепрограммы встаёт левее на той же линии)
        if (archiveProg != null && !menusOpen && !osd && !seekOpen) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
                Box(
                    Modifier
                        .padding(end = 22.dp, bottom = 18.dp)
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFF101A26).copy(alpha = 0.43f * model.osdAlpha))
                        .border(1.dp, Color(0xFF3EA6FF).copy(alpha = 0.25f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    ArchiveIcon(20.dp, Color(0xFF7CC4FF))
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
                        .background(C.Panel.copy(alpha = model.osdAlpha))
                        .padding(horizontal = 24.dp, vertical = 4.dp)
                )
            }
        }
    }
}

    }

@Composable
private fun PlayerOsdPanel(
    channel: Channel,
    curProg: Program?,
    nextProg: Program?,
    archiveProg: Program?,
    archPos: Long,
    archDur: Long,
    now: Long,
    error: String?,
    show: Boolean,
    showErrorBanner: Boolean,
    osdA: Float = 1f,
) {
    AnimatedVisibility(visible = show, enter = fadeIn(tween(240)), exit = fadeOut(tween(170))) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp)
                    .height(112.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(C.Panel.copy(alpha = 0.90f * osdA))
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
                        if (archiveProg != null) {
                            val total = archDur.coerceAtLeast(1L)
                            val frac = (archPos.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            Spacer(Modifier.height(5.dp))
                            Box(
                                Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.Border)
                            ) {
                                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(C.Accent))
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(
                                "${fmtTime(p.start + archPos)} / ${fmtDur((total - archPos).coerceAtLeast(0L))}",
                                color = C.Text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (error != null) {
                                WarnIcon(Color(0xFFFF6B6B), 20.dp)
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(
                                if (error != null) error!! + "  ·  OK — повторить · автоповтор 2–8 с" else "Загрузка потока…",
                                color = if (error != null) Color(0xFFFF8A8A) else C.Text2,
                                fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(fmtTime(now), color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
    if (!show && showErrorBanner) {
        Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.TopCenter) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(C.Panel.copy(alpha = 0.92f * osdA))
                    .border(1.dp, Color(0xFF7A2B2B), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                WarnIcon(Color(0xFFFF6B6B), 20.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    error!! + "  ·  OK — повторить  ·  автоповтор 2–8 с",
                    color = Color(0xFFFF8A8A), fontSize = 15.sp
                )
            }
        }
    }

}

@Composable
private fun SeekPanel(
    channel: Channel,
    archiveProg: Program?,
    curProg: Program?,
    now: Long,
    archPos: Long,
    archDur: Long,
    playingNow: Boolean,
    osdA: Float = 1f,
    stepSec: Int = 10,
) {
    val arc = archiveProg
    val total = archDur.coerceAtLeast(1L)
    val frac = if (arc != null) (archPos.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    else curProg?.let { p -> ((now - p.start).toFloat() / (p.end - p.start).toFloat()).coerceIn(0f, 1f) } ?: 0f
    // тот же размер и стиль, что у информационной плашки: высота 112 dp, радиус 14 dp, тот же отступ
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .height(112.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(C.Panel.copy(alpha = 0.90f * osdA))
                .border(1.dp, C.Border, RoundedCornerShape(14.dp))
                .padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Logo(channel.logo, 56.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        channel.num.toString().padStart(3, '0'),
                        color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        channel.name, color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                    )
                    if (arc != null) {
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
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.Border)) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(C.Accent))
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // подсказки направления — всегда: ◄ назад, ► вперёд (шаг настраивается в «Управление»)
                    Text("◄ −$stepSec с", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(14.dp))
                    Text("+$stepSec с ►", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(14.dp))
                    if (arc == null) {
                        Text("ЭФИР", color = C.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(14.dp))
                    }
                    Text(
                        arc?.title ?: curProg?.title ?: "",
                        color = C.Text2, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (arc != null) "${fmtTime(arc.start + archPos)}"
                    else fmtTime(now),
                    color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium
                )
                Text(
                    if (arc != null) "осталось ${fmtDur((total - archPos).coerceAtLeast(0L))}"
                    else (curProg?.let { "${fmtTime(it.start)} — ${fmtTime(it.end)}" } ?: ""),
                    color = C.Text2, fontSize = 13.sp
                )
            }
            Spacer(Modifier.width(18.dp))
            // круглая кнопка пауза/плей (OK): играет — контур, на паузе — залита акцентом
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (playingNow) C.PanelHi else C.Accent)
                    .border(2.dp, C.Accent, RoundedCornerShape(999.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (playingNow) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.width(5.dp).height(20.dp).clip(RoundedCornerShape(2.dp)).background(C.Accent))
                        Box(Modifier.width(5.dp).height(20.dp).clip(RoundedCornerShape(2.dp)).background(C.Accent))
                    }
                } else {
                    Text("▶", color = Color(0xFF06121F), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Плавное появление/скрытие панели OSD. */
/** Часы — значок «Недавние»: круг со стрелками. */
@Composable
private fun ClockIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.minDimension
        val sw = w * 0.09f
        val r = w * 0.42f
        val c = center
        drawCircle(color, radius = r, center = c, style = Stroke(width = sw))
        drawLine(color, c, androidx.compose.ui.geometry.Offset(c.x, c.y - r * 0.62f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(color, c, androidx.compose.ui.geometry.Offset(c.x + r * 0.48f, c.y + r * 0.18f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

/** Звезда — значок «Избранное». */
@Composable
private fun StarIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.minDimension
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val rOut = w * 0.46f
        val rIn = w * 0.19f
        val path = androidx.compose.ui.graphics.Path()
        for (i in 0 until 10) {
            val ang = (-90f + i * 36f) * Math.PI.toFloat() / 180f
            val rr = if (i % 2 == 0) rOut else rIn
            val x = cx + rr * kotlin.math.cos(ang)
            val y = cy + rr * kotlin.math.sin(ang)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, color)
    }
}

/** Стрелка «назад» (без шрифтовых глифов): линия + уголок. */
@Composable
private fun BackGlyph(color: Color, size: androidx.compose.ui.unit.Dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = h * 0.13f
        val l = w * 0.16f
        val r = w * 0.88f
        val cy = h * 0.5f
        drawLine(color, androidx.compose.ui.geometry.Offset(r, cy), androidx.compose.ui.geometry.Offset(l, cy), sw, androidx.compose.ui.graphics.StrokeCap.Round)
        val hd = h * 0.30f
        drawLine(color, androidx.compose.ui.geometry.Offset(l + hd, cy - hd), androidx.compose.ui.geometry.Offset(l, cy), sw, androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(color, androidx.compose.ui.geometry.Offset(l + hd, cy + hd), androidx.compose.ui.geometry.Offset(l, cy), sw, androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

/** Треугольник с «!» — значок ошибки на плашке. */
@Composable
private fun WarnIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.minDimension
        val sw = w * 0.10f
        val tri = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.5f, w * 0.12f)
            lineTo(w * 0.94f, w * 0.86f)
            lineTo(w * 0.06f, w * 0.86f)
            close()
        }
        drawPath(tri, color, style = Stroke(width = sw, join = StrokeJoin.Round))
        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.5f, w * 0.38f), androidx.compose.ui.geometry.Offset(w * 0.5f, w * 0.60f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(color, radius = sw * 0.72f, center = androidx.compose.ui.geometry.Offset(w * 0.5f, w * 0.74f))
    }
}

@Composable
private fun FadePanel(visible: Boolean, duration: Int = 240, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(duration)),
        exit = fadeOut(tween(160)),
    ) { content() }
}

@Composable
private fun ChannelListPanel(
    channel: Channel,
    curProg: Program?,
    now: Long,
    listChannels: List<Channel>,
    listSel: Int,
    listProgs: Map<Long, Program>,
    listLoading: Boolean,
    listGroupOpen: Boolean,
    groupSel: Int,
    listGroupId: Long?,
    groupEntries: List<Triple<Long?, String, Int>>,
    listState: LazyListState,
    groupState: LazyListState,
    osdA: Float = 1f,
    listLeft: Boolean = false,   // список слева (открывается левой кнопкой), описание тогда справа
) {
        val curGroupName = groupEntries.firstOrNull { it.first == listGroupId }?.second ?: "Каналы"
        val selCh = listChannels.getOrNull(listSel) ?: channel
        val selProg = listProgs[selCh.id] ?: if (selCh.id == channel.id) curProg else null
val descPanel: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                        // описание выделенной передачи на всю высоту окна (сторона, противоположная списку)
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(
                    start = if (listLeft) 0.dp else 24.dp,
                    end = if (listLeft) 24.dp else 0.dp,
                    top = 20.dp, bottom = 12.dp
                ),
                horizontalAlignment = if (listLeft) Alignment.End else Alignment.Start
            ) {
                if (!listLoading) {
                    val desc = selProg?.desc.orEmpty().trim()
                    if (desc.isNotEmpty()) Column(
                        Modifier
                            .fillMaxHeight()
                            .width(440.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(C.Panel.copy(alpha = 0.92f * osdA))
                            .border(1.dp, C.Border, RoundedCornerShape(14.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(22.dp)
                    ) {
                        Text(
                            desc,
                            color = C.Text, fontSize = 16.sp, lineHeight = 23.sp
                        )
                    }
                }
            }
        }
        val listPanel: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
            // список каналов или группы (слева/справа — по кнопке, которой открывается)
            Column(
                Modifier
                    .width(480.dp)
                    .fillMaxHeight()
                    .background(C.Panel.copy(alpha = 0.94f * osdA))
                    .padding(top = 20.dp, bottom = 12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (listGroupOpen) "Группы каналов" else curGroupName,
                        color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        if (listGroupOpen) "${groupEntries.size}" else "${listChannels.size}",
                        color = C.Text2, fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (listLoading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Dots() }
                } else if (listGroupOpen) {
                    LazyColumn(state = groupState, modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(groupEntries, key = { _, g -> g.first ?: 0L }) { i, g ->
                            val focused = i == groupSel
                            val active = g.first == listGroupId
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (focused) C.Accent else Color.Transparent)
                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    g.second,
                                    color = if (focused) C.OnAccent else C.Text,
                                    fontSize = 17.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "${g.third}",
                                    color = if (focused) C.OnAccent.copy(alpha = 0.8f) else C.Text2,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(listChannels, key = { _, ch -> ch.id }) { i, ch ->
                            val focused = i == listSel
                            val playing = ch.id == channel.id
                            val p = listProgs[ch.id]
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (focused) C.Accent else Color.Transparent)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Logo(ch.logo, 40.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    ch.num.toString(),
                                    color = if (focused) C.OnAccent else C.Text2, fontSize = 13.sp,
                                    modifier = Modifier.width(34.dp)
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        ch.name,
                                        color = if (focused) C.OnAccent else C.Text,
                                        fontSize = 17.sp,
                                        fontWeight = if (playing || focused) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        p?.title ?: "Нет программы передач",
                                        color = if (focused) C.OnAccent.copy(alpha = 0.85f) else C.Text2,
                                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    if (p != null) {
                                        Spacer(Modifier.height(4.dp))
                                        val frac = if (p.end > p.start) ((now - p.start).toFloat() / (p.end - p.start)).coerceIn(0f, 1f) else 0f
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                Modifier.weight(1f).height(3.dp)
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(if (focused) C.OnAccent.copy(alpha = 0.35f) else C.PanelHi)
                                            ) {
                                                Box(
                                                    Modifier.fillMaxWidth(frac).height(3.dp)
                                                        .background(if (focused) C.OnAccent else C.Accent)
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                fmtTimeRange(p.start, p.end),
                                                color = if (focused) C.OnAccent.copy(alpha = 0.85f) else C.Text2,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }
                                if (playing) Text("●", color = if (focused) C.OnAccent else C.Accent, fontSize = 12.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (listGroupOpen) "◄ ► — к каналам · OK — выбрать группу · BACK — назад"
                    else "◄ — группы · OK — смотреть · удерж. OK — описание · BACK — закрыть",
                    color = C.Text2.copy(alpha = 0.65f), fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
        
        }
        Row(Modifier.fillMaxSize()) {
            if (listLeft) listPanel() else descPanel()
            if (listLeft) descPanel() else listPanel()
        }
}

/** Кнопка-плашка в подсказке по кнопкам пульта. */
@Composable
private fun HelpChip(text: String, focused: Boolean) {
    Text(
        text,
        color = if (focused) C.OnAccent else C.Text,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (focused) C.Accent else C.Panel)
            .border(1.dp, if (focused) C.Accent else C.Border, RoundedCornerShape(12.dp))
            .padding(horizontal = 22.dp, vertical = 10.dp)
    )
}

private fun fmtDur(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
