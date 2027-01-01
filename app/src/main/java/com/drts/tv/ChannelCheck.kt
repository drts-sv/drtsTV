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
    // Xtream-аккаунты часто с лимитом 1–2 соединения: 16 потоков роняли рабочие каналы
    private const val PARALLEL = 4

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
        var base = url
        var text = body ?: return null
        // master-плейлист (#EXT-X-STREAM-INF): берём первый вариант — иначе он не проверялся вовсе
        var depth = 0
        while (depth < 2 && text.contains("#EXT-X-STREAM-INF")) {
            val next = text.lineSequence().map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return null
            base = java.net.URI(base).resolve(next).toString()
            val (e2, b2) = http(base, ua, readBody = true)
            if (e2 != null) return e2
            text = b2 ?: return null
            depth++
        }
        // сегмент из плейлиста: именно его отдаёт edge-хост провайдера (он и отваливается).
        // URI может быть относительным — считаем от адреса плейлиста
        val seg = text.lineSequence().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return null
        val segUrl = runCatching { java.net.URI(base).resolve(seg).toString() }.getOrDefault(seg)
        return http(segUrl, ua, readBody = false).first
    }

    /** Возвращает (ошибка, тело) — тело читается только при readBody. */
    private fun http(url: String, ua: String, readBody: Boolean): Pair<String?, String?> {
        var cur = url
        var hops = 0
        while (true) {
        var conn: HttpURLConnection? = null
        val res: Pair<String?, String?> = try {
            conn = (URL(cur).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                // редиректы разбираем сами: HttpURLConnection не ходит http↔https,
                // и рабочий канал с таким переходом помечался нерабочим
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", ua)
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                if (!loc.isNullOrBlank() && hops < 3) {
                    val next = runCatching { URL(URL(cur), loc).toString() }.getOrNull()
                    if (next != null) {
                        conn.disconnect()
                        cur = next
                        hops++
                        continue
                    }
                }
                "HTTP $code" to null
            } else if (code !in 200..299) {
                "HTTP $code" to null
            } else if (!readBody) {
                // подтверждаем, что данные реально идут: ждём первый байт и проверяем,
                // что поток не пустой (раньше таймаут чтения глушился и канал считался живым)
                val b = try {
                    conn.inputStream.read()
                } catch (_: SocketTimeoutException) {
                    -2
                } catch (_: Exception) {
                    -3
                }
                when {
                    b == -2 -> "таймаут" to null
                    b == -3 -> "ошибка" to null
                    b < 0 -> "пустой поток" to null
                    else -> null to null
                }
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
        return res
        }
    }
}
