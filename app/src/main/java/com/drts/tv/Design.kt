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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import com.drts.tv.data.Net
import kotlinx.coroutines.Dispatchers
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

/** Токены оформления: тёмный «кабельный» вид, акцент меняется в настройках. */
object C {
    val Bg = Color(0xFF0B0D10)
    val Bg2 = Color(0xFF12161B)
    val Panel = Color(0xFF15181C)
    val Panel2 = Color(0xFF1E232A)
    val PanelHi = Color(0xFF26303A)
    val Text = Color(0xFFF1F3F5)
    val Text2 = Color(0xFF9AA0A6)
    val OnAccent = Color(0xFF06121F)
    val Border = Color(0x22FFFFFF)
    val Scrim = Color(0xCC000000)

    // Акцент — snapshot-состояние: чтение в composable/onDraw подписывается на смену цвета.
    private val accentState = mutableStateOf(Color(0xFF3EA6FF))
    val Accent: Color get() = accentState.value
    fun setAccent(c: Color) { accentState.value = c }
}

// SimpleDateFormat дорогой в создании, а вызывается на каждый элемент списков/OSD — держим по экземпляру на поток.
private val timeFmt = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("HH:mm", Locale.getDefault())
}
private val dateFmt = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("d MMM, EEEE", Locale("ru"))
}

fun fmtTime(ms: Long): String = timeFmt.get()!!.format(Date(ms))

fun fmtDate(ms: Long): String = dateFmt.get()!!.format(Date(ms))

fun fmtTimeRange(start: Long, end: Long): String = "${fmtTime(start)} – ${fmtTime(end)}"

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
    // Лимит в байтах (ARGB_8888), а не в записях: 96×96×4 ≈ 36 КБ → до ~340 логотипов.
    // get() идёт с Main, put() — с IO, поэтому доступ строго под synchronized(cache).
    private val cache = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    suspend fun load(url: String): ImageBitmap? {
        if (url.isBlank()) return null
        synchronized(cache) { cache.get(url) }?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                Net.open(url, 12000).use { ins ->
                    // Без inSampleSize: он резал логотип вчетверо (маленький стало 96×96 из 24×24 — мыло).
                    // Уменьшаем только крупные исходники, строго сохраняя пропорции.
                    val bmp: Bitmap = BitmapFactory.decodeStream(ins) ?: return@withContext null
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
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}

@Composable
fun Logo(url: String, size: Dp) {
    val bmp by produceState<ImageBitmap?>(initialValue = null, key1 = url) {
        value = Logos.load(url)
    }
    val ib = bmp
    if (ib != null) {
        Image(bitmap = ib, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(size))
    }
}
