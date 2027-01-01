package com.drts.tv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * Мини-сервер для ввода плейлиста с телефона (по Wi-Fi, без установки приложения):
 * на ТВ показывается адрес и QR, в браузере телефона открывается форма ilook / Xtream / m3u,
 * отправка POST /add → AppModel.addXtream / addM3u на главном потоке.
 */
object PairServer {
    const val PORT = 8765

    var running by mutableStateOf(false); private set
    var url by mutableStateOf(""); private set
    var status by mutableStateOf(""); private set
    /** Код доступа на текущую сессию: без него сервер не отвечает ни на один запрос. */
    var syncToken by mutableStateOf(""); private set

    /** Поколение сессии: stop() увеличивает его, и старые потоки видят, что они уже не актуальны. */
    @Volatile private var gen = 0
    @Volatile private var sock: ServerSocket? = null
    @Volatile private var model: AppModel? = null
    @Volatile private var ctx: Context? = null
    @Volatile private var pageKind = "link"      // link — форма ввода ссылки; file — загрузка файла плейлиста
    @Volatile private var pool: java.util.concurrent.ThreadPoolExecutor? = null
    private val clients = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Socket, Boolean>())
    private val main = Handler(Looper.getMainLooper())

    /** Максимум тела: форма 1 МБ, файл плейлиста 8 МБ (выделяется не больше 3 тел одновременно). */
    private const val MAX_FORM_BODY = 1 * 1024 * 1024
    private const val MAX_FILE_BODY = 8 * 1024 * 1024

    /** Состояние для Compose — только из главного потока. */
    private fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    fun start(m: AppModel, c: Context, kind: String) {
        val myGen: Int
        val tok: String
        synchronized(this) {
            if (sock != null && model === m && pageKind == kind) return
            stopLocked()
            gen += 1
            myGen = gen
            model = m
            ctx = c.applicationContext
            pageKind = kind
            tok = (100000..999999).random().toString()
            syncToken = tok
            status = ""
            url = ""
            running = false
        }
        thread(isDaemon = true, name = "pair-server") {
            try {
                val ip = localIp()
                val s = ServerSocket()
                s.reuseAddress = true
                // Слушаем только свой адрес в локальной сети, а не все интерфейсы (0.0.0.0).
                s.bind(
                    if (ip != null) InetSocketAddress(ip, PORT)
                    else InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), PORT)
                )
                synchronized(this@PairServer) {
                    // пока биндились, режим могли закрыть или открыть заново — тогда сокет не нужен
                    if (gen != myGen) { runCatching { s.close() }; return@thread }
                    sock = s
                    pool = java.util.concurrent.ThreadPoolExecutor(
                        3, 3, 30L, java.util.concurrent.TimeUnit.SECONDS,
                        java.util.concurrent.ArrayBlockingQueue<Runnable>(8),
                        { r -> Thread(r, "pair-conn").apply { isDaemon = true } },
                        java.util.concurrent.ThreadPoolExecutor.AbortPolicy()
                    )
                }
                ui {
                    if (gen == myGen) {
                        url = if (ip != null) "http://$ip:$PORT/?k=$tok" else ""
                        running = true
                    }
                }
                while (!s.isClosed) {
                    val c = try { s.accept() } catch (e: Exception) { break }
                    if (gen != myGen) { runCatching { c.close() }; break }
                    clients.add(c)
                    val p = pool
                    if (p == null) { runCatching { c.close() }; break }
                    try {
                        p.execute {
                            try { runCatching { handle(c, myGen) } } finally { clients.remove(c) }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        // больше 8 ожидающих соединений — отказ, чтобы не кончилась память
                        clients.remove(c)
                        runCatching { c.close() }
                    }
                }
            } catch (e: Exception) {
                Log.w("drtsTV", "pair server: ${e.message}")
                ui { if (gen == myGen) running = false }
            }
        }
    }

    fun stop() {
        synchronized(this) { stopLocked() }
    }

    private fun stopLocked() {
        gen += 1
        runCatching { sock?.close() }
        sock = null
        // уже принятые соединения тоже закрываем: их POST больше не должен дописать файл или настройки
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        runCatching { pool?.shutdownNow() }
        pool = null
        model = null
        ctx = null
        pageKind = "link"
        ui { running = false; url = ""; syncToken = "" }
    }

    /** Адрес ТВ в локальной сети (предпочитаем Wi-Fi/Ethernet). */
    private fun localIp(): String? {
        var fallback: String? = null
        try {
            for (nif in NetworkInterface.getNetworkInterfaces() ?: return null) {
                if (!nif.isUp || nif.isLoopback) continue
                val nm = nif.name.lowercase()
                if (nm.startsWith("tun") || nm.startsWith("tap") || nm.startsWith("ppp") ||
                    nm.contains("rmnet") || nm.contains("veth") || nm.contains("virtual")) continue
                for (a in nif.inetAddresses) {
                    if (a is Inet4Address && a.isSiteLocalAddress) {
                        val ip = a.hostAddress ?: continue
                        if (nm.startsWith("wlan") || nm.startsWith("eth")) return ip
                        if (fallback == null) fallback = ip
                    }
                }
            }
        } catch (_: Exception) { }
        return fallback
    }

    private fun handle(c: Socket, myGen: Int) {
        c.use { s ->
            s.soTimeout = 8000
            val ins = s.getInputStream()
            val line = try { readLine(ins) } catch (_: LineTooLong) {
                runCatching {
                    respond(s.getOutputStream(), 400,
                        page("Строка запроса слишком длинная", "<p>Открой <b>/</b> заново.</p>"))
                    s.getOutputStream().flush()
                }
                return
            } ?: return
            val parts = line.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val path = target.substringBefore('?')
            val query = target.substringAfter('?', "")
            var contentLen = 0
            while (true) {
                val h = try { readLine(ins) } catch (_: LineTooLong) { break } ?: break
                if (h.isEmpty()) break
                if (h.lowercase().startsWith("content-length:")) {
                    contentLen = h.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            val out = s.getOutputStream()
            // Размер проверяем ДО выделения буфера: иначе десяток запросов с Content-Length: 16 МБ
            // роняет приложение по OOM, а тело молча обрезалось.
            val maxBody = if (path == "/file") MAX_FILE_BODY else MAX_FORM_BODY
            if (contentLen > maxBody) {
                ui { status = "Слишком большой запрос" }
                respond(out, 413, page("Слишком большой запрос", "<p>Максимум ${maxBody / (1024 * 1024)} МБ. <a href='/'>Назад</a></p>"))
                runCatching { out.flush() }
                return
            }
            val raw: ByteArray = if (contentLen > 0) {
                val buf = ByteArray(contentLen)
                var off = 0
                while (off < buf.size) {
                    val n = ins.read(buf, off, buf.size - off)
                    if (n < 0) break
                    off += n
                }
                if (off == buf.size) buf else buf.copyOf(off)
            } else ByteArray(0)
            val body = String(raw, Charsets.UTF_8)

            val params = parseForm(query)
            // Код доступа из QR обязателен для любого запроса: иначе сосед по Wi-Fi мог бы
            // подменить плейлист (POST /add, /file) или забрать настройки с паролями.
            val tok = syncToken
            if (gen != myGen || tok.isEmpty() || params["k"] != tok) {
                ui { status = "Запрос без верного кода" }
                respond(out, 403, page("Нужен код доступа", "<p>Открой страницу по QR с экрана телевизора.</p>"))
                runCatching { out.flush() }
                return
            }
            when {
                method == "GET" && (path == "/" || path == "/index.html") ->
                    respond(out, 200, when (pageKind) {
                        "file" -> filePage()
                        "sync_tx" -> syncTxPage()
                        "sync_rx" -> syncRxPage()
                        "epg" -> epgPage()
                        else -> formPage()
                    })
                method == "GET" && path == "/sync.json" -> {
                    // Настройки с паролями отдаём только в режиме «Передать настройки на телефон».
                    if (pageKind != "sync_tx") {
                        ui { status = "Запрос настроек вне режима передачи" }
                        respond(out, 403, page("Код не подходит", "<p>Открой страницу по QR с экрана телевизора.</p>"))
                        return
                    }
                    val payload = kotlinx.coroutines.runBlocking { model?.syncJson() }
                    if (payload == null) respond(out, 404, page("Нет данных", "<p>Не удалось собрать настройки. <a href='/'>Назад</a></p>"))
                    else respondFile(out, "application/json; charset=utf-8", "drtsTV-sync.json", payload)
                }
                method == "POST" && path == "/sync" -> {
                    val (code, html) = syncUpload(body, myGen)
                    respond(out, code, html)
                }
                method == "POST" && path == "/add" ->
                    respond(out, 200, submit(body, myGen))
                method == "POST" && path == "/file" -> {
                    val nm = params["name"].orEmpty()
                    respond(out, 200, upload(raw, nm, myGen))
                }
                else -> respond(out, 404, page("Не найдено", "<p>Открой <b>/</b> — там форма ввода плейлиста.</p>"))
            }
            runCatching { out.flush() }
        }
    }

    /**
     * Приём файла плейлиста с телефона (POST /file?name=…): тело — сам файл.
     * Кладём в filesDir/playlists и запускаем addM3u с file://.
     */
    private fun upload(raw: ByteArray, rawName: String, myGen: Int): String {
        val m = model
        val c = ctx
        if (m == null || c == null) return page("ТВ не готов", "<p>Приложение на ТВ перезапущено — открой адрес заново.</p>")
        if (gen != myGen) return page("Режим закрыт", "<p>Окно на телевизоре закрыто — открой QR заново.</p>")
        if (raw.isEmpty()) return page("Пустой файл", "<p>Файл пустой. <a href='/'>Назад</a></p>")
        val safe = rawName.substringAfterLast('/').substringAfterLast('\\')
            .filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }
            .ifEmpty { "playlist.m3u8" }
        val name = if (safe.contains('.')) safe else "$safe.m3u8"
        return try {
            val dir = java.io.File(c.filesDir, "playlists").apply { mkdirs() }
            // уникальное имя: две загрузки подряд не затирают файл друг у друга
            val base = name.substringBeforeLast('.').ifEmpty { "playlist" }
            val ext = name.substringAfterLast('.', "m3u8").ifEmpty { "m3u8" }
            val dst = java.io.File(dir, "${base}_${System.currentTimeMillis()}.$ext")
            val tmp = java.io.File(dir, dst.name + ".tmp")
            tmp.outputStream().use { it.write(raw) }
            if (!tmp.renameTo(dst)) { tmp.delete(); error("не удалось записать файл") }
            main.post { if (gen == myGen) m.addM3u("file://" + dst.absolutePath, "") }
            ui { status = "Принято с телефона: файл $name (${raw.size} Б)" }
            done("Файл передан на ТВ: $name (${raw.size} Б)")
        } catch (e: Exception) {
            page("Ошибка", "<p>Не удалось сохранить файл: ${esc(e.message ?: e.javaClass.simpleName)}. <a href='/'>Назад</a></p>")
        }
    }

    /** Приём формы: kind=ilook|xtream|m3u|epg → в AppModel. */
    private fun submit(body: String, myGen: Int): String {
        val f = parseForm(body)
        val kind = f["kind"].orEmpty()
        val m = model
        if (m == null) return page("ТВ не готов", "<p>Приложение на ТВ перезапущено — открой адрес заново.</p>")
        if (gen != myGen) return page("Режим закрыт", "<p>Окно на телевизоре закрыто — открой QR заново.</p>")
        when (kind) {
            "ilook" -> {
                val pre = f["pre"].orEmpty().trim().trim('.')
                val dom = f["dom"].orEmpty().trim().trim('.').ifEmpty { "ilook.tv" }
                val key = f["key"].orEmpty().trim().trim('/')
                if (pre.isEmpty() || key.isEmpty())
                    return page("Не хватает данных", "<p>Нужны префикс и ключ. <a href='/'>Назад</a></p>")
                val u = "https://$pre.$dom/iptv/$key/index.m3u8"
                val epg = f["epg"].orEmpty().trim()
                main.post { if (gen == myGen) m.addM3u(u, epg) }
                ui { status = "Принято с телефона: $u" }
                return done("Ссылка ilook передана на ТВ: $u")
            }
            "xtream" -> {
                val host = f["host"].orEmpty().trim().let {
                    if (it.isEmpty()) "" else if (it.startsWith("http")) it else "http://$it"
                }
                val user = f["user"].orEmpty().trim()
                val pass = f["pass"].orEmpty().trim()
                if (host.isEmpty() || user.isEmpty() || pass.isEmpty())
                    return page("Не хватает данных", "<p>Нужны сервер, логин и пароль. <a href='/'>Назад</a></p>")
                main.post { if (gen == myGen) m.addXtream(host, user, pass) }
                ui { status = "Принято с телефона: Xtream $user@$host" }
                return done("Xtream передан на ТВ: $user@$host")
            }
            "m3u" -> {
                val u = f["url"].orEmpty().trim()
                // только http(s): file: позволил бы прочитать любой файл приложения как плейлист
                // (файл плейлиста с телефона идёт через /file)
                if (!(u.startsWith("http://") || u.startsWith("https://")))
                    return page("Не хватает данных", "<p>Нужна ссылка http(s)://… <a href='/'>Назад</a></p>")
                val epg = f["epg"].orEmpty().trim()
                main.post { if (gen == myGen) m.addM3u(u, epg) }
                ui { status = "Принято с телефона: $u" }
                return done("Ссылка передана на ТВ: $u")
            }
            "epg" -> {
                val u = f["url"].orEmpty().trim()
                if (!(u.startsWith("http://") || u.startsWith("https://")))
                    return page("Не хватает данных", "<p>Нужна ссылка http://… или https://…. <a href='/'>Назад</a></p>")
                main.post { if (gen == myGen) m.applyEpgCustom(u) }
                ui { status = "Принято с телефона: EPG $u" }
                return done("Адрес телепрограммы передан на ТВ: $u")
            }
            else -> return page("Неизвестный тип", "<p><a href='/'>Назад</a></p>")
        }
    }

    private fun respondFile(out: OutputStream, ctype: String, name: String, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 200 OK\r\nContent-Type: $ctype\r\nContent-Disposition: attachment; filename=\"$name\"\r\n" +
            "Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
    }

    /** Приём файла синхронизации с телефона (POST /sync): файл проверяем и откладываем,
     *  применяем только после подтверждения на ТВ пультом (чужой не перепишет настройки молча). */
    private fun syncUpload(text: String, myGen: Int): Pair<Int, String> {
        val m = model
        if (m == null) return 500 to page("ТВ не готов", "<p>Приложение на ТВ перезапущено — открой адрес заново.</p>")
        if (gen != myGen) return 409 to page("Режим закрыт", "<p>Окно на телевизоре закрыто — открой QR заново.</p>")
        if (text.isEmpty()) return 400 to page("Пустой файл", "<p>Файл пустой. <a href='/'>Назад</a></p>")
        val err = m.offerSync(text)
        if (err.isNotEmpty()) {
            ui { status = "Синхронизация отклонена: $err" }
            return 400 to page("Не принято", "<p>Настройки не применены: ${esc(err)} <a href='/'>Назад</a></p>")
        }
        ui { status = "Ждёт подтверждения на ТВ: ${text.length} Б" }
        return 200 to page(
            "Передано",
            "<p class='ok'>Настройки переданы на ТВ (${text.length} Б).</p>" +
                "<p>Подтверди приём на телевизоре пультом — тогда настройки применятся и приложение перезапустится.</p>"
        )
    }

    /** Страница «Передать настройки на телефон»: забрать по коду (из QR) и сохранить файл. */
    private fun syncTxPage(): String = page(
        "передача настроек", """
            <p class="muted">Шаг 1. Нажми кнопку — телефон получит настройки этого телевизора и сохранит файл <b>drtsTV-sync.json</b>.</p>
            <button id="get">Получить настройки на телефон</button>
            <p id="st" class="ok"></p>
            <p class="muted">Шаг 2. На втором телевизоре: Настройки → Бэкап и синхронизация → «Принять с телефона»,
            отсканируй его QR и выбери этот файл — там применятся настройки, появятся плейлист и EPG.</p>
            <p class="muted">Внутри: настройки и привязки кнопок, избранные каналы ★, список «Посмотреть», статистика просмотров,
            плейлист и адрес телепрограммы (EPG).</p>
            <script>
            var tok = "${syncToken}";
            document.getElementById('get').onclick = function () {
              var st = document.getElementById('st');
              st.textContent = 'Получаю настройки…';
              fetch('/sync.json?k=' + tok).then(function (r) { if (!r.ok) throw new Error('неверный код'); return r.text(); })
                .then(function (t) {
                  var b = new Blob([t], { type: 'application/json' });
                  var a = document.createElement('a');
                  a.href = URL.createObjectURL(b);
                  a.download = 'drtsTV-sync.json';
                  document.body.appendChild(a);
                  a.click();
                  a.remove();
                  st.textContent = 'Файл drtsTV-sync.json сохранён на телефон. Теперь отсканируй QR второго телевизора.';
                })
                .catch(function (e) { st.textContent = 'Ошибка: ' + e.message; });
            };
            </script>
            """.trimIndent()
    )

    /** Страница «Принять настройки с телефона»: загрузить drtsTV-sync.json. */
    private fun syncRxPage(): String = page(
        "приём настроек", """
            <p class="muted">Выбери файл drtsTV-sync.json, скачанный на первом телевизоре, — настройки применятся,
            и приложение на этом ТВ перезапустится.</p>
            <form id="fu">
              <label>Файл синхронизации
                <input type="file" id="fi" accept=".json,application/json">
              </label>
              <button type="submit">Передать на ТВ</button>
            </form>
            <p id="st" class="ok"></p>
            <script>
            document.getElementById('fu').onsubmit = function (e) {
              e.preventDefault();
              var fi = document.getElementById('fi');
              var st = document.getElementById('st');
              var f = fi.files[0];
              if (!f) { st.textContent = 'Файл не выбран'; return; }
              st.textContent = 'Отправка: ' + f.name + ' …';
              var rd = new FileReader();
              rd.onload = function () {
                fetch('/sync?k=${syncToken}', { method: 'POST', body: rd.result })
                  .then(function (r) { return r.text(); })
                  .then(function (t) {
                    var ok = t.indexOf('переданы') >= 0;
                    st.textContent = ok ? 'Готово: файл на ТВ — подтверди на телевизоре' : 'Ошибка: файл не принят';
                    if (ok) document.getElementById('fu').style.display = 'none';
                  })
                  .catch(function (err) { st.textContent = 'Ошибка сети: ' + err; });
              };
              rd.readAsText(f);
            };
            </script>
            """.trimIndent()
    )

    private fun parseForm(body: String): Map<String, String> {
        val m = HashMap<String, String>()
        for (kv in body.split('&')) {
            if (kv.isEmpty()) continue
            val k = kv.substringBefore('=')
            val v = kv.substringAfter('=', "")
            val kd = runCatching { URLDecoder.decode(k, "UTF-8") }.getOrDefault(k)
            val vd = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
            m[kd] = vd
        }
        return m
    }

    private class LineTooLong : Exception()

    private fun readLine(ins: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = ins.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length >= 8192) {
                // строку дочитываем до конца, но не делаем вид, что она целая
                while (true) { val x = ins.read(); if (x < 0 || x == '\n'.code) break }
                throw LineTooLong()
            }
            sb.append(b.toChar())
        }
    }

    private fun respond(out: OutputStream, code: Int, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            409 -> "Conflict"
            413 -> "Payload Too Large"
            504 -> "Gateway Timeout"
            else -> "Error"
        }
        val head = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
    }

    // ---------- HTML для телефона ----------

    /** Экранирование пользовательского ввода для HTML/JS. */
    private fun esc(v: String): String = v
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    private fun page(title: String, body: String): String = """
        <!doctype html><html lang="ru"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>$title — drtsTV</title><style>$CSS</style></head>
        <body><div class="wrap"><h1>drtsTV · $title</h1>$body</div></body></html>
    """.trimIndent()

    private fun done(msg: String): String = page(
        "Готово",
        "<p class='ok'>${esc(msg)}</p><p>Плейлист загружается на ТВ — смотри экран приставки.</p>" +
            "<p><a href='/'>Добавить ещё</a></p>"
    )

    /** Страница для режима «Файл → с телефона»: выбор файла и загрузка на приставку. */
    private fun filePage(): String = page(
        "файл плейлиста", """
            <p class="muted">Выбери файл плейлиста на телефоне — он уйдёт на приставку и сразу начнёт загружаться.</p>
            <form id="fu">
              <label>Файл .m3u / .m3u8
                <input type="file" id="fi" accept=".m3u,.m3u8,text/plain,audio/x-mpegurl,application/vnd.apple.mpegurl">
              </label>
              <button type="submit">Передать на ТВ</button>
            </form>
            <p id="st" class="ok"></p>
            <script>
            document.getElementById('fu').onsubmit = function (e) {
              e.preventDefault();
              var fi = document.getElementById('fi');
              var st = document.getElementById('st');
              var f = fi.files[0];
              if (!f) { st.textContent = 'Файл не выбран'; return; }
              st.textContent = 'Отправка: ' + f.name + ' …';
              fetch('/file?name=' + encodeURIComponent(f.name) + '&k=${syncToken}', { method: 'POST', body: f })
                .then(function (r) { return r.text(); })
                .then(function (t) {
                  st.textContent = t.indexOf('передан') >= 0 ? 'Готово: ' + f.name + ' на ТВ' : 'Ошибка: файл не принят';
                  if (t.indexOf('передан') >= 0) document.getElementById('fu').style.display = 'none';
                })
                .catch(function (err) { st.textContent = 'Ошибка сети: ' + err; });
            };
            </script>
            """.trimIndent()
    )

    /** Страница «свой источник EPG с телефона»: одно поле — адрес XMLTV. */
    private fun epgPage(): String = page(
        "свой источник телепрограммы", """
            <p class="muted">Вставь адрес XMLTV — ссылку, .xml или .xml.gz. Телевизор сохранит его как источник EPG и обновит программу.</p>
            <form method="post" action="/add?k=${syncToken}">
              <input type="hidden" name="kind" value="epg">
              <label>Адрес EPG (XMLTV)
                <input name="url" type="url" autocapitalize="off" autocomplete="off" placeholder="http://epg.one/epg2.xml" required>
              </label>
              <button type="submit">Сохранить и обновить на ТВ</button>
            </form>
            """.trimIndent()
    )

    private fun formPage(): String {
        val sel = "ilook.tv"
        return page(
            "ввод плейлиста", """
            <p class="muted">Форма отправит данные на приставку — ничего набирать пультом не нужно.</p>

            <h2>ilook — по частям</h2>
            <form method="post" action="/add?k=${syncToken}">
              <input type="hidden" name="kind" value="ilook">
              <label>Сервер
                <select name="dom">
                  <option value="ilook.tv" $sel>ilook.tv</option>
                  <option value="ilook.vip">ilook.vip</option>
                </select>
              </label>
              <label>Префикс <input name="pre" autocapitalize="off" autocomplete="off" placeholder="например ab12"></label>
              <label>Ключ <input name="key" autocapitalize="off" autocomplete="off" placeholder="ключ плейлиста"></label>
              <label>EPG (необязательно) <input name="epg" autocapitalize="off" autocomplete="off"></label>
              <button type="submit">Отправить на ТВ</button>
            </form>

            <h2>Xtream Codes</h2>
            <form method="post" action="/add?k=${syncToken}">
              <input type="hidden" name="kind" value="xtream">
              <label>Сервер <input name="host" autocapitalize="off" autocomplete="off" placeholder="ilook.tv"></label>
              <label>Логин <input name="user" autocapitalize="off" autocomplete="username"></label>
              <label>Пароль <input name="pass" type="password" autocomplete="current-password"></label>
              <button type="submit">Отправить на ТВ</button>
            </form>

            <h2>Готовая ссылка m3u</h2>
            <form method="post" action="/add?k=${syncToken}">
              <input type="hidden" name="kind" value="m3u">
              <label>Ссылка <input name="url" inputmode="url" autocapitalize="off" autocomplete="off" placeholder="https://…/index.m3u8"></label>
              <label>EPG (необязательно) <input name="epg" autocapitalize="off" autocomplete="off"></label>
              <button type="submit">Отправить на ТВ</button>
            </form>
            """.trimIndent()
        )
    }

    private val CSS = """
        *{box-sizing:border-box}
        body{margin:0;background:#0B0D10;color:#F1F3F5;font:16px/1.45 -apple-system,Segoe UI,Roboto,sans-serif}
        .wrap{max-width:520px;margin:0 auto;padding:18px 16px 40px}
        h1{font-size:20px;color:#3EA6FF;margin:6px 0 10px}
        h2{font-size:16px;margin:22px 0 8px;color:#9AA0A6;font-weight:600;text-transform:uppercase;letter-spacing:.04em}
        form{background:#15181C;border:1px solid #2A323C;border-radius:14px;padding:14px}
        label{display:block;font-size:13px;color:#9AA0A6;margin:0 0 10px}
        input,select{display:block;width:100%;margin-top:4px;padding:11px 12px;border-radius:10px;
          border:1px solid #2A323C;background:#1E232A;color:#F1F3F5;font-size:16px}
        input:focus,select:focus{outline:none;border-color:#3EA6FF}
        button{width:100%;margin-top:4px;padding:13px;border:0;border-radius:10px;background:#3EA6FF;
          color:#0B0D10;font-size:16px;font-weight:700}
        button:active{opacity:.8}
        .muted{color:#9AA0A6;font-size:14px}
        .ok{color:#7CC4FF;font-weight:600}
        a{color:#3EA6FF}
        a.btn{display:inline-block;text-align:center;margin:12px 6px 6px 0;padding:13px 18px;border-radius:10px;background:#3EA6FF;color:#0B0D10;font-weight:700;text-decoration:none}
    """.trimIndent()
}

/** QR-код ссылки (zxing) на белой подложке — сканируется с телефона. */
@Composable
fun QrImage(text: String, px: Int = 480, modifier: Modifier = Modifier) {
    val bmp = remember(text, px) {
        runCatching {
            val m = com.google.zxing.qrcode.QRCodeWriter().encode(
                text, com.google.zxing.BarcodeFormat.QR_CODE, px, px
            )
            val w = m.width; val h = m.height
            val argb = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                argb[y * w + x] = if (m.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            }
            android.graphics.Bitmap.createBitmap(argb, w, h, android.graphics.Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }
    DisposableEffect(bmp) { onDispose { if (bmp != null && !bmp.isRecycled) bmp.recycle() } }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "QR",
            modifier = modifier.size(200.dp).clip(RoundedCornerShape(10.dp))
        )
    }
}
