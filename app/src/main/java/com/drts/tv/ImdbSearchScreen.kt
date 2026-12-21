package com.drts.tv

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drts.tv.data.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/** Найденный на IMDb фильм/сериал. */
data class ImdbItem(
    val id: String, val title: String, val year: Int,
    val kind: String, val actors: String, val poster: String?,
    /** Русское название из Wikidata (пусто — в Wikidata нет или не переведено). */
    val ru: String = "",
)

private val KIND_RU = mapOf(
    "feature" to "фильм", "movie" to "фильм", "tvSeries" to "сериал", "tvMiniSeries" to "мини-сериал",
    "tvMovie" to "тв-фильм", "tvSpecial" to "тв-передача", "short" to "короткометражка",
    "video" to "видео", "tvEpisode" to "эпизод", "tvShort" to "тв-короткометражка",
)

private fun kindRu(k: String): String = KIND_RU[k] ?: k

/** Поиск через неофициальный IMDb suggestion API (без ключа, кириллица работает). */
private suspend fun imdbSearch(q: String): List<ImdbItem> = withContext(Dispatchers.IO) {
    runCatching {
        val url = "https://v3.sg.media-imdb.com/suggestion/x/" + URLEncoder.encode(q, "UTF-8") + ".json"
        val txt = Net.open(url, 12000).use { it.readBytes().toString(Charsets.UTF_8) }
        val arr = org.json.JSONObject(txt).optJSONArray("d") ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val id = o.optString("id")
            if (!id.startsWith("tt")) return@mapNotNull null
            ImdbItem(
                id = id, title = o.optString("l"), year = o.optInt("y"),
                kind = o.optString("q"), actors = o.optString("s"),
                poster = o.optJSONObject("i")?.optString("imageUrl"),
            )
        }.take(40)
    }.getOrDefault(emptyList())
}

/** Русские названия по IMDb id из Wikidata (P345) одним запросом: tt0133093 → «Матрица».
 *  IMDb suggestion API отдаёт только английские названия, переводов в нём нет. */
private suspend fun ruTitles(ids: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
    if (ids.isEmpty()) return@withContext emptyMap()
    runCatching {
        val values = ids.map { it.filter { c -> c.isLetterOrDigit() } }.filter { it.startsWith("tt") }
            .distinct().take(40).joinToString(" ") { "\"$it\"" }
        val sparql = "SELECT ?imdb ?label WHERE { VALUES ?imdb { $values } " +
            "?item wdt:P345 ?imdb . ?item rdfs:label ?label . FILTER(LANG(?label) = \"ru\") }"
        val url = "https://query.wikidata.org/sparql?format=json&query=" + URLEncoder.encode(sparql, "UTF-8")
        val txt = Net.open(url, 12000).use { it.readBytes().toString(Charsets.UTF_8) }
        val out = HashMap<String, String>()
        val b = org.json.JSONObject(txt).getJSONObject("results").getJSONArray("bindings")
        for (i in 0 until b.length()) {
            val o = b.getJSONObject(i)
            val id = o.optJSONObject("imdb")?.optString("value").orEmpty()
            val lbl = o.optJSONObject("label")?.optString("value").orEmpty()
            if (id.isNotEmpty() && lbl.isNotEmpty() && !out.containsKey(id)) out[id] = lbl
        }
        out
    }.getOrDefault(emptyMap())
}

/** Кэш постеров IMDb (2:3, до 320 px по большей стороне). */
private object Posters {
    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    suspend fun load(url: String): ImageBitmap? {
        synchronized(cache) { cache.get(url) }?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                Net.open(url, 12000).use { ins ->
                    val bmp = BitmapFactory.decodeStream(ins) ?: return@use null
                    val maxSide = maxOf(bmp.width, bmp.height)
                    val out = if (maxSide > 320) {
                        val k = 320f / maxSide
                        android.graphics.Bitmap.createScaledBitmap(
                            bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true
                        )
                    } else bmp
                    val ib = out.asImageBitmap()
                    synchronized(cache) { cache.put(url, ib) }
                    ib
                }
            }.getOrNull()
        }
    }
}

@Composable
private fun Poster(url: String?, modifier: Modifier) {
    val bmp by produceState<ImageBitmap?>(null, url) {
        value = if (url.isNullOrBlank()) null else Posters.load(url)
    }
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(C.Panel2)) {
        bmp?.let {
            Image(
                bitmap = it, contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
            )
        }
    }
}

private const val K_SPACE = "Пробел"
private const val K_DEL = "⌫ Стереть"
private const val K_LANG = "АБВ/ABC"
private const val K_GO = "Искать"

private fun kbRows(lat: Boolean): List<List<String>> {
    val letters = if (lat) ('A'..'Z').map { it.toString() }
    else "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ".map { it.toString() }
    val per = if (lat) 13 else 11
    val rows = letters.chunked(per).take(if (lat) 2 else 3).toMutableList()
    rows += listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
    rows += listOf(K_LANG, K_SPACE, K_DEL, K_GO)
    return rows
}

