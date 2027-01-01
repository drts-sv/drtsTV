package com.drts.tv.data

/** Синхронизация плейлиста и EPG. Все функции блокирующие — вызывать на Dispatchers.IO. */
object Sync {
    /** Лимит файла EPG при скачивании (распакованный размер). */
    private const val EPG_MAX_BYTES = 256L * 1024 * 1024

    /** Общий лок: таблица programs_new и разбор EPG не должны идти параллельно из двух мест. */
    private val LOCK = java.util.concurrent.locks.ReentrantLock()

    data class Stats(
        val channels: Int = 0,
        val groups: Int = 0,
        val programs: Int = 0,
        val epgError: String? = null,
    )

    fun sync(ctx: android.content.Context, pl: Playlist, onStage: (String) -> Unit = {}): Stats {
        LOCK.lock()
        val db = Db.get(ctx)
        try {
            Net.bindVpn(ctx)
            onStage("Загрузка плейлиста…")
            val parsed = when (pl.kind) {
                "XTREAM" -> Xtream.parse(pl.host, pl.user, pl.pass)
                else -> M3u.parse(Net.getText(pl.url, 60000))
            }
            if (parsed.channels.isEmpty()) error("В плейлисте нет каналов")
            android.util.Log.i(
                "drtsTV",
                "sync parse: kind=${pl.kind} channels=${parsed.channels.size} epgOwn=${parsed.epgUrl.isNotBlank()} headerKeys=${parsed.header.keys}"
            )

            onStage("Сохранение ${parsed.channels.size} каналов…")
            val count = db.replaceChannels(pl.id, parsed.channels)
            val groups = db.groups(pl.id).size

            // EPG-ссылку уточняем автоматически, если владелец не задал свою.
            // Свой url-tvg плейлиста запоминаем отдельно: выбранный источник EPG его не затирает.
            val ownEpg = if (pl.kind == "XTREAM") Xtream.epgUrl(pl.host, pl.user, pl.pass) else parsed.epgUrl
            // Режим «EPG из плейлиста (url-tvg)»: адрес берём из самого плейлиста и при первичной загрузке.
            val epgMode = ctx.getSharedPreferences("tv", android.content.Context.MODE_PRIVATE)
                .getString("epg_source", "iptvx") ?: "iptvx"
            val epgUrl = if (epgMode == "playlist") ownEpg.ifBlank { pl.epgUrl.trim() }
                else pl.epgUrl.trim().ifBlank { ownEpg }
            // Автоподставленный адрес не пишем в epg_url (иначе он закрепляется навсегда):
            // он живёт в epg_pl_url и обновляется при каждой синхронизации плейлиста.
            db.updatePlaylist(pl.copy(epgPlaylistUrl = ownEpg.ifBlank { pl.epgPlaylistUrl }, updatedAt = System.currentTimeMillis()))

            var programs = 0
            var epgError: String? = null
            if (epgUrl.isNotBlank()) {
                try {
                    programs = fetchEpg(ctx, epgUrl, pl.id, db, onStage) ?: 0
                } catch (e: Exception) {
                    epgError = e.message ?: e.javaClass.simpleName
                    android.util.Log.w("drtsTV", "epg error: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            return Stats(channels = count, groups = groups, programs = programs, epgError = epgError)
        } finally {
            // общий экземпляр Db не закрываем: закроем приложение
            LOCK.unlock()
        }
    }

    /** Скачивает XMLTV в tmp, затем атомарно заменяет телепрограмму. Процент готовности — в onStage. */
    private fun fetchEpg(
        ctx: android.content.Context,
        epgUrl: String,
        playlistId: Long,
        db: Db,
        onStage: (String) -> Unit,
        lm: String? = null,
        etag: String? = null,
        checkActive: () -> Unit = {},
    ): Int? {
        val check = !lm.isNullOrBlank() || !etag.isNullOrBlank()
        onStage(if (check) "Телепрограмма: проверка обновления…" else "Телепрограмма: загрузка…")
        // уникальное имя: два запуска EPG не затирают файл друг друга
        val tmp = java.io.File.createTempFile("epg", ".tmp", ctx.cacheDir)
        try {
            // Условный GET: 304 — файл на сервере не изменился, ничего не качаем и не трогаем БД.
            var hm: String? = null
            var he: String? = null
            val ins = Net.openConditional(epgUrl, lm, etag, { m, e -> hm = m; he = e }, 120000) ?: return null
            var got = 0L
            ins.use { s ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = s.read(buf)
                        if (n < 0) break
                        got += n
                        if (got > EPG_MAX_BYTES) {
                            tmp.delete()
                            error("Файл телепрограммы слишком большой (> ${EPG_MAX_BYTES / (1024 * 1024)} МБ)")
                        }
                        out.write(buf, 0, n)
                    }
                }
            }
            val total = tmp.length()
            // Новая программа пишется в черновую таблицу: если разбор упадёт, старая останется целой.
            db.createProgramsStaging()
            val keys = db.channelKeys(playlistId)
            val r = tmp.inputStream().use { ins ->
                Epg.loadInto(
                    ins, keys, db,
                    totalBytes = total,
                    onPercent = { p -> onStage("Телепрограмма: $p%") },
                    insert = { rows -> db.insertPrograms(rows, "programs_new") },
                    checkActive = checkActive,
                )
            }
            if (r.programs <= 0) {
                // пустой XMLTV или ни один канал не совпал: старую программу НЕ трогаем,
                // и метки ETag не сохраняем (иначе 304 закрепит пустой гид)
                error("В источнике EPG нет передач для каналов плейлиста")
            }
            db.swapPrograms(playlistId)
            // метки версии источника — для следующей условной проверки
            if (hm != null || he != null) {
                ctx.getSharedPreferences("tv", android.content.Context.MODE_PRIVATE).edit()
                    .putString("epg_lm", hm).putString("epg_etag", he).putString("epg_lm_url", epgUrl)
                    .apply()
            }
            return r.programs
        } finally {
            tmp.delete()
        }
    }

    /** Только телепрограмма (EPG) для уже загруженного плейлиста. */
    fun syncEpg(
        ctx: android.content.Context, pl: Playlist,
        lm: String? = null, etag: String? = null, checkActive: () -> Unit = {},
        onStage: (String) -> Unit = {},
    ): Int? {
        LOCK.lock()
        val db = Db.get(ctx)
        try {
            Net.bindVpn(ctx)
            val epgUrl = pl.epgUrl.trim()
            if (epgUrl.isEmpty()) return 0
            // Сначала скачиваем файл целиком: старую программу не трогаем, пока новая не получена.
            return fetchEpg(ctx, epgUrl, pl.id, db, onStage, lm, etag, checkActive)
        } finally {
            LOCK.unlock()
        }
    }
}
