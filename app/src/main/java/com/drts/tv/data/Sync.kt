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
        Net.bindVpn(ctx)
        onStage("Загрузка плейлиста…")
        val parsed = when (pl.kind) {
            "XTREAM" -> Xtream.parse(pl.host, pl.user, pl.pass)
            else -> M3u.parse(Net.getText(pl.url, 60000))
        }
        if (parsed.channels.isEmpty()) error("В плейлисте нет каналов")

        onStage("Сохранение ${parsed.channels.size} каналов…")
        val count = db.replaceChannels(pl.id, parsed.channels)
        val groups = db.groups(pl.id).size

        // EPG-ссылку уточняем автоматически, если владелец не задал свою.
        var epgUrl = pl.epgUrl.trim()
        if (epgUrl.isEmpty()) {
            epgUrl = if (pl.kind == "XTREAM") Xtream.epgUrl(pl.host, pl.user, pl.pass) else parsed.epgUrl
        }
        db.updatePlaylist(pl.copy(epgUrl = epgUrl, updatedAt = System.currentTimeMillis()))

        var programs = 0
        var epgError: String? = null
        if (epgUrl.isNotBlank()) {
            try {
                programs = fetchEpg(ctx, epgUrl, pl.id, db, onStage)
            } catch (e: Exception) {
                epgError = e.message ?: e.javaClass.simpleName
                android.util.Log.w("drtsTV", "epg error: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        db.close()
        return Stats(channels = count, groups = groups, programs = programs, epgError = epgError)
    }

    /** Скачивает XMLTV в tmp, затем заменяет телепрограмму. Процент готовности — в onStage. */
    private fun fetchEpg(
        ctx: android.content.Context,
        epgUrl: String,
        playlistId: Long,
        db: Db,
        onStage: (String) -> Unit,
    ): Int {
        onStage("Телепрограмма: загрузка…")
        val tmp = java.io.File(ctx.cacheDir, "epg_download.tmp")
        Net.open(epgUrl, 120000).use { ins -> tmp.outputStream().use { out -> ins.copyTo(out) } }
        val total = tmp.length()
        db.clearPrograms(playlistId)
        val keys = db.channelKeys(playlistId)
        tmp.inputStream().use { ins ->
            val r = Epg.loadInto(ins, keys, db, totalBytes = total, onPercent = { p -> onStage("Телепрограмма: $p%") })
            tmp.delete()
            return r.programs
        }
    }

    /** Только телепрограмма (EPG) для уже загруженного плейлиста. */
    fun syncEpg(ctx: android.content.Context, pl: Playlist, onStage: (String) -> Unit = {}): Int {
        val db = Db(ctx)
        try {
            Net.bindVpn(ctx)
            val epgUrl = pl.epgUrl.trim()
            if (epgUrl.isEmpty()) return 0
            // Сначала скачиваем файл целиком: старую программу не трогаем, пока новая не получена.
            return fetchEpg(ctx, epgUrl, pl.id, db, onStage)
        } finally {
            db.close()
        }
    }
}
