package com.drts.tv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drts.tv.data.Playlist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private fun fmtUpd(ms: Long): String =
    if (ms > 0) SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ms)) else "не загружался"

/** Запоминание позиции фокуса в настройках: возврат из окна «Добавить плейлист» — на его пункт. */
object SettingsMemo {
    var section by mutableIntStateOf(0)
    var row by mutableIntStateOf(0)
    var inRail by mutableStateOf(true)
}

/** Настройки: разделы слева (Плейлист и EPG / Оформление / Помощь), карточки справа. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(model: AppModel, onBack: () -> Unit, onAdd: () -> Unit, onStats: () -> Unit = {}) {
    val focus = remember { FocusRequester() }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var section by remember { mutableIntStateOf(SettingsMemo.section) }
    var row by remember { mutableIntStateOf(SettingsMemo.row) }
    var sub by remember { mutableIntStateOf(0) }
    var inRail by remember { mutableStateOf(SettingsMemo.inRail) }   // фокус в левой колонке категорий
    var param by remember { mutableStateOf(false) }   // параметр выбран (активен) — его меняют ◄►
    var clockRow by remember { mutableStateOf(0) }
    var win by remember { mutableStateOf<String?>(null) }   // "playlists" | "epg" | "epg_custom" | "check" | "clock"
    var winSel by remember { mutableIntStateOf(0) }          // выбранный пункт в окне
    var confirmDel by remember { mutableStateOf<Long?>(null) }
    var plTarget by remember { mutableStateOf<Playlist?>(null) }        // плейлист, выбранный в меню действий
    // после setTag/удаления объект plTarget устаревает — берём свежий из модели по id
    val plCur = plTarget?.let { t -> model.playlists.firstOrNull { it.id == t.id } ?: t }
    var plCounts by remember { mutableStateOf<Map<Long, Pair<Int, Int>>>(emptyMap()) }
    var showHelp by remember { mutableStateOf(false) }
    var editorOpen by remember { mutableStateOf(false) }
    // фокус на корневой Box настроек: держим им управление, пока не открыто окно (win != null)
    var rootFocus by remember { mutableStateOf(false) }
    // до какого времени (uptimeMillis) глотать OK: KeyUp той же кнопки приходит уже внутрь нового окна
    var okLock by remember { mutableStateOf(0L) }
    val vis = remember { List(24) { BringIntoViewRequester() } }
    fun visAt(i: Int): BringIntoViewRequester = vis.getOrElse(i) { vis[0] }

    val sections = listOf(
        "Плейлист и EPG" to "источники, обновление",
        "Оформление" to "часы, прозрачность, акцент",
        "Плеер" to "перемотка, буфер, кадр",
        "Управление" to "кнопки пульта",
        "Посмотреть" to "фильмы на потом",
        "Бэкап и синхронизация" to "файл и перенос на другой ТВ",
        "Помощь" to "функции, ввод данных, перенос",
        "О программе" to "версия, автор, лицензии",
    )
    val rows: List<String> = when (section) {
        0 -> listOf("pl", "add", "epg", "period", "autostart", "editor", "check", "stats")
        1 -> listOf("theme", "clock", "osd", "glass", "accent", "panels")
        2 -> listOf("seek", "buf", "adapt", "frame")
        3 -> listOf("scheme") + BIND_ACTIONS.map { "bind_" + it.key }
        4 -> model.watchLater.map { "wl:${it.title}" }.ifEmpty { listOf("wl_empty") }
        5 -> listOf("backup", "restore", "sync_tx", "sync_rx")
        6 -> listOf("help", "h_func", "h_pl", "h_epg", "h_sync", "h_backup")
        else -> listOf("ab_ver", "ab_author", "ab_gh", "ab_lic")
    }
    // строки-параметры: OK делает параметр активным, ◄► меняют значение, OK сохраняет
    fun isParamRow(r: String): Boolean =
        r.startsWith("bind_") || r in listOf("seek", "buf", "adapt", "period", "autostart", "osd", "glass", "frame", "accent", "theme", "panels", "pl", "epg", "scheme")

    // ---------- проверка каналов: состояние живёт здесь, окно только рисует ----------
    val chScope = rememberCoroutineScope()
    var chRunning by remember { mutableStateOf(false) }
    var chStarted by remember { mutableStateOf(false) }
    var chDone by remember { mutableIntStateOf(0) }
    var chTotal by remember { mutableIntStateOf(0) }
    var chOk by remember { mutableIntStateOf(0) }
    var chBad by remember { mutableStateOf<List<ChannelCheck.Bad>>(emptyList()) }
    var chJob by remember { mutableStateOf<Job?>(null) }
    var backupMsg by remember { mutableStateOf("") }
    var restoreMsg by remember { mutableStateOf("") }
    var bufRecText by remember { mutableStateOf("") }
    var restoring by remember { mutableStateOf(false) }
    var updMsg by remember { mutableStateOf("") }
    var updInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var updApk by remember { mutableStateOf<java.io.File?>(null) }
    var updBusy by remember { mutableStateOf(false) }

    // номер прогона проверки: отменённый прогон в своём finally не должен гасить флаг нового
    var chRun by remember { mutableIntStateOf(0) }

    fun stopCheck() {
        chRun += 1
        chJob?.cancel(); chJob = null
        chRunning = false
    }

    fun checkToggle() {
        if (chRunning) { stopCheck(); return }
        val list = model.channels
        if (list.isEmpty()) return
        val myRun = ++chRun
        chStarted = true; chRunning = true; chDone = 0; chOk = 0; chBad = emptyList(); chTotal = list.size
        val ua = model.streamUa()
        val prev = chJob
        chJob = chScope.launch {
            // дожидаемся, пока старый прогон реально закроет соединения
            prev?.cancelAndJoin()
            try {
                ChannelCheck.run(list, ua) { d, t, o, b ->
                    if (chRun == myRun) { chDone = d; chTotal = t; chOk = o; chBad = b }
                }
            } finally {
                if (chRun == myRun) { chRunning = false; chJob = null }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { chJob?.cancel() } }

    // рекомендация буфера по статистике последнего канала (сбои за 14 дней)
    LaunchedEffect(Unit) {
        runCatching {
            val lc = model.lastChannelName
            if (lc.isNotEmpty()) {
                val d = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val row = model.db.statsRows().firstOrNull { it.name == lc }
                    val f14 = model.db.failDays(14)[lc]?.sum() ?: 0
                    row?.cnt to f14
                }
                val rec = bufRecommendation(d.first ?: 0, d.second)
                if (rec > 0) bufRecText = " · для «$lc» рекомендуется $rec с (сбоев за 14 дней: ${d.second})"
            }
        }
    }

    if (restoring) {
        FilePickerScreen(
            onPick = { f ->
                restoring = false
                restoreMsg = "восстанавливаю…"
                // в scope модели: уход с экрана (BACK) не отменит импорт и перезапуск
                model.importBackupAndRestart(f.absolutePath) { restoreMsg = it }
            },
            onCancel = { restoring = false },
            exts = listOf(".json"),
        )
        return
    }

    fun periodCycle(dir: Int) {
        val opts = listOf(1, 3, 6, 12, 24, 0)
        val i = opts.indexOf(model.epgPeriodHours).let { if (it < 0) 0 else it }
        model.setEpgPeriod(opts[((i + dir) % opts.size + opts.size) % opts.size])
    }
    fun cycleRow(r: String, dir: Int) {
        when {
            r.startsWith("bind_") -> model.cycleBind(r.removePrefix("bind_"), dir)
            r == "buf" -> model.cycleBuf(dir)
            r == "adapt" -> model.toggleAdaptiveBuf()
            r == "period" -> periodCycle(dir)
            r == "autostart" -> model.toggleAutoStart()
            r == "osd" -> model.cycleOsd(dir)
            r == "glass" -> model.cycleGlass(dir)
            r == "theme" -> model.cycleTheme(dir)
            r == "frame" -> model.cycleFrame(dir)
            r == "accent" -> model.cycleAccent(dir)
            r == "panels" -> model.cyclePanels(dir)
            r == "seek" -> model.cycleSeek(dir)
            r == "scheme" -> model.cycleRemote(dir)
        }
    }

    // ---------- окна: пункт выбираем по индексу, без Compose-фокуса и clickable ----------
    fun openWin(name: String) {
        winSel = when (name) {
            "playlists" -> model.playlists.indexOfFirst { it.id == model.active?.id }.let { if (it < 0) 0 else it }
            "epg" -> EPG_SOURCES.indexOfFirst { it.key == model.epgSource }.coerceAtLeast(0)
            "clock" -> model.clockMode
            "pl_menu" -> 0
            "pl_del" -> 1   // по умолчанию выбрано «Отмена»: повтор OK не должен удалять плейлист
            else -> 0
        }
        okLock = SystemClock.uptimeMillis() + 350
        win = name
    }

    fun winCount(): Int = when (win) {
        "playlists" -> model.playlists.size + 1
        "pl_menu" -> 5
        "pl_del" -> 2
        "epg" -> EPG_SOURCES.size
        "clock" -> CLOCK_MODES.size
        "check" -> 2
        "sync_tx", "sync_rx" -> 1
        else -> 0
    }

    fun winOk() {
        okLock = SystemClock.uptimeMillis() + 350
        val sel = winSel
        when (win) {
            "playlists" -> {
                val pls = model.playlists
                if (sel < pls.size) { plTarget = pls.getOrNull(sel) ?: return; winSel = 0; win = "pl_menu" }
                else { confirmDel = null; win = null; onAdd() }
            }
            "pl_menu" -> {
                val pl = plCur
                when (sel) {
                    0 -> if (pl != null) { model.loadPlaylist(pl); win = null }
                    1 -> if (pl != null) { model.sync(pl); win = null }
                    2 -> { win = "pl_tag" }
                    3 -> { winSel = 1; win = "pl_del" }
                    else -> win = "playlists"
                }
            }
            "pl_del" -> {
                val pl = plCur
                if (sel == 0 && pl != null) {
                    model.deletePlaylist(pl)
                    plTarget = null
                    win = "playlists"
                    winSel = 0
                } else win = "pl_menu"
            }
            "epg" -> {
                val src = EPG_SOURCES.getOrNull(sel)
                if (src != null) {
                    if (src.key == "custom") { winSel = 0; win = "epg_custom" } else { model.chooseEpgSource(src.key); win = null }
                }
            }
            "clock" -> {
                model.applyClockMode(sel)
                win = null
                inRail = false
                // возвращаемся на строку «Часы», а не на «Тему оформления»
                row = clockRow.coerceIn(0, (rows.size - 1).coerceAtLeast(0))
            }
            "check" -> if (sel == 0) checkToggle() else win = null
            "lic" -> win = null
            "sync_tx", "sync_rx" -> win = null
        }
    }

    fun ok() {
        when (rows.getOrNull(row) ?: return) {
            "pl" -> if (sub == 1) model.active?.let { model.sync(it) } else openWin("playlists")
            "add" -> {
                okLock = SystemClock.uptimeMillis() + 350; confirmDel = null; win = null
                // возврат из добавления плейлиста — снова на этот пункт, а не в колонку категорий
                SettingsMemo.section = 0; SettingsMemo.row = 1; SettingsMemo.inRail = false
                onAdd()
            }
            "epg" -> if (sub == 1) model.refreshEpg() else openWin("epg")
            "period", "autostart", "adapt" -> {}   // значения меняются только стрелками
            "check" -> openWin("check")
            "editor" -> editorOpen = true
            "backup" -> {
                backupMsg = "сохраняю…"
                chScope.launch {
                    val pth = model.exportBackup()
                    backupMsg = if (pth != null) "сохранено: $pth" else "не удалось сохранить"
                }
            }
            "restore" -> { restoreMsg = ""; restoring = true }
            "sync_tx" -> { PairServer.start(model, ctx, "sync_tx"); openWin("sync_tx") }
            "sync_rx" -> { PairServer.start(model, ctx, "sync_rx"); openWin("sync_rx") }
            "stats" -> onStats()
            "ab_ver" -> {
                if (updBusy) {} else {
                    val u = updInfo
                    val apk = updApk
                    when {
                        // уже проверяли, APK скачан — открываем установщик
                        u != null && u.newer && !u.apkUrl.isNullOrBlank() && apk != null && apk.exists() -> {
                            val err = installUpdateApk(ctx, apk)
                            updMsg = err ?: "открываю установщик…"
                        }
                        // новая версия есть — скачиваем APK и сразу ставим
                        u != null && u.newer && !u.apkUrl.isNullOrBlank() -> {
                            updBusy = true
                            updMsg = "скачиваю обновление ${u.tag}…"
                            chScope.launch {
                                val r = model.downloadUpdateApk(ctx, u.apkUrl) { d, t ->
                                    updMsg = if (t > 0) "скачиваю ${d * 100 / t}% (${d / 1048576} из ${t / 1048576} МБ)"
                                             else "скачано ${d / 1048576} МБ"
                                }
                                updBusy = false
                                r.fold(
                                    onSuccess = { f ->
                                        updApk = f
                                        val err = installUpdateApk(ctx, f)
                                        updMsg = err ?: "скачано — открываю установщик…"
                                    },
                                    onFailure = { updMsg = "не удалось скачать: ${it.message ?: "нет сети"}" }
                                )
                            }
                        }
                        else -> {
                            updMsg = "проверяю…"
                            chScope.launch {
                                val r = model.checkUpdate()
                                r.fold(
                                    onSuccess = { info ->
                                        updInfo = info
                                        updMsg = when {
                                            info.tag.isBlank() -> "нет релизов на GitHub"
                                            info.newer && info.apkUrl.isNullOrBlank() -> "доступна версия ${info.tag} — ${info.url}"
                                            info.newer -> "доступна версия ${info.tag} — OK — скачать и установить"
                                            else -> "установлена последняя версия (${BuildConfig.VERSION_NAME})"
                                        }
                                    },
                                    onFailure = { updMsg = "не удалось проверить (${it.message ?: "нет сети"})" }
                                )
                            }
                        }
                    }
                }
            }
            "clock" -> { clockRow = row; openWin("clock") }
            "osd", "frame", "accent", "panels" -> {}
            "ab_lic" -> openWin("lic")
            "help" -> showHelp = true
            else -> {
                val k = rows.getOrNull(row) ?: ""
                if (k.startsWith("wl:")) {
                    model.removeWatchLater(k.removePrefix("wl:"))
                    // список стал короче — курсор не должен остаться за его границей
                    row = row.coerceAtMost((model.watchLater.size - 1).coerceAtLeast(0))
                }
            }
        }
    }

    LaunchedEffect(Unit) { focus.requestFocus() }
    // Страховка от потери фокуса: при входе поверх плеера и после закрытия окон D-pad может
    // остаться у PlayerView под настройками — тогда стрелки «не работают». Добиваемся фокуса, пока его нет.
    LaunchedEffect(win, showHelp, editorOpen) {
        // редактор и окна с полем ввода сами управляют фокусом; когда редактор открыт,
        // корневой Box удалён и прежний rootFocus уже не соответствует действительности
        if (editorOpen) rootFocus = false
        if (win != null || showHelp || editorOpen) return@LaunchedEffect
        repeat(40) {
            if (rootFocus) return@LaunchedEffect
            try { focus.requestFocus() } catch (_: Exception) {}
            delay(250)
        }
    }
    LaunchedEffect(win) { if (win != "sync_tx" && win != "sync_rx") PairServer.stop() }
    DisposableEffect(Unit) { onDispose { PairServer.stop() } }
    DisposableEffect(win, showHelp) {
        val token = BackHub.push {
            when {
                showHelp -> showHelp = false
                win == "epg_custom" -> win = "epg"
                win == "pl_tag" -> { win = "pl_menu"; winSel = 2 }
                win == "pl_del" -> { win = "pl_menu"; winSel = 3 }
                win == "pl_menu" -> { win = "playlists"; winSel = model.playlists.indexOfFirst { it.id == plTarget?.id }.coerceAtLeast(0) }
                win == "check" && chRunning -> { stopCheck(); win = null }
                win != null -> win = null
                else -> onBack()
            }
        }
        onDispose { BackHub.remove(token) }
    }
    // смена раздела: строку сбрасываем, но из списка разделов (inRail) не выходим —
    // иначе при переходе в «Оформление» фокус сразу проваливается в карточку часов
    LaunchedEffect(section) { if (section != SettingsMemo.section || inRail) { row = 0; sub = 0; param = false } }
    DisposableEffect(Unit) {
        onDispose { SettingsMemo.section = section; SettingsMemo.row = row; SettingsMemo.inRail = inRail }
    }
    LaunchedEffect(win) { if (win == null) { param = false; try { focus.requestFocus() } catch (_: Exception) {} } }
    // окно проверки закрыли — прогон останавливаем
    LaunchedEffect(win) {
        if (win != "check" && chJob != null) stopCheck()
    }
    // счётчики каналов/групп для окна «Плейлисты»
    LaunchedEffect(win, model.playlists) {
        if (win != null && win!!.startsWith("pl")) {
            plCounts = withContext(Dispatchers.IO) { model.db.playlistCounts() }
        }
    }
    // выбранная карточка всегда видна в прокрутке (проверка каналов не обрезается)
    LaunchedEffect(section, row, inRail) {
        if (inRail) return@LaunchedEffect
        withFrameNanos { }
        try { vis.getOrNull(row)?.bringIntoView() } catch (_: Exception) {}
    }

    if (editorOpen) {
        ChannelEditorScreen(model = model, onBack = { editorOpen = false })
        return
    }
    val plLast = model.playlists.firstOrNull { it.id == model.active?.id }?.updatedAt ?: 0L
    val chCount = model.groupStats.total
    val grpCount = model.groupStats.perGroup.size
    val epgDesc = EPG_SOURCES.firstOrNull { it.key == model.epgSource }?.desc ?: ""

    Box(
        Modifier
            .fillMaxSize()
            .background(C.Scrim)
            .onFocusChanged { rootFocus = it.isFocused }
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                val now = SystemClock.uptimeMillis()
                val code = ev.nativeKeyEvent.keyCode
                val okKey = code == KeyEvent.KEYCODE_DPAD_CENTER ||
                    code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A
                // Автоповтор удержанного OK — всегда «случайное да» (подтверждение удаления,
                // удаление из «Посмотреть»). Гасим повторы везде, кроме полей ввода.
                val typing = win == "pl_tag" || win == "epg_custom"
                if (okKey && ev.nativeKeyEvent.repeatCount > 0 && !typing) return@onPreviewKeyEvent true
                // OK, которым только что открыли окно: его KeyUp приходит уже внутрь окна и
                // clickable срабатывает без нажатия (окно тут же закрывается) — глотаем «хвост»
                if (okKey && now < okLock) return@onPreviewKeyEvent true
                if (showHelp) {
                    if (ev.type == KeyEventType.KeyDown && okKey) showHelp = false
                    return@onPreviewKeyEvent true
                }
                if (win != null) {
                    // своё окно с полем ввода — там работает обычный Compose-фокус
                    if (win == "epg_custom" || win == "pl_tag") return@onPreviewKeyEvent false
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    val n = winCount()
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> { winSel = (winSel - 1).coerceAtLeast(0); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { winSel = (winSel + 1).coerceAtMost((n - 1).coerceAtLeast(0)); true }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (win == "clock" && n > 0) winSel = (winSel - 1 + n) % n
                            else if (win == "check") winSel = 0
                            else if (win == "pl_del") winSel = 0
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (win == "clock" && n > 0) winSel = (winSel + 1) % n
                            else if (win == "check") winSel = 1
                            else if (win == "pl_del") winSel = 1
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> { winOk(); true }
                        else -> true
                    }
                } else {
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (inRail) {
                                section = (section - 1 + sections.size) % sections.size
                            } else if (param) {
                                param = false; sub = 0
                                if (row > 0) row -= 1
                            } else if (row == 0) inRail = true else { row -= 1; sub = 0 }
                            confirmDel = null
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (inRail) section = (section + 1) % sections.size
                            else if (row < rows.lastIndex) { row += 1; sub = 0; param = false }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (!inRail) {
                                val r0 = rows.getOrNull(row).orEmpty()
                                if (param) {
                                    if (r0 == "pl" || r0 == "epg") sub = 0 else cycleRow(r0, -1)
                                } else inRail = true
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (inRail) { inRail = false; param = false }
                            else {
                                val r1 = rows.getOrNull(row).orEmpty()
                                if (param) {
                                    if (r1 == "pl" || r1 == "epg") sub = 1 else cycleRow(r1, 1)
                                } else if (isParamRow(r1)) param = true
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                            if (inRail) { inRail = false; param = false }
                            else {
                                val r = rows.getOrNull(row).orEmpty()
                                if (isParamRow(r)) {
                                    if (!param) param = true
                                    else if (r == "pl" || r == "epg") { ok(); param = false }
                                    else param = false   // OK сохраняет изменённый параметр
                                } else ok()
                            }
                            true
                        }
                        else -> false
                    }
                }
            }
    ) {
        Column(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth(0.94f).fillMaxHeight(0.92f)
                .clip(Ui.shape(18.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            C.Panel2.copy(alpha = 0.88f - model.glassBlur * 0.012f),
                            C.Panel.copy(alpha = 0.88f - model.glassBlur * 0.012f)
                        )
                    )
                )
                .border(1.dp, C.Border.copy(alpha = 0.9f - model.glassBlur * 0.03f), Ui.shape(18.dp))
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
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
                val railScroll = rememberScrollState()
                val railStepPx = with(androidx.compose.ui.platform.LocalDensity.current) { 76.dp.toPx() }
                LaunchedEffect(section, inRail) {
                    if (inRail) {
                        val target = (section * railStepPx).toInt().coerceIn(0, railScroll.maxValue)
                        railScroll.animateScrollTo(target)
                    }
                }
                Column(Modifier.width(300.dp).verticalScroll(railScroll)) {
                    sections.forEachIndexed { i, (name, sub2) ->
                        val on = i == section
                        val railFocus = inRail && on
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .clip(Ui.shape(12.dp))
                                .background(if (on) C.Panel2 else C.Panel)
                                .then(if (railFocus) Modifier.border(2.dp, C.Accent, Ui.shape(12.dp)) else Modifier)
                                .padding(horizontal = 18.dp, vertical = 11.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SecIcon(i, if (on) C.Accent else C.Text2, 20.dp)
                                Spacer(Modifier.width(9.dp))
                                Text(
                                    name,
                                    color = if (on) C.Text else C.Text2,
                                    fontSize = 17.sp,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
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
                            Row(
                                Modifier.fillMaxWidth().bringIntoViewRequester(vis[0]),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SettingCard(
                                    modifier = Modifier.weight(1f),
                                    title = model.active?.let {
                                        it.name + (if (it.tag.isNotBlank()) " · [${it.tag}]" else "") + " · ${it.kind} · активный"
                                    } ?: "Плейлист не выбран",
                                    hint = model.active?.let { "$chCount каналов · $grpCount групп · обновлён ${fmtUpd(plLast)}" }
                                        ?: "выберите или добавьте плейлист",
                                    focused = !inRail && row == 0 && sub == 0,
                                    active = !inRail && row == 0 && param && sub == 0,
                                )
                                Spacer(Modifier.width(8.dp))
                                IconButtonCard(
                                    focused = !inRail && row == 0 && sub == 1,
                                    active = !inRail && row == 0 && param && sub == 1,
                                    title = "Обновить плейлист"
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[1]),
                                title = "Добавить плейлист…",
                                hint = "файл .m3u/.m3u8, ссылка или ввод с телефона по QR",
                                focused = !inRail && row == 1,
                                trailing = "OK",
                            )

                            Spacer(Modifier.height(12.dp))
                            GroupTitle("Телепрограмма")
                            Row(
                                Modifier.fillMaxWidth().bringIntoViewRequester(vis[2]),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SettingCard(
                                    modifier = Modifier.weight(1f),
                                    title = "Источник · ${model.epgSourceTitle()}",
                                    hint = (if (model.epgSource == "playlist") {
                                        val u = model.epgPlaylistUrlShown()
                                        (if (u.isNotEmpty()) u else "в плейлисте нет url-tvg") + " · "
                                    } else if (epgDesc.isNotEmpty()) "$epgDesc · " else "") + "обновлён ${fmtUpd(model.epgUpdatedAt)}",
                                    focused = !inRail && row == 2 && sub == 0,
                                    active = !inRail && row == 2 && param && sub == 0,
                                    trailing = "изменить ›",
                                )
                                Spacer(Modifier.width(8.dp))
                                IconButtonCard(
                                    focused = !inRail && row == 2 && sub == 1,
                                    active = !inRail && row == 2 && param && sub == 1,
                                    title = "Обновить телепрограмму"
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[3]),
                                title = "Обновлять автоматически",
                                hint = "последнее обновление ${fmtUpd(model.epgUpdatedAt)}",
                                focused = !inRail && row == 3,
                                active = !inRail && row == 3 && param,
                                trailing = "◄ " + (if (model.epgPeriodHours == 0) "вручную" else "каждые ${model.epgPeriodHours} ч") + " ►",
                            )

                            Spacer(Modifier.height(12.dp))
                            GroupTitle("Запуск")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[4]),
                                title = "Запускать последний канал при старте",
                                focused = !inRail && row == 4,
                                active = !inRail && row == 4 && param,
                                trailing = if (model.autoStartLast) "вкл" else "выкл",
                            )

                            Spacer(Modifier.height(12.dp))
                            GroupTitle("Каналы")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[5]),
                                title = "Каналы и группы",
                                hint = "скрыть/показать, порядок, переименовать группу, избранное",
                                focused = !inRail && row == 5,
                                trailing = "OK ›",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[6]),
                                title = "Проверка каналов",
                                hint = "пройти по всем каналам и найти нерабочие (поток + первый сегмент)",
                                focused = !inRail && row == 6,
                                trailing = "OK",
                            )

                            Spacer(Modifier.height(12.dp))
                            GroupTitle("Статистика")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[7]),
                                title = "Статистика просмотров и сбоев",
                                hint = "время и сеансы по дням, сбои потоков — спарклайны по каналам",
                                focused = !inRail && row == 7,
                                trailing = "OK ›",
                            )
                        }
                        1 -> {
                            val th = THEMES.getOrElse(model.themeIdx) { THEMES[0] }
                            GroupTitle("Оформление")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[0]),
                                title = "Тема оформления",
                                hint = th.desc,
                                focused = !inRail && row == 0,
                                active = !inRail && row == 0 && param,
                                trailing = "◄ " + th.name + " ►",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[1]),
                                title = "Часы на экране воспроизведения",
                                hint = "OK — примеры и выбор",
                                focused = !inRail && row == 1,
                                trailing = CLOCK_MODES.getOrElse(model.clockMode) { CLOCK_MODES[1] } + " ›",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[2]),
                                title = "Прозрачность плашек (OSD)",
                                hint = "фон меню, списка каналов, перемотки и истории",
                                focused = !inRail && row == 2,
                                active = !inRail && row == 2 && param,
                                trailing = "◄ " + osdPercent(model.osdAlpha) + " ►",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[3]),
                                title = "Размытие стекла плашек",
                                hint = "мягче и прозрачнее фон плашек и окон",
                                focused = !inRail && row == 3,
                                active = !inRail && row == 3 && param,
                                trailing = "◄ " + (if (model.glassBlur == 0) "выкл" else "${model.glassBlur} dp") + " ►",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[4]),
                                title = "Цветовой акцент",
                                hint = "подсветка выбранного, рамки, полосы гида",
                                focused = !inRail && row == 4,
                                active = !inRail && row == 4 && param,
                                trailing = "◄ " + ACCENTS.getOrElse(model.accentIdx) { ACCENTS[0] }.name + " ►",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[5]),
                                title = "Вид плашек и окон",
                                hint = "скруглённые углы, прямоугольные или прямоугольные во всю ширину экрана (плашка канала и перемотки без боковых отступов и границ)",
                                focused = !inRail && row == 5,
                                active = !inRail && row == 5 && param,
                                trailing = "◄ " + PANEL_MODES.getOrElse(model.panelMode) { PANEL_MODES[0] } + " ►",
                            )
                        }
                        2 -> {
                            GroupTitle("Воспроизведение")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[0]),
                                title = "Шаг перемотки",
                                hint = "на сколько секунд сдвигает ◄ / ► в архиве и в отложенном просмотре",
                                focused = !inRail && row == 0,
                                active = !inRail && row == 0 && param,
                                trailing = "◄ " + model.seekSec + " с ►",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[1]),
                                title = "Буфер воспроизведения",
                                hint = "больше буфер — устойчивее на «рваном» канале, но дольше загрузка" +
                                    (if (model.adaptiveBuf) " · сейчас действует адаптивный: ${model.bufEff} с" else "") + bufRecText,
                                focused = !inRail && row == 1,
                                active = !inRail && row == 1 && param,
                                trailing = "◄ " + model.bufSec + " с ►",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[2]),
                                title = "Адаптивный буфер",
                                hint = "по качеству канала: UHD/4K — 60 с, FHD — 30 с, HD/SD — 15 с; при сбоях отстал от эфира — меньше, сетевые — больше; ручной выбор буфера выключает",
                                focused = !inRail && row == 2,
                                active = !inRail && row == 2 && param,
                                trailing = if (model.adaptiveBuf) "вкл" else "выкл",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[3]),
                                title = "Формат кадра",
                                hint = "как видео вписывается в экран",
                                focused = !inRail && row == 3,
                                active = !inRail && row == 3 && param,
                                trailing = "◄ " + FRAME_MODES.getOrElse(model.frameMode) { FRAME_MODES[0] } + " ►",
                            )
                        }
                        3 -> {
                            val hl = if (!inRail) bindBtns(model.binds[BIND_ACTIONS.getOrNull(row - 1)?.key]) else emptySet()
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                Column(Modifier.weight(1f)) {
                                    SettingCard(
                                        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[0]),
                                        title = "Схема пульта",
                                        hint = "как выглядит пульт в подсказке: Mi TV, Xiaomi с цифрами, Google TV, Google TV с цифрами",
                                        focused = !inRail && row == 0,
                                        active = !inRail && row == 0 && param,
                                        trailing = "◄ " + REMOTE_PRESETS.getOrNull(model.remotePreset)?.name ?: REMOTE_PRESETS[0].name + " ►",
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    GroupTitle("Кнопки плеера")
                                    BIND_ACTIONS.forEachIndexed { i, a ->
                                        if (i > 0) Spacer(Modifier.height(8.dp))
                                        SettingCard(
                                            modifier = Modifier.fillMaxWidth().bringIntoViewRequester(visAt(i + 1)),
                                            title = a.label,
                                            hint = a.hint,
                                            focused = !inRail && row == i + 1,
                                            active = !inRail && row == i + 1 && param,
                                            trailing = "◄ " + model.bindLabel(a.key) + " ►",
                                        )
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "OK — выбрать кнопку для действия (долгое — удержание ~2,4 с), ◄► — назначить. Одна кнопка — одно действие: занятая привязка снимается с другого пункта.",
                                        color = C.Text2.copy(alpha = 0.75f), fontSize = 12.sp, lineHeight = 17.sp
                                    )
                                }
                                Spacer(Modifier.width(22.dp))
                                // схема пульта, как в справке: подсвечивается кнопка выбранной привязки
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(132.dp)) {
                                    GroupTitle("Пульт")
                                    RemoteScheme(hl, REMOTE_PRESETS.getOrNull(model.remotePreset) ?: REMOTE_PRESETS[0])
                                }
                            }
                        }
                        4 -> {
                            GroupTitle("Посмотреть")
                            val wl = model.watchLater
                            if (wl.isEmpty()) {
                                SettingCard(
                                    modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[0]),
                                    title = "Список пуст",
                                    hint = "Сюда попадают фильмы и передачи, которые не успел посмотреть. В плеере удержи OK → карточка передачи → ◄ — название запомнится, потом его легко найти в онлайн-кинотеатре. Список также открывается долгим ▼ прямо в плеере.",
                                    focused = false,
                                )
                            } else {
                                val wlVis = remember(wl.size) { List(wl.size) { BringIntoViewRequester() } }
                                wl.forEachIndexed { i, it ->
                                    if (i > 0) Spacer(Modifier.height(8.dp))
                                    SettingCard(
                                        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(wlVis[i]),
                                        title = it.title,
                                        hint = (if (it.added > 0L) "добавлено ${fmtDay(it.added)} · " else "") + "OK — убрать из списка",
                                        focused = !inRail && row == i,
                                        trailing = "OK",
                                    )
                                }
                            }
                        }
                        5 -> {
                            GroupTitle("Бэкап")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[0]),
                                title = "Сохранить бэкап настроек в файл",
                                hint = backupMsg.ifBlank {
                                    "все настройки, плейлист с EPG, кнопки и статистика → файл backupДДММГГ.json в папке «Бэкапы drtsTV» (видна в окне восстановления)"
                                },
                                focused = !inRail && row == 0,
                                trailing = "OK",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[1]),
                                title = "Восстановить из бэкапа…",
                                hint = restoreMsg.ifBlank {
                                    "выбрать «Бэкапы drtsTV» → файл backup*.json — вернуть настройки, плейлисты и статистику (приложение перезапустится)"
                                },
                                focused = !inRail && row == 1,
                                trailing = "OK",
                            )
                            Spacer(Modifier.height(12.dp))
                            GroupTitle("Синхронизация · другой телевизор через телефон")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[2]),
                                title = "Передать настройки на телефон",
                                hint = "QR-код: отсканируй телефоном → на странице «Получить настройки» → файл drtsTV-sync.json сохранится на телефон; на втором ТВ — «Принять» и его QR",
                                focused = !inRail && row == 2,
                                trailing = "OK",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[3]),
                                title = "Принять настройки с телефона",
                                hint = "QR-код: отсканируй телефоном → выбери файл drtsTV-sync.json, скачанный с первого ТВ — настройки, избранное, плейлист и EPG применятся, каналы загрузятся, приложение перезапустится",
                                focused = !inRail && row == 3,
                                trailing = "OK",
                            )
                        }
                        7 -> {
                            GroupTitle("drtsTV")
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.foundation.Image(
                                    painter = androidx.compose.ui.res.painterResource(R.drawable.logo_about),
                                    contentDescription = "drtsTV",
                                    modifier = Modifier.size(84.dp)
                                )
                                Spacer(Modifier.width(14.dp))
                                SettingCard(
                                    modifier = Modifier.weight(1f).height(84.dp).bringIntoViewRequester(vis[0]),
                                    title = "Версия ${BuildConfig.VERSION_NAME} · сборка ${BuildConfig.BUILD_DATE} · ${BuildConfig.GIT_HASH}",
                                    hint = updMsg.ifBlank { "OK — проверить обновления на GitHub; если есть новая — OK ещё раз: скачает и поставит" },
                                    focused = !inRail && row == 0,
                                    trailing = "OK",
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[1]),
                                title = "Автор",
                                hint = "drts-sv · личный некоммерческий проект для собственного использования, «как есть», без гарантий",
                                focused = !inRail && row == 1,
                                trailing = "drts-sv",
                            )
                            Spacer(Modifier.height(8.dp))
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[2]),
                                title = "GitHub",
                                hint = "исходники, релизы, история изменений · © drts-sv",
                                focused = !inRail && row == 2,
                                trailing = "github.com/drts-sv/drtsTV",
                            )
                            Spacer(Modifier.height(12.dp))
                            GroupTitle("Лицензии")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[3]),
                                title = "Сторонние компоненты",
                                hint = "AndroidX (Core, Activity, Compose UI / Foundation / Material3), Media3 / ExoPlayer (HLS, UI), Kotlin, kotlinx.coroutines — Apache License 2.0 · apache.org/licenses/LICENSE-2.0",
                                focused = !inRail && row == 3,
                                trailing = "Apache 2.0",
                            )
                        }
                        else -> {
                            GroupTitle("Пульт")
                            SettingCard(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[0]),
                                title = "Кнопки пульта в плеере и в гиде",
                                hint = "схема пульта с подсветкой: OK, двойное OK, ◄►, ▲▼, BACK — открыть справку по кнопкам",
                                focused = !inRail && row == 0,
                                trailing = "OK",
                            )
                            Spacer(Modifier.height(12.dp))
                            GroupTitle("Основные функции и фишки")
                            HelpBlock(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[1]),
                                focused = !inRail && row == 1,
                                title = "Что умеет drtsTV",
                                lines = listOf(
                                    "• Каналы и группы: плейлист M3U/M3U8 или Xtream, несколько плейлистов, логотипы, редактор каналов и групп (скрыть/показать, порядок, переименовать, ★ вручную).",
                                    "• Телегид (EPG): источник из плейлиста, из списка (epg.one и др.) или свой адрес XMLTV; автообновление по расписанию; матчинг по tvg-id → имени.",
                                    "• Просмотр: полноэкранный плеер (HLS/TS), плашка канала с текущей/следующей передачей, карточка передачи, список каналов по группам, гид, история ▲▼, избранное ★, список «Посмотреть», архив (catch-up), перемотка, понятные ошибки потока.",
                                    "• Настройки: привязка кнопок пульта (Mi TV / Mi Box / Xiaomi / Google TV), оформление (тема, часы, прозрачность, акцент, «стекло», вид плашек), плеер (буфер, адаптивный буфер, формат кадра, шаг перемотки), проверка каналов, статистика просмотров, бэкап, синхронизация с другим ТВ, обновление с GitHub.",
                                ),
                            )
                            Spacer(Modifier.height(12.dp))
                            GroupTitle("Ввод плейлиста и EPG")
                            HelpBlock(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[2]),
                                focused = !inRail && row == 2,
                                title = "Плейлист: порядок добавления",
                                lines = listOf(
                                    "1. Настройки → «Плейлист и EPG» → «Добавить плейлист…».",
                                    "2. Выбери способ: «Ссылка» — вставь URL m3u/m3u8 (есть вставка из буфера), при желании сразу укажи EPG-адрес XMLTV; «Файл» — выбери .m3u/.m3u8 с флешки или «Загрузок» ТВ; «С телефона» — ТВ покажет QR, открой страницу телефоном и выбери файл или введи ссылку / Xtream.",
                                    "3. «Добавить» — плейлист загрузится и станет активным. Несколько плейлистов переключаются ◄► на верхней карточке раздела; там же «Обновить плейлист» и «…» (тег, удаление).",
                                ),
                            )
                            Spacer(Modifier.height(8.dp))
                            HelpBlock(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[3]),
                                focused = !inRail && row == 3,
                                title = "Телепрограмма (EPG): порядок",
                                lines = listOf(
                                    "1. «Плейлист и EPG» → «Источник»: авто (по плейлисту), один из списка источников или «Свой адрес» (XMLTV, .xml/.xml.gz) — адрес можно ввести вручную, вставить из буфера или передать с телефона по QR.",
                                    "2. «Обновлять автоматически» — вкл/выкл и период; «Обновить телепрограмму» — сейчас (или значок в углу плеера).",
                                    "3. Перед применением проверяется, что в источнике есть актуальные передачи; если нет — берётся следующий источник с максимумом программ. Прогресс виден по значку в углу плеера.",
                                ),
                            )
                            Spacer(Modifier.height(12.dp))
                            GroupTitle("Перенос данных")
                            HelpBlock(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[4]),
                                focused = !inRail && row == 4,
                                title = "Перенос настроек на другой ТВ через телефон",
                                lines = listOf(
                                    "1. На первом ТВ: «Бэкап и синхронизация» → «Передать настройки на телефон» — появится QR с кодом доступа. Отсканируй его камерой телефона, нажми «Получить настройки на телефон» — файл drtsTV-sync.json сохранится в «Загрузки».",
                                    "2. На втором ТВ: «Принять настройки с телефона» (а при первом запуске без плейлиста — «Принять настройки» прямо на экране «Добавить плейлист») — появится свой QR. Отсканируй его тем же телефоном, выбери файл drtsTV-sync.json и нажми «Передать на ТВ».",
                                    "3. Переносятся настройки, привязки кнопок, избранное ★, список «Посмотреть», статистика просмотров, плейлист и адрес EPG. Каналы и телепрограмма загрузятся заново, приложение перезапустится.",
                                ),
                            )
                            Spacer(Modifier.height(8.dp))
                            HelpBlock(
                                modifier = Modifier.fillMaxWidth().bringIntoViewRequester(vis[5]),
                                focused = !inRail && row == 5,
                                title = "Бэкап и восстановление",
                                lines = listOf(
                                    "• «Сохранить бэкап» — файл backupДДММГГ.json в приватной папке приложения (кнопки, тема, плейлисты с логинами — другим приложениям недоступна). Для переноса на другой ТВ — «Передать настройки» через телефон (QR).",
                                    "• «Восстановить из бэкапа» — в файловом окне открыть «Бэкапы drtsTV» и выбрать backup*.json: вернутся настройки, плейлисты и статистика, приложение перезапустится.",
                                ),
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "▲▼ — категория или пункт   ► — к пунктам / OK — выбрать параметр   ◄► — изменить   ◄ — к категориям",
                        color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp
                    )
                }
            }
        }

        // ---------- окна ----------
        when (win) {
            "playlists" -> PlaylistsWindow(model = model, sel = winSel, counts = plCounts)
            "pl_menu" -> PlMenuWindow(pl = plCur, sel = winSel, isActive = plCur?.id == model.active?.id)
            "pl_tag" -> PlTagWindow(
                pl = plCur,
                onSave = { tag -> plCur?.let { model.setTag(it, tag) }; winSel = 2; okLock = SystemClock.uptimeMillis() + 350; win = "pl_menu" },
                onCancel = { winSel = 2; okLock = SystemClock.uptimeMillis() + 350; win = "pl_menu" },
            )
            "pl_del" -> PlDelWindow(pl = plCur, sel = winSel)
            "epg" -> EpgWindow(model = model, sel = winSel)
            "epg_custom" -> EpgCustomWindow(model, onClose = { winSel = 0; okLock = SystemClock.uptimeMillis() + 350; win = "epg" })
            "check" -> CheckWindow(
                model = model, sel = winSel,
                running = chRunning, started = chStarted,
                done = chDone, total = chTotal, okN = chOk, bad = chBad,
            )
            "clock" -> ClockWindow(model = model, sel = winSel)
            "sync_tx" -> SyncWindow(tx = true)
            "sync_rx" -> SyncWindow(tx = false)
            "lic" -> LicWindow()
        }
        if (showHelp) RemoteHelpOverlay(model.osdAlpha, preset = REMOTE_PRESETS.getOrNull(model.remotePreset) ?: REMOTE_PRESETS[0])
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text.uppercase(Locale("ru")),
        color = C.Text2, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 2.dp, bottom = 5.dp)
    )
}

@Composable
private fun SettingCard(
    modifier: Modifier,
    title: String,
    hint: String? = null,
    focused: Boolean,
    trailing: String? = null,
    active: Boolean = false,
) {
    Row(
        modifier
            .clip(Ui.shape(12.dp))
            .background(if (focused || active) C.Panel2 else C.Panel)
            .then(
                when {
                    active -> Modifier.border(2.dp, C.Accent, Ui.shape(12.dp))
                    focused -> Modifier.border(2.dp, C.Accent.copy(alpha = 0.40f), Ui.shape(12.dp))
                    else -> Modifier
                }
            )
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (active) C.Accent else C.Text,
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
private fun IconButtonCard(focused: Boolean, title: String, active: Boolean = false) {
    Box(
        Modifier
            .size(50.dp)
            .clip(Ui.shape(12.dp))
            .background(if (focused || active) C.Panel2 else C.Panel)
            .then(
                when {
                    active -> Modifier.border(2.dp, C.Accent, Ui.shape(12.dp))
                    focused -> Modifier.border(2.dp, C.Accent.copy(alpha = 0.40f), Ui.shape(12.dp))
                    else -> Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        RefreshGlyph(if (focused || active) C.Accent else C.Text2, 22.dp)
    }
}

/** Иконка «обновить» — окружность с разрывом справа и наконечником-стрелкой. */
@Composable
fun RefreshGlyph(color: Color, size: Dp = 22.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.minDimension
        val sw = w * 0.13f
        val r = w * 0.33f
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        // дуга 270°: разрыв 90° справа-сверху
        drawArc(
            color = color,
            startAngle = -60f, sweepAngle = 270f, useCenter = false,
            topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2f, r * 2f),
            style = Stroke(sw, cap = StrokeCap.Round)
        )
        // наконечник стрелки в конце дуги, по касательной (движение по часовой)
        val a = Math.toRadians(210.0)
        val px = c.x + r * cos(a).toFloat()
        val py = c.y + r * sin(a).toFloat()
        val tx = -sin(a).toFloat()
        val ty = cos(a).toFloat()
        val nx = -ty
        val ny = tx
        val hl = w * 0.30f
        val hw = w * 0.21f
        val tip = Path().apply {
            moveTo(px + tx * hl, py + ty * hl)
            lineTo(px + nx * hw, py + ny * hw)
            lineTo(px - nx * hw, py - ny * hw)
            close()
        }
        drawPath(tip, color)
    }
}

