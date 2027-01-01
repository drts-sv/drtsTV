package com.drts.tv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.drts.tv.data.Channel
import com.drts.tv.data.Db
import com.drts.tv.data.Group
import com.drts.tv.data.GroupStats
import com.drts.tv.data.M3u
import com.drts.tv.data.Net
import com.drts.tv.data.Playlist
import com.drts.tv.data.Program
import com.drts.tv.data.Sync
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Прозрачность OSD: множитель фона плашек (1 — непрозрачный). */
val SEEK_SECS = listOf(5, 10, 20, 30)
/** Размер буфера воспроизведения, секунды. Больше буфер — устойчивее на «рваном» канале, но дольше старт. */
val BUF_SECS = listOf(8, 15, 30, 60)
/** Сила «стекла» плашек, dp: с ростом стекло прозрачнее и с матовым налётом. */
val GLASS_BLURS = listOf(0, 4, 8, 12, 16, 20)
val OSD_ALPHAS = listOf(1f, 0.9f, 0.8f, 0.7f, 0.6f, 0.5f, 0.35f)
/** Показываем ПРОЗРАЧНОСТЬ: 0 % — плашка плотная, больше — прозрачнее. */
fun osdPercent(v: Float): String = "${Math.round((1f - v) * 100)} %"

/** Формат кадра плеера: как вписывать видео в экран. */
/** Режим кадра: 0 вписать, 1 растянуть на весь экран, 2 обрезать по краям, 3/4 — принудительно 4:3. */
/** Рекомендуемый буфер (сек) по статистике канала: сбои за 14 дней на число сеансов. */
fun bufRecommendation(cnt: Int, fails14: Int): Int {
    if (cnt <= 0) return 0
    val rate = fails14.toFloat() / cnt
    return when {
        fails14 == 0 -> 8
        rate <= 0.10f -> 15
        rate <= 0.30f -> 30
        else -> 60
    }
}

/** Вид плашек и окон (одна настройка): скругление → прямоугольные → во всю ширину. */
val PANEL_MODES = listOf("Скруглённые", "Прямоугольные", "Во всю ширину")
val FRAME_MODES = listOf("Вписать", "Растянуть", "Обрезать", "4:3 (вписать)", "4:3 (растянуть)")

/** Действие, которое можно повесить на кнопку пульта (настройки → Управление). */
data class BindAction(val key: String, val label: String, val hint: String, val def: String)

/** Переназначаемые действия плеера. def — привязка по умолчанию: "ключ" или "ключ:long". */
val BIND_ACTIONS = listOf(
    BindAction("chlist", "Список каналов", "панель каналов и групп", "left"),
    BindAction("guide", "Гид передач", "сетка телепрограммы", "left:long"),
    BindAction("ok", "Инфо канала", "плашка канала · двойное нажатие — настройки", "ok"),
    BindAction("detail", "Описание передачи", "подробная карточка программы", "ok:long"),
    BindAction("historyUp", "История каналов ▲", "предыдущий канал из истории", "up"),
    BindAction("historyDown", "История каналов ▼", "следующий канал из истории", "down"),
    BindAction("favorites", "Избранное", "формируется на основе ваших просмотров (до 10 каналов)", "right:long"),
    BindAction("watchlist", "Посмотреть", "список фильмов на потом (помечаются в карточке описания)", "down:long"),
)

/** Варианты привязки: none + кнопки (обычное и долгое нажатие). */
val BIND_OPTIONS: List<Pair<String, String>> = listOf(
    "none" to "не назначено",
    "left" to "◄ Влево",
    "left:long" to "◄ Влево (долгое)",
    "right" to "► Вправо",
    "right:long" to "► Вправо (долгое)",
    "up" to "▲ Вверх",
    "up:long" to "▲ Вверх (долгое)",
    "down" to "▼ Вниз",
    "down:long" to "▼ Вниз (долгое)",
    "ok" to "OK",
    "ok:long" to "OK (долгое)",
)

/** Пометка в списке «Посмотреть»: название передачи и когда её добавили. */
data class WatchItem(val title: String, val added: Long)

/** Пресеты схемы пульта (справка и «Настройки → Управление»). */
data class RemotePreset(val key: String, val name: String, val digits: Boolean)
val REMOTE_PRESETS = listOf(
    RemotePreset("mi", "Mi TV / Mi Box", false),
    RemotePreset("mi_num", "Xiaomi с цифрами", true),
    RemotePreset("gtv", "Google TV (Chromecast)", false),
    RemotePreset("gtv_num", "Google TV с цифрами", true),
)

/** Варианты часов на экране воспроизведения. */
val CLOCK_MODES = listOf("выкл", "вкл", "на фоне", "без фона (белые в обводке)")

/** Варианты списков EPG (выбор в настройках). Проверенные источники — см. EPG.md в корне репозитория. */
data class EpgSrc(val key: String, val label: String, val desc: String, val url: String)
val EPG_SOURCES = listOf(
    EpgSrc("iptvx", "iptvx.one · EPG (как в TiviMate)", "4456 каналов, с описаниями, горизонт ~5 дней, ~23 МБ", "https://iptvx.one/EPG"),
    EpgSrc("gabbarit", "gabbarit · epg_lite", "4224 канала, без описаний, горизонт ~3 недели, ~20 МБ", "http://gabbarit.drm-play.com/epg_lite.xml.gz"),
    EpgSrc("gabbarit_full", "gabbarit · epg_1 (полный)", "4224 канала, с описаниями, горизонт ~3 недели, ~114 МБ", "http://gabbarit.drm-play.com/epg_1.xml.gz"),
    EpgSrc("lightiptv", "lightiptv", "1749 каналов, с описаниями, ~29 МБ", "http://epg.lightiptv.cc/epg.xml.gz"),
    EpgSrc("teleguide", "teleguide.info", "676 каналов, горизонт ~неделя, 4,4 МБ", "https://teleguide.info/download/new3/xmltv.xml.gz"),
    EpgSrc("programtv", "programtv.ru", "536 каналов, 0,9 МБ", "http://programtv.ru/xmltv.xml.gz"),
    EpgSrc("epg2", "epg.one · epg2.xml", "упрощённый · прямоугольные иконки, прозрачный фон", "http://epg.one/epg2.xml"),
    EpgSrc("epg2gz", "epg.one · epg2.xml.gz", "полный · прямоугольные пиконы, прозрачный фон", "http://epg.one/epg2.xml.gz"),
    EpgSrc("epggz", "epg.one · epg.xml.gz", "полный · квадратные пиконы, тёмный фон", "http://epg.one/epg.xml.gz"),
    EpgSrc("epgxml", "epg.one · epg.xml", "упрощённый · квадратные иконки, тёмный фон", "http://epg.one/epg.xml"),
    EpgSrc("pp", "epg.one · pp.xml.gz", "спецсборка для Perfect Player и ProgTV", "http://epg.one/pp.xml.gz"),
    EpgSrc("playlist", "из плейлиста (url-tvg)", "адрес телепрограммы берётся из плейлиста", ""),
    EpgSrc("custom", "свой источник", "URL введён вручную", ""),
)

/** Буфер по качеству канала (название): UHD/4K — 60 с, FHD/1080 — 30 с, HD/SD — 15 с. */
fun bufForQuality(name: String): Int {
    val n = name.uppercase()
    return when {
        "UHD" in n || "4K" in n || "2160" in n -> 60
        "FHD" in n || "1080" in n || "FULL HD" in n -> 30
        else -> 15
    }
}

/** Состояние приложения: плейлисты, группы, каналы, синхронизация. */
private const val HIST_MAX = 5

/** Источники: HLS-плейлист для .m3u8, прогрессивный поток для остального. */
private class StreamSourceFactory(
    private val hls: HlsMediaSource.Factory,
    private val progressive: ProgressiveMediaSource.Factory,
) : MediaSource.Factory {
    override fun setDrmSessionManagerProvider(p: DrmSessionManagerProvider): MediaSource.Factory = this
    override fun setLoadErrorHandlingPolicy(p: LoadErrorHandlingPolicy): MediaSource.Factory = this
    override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER)
    override fun createMediaSource(item: MediaItem): MediaSource =
        if (item.localConfiguration?.uri?.toString()?.contains(".m3u8", ignoreCase = true) == true)
            hls.createMediaSource(item)
        else progressive.createMediaSource(item)
}

class AppModel(private val app: Context, private val scope: CoroutineScope) {
    val db = Db.get(app)
    private val prefs = app.getSharedPreferences("tv", Context.MODE_PRIVATE)

