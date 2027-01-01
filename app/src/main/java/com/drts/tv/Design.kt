package com.drts.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.drts.tv.data.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AccentSkin(val name: String, val color: Color)

/** Варианты акцентного цвета (название + цвет). */
val ACCENTS = listOf(
    AccentSkin("Синий", Color(0xFF3EA6FF)),
    AccentSkin("Зелёный", Color(0xFF5FD68B)),
    AccentSkin("Бирюзовый", Color(0xFF2ED3C6)),
    AccentSkin("Оранжевый", Color(0xFFFF9E3D)),
    AccentSkin("Жёлтый", Color(0xFFFFD24D)),
    AccentSkin("Красный", Color(0xFFFF5C5C)),
    AccentSkin("Розовый", Color(0xFFFF74B3)),
    AccentSkin("Фиолетовый", Color(0xFFA98BFF)),
)

/** Тема оформления: палитра под фирменный стиль ТВ-бренда/приставки. */
data class ThemeSkin(
    val key: String, val name: String, val desc: String,
    val bg: Long, val bg2: Long, val panel: Long, val panel2: Long, val panelHi: Long,
    val text: Long, val text2: Long, val onAccent: Long, val border: Long, val accent: Long,
)

/** Готовые темы: drtsTV (текущая), Samsung Tizen, LG webOS, Philips, Sony / Google TV. */
val THEMES = listOf(
    ThemeSkin(
        "drts", "drtsTV", "тёмный кабельный вид, синий акцент",
        0xFF0B0D10, 0xFF12161B, 0xFF15181C, 0xFF1E232A, 0xFF26303A,
        0xFFF1F3F5, 0xFF9AA0A6, 0xFF06121F, 0x22FFFFFF, 0xFF3EA6FF,
    ),
    ThemeSkin(
        "tizen", "Samsung Tizen", "чёрный фон, белый текст, голубой акцент",
        0xFF000000, 0xFF0A0A0A, 0xFF141414, 0xFF1E1E1E, 0xFF2C2C2C,
        0xFFFFFFFF, 0xFFA6A6A6, 0xFF000000, 0x26FFFFFF, 0xFF00B3FF,
    ),
    ThemeSkin(
        "webos", "LG webOS", "магента LG, тёмно-фиолетовые панели",
        0xFF0D0714, 0xFF150C1F, 0xFF1C1129, 0xFF2A1A3C, 0xFF3A2450,
        0xFFF6F1FF, 0xFFB3A6C9, 0xFF1A0A10, 0x2EFFFFFF, 0xFFD5328A,
    ),
    ThemeSkin(
        "philips", "Philips", "глубокий синий, циан, холодные панели",
        0xFF06131F, 0xFF0B1D2E, 0xFF0F2437, 0xFF173247, 0xFF21455F,
        0xFFF0F8FF, 0xFF9DB8CC, 0xFF03121E, 0x29FFFFFF, 0xFF19C2D8,
    ),
    ThemeSkin(
        "sony", "Sony / Google TV", "нейтральный графит, белый акцент",
        0xFF101010, 0xFF161616, 0xFF1C1C1C, 0xFF262626, 0xFF333333,
        0xFFF5F5F5, 0xFFB0B0B0, 0xFF0F0F0F, 0x24FFFFFF, 0xFFA8C7FA,
    ),
)

/** Токены оформления: палитра из THEMES, акцент меняется в настройках. */
/** Скругление плашек и окон: переключатель «без скругления» в настройках (Оформление). */
object Ui {
    var square by mutableStateOf(false)
    /** Плашка канала на всю ширину экрана (без боковых отступов и боковых границ). */
    var wide by mutableStateOf(false)
    fun shape(dp: Dp): Shape = if (square) RoundedCornerShape(0.dp) else RoundedCornerShape(dp)
    fun shape(percent: Int): Shape = if (square) RoundedCornerShape(0.dp) else RoundedCornerShape(percent)
}

object C {
    var Bg by mutableStateOf(Color(0xFF0B0D10)); private set
    var Bg2 by mutableStateOf(Color(0xFF12161B)); private set
    var Panel by mutableStateOf(Color(0xFF15181C)); private set
    var Panel2 by mutableStateOf(Color(0xFF1E232A)); private set
    var PanelHi by mutableStateOf(Color(0xFF26303A)); private set
    var Text by mutableStateOf(Color(0xFFF1F3F5)); private set
    var Text2 by mutableStateOf(Color(0xFF9AA0A6)); private set
    var OnAccent by mutableStateOf(Color(0xFF06121F)); private set
    var Border by mutableStateOf(Color(0x22FFFFFF)); private set
    val Scrim = Color(0xCC000000)

    // Акцент — snapshot-состояние: чтение в composable/onDraw подписывается на смену цвета.
    private val accentState = mutableStateOf(Color(0xFF3EA6FF))
    val Accent: Color get() = accentState.value
    fun setAccent(c: Color) { accentState.value = c }

    fun setTheme(t: ThemeSkin) {
        Bg = Color(t.bg); Bg2 = Color(t.bg2); Panel = Color(t.panel); Panel2 = Color(t.panel2)
        PanelHi = Color(t.panelHi); Text = Color(t.text); Text2 = Color(t.text2)
        OnAccent = Color(t.onAccent); Border = Color(t.border)
    }
}