/** Окно: сохранённые плейлисты — тег, число каналов, вход в меню действий. */
@Composable
private fun PlaylistsWindow(model: AppModel, sel: Int, counts: Map<Long, Pair<Int, Int>>) {
    val playlists = model.playlists
    val act = model.active
    val sc = rememberScrollState()
    val stepPx = with(androidx.compose.ui.platform.LocalDensity.current) { 76.dp.toPx() }.toInt()
    // выбранная строка не должна уезжать за экран при длинном списке
    LaunchedEffect(sel, playlists.size) {
        sc.animateScrollTo(((sel - 2).coerceAtLeast(0) * stepPx).coerceIn(0, sc.maxValue))
    }
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(940.dp)
                .heightIn(max = 660.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text("Плейлисты", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("OK — меню плейлиста: открыть, обновить, задать тег, удалить",
                color = C.Text2, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            Column(Modifier.verticalScroll(sc)) {
                if (playlists.isEmpty()) {
                    WinRow(title = "Плейлистов пока нет", hint = "добавьте файл .m3u или ссылку", focused = false)
                }
                playlists.forEachIndexed { i, p ->
                    val on = p.id == act?.id
                    val c = counts[p.id]
                    val cnt = if (c != null) " · ${c.first} каналов, ${c.second} групп" else ""
                    WinRow(
                        title = p.name + (if (p.tag.isNotBlank()) "  ·  [${p.tag}]" else ""),
                        hint = p.kind + cnt + " · обновлён ${fmtUpd(p.updatedAt)}" +
                            (if (p.url.isNotBlank()) " · " + maskUrl(p.url) else ""),
                        trailing = if (on) "активный ✓" else "›",
                        focused = sel == i,
                    )
                }
                WinRow(
                    title = "Добавить плейлист…",
                    hint = "файл .m3u/.m3u8 или ссылка",
                    trailing = "OK",
                    focused = sel == playlists.size,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("↑↓ — выбор   OK — открыть меню   BACK — закрыть", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}

/** Окно: действия с выбранным плейлистом. */
@Composable
private fun PlMenuWindow(pl: Playlist?, sel: Int, isActive: Boolean) {
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(760.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text(
                pl?.name ?: "Плейлист",
                color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                (pl?.kind ?: "") + (if (pl != null && pl.tag.isNotBlank()) " · тег «${pl.tag}»" else "") +
                    (if (isActive) " · активный" else ""),
                color = C.Text2, fontSize = 13.sp
            )
            Spacer(Modifier.height(12.dp))
            WinRow(title = if (isActive) "Открыть (уже активный)" else "Открыть (сделать активным)",
                hint = "загрузить каналы этого плейлиста", trailing = "OK", focused = sel == 0)
            WinRow(title = "Обновить плейлист", hint = "перекачать каналы и группы с сервера",
                focused = sel == 1)
            WinRow(
                title = if (pl != null && pl.tag.isNotBlank()) "Изменить тег" else "Задать тег",
                hint = "короткая метка: провайдер, город, «архив»…",
                trailing = if (pl != null && pl.tag.isNotBlank()) "[${pl.tag}]" else null,
                focused = sel == 2
            )
            WinRow(title = "Удалить плейлист", hint = pl?.name ?: "", danger = true, focused = sel == 3)
            WinRow(title = "Отмена", focused = sel == 4)
            Spacer(Modifier.height(8.dp))
            Text("↑↓ — выбор   OK — выполнить   BACK — назад", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}

/** Окно: тег плейлиста (поле ввода — обычный Compose-фокус). */
@Composable
private fun PlTagWindow(pl: Playlist?, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var tag by remember { mutableStateOf(pl?.tag ?: "") }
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
            Text("Тег плейлиста", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                (pl?.name ?: "") + " — метка видна в списке и в карточке активного плейлиста",
                color = C.Text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = tag,
                onValueChange = { tag = it.take(40) },
                singleLine = true, colors = fieldColors, shape = Ui.shape(10.dp),
                placeholder = { Text("например: провайдер, архив") },
                modifier = Modifier.onFocusChanged { gotFocus = it.isFocused }.focusRequester(focus).fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WinButton("Сохранить", primary = true) { onSave(tag.trim()) }
                Spacer(Modifier.width(10.dp))
                WinButton("Очистить") { tag = "" }
                Spacer(Modifier.width(10.dp))
                WinButton("Отмена") { onCancel() }
            }
        }
    }
}

/** Окно: подтверждение удаления плейлиста. */
/** Сторонние компоненты: полный текст лицензий по OK на карточке «Лицензии». */
@Composable
private fun LicWindow() {
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(860.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text("Лицензии", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            val lic = listOf(
                "AndroidX Core / Activity / Compose UI, Foundation, Material3 — Apache License 2.0",
                "Media3 / ExoPlayer (HLS, UI) — Apache License 2.0",
                "Kotlin, kotlinx.coroutines — Apache License 2.0",
                "Текст лицензии: apache.org/licenses/LICENSE-2.0",
                "",
                "drtsTV — личный некоммерческий проект drts-sv, поставляется «как есть», без гарантий.",
            )
            lic.forEach { line ->
                Text(
                    line, color = if (line.isEmpty()) C.Text else C.Text2,
                    fontSize = 14.sp, lineHeight = 20.sp,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("OK / BACK — закрыть", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}

@Composable
private fun PlDelWindow(pl: Playlist?, sel: Int) {
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(760.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text("Удалить плейлист?", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                (pl?.name ?: "") + " — будут удалены его каналы и группы, телепрограмма остаётся",
                color = C.Text2, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WinBtn("Удалить", focused = sel == 0)
                Box(Modifier.width(1.dp).height(44.dp).background(C.Border))
                WinBtn("Отмена", primary = true, focused = sel == 1)
            }
            Spacer(Modifier.height(10.dp))
            Text("◄ ► — выбор   OK — выполнить   BACK — назад", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}

private fun maskUrl(u: String): String {
    if (u.startsWith("file:")) return u
    // scheme://user:pass@host — логин и пароль в открытом виде не показываем
    val noAuth = Regex("^([A-Za-z][A-Za-z0-9+.-]*://)([^/@]+)@").replace(u) { m -> m.groupValues[1] + "•••:•••@" }
    val parts = noAuth.split("/").toMutableList()
    return parts.joinToString("/") { seg ->
        val q = seg.substringBefore('#').substringBefore('?')
        when {
            seg.length >= 12 && seg.any { it.isDigit() } -> seg.take(4) + "…"
            // сегмент вида «логин/пароль»: буквы и цифры, без точки-расширения
            seg.length >= 5 && !seg.contains('.') && seg.any { it.isLetter() } && seg.any { it.isDigit() } ->
                seg.take(2) + "…"
            q.length >= 12 && q.any { it.isDigit() } -> seg.take(4) + "…"
            else -> seg
        }
    }
}

/** Окно: выбор источника телепрограммы. */
@Composable
private fun EpgWindow(model: AppModel, sel: Int) {
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(980.dp)
                .heightIn(max = 660.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text("Источник телепрограммы", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            val st = rememberLazyListState()
            LaunchedEffect(sel) { st.animateScrollToItem((sel - 1).coerceAtLeast(0)) }
            LazyColumn(Modifier.weight(1f, fill = false), state = st) {
                itemsIndexed(EPG_SOURCES) { i, src ->
                    val desc = when {
                        src.key == "custom" && model.epgCustom.isNotBlank() -> maskUrl(model.epgCustom)
                        src.key == "playlist" -> model.epgPlaylistUrlShown()
                            .ifBlank { "адрес телепрограммы берётся из плейлиста (url-tvg в плейлисте не найден)" }
                        else -> src.desc
                    }
                    WinRow(
                        title = src.label + if (src.key == "iptvx") "  ·  по умолчанию" else "",
                        hint = desc,
                        trailing = if (src.key == model.epgSource) "✓" else if (src.key == "custom") "›" else null,
                        focused = sel == i,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("↑↓ — выбор   OK — применить   BACK — закрыть", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}

/** Окно: часы — примеры отображения, выбор ◄ ►, OK — применить и вернуться в «Оформление». */
@Composable
private fun ClockWindow(model: AppModel, sel: Int) {
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(860.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text("Часы на экране", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "Так часы выглядят в правом верхнем углу при просмотре канала",
                color = C.Text2, fontSize = 13.sp
            )
            Spacer(Modifier.height(12.dp))
            CLOCK_MODES.forEachIndexed { i, name ->
                val on = i == sel
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(Ui.shape(10.dp))
                        .background(if (on) C.Panel else Color.Transparent)
                        .then(if (on) Modifier.border(2.dp, C.Accent, Ui.shape(10.dp)) else Modifier)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        name,
                        color = C.Text, fontSize = 16.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.weight(1f)
                    )
                    if (i == model.clockMode) {
                        Text("сейчас", color = C.Text2, fontSize = 12.sp)
                        Spacer(Modifier.width(14.dp))
                    }
                    ClockSample(i)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("◄ ► — выбрать   OK — применить и вернуться   BACK — без изменений",
                color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}

/** Пример вида часов (как в плеере): 0 — выкл, 1 — вкл (плашка), 2 — на фоне, 3 — без фона, в обводке. */
@Composable
private fun ClockSample(mode: Int) {
    Box(
        Modifier
            .size(width = 168.dp, height = 54.dp)
            .clip(Ui.shape(8.dp))
            .background(Color(0xFF2C3138)),
        contentAlignment = Alignment.Center
    ) {
        when (mode) {
            0 -> Text("пусто", color = C.Text2.copy(alpha = 0.6f), fontSize = 12.sp)
            1, 2 -> {
                val bg = if (mode == 2) Color.Black.copy(alpha = 0.78f) else Color.Black.copy(alpha = 0.42f)
                val col = if (mode == 2) Color.White else Color.White.copy(alpha = 0.92f)
                Text(
                    "13:36", color = col, fontSize = 20.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(Ui.shape(6.dp))
                        .background(bg)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
            else -> Box {
                val base = TextStyle(
                    color = Color.White.copy(alpha = 0.86f),
                    fontSize = 20.sp, fontWeight = FontWeight.Medium
                )
                Text("13:36", style = base.copy(drawStyle = Stroke(width = 4f, join = StrokeJoin.Round)),
                    color = Color.Black.copy(alpha = 0.85f))
                Text("13:36", style = base)
            }
        }
    }
}

/** Окно: свой адрес XMLTV (здесь работает обычный фокус Compose — поле ввода + кнопки). */
@Composable
private fun EpgCustomWindow(model: AppModel, onClose: () -> Unit) {
    var url by remember { mutableStateOf(model.epgCustom) }
    var err by remember { mutableStateOf<String?>(null) }
    var qr by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(qr) { if (qr) PairServer.start(model, ctx, "epg") else PairServer.stop() }
    DisposableEffect(Unit) { onDispose { PairServer.stop() } }
    // адрес пришёл с телефона — окно закрывается само
    LaunchedEffect(PairServer.status) {
        if (qr && PairServer.status.startsWith("Принято с телефона: EPG")) onClose()
    }
    val focus = remember { FocusRequester() }
    var gotFocus by remember { mutableStateOf(false) }
    val cb = LocalClipboardManager.current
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
                .width(900.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text("Свой источник телепрограммы", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("Адрес XMLTV (http://… или https://…), .xml или .xml.gz", color = C.Text2, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = url, onValueChange = { url = it; err = null },
                singleLine = true, colors = fieldColors, shape = Ui.shape(10.dp),
                placeholder = { Text("http://epg.one/epg2.xml") },
                modifier = Modifier.onFocusChanged { gotFocus = it.isFocused }.focusRequester(focus).fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            if (qr) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val purl = PairServer.url
                    if (purl.isNotEmpty()) {
                        QrImage(purl, 170)
                        Spacer(Modifier.width(18.dp))
                        Column {
                            Text("Отсканируй QR телефоном", color = C.Text2, fontSize = 13.sp)
                            Spacer(Modifier.height(3.dp))
                            Text(purl, color = C.Accent, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text("вставь адрес EPG на странице — сохранится и обновится само", color = C.Text2, fontSize = 12.sp)
                            if (PairServer.status.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(PairServer.status, color = C.Accent, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    } else {
                        Text("Поднимаю сервер… если долго — проверь сеть на ТВ", color = Color(0xFFFFB4B4), fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WinButton("Вставить из буфера") {
                    val t = cb.getText()?.text?.trim().orEmpty()
                    if (t.isNotEmpty()) url = t
                }
                Spacer(Modifier.width(10.dp))
                WinButton(if (qr) "Скрыть QR" else "С телефона по QR") { qr = !qr }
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

/** Окно: проверка каналов — только рисует состояние, прогон живёт в SettingsScreen. */
@Composable
private fun CheckWindow(
    model: AppModel, sel: Int,
    running: Boolean, started: Boolean,
    done: Int, total: Int, okN: Int, bad: List<ChannelCheck.Bad>,
) {
    val badScroll = rememberLazyListState()
    LaunchedEffect(bad.size) { if (bad.isNotEmpty()) badScroll.scrollToItem(bad.lastIndex) }
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(1040.dp)
                .heightIn(max = 680.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text("Проверка каналов", color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    !started -> "Каждый канал: запрос плейлиста и первого сегмента (4 потока, таймаут 5 с). " +
                        "Всего каналов: ${model.channels.size}. UA: ${model.streamUa()}"
                    running -> "Проверено $done из $total · работают $okN · не отвечают ${bad.size}"
                    else -> "Готово: проверено $total · работают $okN · не отвечают ${bad.size}"
                },
                color = C.Text2, fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(6.dp).clip(Ui.shape(3.dp)).background(C.Panel)) {
                val frac = if (total > 0) done.toFloat() / total else 0f
                Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).fillMaxHeight().background(C.Accent))
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    bad.isNotEmpty() -> LazyColumn(
                        Modifier.fillMaxSize(),
                        state = badScroll,   // список едет за найденными каналами (пультом LazyColumn не прокрутить)
                    ) {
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
                WinBtn(
                    text = when { running -> "Остановить"; started -> "Повторить"; else -> "Начать проверку" },
                    primary = true,
                    focused = sel == 0,
                )
                Spacer(Modifier.width(10.dp))
                WinBtn(text = "Закрыть", focused = sel == 1)
                Spacer(Modifier.width(14.dp))
                Text("← → — кнопка   OK — нажать   BACK — закрыть (проверка идёт, пока окно открыто)",
                    color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
            }
        }
    }
}

/** Фокус-реквест для окна: на ТВ первый кадр может не отдать фокус — пробуем, пока он не придёт. */
@Composable
internal fun grabFocus(fr: FocusRequester, hasFocus: Boolean, key: Any? = Unit) {
    LaunchedEffect(hasFocus, key) {
        if (hasFocus) return@LaunchedEffect
        repeat(20) {
            if (hasFocus) return@LaunchedEffect
            try { fr.requestFocus() } catch (_: Exception) {}
            delay(200)
        }
    }
}

/** Строка окна: рисуется по индексу (sel), фокуса Compose не требует. */
@Composable
internal fun WinRow(
    title: String,
    hint: String = "",
    trailing: String? = null,
    danger: Boolean = false,
    focused: Boolean,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(Ui.shape(10.dp))
            .background(if (focused) C.Panel else Color.Transparent)
            .then(
                when {
                    focused && danger -> Modifier.border(2.dp, Color(0xFFFF6B6B), Ui.shape(10.dp))
                    focused -> Modifier.border(2.dp, C.Accent, Ui.shape(10.dp))
                    else -> Modifier
                }
            )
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

/** Кнопка окна без клика (рисуется по индексу sel). */
@Composable
internal fun WinBtn(text: String, primary: Boolean = false, focused: Boolean) {
    Box(
        Modifier
            .clip(Ui.shape(10.dp))
            .background(if (primary) C.Accent else C.Panel)
            .then(
                if (focused) Modifier.border(2.dp, if (primary) Color.White else C.Accent, Ui.shape(10.dp))
                else Modifier
            )
            .padding(horizontal = 18.dp, vertical = 11.dp),
    ) {
        Text(text, color = if (primary) C.OnAccent else C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Кнопка с фокусом Compose (clickable) — для окна с полем ввода. */
@Composable
internal fun WinButton(
    text: String,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(Ui.shape(10.dp))
            .background(if (primary) C.Accent else C.Panel)
            // onFocusChanged должен идти ДО clickable: он смотрит на focus-target ниже по цепочке
            .onFocusChanged { focused = it.isFocused }
            .then(if (focused) Modifier.border(2.dp, if (primary) Color.White else C.Accent, Ui.shape(10.dp)) else Modifier)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 11.dp),
    ) {
        Text(text, color = if (primary) C.OnAccent else C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Окно синхронизации через телефон: QR на локальный сервер ТВ + статус. */
@Composable
private fun SyncWindow(tx: Boolean) {
    // Код доступа уже внутри PairServer.url (?k=…): он один для всех страниц сервера.
    val purl = PairServer.url
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(820.dp)
                .clip(Ui.shape(16.dp)).background(C.Panel2)
                .border(1.dp, C.Border, Ui.shape(16.dp))
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Text(
                if (tx) "Передать настройки на телефон" else "Принять настройки с телефона",
                color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (tx) "Шаг 1. Отсканируй QR телефоном → нажми «Получить настройки на телефон» → файл drtsTV-sync.json сохранится. Шаг 2. На втором ТВ открой «Принять настройки с телефона», отсканируй его QR и выбери этот файл."
                else "Отсканируй QR телефоном → выбери файл drtsTV-sync.json, скачанный на первом ТВ. Настройки, избранное, плейлист и EPG применятся, каналы загрузятся, приложение перезапустится.",
                color = C.Text2, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(14.dp))
            if (purl.isNotBlank()) {
                QrImage(purl, 230)
                Spacer(Modifier.height(10.dp))
                Text("Отсканируй QR камерой телефона", color = C.Text2, fontSize = 13.sp)
                if (PairServer.syncToken.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text("код доступа: " + PairServer.syncToken, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Text("Поднимаю локальный сервер…", color = C.Text2, fontSize = 14.sp)
            }
            if (PairServer.status.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(PairServer.status, color = C.Accent, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(12.dp))
            Text("OK / BACK — закрыть", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}




/** Текстовый блок справки: заголовок и несколько абзацев-пояснений. */
@Composable
private fun HelpBlock(modifier: Modifier, title: String, lines: List<String>, focused: Boolean) {
    Column(
        modifier
            .clip(Ui.shape(12.dp))
            .background(if (focused) C.Panel2 else C.Panel)
            .then(if (focused) Modifier.border(2.dp, C.Accent.copy(alpha = 0.40f), Ui.shape(12.dp)) else Modifier)
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Text(
            title,
            color = if (focused) C.Accent else C.Text,
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold
        )
        lines.forEach { l ->
            Spacer(Modifier.height(4.dp))
            Text(l, color = C.Text2, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

/** Маленькая иконка QR-кода для категории «Бэкап и синхронизация». */
@Composable
private fun QrMiniIcon(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 7f
        fun sq(x: Int, y: Int, n: Int) {
            drawRect(color, Offset(x * u, y * u), androidx.compose.ui.geometry.Size(n * u, n * u))
        }
        fun finder(x: Int, y: Int) {
            drawRect(color, Offset(x * u, y * u), androidx.compose.ui.geometry.Size(3 * u, 3 * u))
            drawRect(Color.Transparent, Offset((x + 1) * u, (y + 1) * u), androidx.compose.ui.geometry.Size(u, u), style = androidx.compose.ui.graphics.drawscope.Stroke())
            drawCircle(Color(0xFF15181C), 0.65f * u, Offset((x + 1.5f) * u, (y + 1.5f) * u))
        }
        // три «глазка» QR + пара точек данных
        drawRect(color, Offset(0f, 0f), androidx.compose.ui.geometry.Size(3 * u, 3 * u))
        drawCircle(Color(0xFF15181C), 0.75f * u, Offset(1.5f * u, 1.5f * u))
        sq(4, 0, 1); sq(5, 0, 1); sq(6, 0, 1)
        sq(4, 1, 1); sq(6, 1, 1)
        sq(4, 2, 1); sq(5, 2, 1); sq(6, 2, 1)
        sq(0, 4, 1); sq(1, 4, 1); sq(2, 4, 1)
        sq(0, 5, 1); sq(2, 5, 1)
        sq(0, 6, 1); sq(1, 6, 1); sq(2, 6, 1)
        sq(4, 4, 1); sq(5, 5, 1); sq(6, 4, 1); sq(4, 6, 1); sq(6, 6, 1)
    }
}


/** Иконки разделов настроек (Canvas, один цвет). */
@Composable
private fun SecIcon(idx: Int, color: Color, size: Dp) {
    if (idx == 5) { QrMiniIcon(color, size); return }
    if (idx == 6 || idx == 7) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(color, radius = this.size.minDimension / 2f - 1.5f, style = Stroke(width = 1.8f))
            }
            Text(if (idx == 7) "i" else "?", color = color, fontSize = (size.value * 0.62f).sp, fontWeight = FontWeight.Bold)
        }
        return
    }
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        when (idx) {
            0 -> { // список каналов
                for (i in 0..2) {
                    val y = h * (0.20f + 0.28f * i)
                    drawRect(color, Offset(w * 0.06f, y), Size(w * 0.13f, h * 0.12f))
                    drawRect(color, Offset(w * 0.28f, y + h * 0.025f), Size(w * 0.66f, h * 0.07f))
                }
            }
            1 -> { // палитра
                drawCircle(color, w * 0.40f, Offset(w / 2f, h / 2f), style = Stroke(width = w * 0.09f))
                drawCircle(color, w * 0.062f, Offset(w * 0.34f, h * 0.36f))
                drawCircle(color, w * 0.062f, Offset(w * 0.62f, h * 0.33f))
                drawCircle(color, w * 0.062f, Offset(w * 0.66f, h * 0.63f))
            }
            2 -> { // play
                val p = Path()
                p.moveTo(w * 0.27f, h * 0.17f)
                p.lineTo(w * 0.83f, h * 0.5f)
                p.lineTo(w * 0.27f, h * 0.83f)
                p.close()
                drawPath(p, color)
            }
            3 -> { // пульт
                drawRoundRect(color, Offset(w * 0.22f, h * 0.05f), Size(w * 0.56f, h * 0.90f), CornerRadius(w * 0.14f), style = Stroke(width = w * 0.08f))
                drawCircle(color, w * 0.15f, Offset(w * 0.5f, h * 0.40f))
                drawRect(color, Offset(w * 0.39f, h * 0.68f), Size(w * 0.22f, h * 0.075f))
            }
            4 -> { // глаз
                val p = Path()
                p.moveTo(w * 0.05f, h * 0.5f)
                p.quadraticBezierTo(w * 0.5f, h * 0.02f, w * 0.95f, h * 0.5f)
                p.quadraticBezierTo(w * 0.5f, h * 0.98f, w * 0.05f, h * 0.5f)
                drawPath(p, color, style = Stroke(width = w * 0.085f))
                drawCircle(color, w * 0.16f, Offset(w * 0.5f, h * 0.5f))
            }
        }
    }
}
