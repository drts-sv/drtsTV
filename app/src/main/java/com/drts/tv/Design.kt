package com.drts.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import com.drts.tv.data.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Токены оформления: тёмный «кабельный» вид, синий акцент. */
object C {
    val Bg = Color(0xFF0B0D10)
    val Bg2 = Color(0xFF12161B)
    val Panel = Color(0xFF15181C)
    val Panel2 = Color(0xFF1E232A)
    val PanelHi = Color(0xFF26303A)
    val Text = Color(0xFFF1F3F5)
    val Text2 = Color(0xFF9AA0A6)
    val Accent = Color(0xFF3EA6FF)
    val OnAccent = Color(0xFF06121F)
    val Border = Color(0x22FFFFFF)
    val Scrim = Color(0xCC000000)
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
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    val bmp: Bitmap = BitmapFactory.decodeStream(ins, null, opts) ?: return@withContext null
                    val scaled = Bitmap.createScaledBitmap(bmp, 96, 96, true)
                    val ib = scaled.asImageBitmap()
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
        Image(bitmap = ib, contentDescription = null, modifier = Modifier.size(size))
    }
}
