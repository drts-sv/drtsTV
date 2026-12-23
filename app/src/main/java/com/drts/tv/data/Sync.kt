package com.drts.tv.data

/** Синхронизация плейлиста и EPG. Все функции блокирующие — вызывать на Dispatchers.IO. */
object Sync {
    data class Stats(
        val channels: Int = 0,
        val groups: Int = 0,
        val programs: Int = 0,
        val epgError: String? = null,
    )

    fun sync(ctx: android.content.Context, pl: Playlist, onStage: (String) -> Unit = {}): Stats {
        val db = Db(ctx)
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
                "sync parse: kind=${pl.kind} channels=${parsed.channels.size} epgOwn='${parsed.epgUrl}' headerKeys=${parsed.header.keys}"
            )

            onStage("Сохранение ${parsed.channels.size} каналов…")
            val count = db.replaceChannels(pl.id, parsed.channels)
            val groups = db.groups(pl.id).size

            // EPG-ссылку уточняем автоматически, если владелец не задал свою.
            // Свой url-tvg плейлиста запоминаем отдельно: выбранный источник EPG его не затирает.
            val ownEpg = if (pl.kind == "XTREAM") Xtream.epgUrl(pl.host, pl.user, pl.pass) else parsed.epgUrl
            var epgUrl = pl.epgUrl.trim()
            if (epgUrl.isEmpty()) epgUrl = ownEpg
            db.updatePlaylist(pl.copy(epgUrl = epgUrl, epgPlaylistUrl = ownEpg.ifBlank { pl.epgPlaylistUrl }, updatedAt = System.currentTimeMillis()))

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
            db.close()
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
    ): Int? {
        val check = !lm.isNullOrBlank() || !etag.isNullOrBlank()
        onStage(if (check) "Телепрограмма: проверка обновления…" else "Телепрограмма: загрузка…")
        val tmp = java.io.File(ctx.cacheDir, "epg_download.tmp")
        try {
            // Условный GET: 304 — файл на сервере не изменился, ничего не качаем и не трогаем БД.
            var hm: String? = null
            var he: String? = null
            val ins = Net.openConditional(epgUrl, lm, etag, { m, e -> hm = m; he = e }, 120000) ?: return null
            ins.use { s -> tmp.outputStream().use { out -> s.copyTo(out) } }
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
                )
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
        lm: String? = null, etag: String? = null, onStage: (String) -> Unit = {},
    ): Int? {
        val db = Db(ctx)
        try {
            Net.bindVpn(ctx)
            val epgUrl = pl.epgUrl.trim()
            if (epgUrl.isEmpty()) return 0
            // Сначала скачиваем файл целиком: старую программу не трогаем, пока новая не получена.
            return fetchEpg(ctx, epgUrl, pl.id, db, onStage, lm, etag)
        } finally {
            db.close()
        }
    }
}