/** Название передачи для поиска: без «т/с», «х/ф» и хвоста в скобках («(Разоблачение)»). */
private fun cleanProgTitle(t: String): String {
    var s = t.trim()
    s = s.replace(Regex("^(т/с|х/ф|м/ф|д/с|д/ф|т/ф|т/п|с/с|к/с)\\s*", RegexOption.IGNORE_CASE), "")
    s = s.replace(Regex("\\s*\\([^()]*\\)\\s*$"), "")
    return s.trim()
}

/** Поиск по названию фильма/сериала на IMDb: экранная клавиатура + результаты с постерами.
 *  При открытии строка уже заполнена названием текущей передачи канала (channelId). */
@Composable
fun ImdbSearchScreen(model: AppModel, channelId: Long? = null, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    var rootFocus by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var lat by remember { mutableStateOf(false) }
    var area by remember { mutableIntStateOf(0) }   // 0 — клавиатура, 1 — результаты
    var kr by remember { mutableIntStateOf(1) }
    var kc by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<ImdbItem>>(emptyList()) }
    var sel by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var searched by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf<ImdbItem?>(null) }
    val kb = remember(lat) { kbRows(lat) }
    // начальный запрос — название текущей передачи канала
    LaunchedEffect(channelId) {
        val id = channelId ?: return@LaunchedEffect
        if (query.isNotEmpty()) return@LaunchedEffect
        val t = runCatching {
            model.currentPrograms(listOf(id), System.currentTimeMillis())[id]?.title
        }.getOrNull()
        if (!t.isNullOrBlank()) {
            val q = cleanProgTitle(t)
            if (q.isNotEmpty()) query = q
        }
    }
    val listState = rememberLazyListState()
    val glassA = 0.90f - model.glassBlur * 0.012f

    // debounce: ищем сами по мере набора (от 2 символов)
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            results = emptyList(); err = ""; loading = false; searched = ""
            return@LaunchedEffect
        }
        delay(450)
        loading = true; err = ""
        val found = imdbSearch(q)
        // русские названия подтягиваем из Wikidata (suggestion API знает только английские)
        val ru = if (found.isEmpty()) emptyMap() else ruTitles(found.map { it.id })
        val r = found.map { it.copy(ru = ru[it.id].orEmpty()) }
        loading = false
        if (query.trim() == q) {
            searched = q
            results = r
            sel = 0
            if (r.isEmpty()) err = "Ничего не найдено"
        }
    }
    DisposableEffect(Unit) {
        val token = BackHub.push { if (detail != null) detail = null else onBack() }
        onDispose { BackHub.remove(token) }
    }
    LaunchedEffect(area, sel, results.size) {
        if (area == 1 && results.isNotEmpty()) runCatching { listState.animateScrollToItem(sel.coerceIn(0, results.size - 1)) }
    }
    LaunchedEffect(Unit) {
        repeat(30) {
            if (rootFocus) return@LaunchedEffect
            try { focus.requestFocus() } catch (_: Exception) {}
            delay(200)
        }
    }

    fun pressKey(k: String) {
        when (k) {
            K_LANG -> lat = !lat
            K_SPACE -> query = query + " "
            K_DEL -> if (query.isNotEmpty()) query = query.dropLast(1)
            K_GO -> area = 1
            else -> if (query.length < 40) query = query + k
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(C.Scrim)
            .onFocusChanged { rootFocus = it.isFocused }
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val code = ev.nativeKeyEvent.keyCode
                val ok = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    code == android.view.KeyEvent.KEYCODE_ENTER || code == android.view.KeyEvent.KEYCODE_BUTTON_A
                if (detail != null) {
                    if (ok || code == android.view.KeyEvent.KEYCODE_BACK) { detail = null; return@onPreviewKeyEvent true }
                    return@onPreviewKeyEvent true
                }
                if (code == android.view.KeyEvent.KEYCODE_BACK) { onBack(); return@onPreviewKeyEvent true }
                if (area == 0) {
                    val rows = kb
                    when {
                        ok -> { pressKey(rows.getOrNull(kr)?.getOrNull(kc) ?: K_SPACE); true }
                        code == android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { kc = (kc - 1).coerceAtLeast(0); true }
                        code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            kc = (kc + 1).coerceAtMost((rows.getOrNull(kr)?.lastIndex ?: 0)); true
                        }
                        code == android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                            if (kr == 0 && query.isNotEmpty()) { query = query.dropLast(1); true }
                            else { kr = (kr - 1).coerceAtLeast(0); kc = kc.coerceAtMost(rows[kr].lastIndex); true }
                        }
                        code == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (kr >= rows.lastIndex) { if (results.isNotEmpty()) area = 1; true }
                            else { kr++; kc = kc.coerceAtMost(rows[kr].lastIndex); true }
                        }
                        else -> false
                    }
                } else {
                    when {
                        ok -> { results.getOrNull(sel)?.let { detail = it }; true }
                        code == android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                            if (sel == 0) area = 0 else sel = (sel - 1).coerceAtLeast(0); true
                        }
                        code == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (results.isNotEmpty()) sel = (sel + 1).coerceAtMost(results.size - 1); true
                        }
                        code == android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { area = 0; true }
                        else -> false
                    }
                }
            }
    ) {
        Column(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth(0.94f).fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(18.dp))
                .background(C.Panel.copy(alpha = glassA))
                .border(1.dp, C.Border.copy(alpha = 0.9f - model.glassBlur * 0.03f), RoundedCornerShape(18.dp))
                .padding(horizontal = 24.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("drtsTV", color = C.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(14.dp))
                Text("Поиск фильма · IMDb", color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(18.dp))
                // строка ввода
                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(C.Panel2)
                        .border(1.dp, C.Accent.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (query.isEmpty()) "название (от 2 букв)…" else query,
                        color = if (query.isEmpty()) C.Text2 else C.Text,
                        fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Box(Modifier.width(2.dp).height(22.dp).background(C.Accent))
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    when {
                        loading -> "ищу…"
                        err.isNotEmpty() -> err
                        results.isNotEmpty() -> "найдено ${results.size}"
                        else -> ""
                    },
                    color = if (err.isNotEmpty() && !loading) Color(0xFFFF8A80) else C.Text2,
                    fontSize = 14.sp
                )
            }
            Spacer(Modifier.height(10.dp))

            // ---------- экранная клавиатура ----------
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                kb.forEachIndexed { r, row ->
                    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                        row.forEachIndexed { c, key ->
                            val on = area == 0 && kr == r && kc == c
                            val wide = key == K_SPACE || key == K_DEL || key == K_LANG || key == K_GO
                            val w = when (key) {
                                K_SPACE -> 130.dp
                                K_DEL -> 96.dp
                                K_GO -> 110.dp
                                else -> if (wide) 86.dp else 62.dp
                            }
                            Box(
                                Modifier
                                    .width(w).height(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (on) C.PanelHi else C.Panel2)
                                    .then(if (on) Modifier.border(2.dp, C.Accent, RoundedCornerShape(8.dp)) else Modifier),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    key, color = if (on) C.Accent else C.Text,
                                    fontSize = if (key.length > 2) 13.sp else 17.sp,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))

            // ---------- результаты ----------
            if (results.isNotEmpty()) {
                LazyColumn(Modifier.weight(1f), state = listState) {
                    itemsIndexed(results, key = { _, it -> it.id }) { i, it ->
                        val on = area == 1 && i == sel
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (on) C.Panel2 else Color.Transparent)
                                .then(if (on) Modifier.border(2.dp, C.Accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp)) else Modifier)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Poster(it.poster, Modifier.width(44.dp).height(66.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    it.ru.ifBlank { it.title }.ifBlank { it.id },
                                    color = if (on) C.Accent else C.Text,
                                    fontSize = 17.sp, fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                val sub = listOfNotNull(
                                    if (it.ru.isNotBlank() && it.ru != it.title) it.title else null,
                                    if (it.year > 0) it.year.toString() else null,
                                    kindRu(it.kind).ifBlank { null },
                                    it.actors.ifBlank { null }
                                ).joinToString(" · ")
                                Text(sub, color = C.Text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        when {
                            loading -> "ищу в IMDb…"
                            err.isNotEmpty() -> err
                            query.trim().length < 2 -> "Наберите название кнопками — поиск начнётся сам"
                            else -> ""
                        },
                        color = C.Text2, fontSize = 16.sp
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "◄►▲▼ — выбор · OK — нажать / открыть · ▲ на верхнем ряду стирает букву · BACK — назад",
                color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp
            )
        }

        // ---------- карточка найденного ----------
        detail?.let { it ->
            Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
                Row(
                    Modifier
                        .fillMaxWidth(0.56f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(C.Panel2)
                        .border(1.dp, C.Border, RoundedCornerShape(18.dp))
                        .padding(20.dp)
                ) {
                    Poster(it.poster, Modifier.width(170.dp).height(255.dp))
                    Spacer(Modifier.width(20.dp))
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Text(
                            it.ru.ifBlank { it.title }, color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold
                        )
                        if (it.ru.isNotBlank() && it.ru != it.title) {
                            Text(it.title, color = C.Text2, fontSize = 15.sp)
                        }
                        Spacer(Modifier.height(8.dp))
                        val sub = listOfNotN(
                            if (it.year > 0) it.year.toString() else null,
                            kindRu(it.kind),
                        )
                        if (sub.isNotEmpty()) {
                            Text(sub, color = C.Accent, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(6.dp))
                        }
                        if (it.actors.isNotBlank()) {
                            Text("В ролях: ${it.actors}", color = C.Text2, fontSize = 15.sp, lineHeight = 21.sp)
                            Spacer(Modifier.height(6.dp))
                        }
                        Text("IMDb: ${it.id}", color = C.Text2.copy(alpha = 0.7f), fontSize = 13.sp)
                        Spacer(Modifier.height(14.dp))
                        Text("BACK — к результатам", color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun listOfNotN(vararg v: String?): String = v.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