    /** Чтение long из prefs без падения на ClassCastException: после восстановления
     *  бэкапа число могло лечь как Int (JSON не различает int/long). */
    private fun pLong(k: String, d: Long): Long = when (val v = prefs.all[k]) {
        is Long -> v
        is Int -> v.toLong()
        is Float -> v.toLong()
        is String -> v.toLongOrNull() ?: d
        else -> d
    }

    /** Чтение float из prefs тем же безопасным способом. */
    private fun pFloat(k: String, d: Float): Float = when (val v = prefs.all[k]) {
        is Float -> v
        is Int -> v.toFloat()
        is Long -> v.toFloat()
        is String -> v.toFloatOrNull() ?: d
        else -> d
    }

    var playlists by mutableStateOf<List<Playlist>>(emptyList()); private set
    var active by mutableStateOf<Playlist?>(null); private set
    var groups by mutableStateOf<List<Group>>(emptyList()); private set
    var groupId by mutableStateOf<Long?>(null); private set   // null — все каналы, -1L — избранное
    var channels by mutableStateOf<List<Channel>>(emptyList()); private set
    var booted by mutableStateOf(false); private set
    var syncStage by mutableStateOf<String?>(null)
    var syncError by mutableStateOf<String?>(null)

    // ---------- настройки ----------
    /** Период автообновления телепрограммы, часы (0 — только вручную). */
    var epgPeriodHours by mutableStateOf(prefs.getInt("epg_period_h", 3)); private set
    /** Часы на экране воспроизведения: 0 — выкл, 1 — вкл, 2 — на фоне, 3 — без фона (белые в обводке). */
    var clockMode by mutableStateOf(
        if (prefs.contains("clock_mode")) prefs.getInt("clock_mode", 1)
        else if (prefs.getBoolean("player_clock", true)) 1 else 0
    ); private set
    fun applyClockMode(m: Int) {
        clockMode = ((m % CLOCK_MODES.size) + CLOCK_MODES.size) % CLOCK_MODES.size
        prefs.edit().putInt("clock_mode", clockMode).apply()
    }
    fun cycleClock(dir: Int) = applyClockMode(clockMode + dir)
    var epgUpdating by mutableStateOf(false); private set
    var epgStage by mutableStateOf<String?>(null)
    /** Процент загрузки телепрограммы (0 — только начали, мерцает; 100 — готово). */
    var epgPercent by mutableIntStateOf(0)
    /** Идёт воспроизведение из архива — значок «АРХИВ» в правом нижнем углу. */
    var archiveActive by mutableStateOf(false)
    /** Открыта плашка канала / карточка инфо / список / перемотка — значок обновления EPG временно прячем. */
    var epgBadgeHidden by mutableStateOf(false)
    var epgVersion by mutableStateOf(0); private set

    fun setEpgPeriod(h: Int) { epgPeriodHours = h; prefs.edit().putInt("epg_period_h", h).apply() }

    /** Выбранный список EPG (см. EPG_SOURCES). */
    var epgSource by mutableStateOf(prefs.getString("epg_source", "iptvx") ?: "iptvx"); private set
    /** Свой адрес XMLTV (для epgSource == "custom"). */
    var epgCustom by mutableStateOf(prefs.getString("epg_custom", "") ?: ""); private set
    /** Когда телепрограмма обновлялась в последний раз (0 — ни разу). */
    var epgUpdatedAt by mutableStateOf(pLong("epg_updated_at", 0L)); private set

    fun chooseEpgSource(key: String) {
        epgSource = key
        prefs.edit().putString("epg_source", key).putString("epg_applied", key).apply()
        refreshEpg()
    }
    fun applyEpgCustom(url: String) {
        epgCustom = url.trim()
        epgSource = "custom"
        prefs.edit().putString("epg_custom", epgCustom).putString("epg_source", "custom").putString("epg_applied", "custom").apply()
        refreshEpg()
    }
    fun epgUrlFor(pl: Playlist): String {
        if (epgSource == "custom") return epgCustom
        if (epgSource == "playlist") return pl.epgPlaylistUrl.ifBlank { pl.epgUrl }
        val src = EPG_SOURCES.firstOrNull { it.key == epgSource }
        // автоподставленный адрес лежит в epgPlaylistUrl (в epgUrl его больше не закрепляем)
        return if (src == null || src.url.isEmpty()) pl.epgUrl.ifBlank { pl.epgPlaylistUrl } else src.url
    }
    /** Фактический адрес телепрограммы для текущего источника (показываем в настройках). */
    fun epgUrlShown(): String {
        val pl = active ?: return ""
        return epgUrlFor(pl)
    }
    /** Свой адрес EPG из плейлиста (url-tvg); если ещё не перечитан — берём рабочий адрес. */
    fun epgPlaylistUrlShown(): String {
        val pl = active ?: return ""
        return pl.epgPlaylistUrl.ifBlank { pl.epgUrl }
    }
    /** Заголовок выбранного источника для настроек. */
    fun epgSourceTitle(): String {
        if (epgSource == "custom") return epgCustom.ifBlank { "свой источник" }
        return EPG_SOURCES.firstOrNull { it.key == epgSource }?.label ?: epgSource
    }

    /** Прозрачность фона плашек OSD (1 — как сейчас, меньше — прозрачнее). */
    var osdAlpha by mutableFloatStateOf(pFloat("osd_alpha", 1f)); private set
    fun applyOsdAlpha(v: Float) {
        osdAlpha = v.coerceIn(0.3f, 1f)
        prefs.edit().putFloat("osd_alpha", osdAlpha).apply()
    }
    fun cycleOsd(dir: Int) {
        val i = OSD_ALPHAS.indexOfFirst { kotlin.math.abs(it - osdAlpha) < 0.02f }.let { if (it < 0) 0 else it }
        applyOsdAlpha(OSD_ALPHAS[((i + dir) % OSD_ALPHAS.size + OSD_ALPHAS.size) % OSD_ALPHAS.size])
    }

    /** Шаг перемотки в архиве, секунды (SEEK_SECS). */
    var seekSec by mutableIntStateOf(prefs.getInt("seek_sec", 10).let { v -> if (v in SEEK_SECS) v else 10 })
        private set
    /** Буфер воспроизведения, секунды (BUF_SECS). */
    var bufSec by mutableIntStateOf(prefs.getInt("buf_sec", 15).let { v -> if (v in BUF_SECS) v else 15 })
    /** Размытие/матовость стекла плашек, dp (GLASS_BLURS). */
    /** Вид плашек и окон: 0 — скруглённые, 1 — прямоугольные, 2 — прямоугольные во всю ширину. */
    var panelMode by mutableIntStateOf(prefs.getInt("panel_mode", -1))
        private set
    fun cyclePanels(dir: Int) {
        panelMode = (((if (panelMode < 0) loadPanelMode() else panelMode) + dir) % PANEL_MODES.size + PANEL_MODES.size) % PANEL_MODES.size
        prefs.edit().putInt("panel_mode", panelMode).apply()
        applyPanels()
    }
    private fun loadPanelMode(): Int {
        val pm = prefs.getInt("panel_mode", -1)
        if (pm >= 0) return pm.coerceIn(0, PANEL_MODES.size - 1)
        // миграция со старых ключей square_panels / osd_wide
        return if (!prefs.getBoolean("square_panels", false)) 0 else if (prefs.getBoolean("osd_wide", false)) 2 else 1
    }
    fun applyPanels() {
        val m = if (panelMode < 0) loadPanelMode() else panelMode
        panelMode = m
        Ui.square = m >= 1
        Ui.wide = m >= 2
    }
    var glassBlur by mutableIntStateOf(prefs.getInt("glass_blur", 0).let { v -> if (v in GLASS_BLURS) v else 0 })
        private set

    fun cycleGlass(dir: Int) {
        val i = GLASS_BLURS.indexOf(glassBlur).let { if (it < 0) 0 else it }
        glassBlur = GLASS_BLURS[((i + dir) % GLASS_BLURS.size + GLASS_BLURS.size) % GLASS_BLURS.size]
        prefs.edit().putInt("glass_blur", glassBlur).apply()
    }

    /** Поколение плеера: растёт при смене буфера — плеер пересоздаётся, поток перезагружается. */
    var playerGen by mutableIntStateOf(0)
        private set

