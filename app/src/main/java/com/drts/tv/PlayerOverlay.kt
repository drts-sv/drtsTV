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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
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
    // обратный отсчёт до автоповтора: длительность, момент повтора и тик для перерисовки
    var retryDurMs by mutableLongStateOf(0L)
    var retryUntil by mutableLongStateOf(0L)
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
    var seekTick by mutableIntStateOf(0)
    var playingNow by mutableStateOf(true)
    var osd by mutableStateOf(true)
    var listOpen by mutableStateOf(false)
    var listSel by mutableIntStateOf(0)
    var listGroupOpen by mutableStateOf(false)
    var groupSel by mutableIntStateOf(0)
    var listLoading by mutableStateOf(false)
    var digits by mutableStateOf("")
    var lastOkUp by mutableStateOf(0L)
    var histOpen by mutableStateOf(false)
    var histSel by mutableIntStateOf(0)
    var favOpen by mutableStateOf(false)
    var favSel by mutableIntStateOf(0)
    var wlOpen by mutableStateOf(false)
    var wlSel by mutableIntStateOf(0)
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
    var favShare by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var favProgs by remember { mutableStateOf<Map<Long, Program>>(emptyMap()) }
    var favJob by remember { mutableStateOf<Job?>(null) }
    var wlJob by remember { mutableStateOf<Job?>(null) }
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
    // время просмотра текущего канала: копим, пока плеер реально играет
    var watchFrom by remember { mutableStateOf(0L) }
    fun flushWatch() {
        val from = watchFrom
        watchFrom = 0L
        if (from > 0L) {
            val d = System.currentTimeMillis() - from
            if (d >= 1000L && d < 6 * 3600_000L) model.addWatchMs(channel.name, d)
        }
    }
    LaunchedEffect(channel.id, playingNow) {
        if (playingNow) {
            if (watchFrom == 0L) watchFrom = System.currentTimeMillis()
            // время копится, пока идёт воспроизведение: сбрасываем в БД каждые 30 с
            while (true) {
                delay(30_000)
                flushWatch()
                watchFrom = System.currentTimeMillis()
            }
        } else flushWatch()
    }
    DisposableEffect(Unit) { onDispose { flushWatch() } }
    // кольцо выхода показываем, только если долгий BACK реально закроет приложение
    val canLongExit = active && !osdHidden && !favOpen && !histOpen && !wlOpen &&
        detailProg == null && !listOpen && !seekOpen && !osd && archiveProg == null && !BackHub.exitHint
    LaunchedEffect(canLongExit) { BackHub.canExit = canLongExit }
    DisposableEffect(Unit) { onDispose { BackHub.canExit = false } }
    var holdJob by remember { mutableStateOf<Job?>(null) }
    var keyJob by remember { mutableStateOf<Job?>(null) }
    var listJob by remember { mutableStateOf<Job?>(null) }
    var listSeq by remember { mutableIntStateOf(0) }
    var listOpenAt by remember { mutableLongStateOf(0L) }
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

    val player = remember(model.playerGen) { model.ensurePlayer() }
    // ключ цели из гида: отличаем смену цели от смены поколения плеера (новый буфер)
    val initKey = remember { arrayOf(listOf<Long?>(initial.channel.id, initial.program?.start, if (initial.archive) 1L else 0L)) }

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
        // пока ищем окно архива, предыдущий поток играть не должен
        runCatching { player.stop() }
        archJob = scope.launch {
            val abs = p.start + targetOff
            var u = cands[0]
            // общий таймаут: поиск окна (до 4 запросов плейлиста) не должен висеть бесконечно
            val w = kotlinx.coroutines.withTimeoutOrNull(30_000L) {
                var got = fetchWindow(u)
                var tries = 0
                while (got != null && kotlin.math.abs(got.second - abs) > 4000L && tries < 3) {
                    val c2 = archiveCands(p, abs + (abs - got.second))
                    if (c2.isEmpty()) break
                    u = c2[0]
                    got = fetchWindow(u) ?: break
                    tries++
                }
                got
            }
            if (archiveProg == null || archiveProg != p) return@launch
            archWin = w?.first ?: abs
            archWinEnd = w?.second ?: (abs + 60_000L)
            archOpenAt = System.currentTimeMillis()
            archPosAt = targetOff
            archRefAt = archOpenAt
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

    fun load(ch: Channel, prog: Program?, note: Boolean = true, startOff: Long = 0L) {
        flushWatch()
        archJob?.cancel()
        seekJob?.cancel()
        if (ch.id != channel.id) { retryN = 0; errorNet = false }
        channel = ch
        archiveProg = prog
        seekOpen = false
        archWin = 0L
        archWinEnd = 0L
        archOpenAt = 0L
        archPos = startOff
        archPosAt = startOff
        archRefAt = System.currentTimeMillis()
        archPaused = false
        archDur = prog?.let { (it.end - it.start).coerceAtLeast(1L) } ?: 0L
        if (note) model.noteChannel(ch)
        // адаптивный буфер: для этого канала нужен другой буфер — плеер пересоздаётся
        // и перечитывает канал сам (LaunchedEffect(player) ниже)
        if (model.prepareBufFor(ch.name)) { buffering = true; error = null; return }
        val pl = model.active
        val archUrls = if (prog != null && pl != null) archiveCands(prog, prog.start + startOff) else emptyList()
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
        listSeq += 1
        val gen = listSeq
        listLoading = true
        listJob = scope.launch {
            try {
                val chs = model.groupChannels(gid)
                val progs = model.currentPrograms(chs.map { it.id }, System.currentTimeMillis())
                if (gen != listSeq) return@launch
                listChannels = chs
                listProgs = progs
                val i = chs.indexOfFirst { it.id == channel.id }
                listSel = if (i >= 0) i else 0
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("drtsTV", "chlist error: ${e.message}")
            } finally {
                // отменённая загрузка не должна снимать индикатор более новой
                if (gen == listSeq) listLoading = false
            }
        }
    }

    /** Открыть список каналов: данные стартуют сразу, панель не мигает «пусто → загрузка → список». */
    fun openList() {
        listOpenAt = android.os.SystemClock.uptimeMillis()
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
            val items = model.favoritesList().take(10)
            android.util.Log.i("drtsTV", "favorites: n=${items.size}")
            favItems = items
            favSel = items.indexOfFirst { it.id == channel.id }.coerceAtLeast(0)
            favProgs = emptyMap()
            favShare = if (items.isEmpty()) emptyMap() else model.favoritesShare()
            favOpen = true
            if (items.isNotEmpty()) scope.launch {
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

    fun runAction(act: String, fromHold: Boolean = false) {
        when (act) {
            "chlist" -> openList()
            "favorites" -> openFavs()
            "guide" -> onOpenGuide()
            "historyUp" -> historyBrowse(-1)
            "historyDown" -> historyBrowse(1)
            "info", "ok" -> { osd = !osd; osdTick += 1 }
            "detail" -> {
                val p0 = curProg
                // однократный OK: флаг нужен только если описание открыто удержанием OK (ждём её отпускания)
                if (p0 != null) { detailProg = p0; detailFresh = fromHold } else { osd = true; osdTick += 1 }
            }
            "watchlist" -> { wlSel = 0; osd = false; wlOpen = true }
        }
    }

    // отсечка дребезга перемотки: одно окно архива на нажатие (автоповтор и быстрые
    // нажатия не должны запускать параллельные запросы плейлиста архива)
    val seekGuard = remember { longArrayOf(0L) }

    /** Перемотка: в архиве — по позиции передачи, в эфире — вход в отложенный просмотр (архив с ~70 с назад). */
    fun seekBy(deltaMs: Long) {
        val t0 = android.os.SystemClock.uptimeMillis()
        if (t0 - seekGuard[0] < 350L) return
        seekGuard[0] = t0
        val nowMs = System.currentTimeMillis()
        seekTick += 1
        // эфир: включаем «архив текущей передачи» (провайдер отдаёт архив не ближе ~60 с к эфиру)
        var p = archiveProg
        if (p == null) {
            val cp = curProg ?: return
            if (deltaMs > 0) return
            val liveOff = (nowMs - cp.start).coerceAtLeast(0L)
            // проверку — до перевода состояния в «архив»: иначе значок АРХИВ и пауза в архиве при живом потоке
            if (liveOff < 75_000L) return // передача только началась — архив ещё не отдаётся
            p = cp
            val targetLive = (liveOff - 70_000L).coerceAtLeast(0L)
            val tgt = cp.start + targetLive
            // ссылки на архив проверяем ДО перевода состояния в «архив»: если их нет,
            // остаёмся в эфире (иначе значок АРХИВ и пауза на живом потоке)
            val cands = archiveCands(cp, tgt)
            if (cands.isEmpty()) {
                seekOpen = true; osd = true; osdTick += 1
                return
            }
            archiveProg = cp
            archDur = (cp.end - cp.start).coerceAtLeast(1L)
            archWin = 0L; archWinEnd = 0L; archOpenAt = 0L
            seekOpen = true; osd = true; osdTick += 1
            archPos = targetLive; archPosAt = targetLive; archRefAt = nowMs
            openArchiveWindow(cp, cands, targetLive)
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
        // упор влево: переходим на предыдущую передачу канала и встаём в её конец
        if (deltaMs < 0 && cur + deltaMs <= 0L) {
            seekJob?.cancel()
            val cp = p
            seekJob = scope.launch {
                val prev = model.prevProgram(channel.id, cp.start)
                val pTotal = prev?.let { (it.end - it.start).coerceAtLeast(1000L) } ?: 0L
                val off = (pTotal - 5000L).coerceAtLeast(0L)   // 5 с до конца предыдущей передачи
                val pc = if (prev != null) archiveCands(prev, prev.start + off) else emptyList()
                if (prev == null || prev.end > System.currentTimeMillis() || pc.isEmpty()) {
                    // предыдущей передачи в архиве нет — остаёмся в начале текущей
                    archPos = 0L; archPosAt = 0L; archRefAt = nowMs
                    seekOpen = true; osd = true; osdTick += 1
                    val c0 = archiveCands(cp, cp.start)
                    if (c0.isNotEmpty()) openArchiveWindow(cp, c0, 0L)
                    return@launch
                }
                archiveProg = prev
                archDur = pTotal
                archPos = off; archPosAt = off; archRefAt = System.currentTimeMillis()
                seekOpen = true; osd = true; osdTick += 1
                openArchiveWindow(prev, pc, off)
            }
            return
        }
        // упор вправо: переходим на следующую передачу; если её ещё нет в архиве — в эфир
        if (deltaMs > 0 && cur + deltaMs >= maxOff) {
            seekJob?.cancel()
            val cp = p
            seekJob = scope.launch {
                val next = model.nextProgram(channel.id, cp.start)
                val nNow = System.currentTimeMillis()
                val nTotal = next?.let { (it.end - it.start).coerceAtLeast(1000L) } ?: 0L
                val nc = if (next != null && next.end <= nNow) archiveCands(next, next.start) else emptyList()
                if (next == null || next.end > nNow || nc.isEmpty()) {
                    // дальше архива нет — в эфир
                    archPaused = false
                    archiveProg = null
                    seekOpen = false; osd = true; osdTick += 1
                    load(channel, null)
                    return@launch
                }
                archiveProg = next
                archDur = nTotal
                archPos = 0L; archPosAt = 0L; archRefAt = nNow
                seekOpen = true; osd = true; osdTick += 1
                openArchiveWindow(next, nc, 0L)
            }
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
        if (cands.isNotEmpty()) openArchiveWindow(p, cands, target)
        else {
            archPosAt = cur; archRefAt = nowMs; archPos = cur
        }
    }

    /** Зафиксировать позицию архива «сейчас» (перед повтором/ошибкой): часы архива останавливаются. */
    fun pinArchivePos() {
        val ap = archiveProg ?: return
        val nowMs = System.currentTimeMillis()
        val total = (ap.end - ap.start).coerceAtLeast(1000L)
        val maxOff = if (ap.end > nowMs) (nowMs - 70_000L - ap.start).coerceAtLeast(0L)
        else (total - 1000L).coerceAtLeast(0L)
        val pos = (archPosAt + (nowMs - archRefAt)).coerceIn(0L, maxOff)
        archPos = pos; archPosAt = pos; archRefAt = nowMs
    }

    /** Поток закончился (STATE_ENDED): в эфире — обычный повтор, в архиве — с текущей позиции. */
    fun onStreamEnded() {
        val ap = archiveProg
        if (ap == null) {
            errorNet = true
            error = "Поток прервался"
            return
        }
        pinArchivePos()
        val nowMs = System.currentTimeMillis()
        val total = (ap.end - ap.start).coerceAtLeast(1000L)
        val maxOff = if (ap.end > nowMs) (nowMs - 70_000L - ap.start).coerceAtLeast(0L)
        else (total - 1000L).coerceAtLeast(0L)
        if (archPosAt >= maxOff - 2_000L) {
            // упёрлись в конец передачи: дальше — следующая в архиве или эфир
            seekBy(model.seekSec * 1000L)
        } else {
            val cands = archiveCands(ap, ap.start + archPosAt)
            if (cands.isNotEmpty()) openArchiveWindow(ap, cands, archPosAt)
            else {
                archPaused = false
                errorNet = false
                error = "Архив недоступен"
            }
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
        seekTick += 1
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
                if (state == Player.STATE_ENDED) onStreamEnded()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playingNow = isPlaying
            }
            override fun onPlayerError(e: PlaybackException) {
                // фиксируем позицию архива до перезагрузки — повтор продолжит с места обрыва
                pinArchivePos()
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
                    // имя канала на момент сбоя: пока идёт повтор и автопереключение, channel успеет смениться
                    val failName = channel.name
                    val failCode = e.errorCodeName
                    android.util.Log.w("drtsTV", "player error $failCode: ${e.message} [$failName]")
                    errorNet = isNetError(e)
                    error = friendlyStreamError(e)
                    // статистика сбоев по каналу (экран статистики)
                    runCatching {
                        scope.launch(Dispatchers.IO) { runCatching { model.db.addFail(failName, failCode) } }
                    }
                    // адаптивный буфер: отстал от эфира — уменьшаем, сетевые сбои — увеличиваем;
                    // при смене плеер пересоздаётся и перечитывает канал (LaunchedEffect(player))
                    model.adaptBufOnError(failName, failCode)
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            // плеер не release(): при уходе в гид звук продолжает играть
        }
    }

    LaunchedEffect(player, initial.channel.id, initial.program?.start, initial.archive) {
        // выбор в гиде: тот же канал, но другая передача/архив — тоже перезагружаем;
        // смена только поколения плеера (новый буфер) — перечитываем ТЕКУЩИЙ канал,
        // не возвращаясь на исходный (после переключения ↑↓ / списком)
        val k = listOf<Long?>(initial.channel.id, initial.program?.start, if (initial.archive) 1L else 0L)
        if (k != initKey[0]) {
            initKey[0] = k
            if (initial.archive && initial.program != null) load(initial.channel, initial.program)
            else load(initial.channel, null)
        } else {
            // пересоздание плеера (другой буфер) — с той же позиции архива, а не с нуля
            load(channel, archiveProg, startOff = archPosAt)
        }
    }
    // Фокус возвращается к плееру, когда закрываются окна поверх него.
    LaunchedEffect(active, osdHidden) { if (active && !osdHidden) focus.requestFocus() }

    // Авто-повтор: при ошибке потока пробуем снова (2 → 3 → 5 → 8 с). Если ошибка сетевая —
    // меняем User-Agent потока: провайдер выбирает edge-хост по UA, и один UA может попасть
    // на недоступный узел. Счётчик сбрасывается при успешном старте воспроизведения.
    LaunchedEffect(error, channel.id, archiveProg?.start, retryN) {
        if (error == null) { retryDurMs = 0L; retryUntil = 0L; return@LaunchedEffect }
        val d = when (retryN) { 0 -> 2_000L; 1 -> 3_000L; 2 -> 5_000L; else -> 8_000L }
        retryDurMs = d
        retryUntil = android.os.SystemClock.uptimeMillis() + d
        delay(d)
        val ua = if (errorNet) model.cycleStreamUa() else null
        val osdWas = osd
        retryN += 1
        load(channel, archiveProg, note = false, startOff = archPosAt)
        osd = osdWas
    }

    // Короткий BACK: закрываем окна поверх плеера (описание → список → OSD), сам плеер остаётся.
    // Обработчик берётся из последней композиции: после смены плеера (другой буфер) старый
    // `load` управлял бы уже выброшенным экземпляром.
    val backLatest = rememberUpdatedState<() -> Unit>({
            when {
                wlOpen -> { wlOpen = false; wlJob?.cancel() }
                favOpen -> { favOpen = false; favJob?.cancel() }
                histOpen -> { histOpen = false; histJob?.cancel() }
                detailProg != null -> detailProg = null
                listOpen -> if (listGroupOpen) listGroupOpen = false else listOpen = false
                seekOpen -> { seekOpen = false; osd = false }
                osd -> osd = false
                archiveProg != null -> load(channel, null)
                else -> {
                    // закрывать нечего: первый BACK — подсказка, второй (в течение 4 с) — выход
                    if (BackHub.requestExit()) BackHub.exitApp()
                }
            }
    })
    DisposableEffect(Unit) {
        val token = BackHub.push { backLatest.value() }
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

    // плашка перемотки сама скрывается, если 15 с ничего не нажимали
    LaunchedEffect(seekOpen, seekTick) {
        if (!seekOpen) return@LaunchedEffect
        delay(15_000)
        if (seekOpen) { seekOpen = false; osd = false }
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
            val want = digits.toIntOrNull()
            digits = ""
            model.channels.firstOrNull { it.num == want }?.let { load(it, null) }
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
                        // автоповтор удержанной ◄/► не гонит перемотку: одно нажатие — одно окно
                        if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                        when (code) {
                            KeyEvent.KEYCODE_BACK -> return@onPreviewKeyEvent false
                            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND,
                            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> seekBy(-model.seekSec * 1000L)
                            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                            KeyEvent.KEYCODE_MEDIA_NEXT -> seekBy(model.seekSec * 1000L)
                            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> togglePause()
                            KeyEvent.KEYCODE_MEDIA_PLAY -> if (!player.playWhenReady) togglePause()
                            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (player.playWhenReady) togglePause()
                            // вниз — скрыть плашку перемотки и вернуть инфо-плашку
                            KeyEvent.KEYCODE_DPAD_DOWN -> { seekOpen = false; osd = true; osdTick += 1 }
                            else -> {}
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                if (BackHub.exitHint && ev.type == KeyEventType.KeyDown) BackHub.clearExitHint()
                // открыта карточка описания — ↑↓ прокручивают, OK закрывает (по отпусканию)
                if (detailProg != null) {
                    if (ev.type == KeyEventType.KeyDown) {
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> scope.launch { detailScroll.animateScrollBy(detailStep) }
                            KeyEvent.KEYCODE_DPAD_UP -> scope.launch { detailScroll.animateScrollBy(-detailStep) }
                            // ◄ / ► — пометить передачу в список «Посмотреть» (снять пометку)
                            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> detailProg?.let { model.toggleWatchLater(it.title) }
                        }
                    } else if (isOk) {
                        // карточка открыта удержанием — это отпускание той же кнопки, не закрываем
                        if (detailFresh) detailFresh = false else detailProg = null
                    }
                    return@onPreviewKeyEvent true
                }
                // ошибка потока: OK — повторить попытку
                if (error != null && isOk && !listOpen && !histOpen && !favOpen && !wlOpen) {
                    if (ev.type == KeyEventType.KeyDown) load(channel, archiveProg, startOff = archPosAt)
                    return@onPreviewKeyEvent true
                }
                // OK: короткое — плашка канала, долгое — описание передачи.
                // Что назначено — настраивается в «Настройки → Управление» (действия «Инфо канала», «Описание передачи»)
                if (isOk && !listOpen && !favOpen && !histOpen && !wlOpen) {
                    val sAct = model.bindFor("ok", false)
                    val lAct = model.bindFor("ok", true)
                    val rc = ev.nativeKeyEvent.repeatCount
                    if (ev.type == KeyEventType.KeyDown) {
                        if (rc == 0) {
                            // не полагаемся на автоповторы пульта: таймер от первого нажатия;
                            // длинное OK (описание) — только в чистом плеере, без плашки OSD
                            centerLongFired = false
                            holdJob?.cancel()
                            if (lAct != null && !osd) {
                                HoldRing.show(lAct, 900)
                                holdJob = scope.launch {
                                    delay(900)
                                    if (!centerLongFired) {
                                        centerLongFired = true
                                        HoldRing.hide()
                                        runAction(lAct, fromHold = true)
                                    }
                                }
                            }
                        }
                        return@onPreviewKeyEvent true
                    } else {
                        holdJob?.cancel(); holdJob = null
                        HoldRing.hide()
                        val held = centerLongFired
                        centerLongFired = false
                        if (!held && sAct != null) {
                            if (sAct == "ok") {
                                val t = ev.nativeKeyEvent.eventTime
                                if (lastOkUp != 0L && t - lastOkUp in 0..450) {
                                    // двойное OK — сразу в настройки (справка теперь внутри настроек)
                                    lastOkUp = 0L
                                    okJob?.cancel(); okJob = null
                                    onOpenSettings()
                                } else {
                                    lastOkUp = t
                                    okJob?.cancel()
                                    okJob = scope.launch {
                                        delay(430)
                                        lastOkUp = 0L
                                        osd = !osd
                                    }
                                }
                            } else runAction(sAct)
                        }
                        return@onPreviewKeyEvent true
                    }
                }
                // любое нажатие, кроме ▲, скрывает инфо-плашку канала;
                // ◄ / ► из инфо-плашки переключают на плашку перемотки
                if (osd && ev.type == KeyEventType.KeyDown && code != KeyEvent.KEYCODE_DPAD_UP) {
                    osd = false
                    if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        seekOpen = true; seekTick += 1
                        return@onPreviewKeyEvent true
                    }
                }
                // ---------- быстрый список: каналы / группы ----------
                if (listOpen) {
                    // OK: только короткое — выбрать канал (или группу); длинных нажатий в списке нет
                    if (isOk) {
                        if (ev.type == KeyEventType.KeyDown) return@onPreviewKeyEvent true
                        else {
                            if (!listLoading) {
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
                    // кнопка, которой открыли список, ещё удерживается — её автоповтор не листает список
                    if (ev.nativeKeyEvent.repeatCount > 0 &&
                        android.os.SystemClock.uptimeMillis() - listOpenAt < 900L) return@onPreviewKeyEvent true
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

                // «Посмотреть» (долгое ▼): ↑↓ — выбор, OK — убрать, BACK/◄/► — закрыть
                if (wlOpen) {
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                    val wlNow = model.watchLater
                    wlJob?.cancel()
                    wlJob = scope.launch { delay(7000); if (wlOpen) wlOpen = false }
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> wlSel = (wlSel - 1).coerceIn(0, (wlNow.size - 1).coerceAtLeast(0))
                        KeyEvent.KEYCODE_DPAD_DOWN -> wlSel = (wlSel + 1).coerceIn(0, (wlNow.size - 1).coerceAtLeast(0))
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                            wlNow.getOrNull(wlSel)?.let { model.removeWatchLater(it.title) }
                            wlSel = wlSel.coerceAtMost((model.watchLater.size - 1).coerceAtLeast(0))
                        }
                        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { wlOpen = false; wlJob?.cancel() }
                        else -> {}
                    }
                    return@onPreviewKeyEvent true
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
                        KeyEvent.KEYCODE_DPAD_UP -> favSel = (favSel - 1).coerceIn(0, (favItems.size - 1).coerceAtLeast(0))
                        KeyEvent.KEYCODE_DPAD_DOWN -> favSel = (favSel + 1).coerceIn(0, (favItems.size - 1).coerceAtLeast(0))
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
                    // ▲ при открытой плашке информации — подробное описание передачи
                    if (kname == "up" && osd) {
                        if (ev.type == KeyEventType.KeyDown) {
                            val p0 = curProg
                            if (p0 != null) { osd = false; detailProg = p0; detailFresh = false } else osdTick += 1
                        }
                        return@onPreviewKeyEvent true
                    }
                    val sAct = model.bindFor(kname, false)
                    val lAct = model.bindFor(kname, true)
                    if (sAct != null || lAct != null) {
                        if (ev.type == KeyEventType.KeyDown) {
                            val rc = ev.nativeKeyEvent.repeatCount
                            if (rc == 0) { keyLongFired = false; keyJob?.cancel(); keyJob = null }
                            // автоповтор не должен перезапускать таймер; но если первое событие
                            // пришло с repeatCount>0 (пульт), всё равно стартуем кольцо и таймер
                            if (lAct != null && !osd) {
                                if (keyJob == null && !keyLongFired) {
                                    HoldRing.show(lAct, 900)
                                    keyJob = scope.launch {
                                        delay(900)
                                        if (!keyLongFired) {
                                            keyLongFired = true
                                            HoldRing.hide()
                                            keyJob = null
                                            runAction(lAct, fromHold = true)
                                        }
                                    }
                                }
                            } else if (sAct != null && rc == 0) runAction(sAct)
                        } else {
                            keyJob?.cancel(); keyJob = null
                            HoldRing.hide()
                            val fired = keyLongFired
                            keyLongFired = false
                            if (!fired && sAct != null && lAct != null) runAction(sAct)
                        }
                        return@onPreviewKeyEvent true
                    }
                }

                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                // UP при открытой плашке информации (если ▲ переназначили) — подробное описание передачи
                if (code == KeyEvent.KEYCODE_DPAD_UP && osd) {
                    val p0 = curProg
                    if (p0 != null) { osd = false; detailProg = p0; detailFresh = false }
                    return@onPreviewKeyEvent true
                }

                // архив: ☰/GUIDE — гид (если кнопки не переназначены); выход на эфир — BACK
                if (archiveProg != null) {
                    when (code) {
                        KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_GUIDE -> { onOpenGuide(); return@onPreviewKeyEvent true }
                    }
                }

                if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                    // копим номер: переключаем сразу, только если его нельзя продолжить (нет 10..19 при «1»)
                    digits = (if (digits.length >= 4) "" else digits) + (code - KeyEvent.KEYCODE_0)
                    val want = digits.toIntOrNull()
                    if (want != null) {
                        val exact = model.channels.firstOrNull { it.num == want }
                        val longer = model.channels.any { it.num in (want * 10 + 1)..(want * 10 + 9) }
                        if (exact != null && !longer) { load(exact, null); digits = "" }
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
        // 3/4 — принудительное 4:3: сама вьюха сужается до 4:3 по центру экрана
        val frameModifier = if (frameMode >= 3) Modifier.fillMaxHeight().aspectRatio(4f / 3f) else Modifier.fillMaxSize()
        val frameResize = when (frameMode) {
            1, 4 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    resizeMode = frameResize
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
                if (view.resizeMode != frameResize) view.resizeMode = frameResize
            },
            onRelease = { view -> view.player = null },
            modifier = frameModifier
        )
        }

        // любое меню/окно/уход в гид — все плашки информации скрыты
        val menusOpen = !active || osdHidden || listOpen || histOpen || favOpen || wlOpen || detailProg != null || BackHub.exitHint
        val overlayUp = menusOpen || osd || seekOpen || error != null
        LaunchedEffect(overlayUp) { model.epgBadgeHidden = overlayUp }
        DisposableEffect(Unit) { onDispose { model.epgBadgeHidden = false } }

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
                            .clip(Ui.shape(8.dp))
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
                            .clip(Ui.shape(8.dp))
                            .background(Color.Black.copy(alpha = 0.42f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // ---------- карточка описания передачи (длинное OK) — плавное появление ----------
        AnimatedVisibility(visible = detailProg != null, enter = fadeIn(tween(220)), exit = fadeOut(tween(150))) {
            detailProg?.let { prog ->
                ProgramDetailDialog(
                    prog, channel.name, now, detailScroll, model.osdAlpha,
                    marked = model.isWatchLater(prog.title),
                    onToggleMark = { model.toggleWatchLater(prog.title) }
                )
            }
        }

        // ↑↓ — карточки истории каналов: текущий по центру, новее — сверху, старее — снизу.
        // «Избранное» (долгое ►) — в том же стиле, по статистике просмотров.
        val cardsOpen = histOpen || favOpen
        val cardsItems = if (favOpen) favItems else histItems
        val cardsProgs = if (favOpen) favProgs else histProgs
        val cardsSel = (if (favOpen) favSel else histSel).coerceIn(0, (cardsItems.size - 1).coerceAtLeast(0))
        if (cardsOpen && cardsItems.isNotEmpty()) {
            val itemH = 88.dp
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f * model.osdAlpha)),
                contentAlignment = Alignment.Center
            ) {
                // крупный заголовок режима с иконкой: часы — недавнее, звезда — избранное
                Column(
                    Modifier.align(Alignment.TopCenter).width(460.dp).padding(top = 14.dp),
                    horizontalAlignment = Alignment.Start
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
                Box(Modifier.height(itemH * 5).clipToBounds(), contentAlignment = Alignment.TopCenter) {
                    // только окно из 5 карточек вокруг выбранной: выбрать «за пределами» нельзя
                    val win = 5
                    val n = cardsItems.size
                    val s0 = (cardsSel - 2).coerceIn(0, (n - win).coerceAtLeast(0))
                    val s1 = (s0 + win).coerceAtMost(n)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (i in s0 until s1) {
                            val ch = cardsItems[i]
                            val sel = i == cardsSel
                            Row(
                                Modifier.width(460.dp).height(itemH - 8.dp)
                                    .clip(Ui.shape(16.dp))
                                    .background(if (sel) C.Accent.copy(alpha = 0.94f) else C.Panel.copy(alpha = 0.72f * model.osdAlpha))
                                    .border(1.dp, if (sel) Color.Transparent else C.Border, Ui.shape(16.dp))
                                    .padding(horizontal = 18.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(56.dp).clip(Ui.shape(10.dp))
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
                                if (ch.favorite && !favOpen) {
                                    Spacer(Modifier.width(8.dp))
                                    Text("★", color = if (sel) C.OnAccent else C.Accent, fontSize = 15.sp)
                                }
                                if (favOpen) {
                                    val pct = favShare[ch.name] ?: 0
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        Modifier.size(40.dp).clip(Ui.shape(50))
                                            .background(if (sel) C.OnAccent.copy(alpha = 0.18f) else C.Accent.copy(alpha = 0.14f))
                                            .border(1.5.dp, if (sel) C.OnAccent.copy(alpha = 0.55f) else C.Accent.copy(alpha = 0.6f), Ui.shape(50)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "$pct%",
                                            color = if (sel) C.OnAccent else C.Accent,
                                            fontSize = 12.sp, fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }

        // «Избранное» пусто — пояснение, как оно собирается
        if (favOpen && favItems.isEmpty()) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f * model.osdAlpha)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.align(Alignment.TopCenter).width(460.dp).padding(top = 14.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StarIcon(C.Accent, 30.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Избранное", color = C.Accent, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Text(
                        "формируется на основе ваших просмотров",
                        color = C.Text2.copy(alpha = 0.85f), fontSize = 13.sp
                    )
                }
                Column(
                    Modifier.align(Alignment.Center).width(460.dp)
                        .clip(Ui.shape(16.dp))
                        .background(C.Panel.copy(alpha = 0.82f * model.osdAlpha))
                        .border(1.dp, C.Border, Ui.shape(16.dp))
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    Text(
                        "Пока пусто: избранное собирается само из каналов, которые вы чаще всего смотрите (до 10, по статистике просмотров).",
                        color = C.Text, fontSize = 16.sp, lineHeight = 22.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Нужный канал можно отметить ★ вручную — «Настройки → Плейлист и EPG → Редактор каналов». Список открывается долгим ► прямо в плеере.",
                        color = C.Text2.copy(alpha = 0.85f), fontSize = 13.sp, lineHeight = 18.sp
                    )
                }
            }
        }

        // «Посмотреть» (долгое ▼): названия передач с датой пометки; пусто — пояснение, зачем список
        if (wlOpen) {
            val wl = model.watchLater
            val sel0 = if (wl.isEmpty()) 0 else wlSel.coerceIn(0, wl.size - 1)
            val itemH = 64.dp
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f * model.osdAlpha)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 14.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EyeIcon(C.Accent, 30.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Посмотреть", color = C.Accent, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Text(
                        if (wl.isEmpty()) "список фильмов, которые не успел посмотреть"
                        else "помечено в карточке описания · OK — убрать",
                        color = C.Text2.copy(alpha = 0.85f), fontSize = 13.sp
                    )
                }
                if (wl.isEmpty()) {
                    Column(
                        Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 48.dp)
                            .clip(Ui.shape(16.dp))
                            .background(C.Panel.copy(alpha = 0.82f * model.osdAlpha))
                            .border(1.dp, C.Border, Ui.shape(16.dp))
                            .padding(horizontal = 20.dp, vertical = 16.dp)
                    ) {
                        Text(
                            "Смотришь фильм и не можешь досмотреть сейчас? Запомни его здесь — потом найдёшь в онлайн-кинотеатре.",
                            color = C.Text, fontSize = 16.sp, lineHeight = 22.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "удерж. OK → карточка передачи → ◄ — название попадёт в список",
                            color = C.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, lineHeight = 18.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Так же список открывается из «Настройки → Посмотреть». Здесь же OK убирает передачу.",
                            color = C.Text2.copy(alpha = 0.8f), fontSize = 13.sp, lineHeight = 18.sp
                        )
                    }
                } else {
                    Box(Modifier.fillMaxSize().padding(top = 74.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.height(itemH * 5).clipToBounds(), contentAlignment = Alignment.TopCenter) {
                            val win = 5
                            val n = wl.size
                            val s0 = (sel0 - 2).coerceIn(0, (n - win).coerceAtLeast(0))
                            val s1 = (s0 + win).coerceAtMost(n)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (i in s0 until s1) {
                                    val it = wl[i]
                                    val sel = i == sel0
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 48.dp).height(itemH - 8.dp)
                                            .clip(Ui.shape(16.dp))
                                            .background(if (sel) C.Accent.copy(alpha = 0.94f) else C.Panel.copy(alpha = 0.72f * model.osdAlpha))
                                            .border(1.dp, if (sel) Color.Transparent else C.Border, Ui.shape(16.dp))
                                            .padding(horizontal = 18.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        EyeIcon(if (sel) C.OnAccent else C.Accent, 18.dp)
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            it.title,
                                            color = if (sel) C.OnAccent else C.Text,
                                            fontSize = 19.sp,
                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (it.added > 0L) {
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                fmtDay(it.added),
                                                color = if (sel) C.OnAccent.copy(alpha = 0.8f) else C.Text2,
                                                fontSize = 13.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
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
            showErrorBanner = !menusOpen && error != null,
            osdA = model.osdAlpha,
            retryUntilMs = if (error != null) retryUntil else 0L,
            retryDurMs = retryDurMs,
            retryNet = errorNet,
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

        // значок «архив» — иконка 36 dp в круглой маске (как у значка обновления), в правом нижнем углу
        if (archiveProg != null && !overlayUp) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
                Box(
                    Modifier
                        .padding(end = 22.dp, bottom = 19.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF15181C).copy(alpha = 0.50f * model.osdAlpha)),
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
                        .clip(Ui.shape(12.dp))
                        .background(C.Panel.copy(alpha = model.osdAlpha))
                        .padding(horizontal = 24.dp, vertical = 4.dp)
                )
            }
        }
    }
}

    }

/** Общий стиль плашек плеера (канал и перемотка): ширина, отступы, фон, рамка или верхняя линия. */
@Composable
private fun Modifier.tvPanelBg(osdA: Float = 1f): Modifier {
    val wide = Ui.wide
    return this
        .fillMaxWidth()
        .padding(horizontal = if (wide) 0.dp else 24.dp, vertical = 20.dp)
        .height(112.dp)
        .clip(Ui.shape(14.dp))
        .background(C.Panel.copy(alpha = 0.90f * osdA))
        .then(
            if (wide) Modifier.drawBehind {
                // без боковых границ — только тонкая линия сверху
                drawLine(C.Border, androidx.compose.ui.geometry.Offset(0f, 0f),
                    androidx.compose.ui.geometry.Offset(size.width, 0f), 1.5f)
            } else Modifier.border(1.dp, C.Border, Ui.shape(14.dp))
        )
        .padding(horizontal = if (wide) 28.dp else 24.dp)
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
    retryUntilMs: Long = 0L,
    retryDurMs: Long = 0L,
    retryNet: Boolean = false,
) {
    // обратный отсчёт до авто-повтора тикает здесь: плеер целиком не перерисовывается
    val retryLeftMs by produceState(
        initialValue = if (retryUntilMs > 0L) (retryUntilMs - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L) else 0L,
        retryUntilMs,
    ) {
        if (retryUntilMs <= 0L) return@produceState
        while (true) {
            value = (retryUntilMs - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)
            if (value <= 0L) break
            delay(250)
        }
    }
    AnimatedVisibility(visible = show, enter = fadeIn(tween(240)), exit = fadeOut(tween(170))) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Row(
                Modifier.tvPanelBg(osdA),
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
                                    .clip(Ui.shape(4.dp))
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
                                Modifier.fillMaxWidth().height(4.dp).clip(Ui.shape(2.dp)).background(C.Border)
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
                                Modifier.fillMaxWidth().height(4.dp).clip(Ui.shape(2.dp)).background(C.Border)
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
                    } else if (error != null) {
                        // программы нет и ошибки нет — строку не выводим вовсе
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (retryNet) NoNetIcon(Color(0xFFFF6B6B), 22.dp) else WarnIcon(Color(0xFFFF6B6B), 20.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                error!! + "  ·  OK — повторить" +
                                    (if (retryDurMs > 0L) " · повтор через ${((retryLeftMs + 999) / 1000)} с" else ""),
                                color = Color(0xFFFF8A8A),
                                fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Spacer(Modifier.width(16.dp))
                val leftMs = when {
                    archiveProg != null -> (archDur - archPos).coerceAtLeast(0L)
                    curProg != null -> (curProg.end - now).coerceAtLeast(0L)
                    else -> null
                }
                if (leftMs != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text("осталось", color = C.Text2, fontSize = 12.sp)
                        Text(fmtDur(leftMs), color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
    if (!show && showErrorBanner) {
        val secs = ((retryLeftMs + 999) / 1000).toInt().coerceAtLeast(0)
        Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.TopCenter) {
            ErrorPlaque(
                text = error!! + "  ·  OK — повторить",
                alpha = osdA,
                netIcon = retryNet,
                ringFrac = if (retryDurMs > 0L) (retryLeftMs.toFloat() / retryDurMs.toFloat()).coerceIn(0f, 1f) else null,
                ringText = if (retryDurMs > 0L) secs.toString() else null
            )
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
            Modifier.tvPanelBg(osdA),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // play|pause (OK) — слева, на месте логотипа канала
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(if (playingNow) C.PanelHi else C.Accent)
                    .border(2.dp, C.Accent, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (playingNow) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.width(5.dp).height(20.dp).clip(Ui.shape(2.dp)).background(C.Accent))
                        Box(Modifier.width(5.dp).height(20.dp).clip(Ui.shape(2.dp)).background(C.Accent))
                    }
                } else {
                    Text("▶", color = Color(0xFF06121F), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
            }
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
                                .clip(Ui.shape(4.dp))
                                .background(C.Accent)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                // полоса перемотки — как была раньше
                Box(Modifier.fillMaxWidth().height(6.dp).clip(Ui.shape(3.dp)).background(C.Border)) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(C.Accent))
                }
                Spacer(Modifier.height(4.dp))
                // временные метки линии: текущая позиция — название — конец передачи
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val posNow = if (arc != null) arc.start + archPos else now
                    val endT = if (arc != null) arc.end else curProg?.end
                    Text(fmtTime(posNow), color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        arc?.title ?: curProg?.title ?: "",
                        color = C.Text2, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(12.dp))
                    if (endT != null) Text(fmtTime(endT), color = C.Text2, fontSize = 14.sp)
                }
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // подсказки направления — всегда: ◄ назад, ► вперёд (шаг настраивается в «Управление»)
                    Text("◄ −$stepSec с", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(14.dp))
                    Text("+$stepSec с ►", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(14.dp))
                    if (arc == null) {
                        Text("ЭФИР", color = C.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(14.dp))
                    } else {
                        Text(
                            "осталось ${fmtDur((total - archPos).coerceAtLeast(0L))}",
                            color = C.Text2, fontSize = 13.sp
                        )
                    }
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
internal fun BackGlyph(color: Color, size: androidx.compose.ui.unit.Dp) {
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
fun WarnIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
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
                            .clip(Ui.shape(14.dp))
                            .background(C.Panel.copy(alpha = 0.92f * osdA))
                            .border(1.dp, C.Border, Ui.shape(14.dp))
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
                                    .clip(Ui.shape(8.dp))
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
                                    .clip(Ui.shape(8.dp))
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
                                                    .clip(Ui.shape(2.dp))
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

private fun fmtDur(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
