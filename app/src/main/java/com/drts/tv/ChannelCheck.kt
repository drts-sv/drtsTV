package com.drts.tv

import com.drts.tv.data.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Проверка каналов: живой ли поток — тянем плейлист канала и первый сегмент из него. */
object ChannelCheck {
    data class Bad(val name: String, val reason: String)

    private const val TIMEOUT_MS = 5000
    private const val PARALLEL = 16

    /**
     * Проверяет все каналы ([PARALLEL] потоков, таймаут [TIMEOUT_MS] на запрос).
     * onProgress вызывается на главном потоке ~4 раза в секунду; возвращает список нерабочих.
     */
    suspend fun run(
        channels: List<Channel>,
        ua: String,
        onProgress: (done: Int, total: Int, ok: Int, bad: List<Bad>) -> Unit,
    ): List<Bad> = withContext(Dispatchers.IO) {
        if (channels.isEmpty()) return@withContext emptyList()
        val done = AtomicInteger(0)
        val ok = AtomicInteger(0)
        val bad = ConcurrentLinkedQueue<Bad>()
        val pool = Executors.newFixedThreadPool(PARALLEL) { r ->
            Thread(r, "chk").apply { isDaemon = true }
        }
        try {
            for (ch in channels) {
                pool.execute {
                    val r = try { checkOne(ch.streamUrl, ua) } catch (_: Throwable) { "ошибка" }
                    if (r == null) ok.incrementAndGet() else bad.add(Bad(ch.name, r))
                    done.incrementAndGet()
                }
            }
            while (done.get() < channels.size) {
                val snapshot = bad.toList()
                withContext(Dispatchers.Main) { onProgress(done.get(), channels.size, ok.get(), snapshot) }
                delay(300)
            }
            val snapshot = bad.toList()
            withContext(Dispatchers.Main) { onProgress(channels.size, channels.size, ok.get(), snapshot) }
            snapshot
        } finally {
            pool.shutdownNow()
        }
    }

    /** null — канал отвечает; иначе причина. */
    private fun checkOne(url: String, ua: String): String? {
        val isM3u8 = url.contains(".m3u8", ignoreCase = true)
        val (err, body) = http(url, ua, readBody = isM3u8)
        if (err != null) return err
        if (!isM3u8) return null
        // сегмент из плейлиста: именно его отдаёт edge-хост провайдера (он и отваливается)
        val seg = body?.lineSequence()?.map { it.trim() }?.firstOrNull { it.startsWith("http") } ?: return null
        return http(seg, ua, readBody = false).first
    }

    /** Возвращает (ошибка, тело) — тело читается только при readBody. */
    private fun http(url: String, ua: String, readBody: Boolean): Pair<String?, String?> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", ua)
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                "HTTP $code" to null
            } else if (!readBody) {
                // подтверждаем, что данные реально идут (первый байт)
                try { conn.inputStream.read() } catch (_: Exception) {}
                null to null
            } else {
                val sb = StringBuilder()
                conn.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(1024)
                    while (sb.length < 8192) {
                        val n = r.read(buf)
                        if (n <= 0) break
                        sb.append(buf, 0, n)
                    }
                }
                null to sb.toString()
            }
        } catch (e: SocketTimeoutException) {
            "таймаут" to null
        } catch (e: ConnectException) {
            "нет ответа" to null
        } catch (e: Exception) {
            "ошибка" to null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