    /** Адаптивный буфер: подбирать по качеству канала и сбоям (настройки → Плеер). */
    var adaptiveBuf by mutableStateOf(prefs.getBoolean("buf_adaptive", true)); private set
    /** Буфер, с которым создан текущий плеер (секунды): в адаптивном режиме — свой у канала. */
    var bufEff by mutableIntStateOf(prefs.getInt("buf_sec", 15).let { v -> if (v in BUF_SECS) v else 15 }); private set
    /** Имя последнего открытого канала (для пересчёта буфера при смене настройки). */
    private var bufChanName = ""

    fun toggleAdaptiveBuf() {
        adaptiveBuf = !adaptiveBuf
        prefs.edit().putBoolean("buf_adaptive", adaptiveBuf).apply()
        if (bufChanName.isNotEmpty()) prepareBufFor(bufChanName)
    }

    /**
     * Подготовить буфер под канал перед загрузкой. true — буфер изменился и плеер пересоздан:
     * вызывающий должен прекратить загрузку, новый плеер перечитает канал сам.
     */
    fun prepareBufFor(name: String): Boolean {
        bufChanName = name
        val want = if (adaptiveBuf) bufForQuality(name) else bufSec
        if (want == bufEff) return false
        bufEff = want
        releasePlayer()
        playerGen++
        return true
    }

    /** Сбой потока → адаптивная подстройка буфера: отстал от эфира — меньше, сетевые — больше. */
    fun adaptBufOnError(name: String, codeName: String): Boolean {
        if (!adaptiveBuf) return false
        bufChanName = name
        val cur = bufEff
        val next = when {
            codeName.contains("BEHIND_LIVE_WINDOW") -> BUF_SECS.lastOrNull { it < cur } ?: cur
            codeName.startsWith("ERROR_CODE_IO") || codeName.contains("TIMEOUT") -> BUF_SECS.firstOrNull { it > cur } ?: cur
            else -> cur
        }
        if (next == cur) return false
        bufEff = next
        releasePlayer()
        playerGen++
        return true
    }

    fun cycleBuf(dir: Int) {
        val i = BUF_SECS.indexOf(bufSec).let { if (it < 0) 0 else it }
        val next = BUF_SECS[((i + dir) % BUF_SECS.size + BUF_SECS.size) % BUF_SECS.size]
        if (next == bufSec) return
        bufSec = next
        // ручной выбор буфера выключает адаптивный подбор
        adaptiveBuf = false
        bufEff = next
        prefs.edit().putInt("buf_sec", bufSec).putBoolean("buf_adaptive", false).apply()
        // новые параметры буфера применяются только к новому плееру — пересоздаём и перечитываем поток
        releasePlayer()
        playerGen++
    }

    fun cycleSeek(dir: Int) {
        val i = SEEK_SECS.indexOf(seekSec).let { if (it < 0) 1 else it }
        seekSec = SEEK_SECS[((i + dir) % SEEK_SECS.size + SEEK_SECS.size) % SEEK_SECS.size]
        prefs.edit().putInt("seek_sec", seekSec).apply()
    }

    /** Акцентный цвет интерфейса (см. ACCENTS). */
    var accentIdx by mutableIntStateOf(prefs.getInt("accent_idx", 0).coerceIn(0, ACCENTS.size - 1)); private set
    fun applyAccent(i: Int) {
        accentIdx = ((i % ACCENTS.size) + ACCENTS.size) % ACCENTS.size
        com.drts.tv.C.setAccent(ACCENTS[accentIdx].color)
        com.drts.tv.C.setTheme(THEMES[themeIdx])
        prefs.edit().putInt("accent_idx", accentIdx).apply()
    }
    fun cycleAccent(dir: Int) = applyAccent(accentIdx + dir)

    /** Тема оформления (см. THEMES). */
    var themeIdx by mutableIntStateOf(prefs.getInt("theme_idx", 0).coerceIn(0, THEMES.size - 1)); private set
    fun applyTheme(i: Int) {
        themeIdx = ((i % THEMES.size) + THEMES.size) % THEMES.size
        com.drts.tv.C.setTheme(THEMES[themeIdx])
        prefs.edit().putInt("theme_idx", themeIdx).apply()
        android.util.Log.i("drtsTV", "theme: ${THEMES[themeIdx].key}")
    }
    fun cycleTheme(dir: Int) = applyTheme(themeIdx + dir)

    /** Формат кадра плеера (см. FRAME_MODES). */
    var frameMode by mutableIntStateOf(prefs.getInt("frame_mode", 0).coerceIn(0, FRAME_MODES.size - 1)); private set
    /** Список «Посмотреть»: названия передач с датой добавления (помечаются в карточке описания). */
    var watchLater by mutableStateOf(readWatchLater()); private set
    private fun readWatchLater(): List<WatchItem> =
        prefs.getString("watch_later", "").orEmpty().split("\n").mapNotNull { ln ->
            val s0 = ln.trim()
            if (s0.isEmpty()) null
            else {
                val i = s0.indexOf('\t')
                if (i > 0) {
                    val ts = s0.substring(0, i).toLongOrNull() ?: 0L
                    val t = s0.substring(i + 1).trim()
                    if (t.isEmpty()) null else WatchItem(t, ts)
                } else WatchItem(s0, 0L)   // старый формат без даты
            }
        }.distinctBy { it.title.lowercase() }
    private fun saveWatch() {
        prefs.edit().putString("watch_later", watchLater.joinToString("\n") { "${it.added}\t${it.title}" }).apply()
    }
    fun isWatchLater(title: String): Boolean = watchLater.any { it.title.equals(title.trim(), ignoreCase = true) }
    fun toggleWatchLater(title: String) {
        val t = title.trim().replace('\t', ' ').replace('\n', ' ')
        if (t.isEmpty()) return
        watchLater = if (isWatchLater(t)) watchLater.filterNot { it.title.equals(t, ignoreCase = true) }
        else watchLater + WatchItem(t, System.currentTimeMillis())
        saveWatch()
    }
    fun removeWatchLater(title: String) {
        watchLater = watchLater.filterNot { it.title == title }
        saveWatch()
    }

    /** Схема пульта: 0 — Mi TV, 1 — Xiaomi с цифрами, 2 — Google TV, 3 — Google TV с цифрами. */
    var remotePreset by mutableIntStateOf(prefs.getInt("remote_preset", 0).coerceIn(0, REMOTE_PRESETS.size - 1)); private set
    fun cycleRemote(dir: Int) {
        remotePreset = ((remotePreset + dir) % REMOTE_PRESETS.size + REMOTE_PRESETS.size) % REMOTE_PRESETS.size
        prefs.edit().putInt("remote_preset", remotePreset).apply()
    }

    fun cycleFrame(dir: Int) {
        frameMode = ((frameMode + dir) % FRAME_MODES.size + FRAME_MODES.size) % FRAME_MODES.size
        prefs.edit().putInt("frame_mode", frameMode).apply()
    }