// SimpleDateFormat дорогой в создании, а вызывается на каждый элемент списков/OSD — держим по экземпляру на поток.
// Если в системе сменили часовой пояс, форматтер подхватывает новый (иначе время так и остаётся в старом).
private class TzFmt(private val pattern: String, private val loc: Locale) : ThreadLocal<SimpleDateFormat>() {
    private var tz: java.util.TimeZone? = null
    override fun get(): SimpleDateFormat {
        val f = super.get()!!
        val cur = java.util.TimeZone.getDefault()
        if (tz != cur) { f.timeZone = cur; tz = cur }
        return f
    }
    override fun initialValue() = SimpleDateFormat(pattern, loc)
}

private val timeFmt = TzFmt("HH:mm", Locale.getDefault())
private val dateFmt = TzFmt("d MMM, EEEE", Locale("ru"))

fun fmtTime(ms: Long): String = timeFmt.get()!!.format(Date(ms))

fun fmtDate(ms: Long): String = dateFmt.get()!!.format(Date(ms))

fun fmtTimeRange(start: Long, end: Long): String = "${fmtTime(start)} – ${fmtTime(end)}"

private val dayFmt = TzFmt("d MMM", Locale("ru"))
fun fmtDay(ms: Long): String = dayFmt.get()!!.format(Date(ms))

fun dayStart(ms: Long): Long {
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = ms
    cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
    cal.set(java.util.Calendar.MINUTE, 0)
    cal.set(java.util.Calendar.SECOND, 0)
    cal.set(java.util.Calendar.MILLISECOND, 0)
    return cal.timeInMillis
}

fun hourFloor(ms: Long): Long {
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = ms
    cal.set(java.util.Calendar.MINUTE, 0)
    cal.set(java.util.Calendar.SECOND, 0)
    cal.set(java.util.Calendar.MILLISECOND, 0)
    return cal.timeInMillis
}

/** Кэш логотипов каналов: грузим в фоне, режем до нужного размера. */
object Logos {
    /** Лимит скачиваемой картинки логотипа. */
    private const val MAX_BYTES = 3 * 1024 * 1024
    /** Сколько картинок декодируем одновременно (прокрутка списка не должна ронять процесс). */
    private val sem = java.util.concurrent.Semaphore(4)

    /** Неудачные ссылки помним 5 минут: мёртвый хост не тянем на каждой прокрутке. */
    private const val FAIL_TTL_MS = 5 * 60_000L
    private val failed = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // Лимит в байтах (ARGB_8888), а не в записях: 96×96×4 ≈ 36 КБ → до ~340 логотипов.
    // get() идёт с Main, put() — с IO, поэтому доступ строго под synchronized(cache).
    private val cache = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    private fun readLimited(ins: java.io.InputStream, max: Int): ByteArray? {
        val bos = java.io.ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            total += n
            if (total > max) return null
            bos.write(buf, 0, n)
        }
        return bos.toByteArray()
    }

    suspend fun load(url: String): ImageBitmap? {
        if (url.isBlank()) return null
        synchronized(cache) { cache.get(url) }?.let { return it }
        failed[url]?.let { if (System.currentTimeMillis() - it < FAIL_TTL_MS) return null }
        return withContext(Dispatchers.IO) {
            ensureActive()
            sem.acquire()
            try {
                // пока ждали разрешения, картинку мог загрузить другой запрос
                synchronized(cache) { cache.get(url) }?.let { return@withContext it }
                failed.remove(url)?.let { if (System.currentTimeMillis() - it < FAIL_TTL_MS) return@withContext null }
                ensureActive()
                val bytes = Net.open(url, 5000).use { ins -> readLimited(ins, MAX_BYTES) }
                    ?: run { failed[url] = System.currentTimeMillis(); return@withContext null }
                // Два прохода: сначала только размеры, потом декодирование с inSampleSize —
                // иначе 6000×6000 занимает ~144 МБ и роняет процесс.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    failed[url] = System.currentTimeMillis()
                    return@withContext null
                }
                val srcMax = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                // Маленькие (< 320) не ужимаем: иначе логотип 24×24 превращался в мыло.
                while (srcMax / (sample * 2) >= 160) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp: Bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    ?: run { failed[url] = System.currentTimeMillis(); return@withContext null }
                val maxSide = maxOf(bmp.width, bmp.height)
                val out = if (maxSide > 160) {
                    val k = 160f / maxSide
                    Bitmap.createScaledBitmap(
                        bmp,
                        (bmp.width * k).toInt().coerceAtLeast(1),
                        (bmp.height * k).toInt().coerceAtLeast(1),
                        true
                    )
                } else bmp
                val ib = out.asImageBitmap()
                synchronized(cache) { cache.put(url, ib) }
                ib
            } catch (e: OutOfMemoryError) {
                null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failed[url] = System.currentTimeMillis()
                null
            } finally {
                sem.release()
            }
        }
    }
}

@Composable
fun Logo(url: String, size: Dp) {
    val bmp by produceState<ImageBitmap?>(initialValue = null, key1 = url) {
        value = null          // логотип предыдущего канала не должен висеть до загрузки нового
        value = Logos.load(url)
    }
    val ib = bmp
    if (ib != null) {
        Image(bitmap = ib, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(size))
    }
}
