package com.drts.tv.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/** HTTP без сторонних библиотек: редиректы, gzip, таймауты, свой User-Agent. */
object Net {
    const val UA = "drtsTV/1.0"

    @Volatile
    private var boundVpn: Boolean = false

    @Volatile
    private var vpnWatcher: ConnectivityManager.NetworkCallback? = null

    /** Одна подписка на VPN: переподключение туннеля rebind'ится само, без нового вызова bindVpn. */
    private fun ensureVpnWatch(app: Context, cm: ConnectivityManager) {
        if (vpnWatcher != null) return
        synchronized(this) {
            if (vpnWatcher != null) return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    bindVpn(app.applicationContext)
                }
                override fun onLost(network: android.net.Network) {
                    // туннель ушёл: привязку снимаем и пробуем найти другой
                    boundVpn = false
                    bindVpn(app.applicationContext)
                }
            }
            runCatching {
                val req = android.net.NetworkRequest.Builder()
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(req, cb)
                vpnWatcher = cb
            }.onFailure { android.util.Log.w("drtsTV", "vpn watch: ${it.message}") }
        }
    }

    /**
     * На Mi TV провайдер доступен только через VPN (Amnezia), а он может быть
     * per-app. Привязываем процесс к VPN-сети, чтобы и HTTP, и ExoPlayer шли туда.
     * Возвращает true, если процесс привязан к VPN.
     */
    fun bindVpn(app: Context): Boolean {
        return try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            ensureVpnWatch(app, cm)
            val vpn = cm.allNetworks.firstOrNull { n ->
                val caps = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
            if (vpn != null) {
                val ok = cm.bindProcessToNetwork(vpn)
                if (ok) boundVpn = true
                android.util.Log.i("drtsTV", "bindVpn: vpn found, bound=$ok")
                ok
            } else {
                if (boundVpn) {
                    cm.bindProcessToNetwork(null)
                    boundVpn = false
                    android.util.Log.i("drtsTV", "bindVpn: vpn gone, unbound")
                }
                false
            }
        } catch (e: Exception) {
            android.util.Log.w("drtsTV", "bindVpn failed: ${e.message}")
            false
        }
    }

    fun open(urlStr: String, timeoutMs: Int = 30000): InputStream {
        val raw = urlStr.trim()
        if (raw.startsWith("file:", ignoreCase = true)) {
            val path = android.net.Uri.parse(raw).path ?: raw.removePrefix("file://")
            return java.io.BufferedInputStream(java.io.FileInputStream(java.io.File(path)))
        }
        var current = raw
        var redirects = 0
        while (true) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = minOf(timeoutMs, 20000)
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || ++redirects > 5) error("Слишком много редиректов")
                current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                error("HTTP $code")
            }
            return streamOf(conn)
        }
    }

    private fun streamOf(conn: HttpURLConnection): InputStream {
        var ins: InputStream = conn.inputStream
        val enc = conn.getHeaderField("Content-Encoding")
        if (enc != null && enc.contains("gzip", ignoreCase = true)) {
            ins = GZIPInputStream(ins)
        } else {
            ins = java.io.BufferedInputStream(ins)
            ins.mark(2)
            val b0 = ins.read()
            val b1 = ins.read()
            ins.reset()
            if (b0 == 0x1f && b1 == 0x8b) ins = GZIPInputStream(ins)
        }
        return ins
    }

    /**
     * GET с условными заголовками If-Modified-Since / If-None-Match (для EPG и других больших файлов).
     * 304 → null (источник не изменился, скачивать не надо); 200 → поток.
     * Last-Modified/ETag ответа отдаются в meta — их надо сохранить для следующей проверки.
     */
    fun openConditional(
        urlStr: String, lm: String?, etag: String?,
        meta: ((String?, String?) -> Unit)? = null, timeoutMs: Int = 30000,
    ): InputStream? {
        var current = urlStr.trim()
        // локальный файл (EPG из файла): условных заголовков нет — просто открываем
        if (current.startsWith("file:", true) || current.startsWith("content:", true)) {
            return open(current, timeoutMs)
        }
        var redirects = 0
        while (true) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = minOf(timeoutMs, 20000)
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "*/*")
                if (!lm.isNullOrBlank()) setRequestProperty("If-Modified-Since", lm)
                if (!etag.isNullOrBlank()) setRequestProperty("If-None-Match", etag)
            }
            val code = conn.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || ++redirects > 5) error("Слишком много редиректов")
                current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
                continue
            }
            if (code == 304) { conn.disconnect(); return null }
            if (code !in 200..299) { conn.disconnect(); error("HTTP $code") }
            meta?.invoke(conn.getHeaderField("Last-Modified"), conn.getHeaderField("ETag"))
            return streamOf(conn)
        }
    }

    /** Лимит распакованного тела ответа: поток-ссылка на .ts или gzip-бомба не должны съесть память. */
    const val MAX_TEXT_BYTES = 64 * 1024 * 1024

    fun getText(url: String, timeoutMs: Int = 30000, maxBytes: Int = MAX_TEXT_BYTES): String {
        open(url, timeoutMs).use { ins ->
            val bos = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) error("Ответ слишком большой (> ${maxBytes / (1024 * 1024)} МБ)")
                bos.write(buf, 0, n)
            }
            return bos.toString("UTF-8")
        }
    }
}