    // ---------- управление кнопками пульта ----------
    var binds by mutableStateOf(loadBinds()); private set
    private fun loadBinds(): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        // разовая миграция старых привязок: избранное переехало на долгое ►, список каналов — на ►
        if (!prefs.getBoolean("binds_v3", false)) {
            val e = prefs.edit().putBoolean("binds_v3", true)
            if (prefs.getString("bind_favorites", null) == "right") e.putString("bind_favorites", "right:long")
            if (prefs.getString("bind_chlist", null) == "left") e.putString("bind_chlist", "right")
            e.apply()
        }
        // миграция v4: по умолчанию список каналов — ◄ (было ►), избранное — долгое ►
        if (!prefs.getBoolean("binds_v4", false)) {
            val e = prefs.edit().putBoolean("binds_v4", true)
            if (prefs.getString("bind_chlist", null) == "right") e.putString("bind_chlist", "left")
            if (prefs.getString("bind_favorites", null) == null) e.putString("bind_favorites", "right:long")
            e.apply()
        }
        BIND_ACTIONS.forEach { a ->
            val v = prefs.getString("bind_${a.key}", a.def) ?: a.def
            // кнопок MENU / GUIDE / INFO на пульте нет — старые привязки к ним сбрасываем
            m[a.key] = if (BIND_OPTIONS.any { it.first == v }) v else a.def
        }
        prefs.edit().remove("bind_search").apply()   // удалённая опция поиска фильма
        return m
    }
    private fun saveBinds(m: Map<String, String>) {
        binds = m
        val e = prefs.edit()
        m.forEach { (k, v) -> e.putString("bind_$k", v) }
        e.apply()
    }
    /** Действие, назначенное на кнопку key (короткое/долгое нажатие); null — не назначено. */
    fun bindFor(key: String, long: Boolean): String? {
        val want = if (long) "$key:long" else key
        return binds.entries.firstOrNull { it.value == want }?.key
    }
    fun bindLabel(action: String): String =
        BIND_OPTIONS.firstOrNull { it.first == (binds[action] ?: "none") }?.second ?: "не назначено"
    /** Сменить привязку действия: перебор свободных вариантов в направлении dir. */
    fun cycleBind(action: String, dir: Int) {
        val cur = binds[action] ?: "none"
        var i = BIND_OPTIONS.indexOfFirst { it.first == cur }.let { if (it < 0) 0 else it }
        for (step in 1..BIND_OPTIONS.size) {
            i = ((i + dir) % BIND_OPTIONS.size + BIND_OPTIONS.size) % BIND_OPTIONS.size
            val v = BIND_OPTIONS[i].first
            if (v == "none" || binds.none { (k, c) -> k != action && c == v }) {
                val m = binds.toMutableMap()
                m[action] = v
                saveBinds(m)
                return
            }
        }
    }

    // Плеер живёт всё время работы приложения: при выходе в гид звук текущего канала продолжает играть.
    private var exo: ExoPlayer? = null
    private var httpFactory: DefaultHttpDataSource.Factory? = null

    // Провайдер (ilook) раздаёт сегменты через несколько edge-хостов и выбирает хост по User-Agent:
    // с одним UA можно попасть на недоступный узел. Поэтому UA потока переключаемый.
    private val STREAM_UAS = listOf(
        "drtsTV/1.0",
        "ExoPlayerLib/1.5.1",
        "Mozilla/5.0 (Linux; Android 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
        "okhttp/4.12.0",
    )
    var streamUaIdx by mutableStateOf(prefs.getInt("stream_ua_idx", 0)); private set
    fun streamUa(): String = STREAM_UAS[streamUaIdx.coerceIn(0, STREAM_UAS.size - 1)]
    /** Следующий UA потока (сохраняется): другой UA — другой edge-хост у провайдера. */
    fun cycleStreamUa(): String {
        streamUaIdx = (streamUaIdx + 1) % STREAM_UAS.size
        prefs.edit().putInt("stream_ua_idx", streamUaIdx).apply()
        httpFactory?.setUserAgent(streamUa())
        return streamUa()
    }

    fun ensurePlayer(): ExoPlayer {
        exo?.let { return it }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(streamUa())
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(4000)
            .setReadTimeoutMs(12000)
        // буфер из настроек: min = сам буфер, max = втрое больше; старт — 1.5 с, повтор после паузы — 3 с
        val b = bufEff * 1000
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(b, b * 3, 1500, 3000)
            .build()
        httpFactory = http
        // быстрый отказ при недоступном хосте (по умолчанию 3 попытки подряд по таймауту):
        // переподключение делает авто-повтор в плеере, меняя User-Agent
        val policy = DefaultLoadErrorHandlingPolicy(1)
        val sources = StreamSourceFactory(
            HlsMediaSource.Factory(http).setLoadErrorHandlingPolicy(policy),
            ProgressiveMediaSource.Factory(http).setLoadErrorHandlingPolicy(policy),
        )
        val p = ExoPlayer.Builder(app)
            .setMediaSourceFactory(sources)
            .setLoadControl(loadControl)
            .build()
        exo = p
        return p
    }

    /** Полностью останавливает и освобождает плеер (выход из приложения). */
    fun releasePlayer() {
        try { exo?.stop(); exo?.release() } catch (_: Exception) {}
        exo = null
    }

    // Приложение ушло в фон (Home) — ставим на паузу, при возврате продолжаем.
    private var pausedInBackground = false
    fun pauseForBackground() {
        exo?.let { if (it.isPlaying) { pausedInBackground = true; it.pause() } }
    }
    fun resumeFromBackground() {
        if (pausedInBackground) { pausedInBackground = false; exo?.play() }
    }

    /** Автозапуск последнего просмотренного канала при старте приложения. */
    var autoStartLast by mutableStateOf(prefs.getBoolean("autostart", true)); private set
    var lastChannelId by mutableStateOf(pLong("last_channel", 0L)); private set
    val lastChannelName: String get() = prefs.getString("last_channel_name", "") ?: ""
    fun toggleAutoStart() { autoStartLast = !autoStartLast; prefs.edit().putBoolean("autostart", autoStartLast).apply() }
    var lastChannel by mutableStateOf<Channel?>(null); private set
    fun setLastChannel(id: Long, name: String = "") {
        if (id != lastChannelId) { lastChannelId = id; prefs.edit().putLong("last_channel", id).apply() }
        if (name.isNotEmpty() && prefs.getString("last_channel_name", "") != name) {
            prefs.edit().putString("last_channel_name", name).apply()
        }
    }

    // ---------- история просмотров (переключение каналов ↑↓ в плеере) ----------
    // Свежие каналы — в начале списка; храним имена, т.к. id меняются после обновления плейлиста.
    // 5 слотов, перезапись по FIFO; повторно открытый канал удаляется со старого места.
    private var histNames by mutableStateOf<List<String>>(emptyList())
    private val histPosA = java.util.concurrent.atomic.AtomicInteger(-1)

    init {
        com.drts.tv.C.setAccent(ACCENTS[accentIdx].color)
        applyPanels()
        com.drts.tv.C.setTheme(THEMES[themeIdx])
        val s = prefs.getString("history", "") ?: ""
        if (s.isNotBlank()) histNames = s.split("\n").filter { it.isNotBlank() }.distinct().take(HIST_MAX)
    }

    /** Запомнить канал как только что просмотренный. */
    /** Накопленное время просмотра канала (для сортировки «Избранного» и доли в %). */
    fun addWatchMs(name: String, ms: Long) {
        if (ms <= 0) return
        scope.launch(Dispatchers.IO) { db.addViewMs(name, ms) }
    }

    /** Доля времени просмотра по каналам, % (для кружка справа в «Избранном»). */
    suspend fun favoritesShare(): Map<String, Int> = withContext(Dispatchers.IO) { db.viewShare() }

    fun noteChannel(ch: Channel) {
        scope.launch(Dispatchers.IO) { db.bumpView(ch.name) }
        val hp = histPosA.get()
        if (hp in histNames.indices && histNames[hp] == ch.name) return
        val names = ArrayList<String>(HIST_MAX)
        names += ch.name
        for (i in histNames.indices) {
            if (histNames[i] != ch.name && names.size < HIST_MAX) names += histNames[i]
        }
        histNames = names
        histPosA.set(0)
        prefs.edit().putString("history", names.joinToString("\n")).apply()
    }

    /** История каналов от нового к старому (только существующие в текущем плейлисте). */
    suspend fun historyList(): List<Channel> {
        val out = ArrayList<Channel>()
        for (name in histNames) {
            val ch = channels.firstOrNull { it.name == name }
                ?: active?.let { pl -> withContext(Dispatchers.IO) { db.channelByName(pl.id, name) } }
            if (ch != null) out += ch
        }
        return out
    }

    /** «Избранное»: чаще всего просматриваемые каналы плейлиста (максимум 10, первый — самый частый). */
    suspend fun favoritesList(limit: Int = Db.FAV_MAX): List<Channel> {
        val pl = active ?: return emptyList()
        return withContext(Dispatchers.IO) { db.channels(pl.id, null, favoritesOnly = true).take(limit) }
    }

    /** Шаг по истории: delta = +1 — более ранний канал (вверх), -1 — более свежий (вниз). */
    private val histLock = kotlinx.coroutines.sync.Mutex()

    suspend fun historyStep(delta: Int): Channel? = histLock.withLock {
        var i = histPosA.get() + delta
        while (i in histNames.indices) {
            val name = histNames[i]
            val ch = channels.firstOrNull { it.name == name }
                ?: active?.let { pl -> withContext(Dispatchers.IO) { db.channelByName(pl.id, name) } }
            if (ch != null) { histPosA.set(i); return@withLock ch }
            i += delta
        }
        null
    }

    fun boot() {
        Net.bindVpn(app)
        scope.launch {
            var pls = withContext(Dispatchers.IO) { db.playlists() }
            // Локальный файл плейлиста в папке приложения подхватываем автоматически:
            // /sdcard/Android/data/com.drts.tv/files/playlist.m3u8
            val localFile = java.io.File(app.getExternalFilesDir(null), "playlist.m3u8")
            if (localFile.exists() && localFile.length() > 0) {
                val localUrl = "file://" + localFile.absolutePath
                if (pls.none { it.url == localUrl }) {
                    val pl = Playlist(kind = "M3U", name = "playlist.m3u8", url = localUrl, updatedAt = 0L)
                    val id = withContext(Dispatchers.IO) { db.addPlaylist(pl) }
                    pls = withContext(Dispatchers.IO) { db.playlists() }
                    // синхронизация пойдёт общим путём ниже (updatedAt == 0): второй вызов не нужен
                    prefs.edit().putLong("last_playlist", id).apply()
                }
            }
            playlists = pls
            val lastId = pLong("last_playlist", -1L)
            val pl = pls.firstOrNull { it.id == lastId } ?: pls.firstOrNull()
            if (pl != null) {
                if (pl.updatedAt == 0L) sync(pl) else {
                    loadPlaylist(pl)
                    lastChannel = withContext(Dispatchers.IO) {
                        // после обновления плейлиста id каналов меняются — ищем ещё и по имени
                        val lcId = pLong("last_channel", 0L)
                        val lcName = prefs.getString("last_channel_name", "") ?: ""
                        db.channelByName(pl.id, lcName)
                            ?: db.channelById(lcId)?.takeIf { it.playlistId == pl.id }
                    }
                    // разово склеиваем дубли-обрывки телепрограммы в уже загруженной базе
                    if (!prefs.getBoolean("epg_merged1", false)) {
                        val n = withContext(Dispatchers.IO) { runCatching { db.mergeAdjacentPrograms() }.getOrDefault(0) }
                        prefs.edit().putBoolean("epg_merged1", true).apply()
                        android.util.Log.i("drtsTV", "epg merge: склеено записей=$n")
                    }
                    // автообновление телепрограммы по периоду из настроек (0 — вручную)
                    val per = epgPeriodHours
                    val applied = prefs.getString("epg_applied", "")
                    val age = System.currentTimeMillis() - pLong("epg_updated_at", 0L)
                    // после неудачной попытки не дёргаем EPG чаще, чем раз в 20 минут
                    val failAge = System.currentTimeMillis() - pLong("epg_fail_at", 0L)
                    if (((per > 0 && age > per * 3600_000L) || applied != epgSource) && failAge > 20 * 60_000L) {
                        prefs.edit().putString("epg_applied", epgSource).apply()
                        refreshEpg(auto = true)
                    }
                }
            }
            booted = true
            // разово проставляем флаги архива из tvg-rec (иначе все каналы «без архива»)
            if (pl != null && pl.kind == "M3U" && !prefs.getBoolean("catchup_v2", false)) {
                val migPl = pl
                scope.launch(Dispatchers.IO) {
                    try {
                        val text = Net.getText(migPl.url, 60000)
                        val parsed = M3u.parse(text)
                        db.updateCatchup(migPl.id, parsed.channels)
                        prefs.edit().putBoolean("catchup_v2", true).apply()
                        val fresh = db.channels(migPl.id)
                        // канал ищем на IO (по имени, иначе по id) — в главном потоке к БД не ходим
                        val lc = db.channelById(lastChannelId)?.takeIf { it.playlistId == migPl.id }
                        withContext(Dispatchers.Main) {
                            if (active?.id == migPl.id) {
                                channels = fresh
                                if (lc != null) lastChannel = lc
                            }
                        }
                    } catch (e: java.io.IOException) {
                        // сеть недоступна — попробуем в следующий запуск, флаг не ставим
                    } catch (_: Throwable) {
                        // разбор/ошибка БД: флаг ставим, иначе попытка на каждом запуске
                        prefs.edit().putBoolean("catchup_v2", true).apply()
                    }
                }
            }
        }
    }

    /** Поколение запроса списка: устаревший результат не должен перетереть свежий. */
    private var listGen = 0

    fun loadPlaylist(pl: Playlist) {
        active = pl
        prefs.edit().putLong("last_playlist", pl.id).apply()
        groupId = null
        val my = ++listGen
        scope.launch {
            val (g, ch, st) = withContext(Dispatchers.IO) {
                Triple(db.groups(pl.id), db.channels(pl.id), db.groupStats(pl.id))
            }
            if (my != listGen) return@launch
            groups = g
            channels = ch
            groupStats = st
        }
    }

    /** Перечитать группы/каналы активного плейлиста после правок в редакторе. */
    fun refreshChannels() {
        val pl = active ?: return
        val gid = groupId
        val my = ++listGen
        scope.launch {
            val (g, ch, st) = withContext(Dispatchers.IO) {
                Triple(
                    db.groups(pl.id),
                    if (gid == -1L) db.channels(pl.id, null, favoritesOnly = true) else db.channels(pl.id, gid),
                    db.groupStats(pl.id)
                )
            }
            if (my != listGen) return@launch
            groups = g
            channels = ch
            groupStats = st
            if (gid != null && gid != -1L && g.none { it.id == gid } && pl.id == active?.id) {
                groupId = null
                val all = withContext(Dispatchers.IO) { db.channels(pl.id) }
                if (pl.id == active?.id) channels = all
            }
        }
    }

    /** Счётчики каналов плейлиста (для меню групп). */
    var groupStats by mutableStateOf(GroupStats(0, 0, emptyMap())); private set

    /** Каналы выбранной группы без смены текущей группы (для меню каналов). */
    suspend fun groupChannels(id: Long?): List<Channel> {
        val pl = active ?: return emptyList()
        return withContext(Dispatchers.IO) {
            if (id == -1L) db.channels(pl.id, null, favoritesOnly = true) else db.channels(pl.id, id)
        }
    }

    /** Текущие передачи для списка каналов. */
    suspend fun currentPrograms(ids: List<Long>, now: Long): Map<Long, Program> =
        withContext(Dispatchers.IO) { db.currentPrograms(ids, now) }

    fun setGroup(id: Long?) {
        scope.launch { setGroupChannels(id) }
    }

    /** Сменить группу и вернуть её каналы (когда нужно дождаться нового списка). */
    suspend fun setGroupChannels(id: Long?): List<Channel> {
        groupId = id
        val pl = active ?: return emptyList()
        val my = ++listGen
        val ch = withContext(Dispatchers.IO) {
            if (id == -1L) db.channels(pl.id, null, favoritesOnly = true) else db.channels(pl.id, id)
        }
        if (my == listGen) channels = ch
        return ch
    }

    /** Бэкап настроек: все настройки (prefs), плейлисты с EPG, кнопки и статистика → backupДДММГГ.json.
     *  Файл пишется в приватную папку приложения (filesDir/backups): в нём логины и пароли Xtream,
     *  а общий каталог Android/data на Android 9 читают другие приложения. Виден в «Восстановить из бэкапа». */
    suspend fun exportBackup(): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = java.io.File(app.filesDir, "backups").apply { mkdirs() }
            val fmt = java.text.SimpleDateFormat("ddMMyy", java.util.Locale.US)
            val f = java.io.File(dir, "backup" + fmt.format(java.util.Date()) + ".json")
            val root = org.json.JSONObject()
            root.put("app", "drtsTV")
            root.put("version", BuildConfig.VERSION_NAME)
            root.put("created", System.currentTimeMillis())
            val pjson = org.json.JSONObject()
            // типы сохраняем как есть: строка "60" осталась бы строкой и не прочиталась как int
            prefs.all.forEach { (k, v) ->
                when (v) {
                    is Boolean -> pjson.put(k, v)
                    is Int -> pjson.put(k, v)
                    is Long -> pjson.put(k, v)
                    is Float -> pjson.put(k, v)
                    else -> pjson.put(k, v.toString())
                }
            }
            // типы отдельно: JSON не различает int / long / float
            val tjson = org.json.JSONObject()
            prefs.all.forEach { (k, v) ->
                tjson.put(k, when (v) {
                    is Boolean -> "B"
                    is Int -> "I"
                    is Long -> "L"
                    is Float -> "F"
                    else -> "S"
                })
            }
            root.put("preftypes", tjson)
            root.put("prefs", pjson)
            root.put("playlists", db.playlistsJson())
            val views = org.json.JSONArray()
            db.statsRows().forEach { r ->
                views.put(
                    org.json.JSONObject().put("name", r.name).put("cnt", r.cnt)
                        .put("ms", r.ms).put("last_at", r.lastAt).put("fails", r.fails)
                )
            }
            root.put("views", views)
            // Через временный файл: обрыв записи не оставит битый бэкап поверх старого.
            val tmp = java.io.File(dir, f.name + ".tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() } }
            android.util.Log.i("drtsTV", "backup -> ${f.absolutePath} (${f.length()} Б)")
            f.absolutePath
        }.onFailure { android.util.Log.w("drtsTV", "backup error: $it") }.getOrNull()
    }

    /** Восстановление из файла бэкапа: настройки (prefs), список плейлистов, статистика просмотров. */
    suspend fun importBackup(path: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val txt = java.io.File(path).readText(Charsets.UTF_8)
            val root = org.json.JSONObject(txt)
            if (root.optString("app") != "drtsTV") error("это не файл бэкапа drtsTV")
            val nPrefs = applyPrefsJson(root)
            // 2) плейлисты
            val pls = root.optJSONArray("playlists")
            if (pls != null) db.restorePlaylists(pls)
            // 3) статистика просмотров
            val vws = root.optJSONArray("views")
            if (vws != null) db.restoreViews(vws)
            android.util.Log.i("drtsTV", "backup restored: prefs=$nPrefs playlists=${pls?.length() ?: 0} views=${vws?.length() ?: 0}")
            "Восстановлено: настроек $nPrefs, плейлистов ${pls?.length() ?: 0}, каналов в статистике ${vws?.length() ?: 0}. Перезапуск…"
        }
    }


    /** Применить блок «prefs» из JSON бэкапа/синхронизации к prefs приложения. */
    private fun applyPrefsJson(root: org.json.JSONObject): Int {
        var n = 0
        val pj = root.optJSONObject("prefs") ?: return 0
        val ed = prefs.edit()
        val tj = root.optJSONObject("preftypes")
        pj.keys().forEach { k ->
            // служебные ключи-кэши привязаны к базе этого ТВ — не переносим
            if (k in setOf("epg_lm", "epg_etag", "epg_lm_url", "epg_merged1", "catchup_v2", "epg_updated_at", "epg_fail_at")) return@forEach
            if (k.length > 64) return@forEach
            val raw = pj.opt(k)
            val hint = tj?.optString(k).orEmpty()
            fun toLong(): Long = when (raw) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull() ?: 0L
                else -> 0L
            }
            when (hint) {
                "B" -> ed.putBoolean(k, raw as? Boolean ?: (raw?.toString() ?: "false").toBoolean())
                "I" -> ed.putInt(k, toLong().toInt())
                "L" -> ed.putLong(k, toLong())
                "F" -> ed.putFloat(k, (raw as? Number)?.toFloat() ?: raw?.toString()?.toFloatOrNull() ?: 0f)
                "S" -> ed.putString(k, (raw?.toString() ?: "").take(8192))
                else -> when (raw) {
                    is Boolean -> ed.putBoolean(k, raw)
                    is Int -> ed.putInt(k, raw)
                    is Long -> ed.putLong(k, raw)
                    is Double -> {
                        if (raw == Math.floor(raw) && Math.abs(raw) < 2e9) ed.putInt(k, raw.toInt())
                        else ed.putFloat(k, raw.toFloat())
                    }
                    else -> {
                        val str = raw?.toString() ?: return@forEach
                        val b = str.toBooleanStrictOrNull(); val l = str.toLongOrNull(); val f = str.toFloatOrNull()
                        when {
                            b != null -> ed.putBoolean(k, b)
                            l != null && l in Int.MIN_VALUE..Int.MAX_VALUE && str.none { it == '.' || it == 'e' } -> ed.putInt(k, l.toInt())
                            l != null -> ed.putLong(k, l)
                            f != null -> ed.putFloat(k, f)
                            else -> ed.putString(k, str)
                        }
                    }
                }
            }
            n++
        }
        ed.apply()
        return n
    }

    /**
     * Синхронизация с другим ТВ через телефон (без облака): настройки, привязки кнопок,
     * список «Посмотреть» (в prefs), ручное избранное (★ по названиям каналов), статистика
     * просмотров и плейлисты (вместе с адресами EPG) — второй ТВ получает всё сразу.
     */
    suspend fun syncJson(): String? = withContext(Dispatchers.IO) {
        runCatching {
        val root = org.json.JSONObject()
        root.put("app", "drtsTV")
        root.put("kind", "sync")
        root.put("version", BuildConfig.VERSION_NAME)
        root.put("created", System.currentTimeMillis())
        val pjson = org.json.JSONObject()
        prefs.all.forEach { (k, v) ->
            when (v) {
                is Boolean -> pjson.put(k, v)
                is Int -> pjson.put(k, v)
                is Long -> pjson.put(k, v)
                is Float -> pjson.put(k, v)
                else -> pjson.put(k, v.toString())
            }
        }
        val tjson = org.json.JSONObject()
        prefs.all.forEach { (k, v) ->
            tjson.put(k, when (v) {
                is Boolean -> "B"; is Int -> "I"; is Long -> "L"; is Float -> "F"; else -> "S"
            })
        }
        root.put("prefs", pjson)
        root.put("preftypes", tjson)
        val fav = org.json.JSONArray()
        db.favNames().forEach { fav.put(it) }
        root.put("favorites", fav)
        val views = org.json.JSONArray()
        db.statsRows().forEach { r ->
            views.put(
                org.json.JSONObject().put("name", r.name).put("cnt", r.cnt)
                    .put("ms", r.ms).put("last_at", r.lastAt).put("fails", r.fails)
            )
        }
        root.put("views", views)
            root.put("playlists", db.playlistsJson())
            root.toString()
        }.onFailure { android.util.Log.w("drtsTV", "sync json error: $it") }.getOrNull()
    }

    /** Применить синхронизацию, принятую с телефона. */
    suspend fun importSync(txt: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val root = org.json.JSONObject(txt)
            if (txt.length > 8 * 1024 * 1024) error("файл синхронизации слишком большой")
            if (root.optString("app") != "drtsTV") error("это не файл синхронизации drtsTV")
            if (root.has("kind") && root.optString("kind") != "sync") error("это не файл синхронизации настроек")
            val nPrefs = applyPrefsJson(root)
            val favs = root.optJSONArray("favorites")
            if (favs != null) {
                val names = (0 until favs.length()).map { favs.optString(it) }.filter { it.isNotBlank() }
                db.setFavorites(names)
            }
            val vws = root.optJSONArray("views")
            if (vws != null) db.restoreViews(vws)
            val pls = root.optJSONArray("playlists")
            if (pls != null && pls.length() > 0) db.restorePlaylists(pls)
            // кэш условного GET телепрограммы чужой — на этом ТВ его надо скачать заново
            prefs.edit().remove("epg_lm").remove("epg_etag").remove("epg_lm_url").apply()
            android.util.Log.i("drtsTV", "sync applied: prefs=$nPrefs favorites=${favs?.length() ?: 0} views=${vws?.length() ?: 0} playlists=${pls?.length() ?: 0}")
            "Синхронизировано: настроек $nPrefs, избранных ${favs?.length() ?: 0}, каналов в статистике ${vws?.length() ?: 0}, плейлистов ${pls?.length() ?: 0}. Загрузка плейлиста…"
        }
    }

    /** Синхронизация с телефона: сначала спрашиваем подтверждение на ТВ.
     *  Возвращает "" при успехе, иначе текст ошибки. */
    var pendingSync by mutableStateOf<String?>(null); private set

    fun offerSync(txt: String): String {
        if (txt.length > 8 * 1024 * 1024) return "файл слишком большой"
        val root = runCatching { org.json.JSONObject(txt) }.getOrNull() ?: return "это не JSON"
        if (root.optString("app") != "drtsTV") return "это не файл синхронизации drtsTV"
        if (root.has("kind") && root.optString("kind") != "sync") return "это не файл синхронизации настроек"
        pendingSync = txt
        return ""
    }

    fun answerSync(ok: Boolean) {
        val t = pendingSync ?: return
        pendingSync = null
        if (ok) importSyncAndRestart(t)
    }

    /** Принять синхронизацию по сети (телефон → ТВ): разбор и запись на IO, результат — в onResult. */
    fun importSyncAndRestart(txt: String, onResult: (Result<String>) -> Unit = {}) {
        scope.launch {
            val r = importSync(txt)
            android.util.Log.i("drtsTV", "sync import: ${r.getOrElse { it.message ?: "error" }}")
            onResult(r)
            if (r.isFailure) return@launch
            // Плейлист пришёл с первого ТВ (адреса EPG — тоже): качаем каналы и телепрограмму, потом перезапуск.
            val pls = withContext(Dispatchers.IO) { db.playlists() }
            playlists = pls
            val lid = pLong("last_playlist", 0L)
            val pl = pls.firstOrNull { it.id == lid } ?: pls.firstOrNull()
            if (pl != null) sync(pl) { restartApp() } else restartApp()
        }
    }

    /** Восстановление из бэкапа с перезапуском в scope модели: BACK в файловом окне его не отменит. */
    fun importBackupAndRestart(path: String, onMsg: (String) -> Unit = {}) {
        scope.launch {
            val r = importBackup(path)
            onMsg(r.getOrElse { "ошибка: ${it.message ?: "не удалось прочитать файл"}" })
            if (r.isSuccess) {
                kotlinx.coroutines.delay(1500)
                restartApp()
            }
        }
    }

    /** Перезапуск приложения (после восстановления бэкапа): будильник через 1 с, затем убиваем процесс. */
    fun restartApp() {
        runCatching {
            val i = app.packageManager.getLaunchIntentForPackage(app.packageName)
            if (i != null) {
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                val pi = android.app.PendingIntent.getActivity(
                    app, 0, i,
                    android.app.PendingIntent.FLAG_ONE_SHOT or android.app.PendingIntent.FLAG_CANCEL_CURRENT or
                        (if (android.os.Build.VERSION.SDK_INT >= 23) android.app.PendingIntent.FLAG_IMMUTABLE else 0)
                )
                val am = app.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
                am.set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 900, pi)
            }
        }
        runCatching { android.os.Process.killProcess(android.os.Process.myPid()) }
    }

    private var syncJob: kotlinx.coroutines.Job? = null

    /** Полный цикл: скачать плейлист, сохранить, загрузить EPG. */
    fun sync(pl: Playlist, onDone: (Boolean) -> Unit = {}) {
        if (syncJob?.isActive == true) {
            // уже идёт загрузка: второй прогон в ту же БД не запускаем
            android.util.Log.i("drtsTV", "sync skipped: предыдущая загрузка ещё идёт")
            onDone(true)
            return
        }
        syncJob = scope.launch {
            syncError = null
            syncStage = "Загрузка плейлиста…"
            try {
                val stats = withContext(Dispatchers.IO) {
                    val plEpg = if (pl.epgUrl.isBlank() || epgSource != "playlist") pl.copy(epgUrl = epgUrlFor(pl)) else pl
                    Sync.sync(app, plEpg) { st ->
                        scope.launch(Dispatchers.Main) { syncStage = st }
                    }
                }
                android.util.Log.i("drtsTV", "sync ok: channels=${stats.channels} groups=${stats.groups} programs=${stats.programs} epgErr=${stats.epgError}")
                if (stats.epgError == null) {
                    val nowUp = System.currentTimeMillis()
                    prefs.edit().putLong("epg_updated_at", nowUp).remove("epg_fail_at").apply()
                    epgUpdatedAt = nowUp
                } else {
                    prefs.edit().putLong("epg_fail_at", System.currentTimeMillis()).apply()
                }
                epgVersion += 1
                syncStage = null
                val pls = withContext(Dispatchers.IO) { db.playlists() }
                playlists = pls
                val fresh = withContext(Dispatchers.IO) { db.playlists().firstOrNull { it.id == pl.id } }
                if (fresh != null) loadPlaylist(fresh)
                onDone(true)
            } catch (e: Exception) {
                syncStage = null
                syncError = e.message ?: e.javaClass.simpleName
                android.util.Log.e("drtsTV", "sync failed: ${e.javaClass.simpleName}: ${e.message}", e)
                onDone(false)
            }
        }
    }

    /**
     * Обновить только телепрограмму (EPG).
     * [auto] — плановая проверка по таймеру: шлём If-Modified-Since/If-None-Match и, если источник
     * не изменился (304), ничего не скачиваем и не перестраиваем БД.
     */
    fun refreshEpg(auto: Boolean = false) {
        // флаг ставим ДО launch: иначе два быстрых вызова (boot + ручной выбор) стартуют
        // два параллельных импорта в одну БД
        if (epgUpdating) return
        val pl = active ?: return
        epgUpdating = true
        scope.launch {
            val self = this
            val checkActive: () -> Unit = {
                if (!self.isActive) throw kotlinx.coroutines.CancellationException("epg отменён")
            }
            epgStage = if (auto) "Телепрограмма: проверка обновления…" else "Телепрограмма: загрузка…"
            epgPercent = 0
            try {
                val curUrl = epgUrlFor(pl)
                // Сначала пробуем выбранный источник. Если в нём нет актуальной программы
                // (пусто или все передачи уже закончились) — перебираем остальные источники
                // и берём тот, где программ больше всего.
                var accepted = false
                var lastUrl = ""
                var bestKey: String? = null
                var bestUrl = ""
                var bestProg = -1
                var bestLive = 0
                val cands = mutableListOf<Pair<String, String?>>(curUrl to null)
                // не больше двух запасных источников: полный перебор качает сотни мегабайт
                EPG_SOURCES.asSequence().filter { it.url.isNotEmpty() && it.url != curUrl }.take(2)
                    .forEach { cands += it.url to it.key }
                for ((url, key) in cands) {
                    if (url.isBlank()) continue
                    if (!isActive) break
                    val lm0 = prefs.getString("epg_lm", null)
                    val et0 = prefs.getString("epg_etag", null)
                    val cond = auto && key == null && prefs.getString("epg_lm_url", "") == url &&
                        !(lm0.isNullOrBlank() && et0.isNullOrBlank()) &&
                        withContext(Dispatchers.IO) { db.livePrograms(pl.id) } > 0
                    val n = try {
                        withContext(Dispatchers.IO) {
                            Sync.syncEpg(app, pl.copy(epgUrl = url), if (cond) lm0 else null, if (cond) et0 else null, checkActive = checkActive) { st ->
                                scope.launch(Dispatchers.Main) {
                                    epgStage = st
                                    Regex("(\\d+)%").find(st)?.let { epgPercent = it.groupValues[1].toInt().coerceIn(0, 100) }
                                }
                            }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("drtsTV", "epg source $url failed: ${e.javaClass.simpleName}: ${e.message}")
                        continue
                    }
                    lastUrl = url
                    val prog = withContext(Dispatchers.IO) { n ?: db.programCount(pl.id) }
                    val live = withContext(Dispatchers.IO) { db.livePrograms(pl.id) }
                    android.util.Log.i("drtsTV", "epg source $url: programs=$prog live=$live")
                    if (key == null && live > 0) { accepted = true; break }
                    if (live > 0 && prog > bestProg) { bestProg = prog; bestLive = live; bestUrl = url; bestKey = key }
                }
                if (!accepted && bestKey != null) {
                    epgSource = bestKey
                    prefs.edit().putString("epg_source", bestKey).putString("epg_applied", bestKey).apply()
                    if (bestUrl != lastUrl) {
                        withContext(Dispatchers.IO) {
                            Sync.syncEpg(app, pl.copy(epgUrl = bestUrl), checkActive = checkActive) { st ->
                                scope.launch(Dispatchers.Main) {
                                    epgStage = st
                                    Regex("(\\d+)%").find(st)?.let { epgPercent = it.groupValues[1].toInt().coerceIn(0, 100) }
                                }
                            }
                        }
                    }
                    epgVersion += 1
                    android.util.Log.i("drtsTV", "epg: в выбранном источнике нет актуальной программы — взят $bestKey (programs=$bestProg, live=$bestLive)")
                } else if (!accepted) {
                    android.util.Log.w("drtsTV", "epg: ни один источник не дал актуальной программы")
                }
                if (accepted || bestKey != null) {
                    val nowUp = System.currentTimeMillis()
                    prefs.edit().putLong("epg_updated_at", nowUp).remove("epg_fail_at").apply()
                    epgUpdatedAt = nowUp
                    epgVersion += 1
                    if (accepted) android.util.Log.i("drtsTV", "epg refresh ok: source=$curUrl")
                } else {
                    // неудача: время не сдвигаем (иначе автообновление ждёт целый период),
                    // только короткий backoff 20 минут
                    prefs.edit().putLong("epg_fail_at", System.currentTimeMillis()).apply()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("drtsTV", "epg refresh failed: ${e.javaClass.simpleName}: ${e.message}")
                syncError = "Телепрограмма: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                epgStage = null
                epgUpdating = false
            }
        }
    }

    /** Уже сохранённый плейлист с тем же источником (чтобы не плодить дубликаты). */
    private fun findSameM3u(url: String): Playlist? =
        playlists.firstOrNull { it.kind == "M3U" && it.url.equals(url.trim(), ignoreCase = true) }

    private fun findSameXtream(host: String, user: String): Playlist? =
        playlists.firstOrNull { it.kind == "XTREAM" && it.host.equals(host, ignoreCase = true) && it.user == user }

    fun addM3u(url: String, epg: String = "") {
        val u = url.trim()
        val same = findSameM3u(u)
        if (same != null) {
            android.util.Log.i("drtsTV", "addM3u: обновляю существующий плейлист id=${same.id}")
            sync(same.copy(url = u, epgUrl = epg.trim(), epgPlaylistUrl = ""))
            return
        }
        val pl = Playlist(
            kind = "M3U",
            name = u.substringAfterLast('/').substringBefore('?').ifBlank { "Плейлист" },
            url = u, epgUrl = epg.trim(),
            updatedAt = System.currentTimeMillis()
        )
        syncStage = "Загрузка плейлиста…"
        scope.launch {
            val id = withContext(Dispatchers.IO) { db.addPlaylist(pl) }
            val saved = pl.copy(id = id)
            playlists = withContext(Dispatchers.IO) { db.playlists() }
            sync(saved)
        }
    }

    fun addXtream(host: String, user: String, pass: String) {
        val h = host.trim().let { if (it.startsWith("http")) it else "http://$it" }
        val u = user.trim()
        val same = findSameXtream(h, u)
        if (same != null) {
            android.util.Log.i("drtsTV", "addXtream: обновляю существующий плейлист id=${same.id}")
            sync(same.copy(host = h, user = u, pass = pass.trim()))
            return
        }
        val pl = Playlist(kind = "XTREAM", name = u, host = h, user = u, pass = pass.trim(), updatedAt = System.currentTimeMillis())
        syncStage = "Загрузка плейлиста…"
        scope.launch {
            val id = withContext(Dispatchers.IO) { db.addPlaylist(pl) }
            val saved = pl.copy(id = id)
            playlists = withContext(Dispatchers.IO) { db.playlists() }
            sync(saved)
        }
    }

    /** Тег (метка) плейлиста. */
    fun setTag(pl: Playlist, tag: String) {
        val t = tag.trim().take(40)
        val upd = pl.copy(tag = t)
        scope.launch {
            withContext(Dispatchers.IO) { db.updatePlaylist(upd) }
            playlists = withContext(Dispatchers.IO) { db.playlists() }
            if (active?.id == upd.id) active = upd
        }
    }

    fun deletePlaylist(pl: Playlist) {
        scope.launch {
            withContext(Dispatchers.IO) { db.deletePlaylist(pl.id) }
            val pls = withContext(Dispatchers.IO) { db.playlists() }
            playlists = pls
            syncError = null
            if (active?.id == pl.id) {
                val next = pls.firstOrNull()
                if (next != null) loadPlaylist(next)
                else { active = null; groups = emptyList(); channels = emptyList(); groupStats = GroupStats(0, 0, emptyMap()) }
            } else {
                active?.let { loadPlaylist(it) }
            }
        }
    }

    fun toggleFavorite(ch: Channel) {
        val nf = !ch.favorite
        channels = channels.map { if (it.id == ch.id) it.copy(favorite = nf) else it }
        scope.launch { withContext(Dispatchers.IO) { db.setFavorite(ch.id, nf) } }
    }

    fun programsWindow(from: Long, to: Long, onResult: (Map<Long, List<Program>>) -> Unit) {
        val ids = channels.map { it.id }
        if (ids.isEmpty()) { onResult(emptyMap()); return }
        scope.launch {
            val map = withContext(Dispatchers.IO) { db.programsFor(ids, from, to) }
            onResult(map)
        }
    }

    suspend fun loadPrograms(from: Long, to: Long): Map<Long, List<Program>> {
        val ids = channels.map { it.id }
        if (ids.isEmpty()) return emptyMap()
        return withContext(Dispatchers.IO) { db.programsFor(ids, from, to) }
    }

    /** Передачи одного канала в окне [from, to) — для вертикального списка в гиде. */
    suspend fun loadChannelPrograms(channelId: Long, from: Long, to: Long): List<Program> =
        withContext(Dispatchers.IO) { db.programsFor(listOf(channelId), from, to)[channelId] ?: emptyList() }

    suspend fun currentProgram(channelId: Long, now: Long): Program? =
        withContext(Dispatchers.IO) { db.currentProgram(channelId, now) }

    suspend fun nextProgram(channelId: Long, now: Long): Program? =
        withContext(Dispatchers.IO) { db.nextProgram(channelId, now) }

    suspend fun prevProgram(channelId: Long, before: Long): Program? =
        withContext(Dispatchers.IO) { db.prevProgram(channelId, before) }

    fun reloadAfterExternalChange() {
        scope.launch {
            playlists = withContext(Dispatchers.IO) { db.playlists() }
            active?.let { pl ->
                val fresh = playlists.firstOrNull { it.id == pl.id } ?: pl
                val (g, ch) = withContext(Dispatchers.IO) { db.groups(pl.id) to db.channels(pl.id) }
                active = fresh
                groups = g
                channels = ch
            }
        }
    }
}


/** Информация о последнем релизе на GitHub. */
data class UpdateInfo(
    val tag: String,
    val newer: Boolean,
    val url: String,
    val apkUrl: String?,
    val notes: String,
)

private fun cmpVer(a: String, b: String): Int {
    val x = a.split(".").map { it.toIntOrNull() ?: 0 }
    val y = b.split(".").map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = (x.getOrNull(i) ?: 0) - (y.getOrNull(i) ?: 0)
        if (d != 0) return d
    }
    return 0
}

/** Скачивает APK обновления с GitHub в files/update/drtsTV-update.apk; onProgress(скачано, всего). */
suspend fun AppModel.downloadUpdateApk(
    ctx: android.content.Context, url: String, onProgress: (Long, Long) -> Unit = { _, _ -> },
): Result<java.io.File> = withContext(Dispatchers.IO) {
    runCatching {
        var current = url
        var redirects = 0
        var conn: java.net.HttpURLConnection
        while (true) {
            conn = (java.net.URL(current).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", com.drts.tv.data.Net.UA)
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || ++redirects > 5) error("редирект без адреса")
                current = if (loc.startsWith("http")) loc else java.net.URL(java.net.URL(current), loc).toString()
                continue
            }
            if (code !in 200..299) { conn.disconnect(); error("HTTP $code") }
            break
        }
        val total = conn.contentLength.toLong()
        val dir = java.io.File(ctx.getExternalFilesDir(null), "update").apply { mkdirs() }
        val out = java.io.File(dir, "drtsTV-update.apk")
        conn.inputStream.use { ins ->
            java.io.FileOutputStream(out).use { fos ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                var last = 0L
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    fos.write(buf, 0, n)
                    done += n
                    if (done - last >= 256 * 1024 || (total > 0 && done >= total)) {
                        last = done
                        onProgress(done, total)
                    }
                }
            }
        }
        conn.disconnect()
        if (out.length() < 1_000_000L) error("файл пустой или обрезан (${out.length()} Б)")
        if (total > 0 && out.length() != total) error("скачано ${out.length()} из $total Б")
        android.util.Log.i("drtsTV", "update apk downloaded: ${out.length()} bytes -> ${out.absolutePath}")
        out
    }
}

/** Открывает системный установщик для скачанного APK. null — установщик запущен, иначе текст ошибки/подсказка. */
fun installUpdateApk(ctx: android.content.Context, apk: java.io.File): String? {
    if (android.os.Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
        runCatching {
            ctx.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:${ctx.packageName}")
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        return "разреши «Установка из неизвестных источников» и нажми OK ещё раз"
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
    val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(i) }.onFailure { return "не удалось открыть установщик: ${it.message}" }
    return null
}

/** Запрос последнего релиза drts-sv/drtsTV на GitHub и сравнение с установленной версией. */
suspend fun AppModel.checkUpdate(): Result<UpdateInfo> = withContext(Dispatchers.IO) {
    runCatching {
        val body = com.drts.tv.data.Net.getText("https://api.github.com/repos/drts-sv/drtsTV/releases/latest", 15000)
        val o = org.json.JSONObject(body)
        val tag = o.optString("tag_name", "").trim()
        var apk: String? = null
        o.optJSONArray("assets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", true)) { apk = a.optString("browser_download_url"); break }
            }
        }
        val newer = cmpVer(tag.removePrefix("v").removePrefix("V"), com.drts.tv.BuildConfig.VERSION_NAME) > 0
        android.util.Log.i("drtsTV", "update: tag=$tag newer=$newer apk=$apk")
        UpdateInfo(tag, newer, o.optString("html_url"), apk, o.optString("body", "").take(800))
    }.onFailure { android.util.Log.w("drtsTV", "update check failed: ${it.message}") }
}
