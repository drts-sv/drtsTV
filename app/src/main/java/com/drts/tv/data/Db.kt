package com.drts.tv.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Локальная база: плейлисты, группы, каналы, EPG. Без Room — один файл, ручной SQL. */
class Db(context: Context) : SQLiteOpenHelper(context.applicationContext, "drts_tv.db", null, 7) {

    init {
        // WAL: чтение гида и запись статистики/EPG не блокируют друг друга
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE playlists(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                kind TEXT NOT NULL,
                name TEXT NOT NULL,
                url TEXT NOT NULL DEFAULT '',
                host TEXT NOT NULL DEFAULT '',
                user_name TEXT NOT NULL DEFAULT '',
                pass_word TEXT NOT NULL DEFAULT '',
                epg_url TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL DEFAULT 0,
                tag TEXT NOT NULL DEFAULT '',
                epg_pl_url TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE groups(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                playlist_id INTEGER NOT NULL,
                name TEXT NOT NULL,
                sort INTEGER NOT NULL DEFAULT 0,
                hidden INTEGER NOT NULL DEFAULT 0,
                user_sort INTEGER NOT NULL DEFAULT 0,
                src_name TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_groups_pl ON groups(playlist_id)")
        db.execSQL(
            """
            CREATE TABLE channels(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                playlist_id INTEGER NOT NULL,
                group_id INTEGER NOT NULL,
                num INTEGER NOT NULL DEFAULT 0,
                name TEXT NOT NULL,
                logo TEXT NOT NULL DEFAULT '',
                stream_url TEXT NOT NULL,
                tvg_id TEXT NOT NULL DEFAULT '',
                favorite INTEGER NOT NULL DEFAULT 0,
                catchup_mode TEXT NOT NULL DEFAULT '',
                catchup_days INTEGER NOT NULL DEFAULT 0,
                catchup_source TEXT NOT NULL DEFAULT '',
                archive_minutes INTEGER NOT NULL DEFAULT 0,
                hidden INTEGER NOT NULL DEFAULT 0,
                user_sort INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_ch_pl ON channels(playlist_id)")
        db.execSQL("CREATE INDEX idx_ch_stream ON channels(playlist_id, stream_url)")
        db.execSQL(
            """
            CREATE TABLE programs(
                channel_id INTEGER NOT NULL,
                start_utc INTEGER NOT NULL,
                end_utc INTEGER NOT NULL,
                title TEXT NOT NULL DEFAULT '',
                desc TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_prog_ch_start ON programs(channel_id, start_utc)")
        db.execSQL("CREATE TABLE IF NOT EXISTS views(name TEXT PRIMARY KEY, cnt INTEGER NOT NULL DEFAULT 0, last_at INTEGER NOT NULL DEFAULT 0, ms INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS days(name TEXT NOT NULL, day INTEGER NOT NULL, ms INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(name, day))")
        db.execSQL("CREATE TABLE IF NOT EXISTS fails(name TEXT NOT NULL, at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_fails_name ON fails(name, at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Только дополняем схему: телепрограмма большая, пересоздавать таблицы дорого.
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE playlists ADD COLUMN tag TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE playlists ADD COLUMN epg_pl_url TEXT NOT NULL DEFAULT ''") }
        }
        if (oldVersion < 3) {
            // редактор каналов и групп: скрытые позиции
            runCatching { db.execSQL("ALTER TABLE groups ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE channels ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0") }
        }
        db.execSQL("DROP TABLE IF EXISTS programs_new")
        if (oldVersion < 4) {
            runCatching { db.execSQL("CREATE TABLE IF NOT EXISTS views(name TEXT PRIMARY KEY, cnt INTEGER NOT NULL DEFAULT 0, last_at INTEGER NOT NULL DEFAULT 0)") }
        }
        if (oldVersion < 5) {
            // время просмотра канала (мс) — по нему сортируем «Избранное» и считаем долю в %
            runCatching { db.execSQL("ALTER TABLE views ADD COLUMN ms INTEGER NOT NULL DEFAULT 0") }
        }
        if (oldVersion < 6) {
            // статистика: время по дням (спарклайн) и сбои воспроизведения по каналам
            runCatching { db.execSQL("CREATE TABLE IF NOT EXISTS days(name TEXT NOT NULL, day INTEGER NOT NULL, ms INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(name, day))") }
            runCatching { db.execSQL("CREATE TABLE IF NOT EXISTS fails(name TEXT NOT NULL, at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '')") }
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_fails_name ON fails(name, at)") }
        }
        if (oldVersion < 7) {
            // порядок групп/каналов, заданный пользователем, и исходные имена групп:
            // без них обновление плейлиста сбрасывало порядок и переименования
            runCatching { db.execSQL("ALTER TABLE groups ADD COLUMN user_sort INTEGER NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE groups ADD COLUMN src_name TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE channels ADD COLUMN user_sort INTEGER NOT NULL DEFAULT 0") }
            // updateCatchup ищет по stream_url — без индекса это перебор по всем каналам
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_ch_stream ON channels(playlist_id, stream_url)") }
        }
    }

    // ---------- playlists ----------

    fun addPlaylist(p: Playlist): Long {
        val v = ContentValues()
        v.put("kind", p.kind)
        v.put("name", p.name)
        v.put("url", p.url)
        v.put("host", p.host)
        v.put("user_name", p.user)
        v.put("pass_word", p.pass)
        v.put("epg_url", p.epgUrl)
        v.put("updated_at", p.updatedAt)
        v.put("tag", p.tag)
        v.put("epg_pl_url", p.epgPlaylistUrl)
        return writableDatabase.insertOrThrow("playlists", null, v)
    }

    fun updatePlaylist(p: Playlist) {
        val v = ContentValues()
        v.put("kind", p.kind)
        v.put("name", p.name)
        v.put("url", p.url)
        v.put("host", p.host)
        v.put("user_name", p.user)
        v.put("pass_word", p.pass)
        v.put("epg_url", p.epgUrl)
        v.put("updated_at", p.updatedAt)
        v.put("tag", p.tag)
        v.put("epg_pl_url", p.epgPlaylistUrl)
        writableDatabase.update("playlists", v, "id=?", arrayOf(p.id.toString()))
    }

    fun playlists(): List<Playlist> {
        val out = mutableListOf<Playlist>()
        readableDatabase.rawQuery(
            "SELECT id, kind, name, url, host, user_name, pass_word, epg_url, updated_at, tag, epg_pl_url FROM playlists ORDER BY id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += Playlist(
                    id = c.getLong(0), kind = c.getString(1), name = c.getString(2),
                    url = c.getString(3), host = c.getString(4), user = c.getString(5),
                    pass = c.getString(6), epgUrl = c.getString(7), updatedAt = c.getLong(8),
                    tag = c.getString(9) ?: "", epgPlaylistUrl = c.getString(10) ?: ""
                )
            }
        }
        return out
    }

    fun deletePlaylist(id: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("programs", "channel_id IN (SELECT id FROM channels WHERE playlist_id=?)", arrayOf(id.toString()))
            db.delete("channels", "playlist_id=?", arrayOf(id.toString()))
            db.delete("groups", "playlist_id=?", arrayOf(id.toString()))
            db.delete("playlists", "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Сколько каналов и групп в каждом плейлисте (для экрана «Плейлисты»). */
    fun playlistCounts(): Map<Long, Pair<Int, Int>> {
        val ch = HashMap<Long, Int>()
        val gr = HashMap<Long, Int>()
        readableDatabase.rawQuery("SELECT playlist_id, COUNT(*) FROM channels GROUP BY playlist_id", null).use { c ->
            while (c.moveToNext()) ch[c.getLong(0)] = c.getInt(1)
        }
        readableDatabase.rawQuery("SELECT playlist_id, COUNT(*) FROM groups GROUP BY playlist_id", null).use { c ->
            while (c.moveToNext()) gr[c.getLong(0)] = c.getInt(1)
        }
        val out = HashMap<Long, Pair<Int, Int>>()
        for (id in ch.keys + gr.keys) out[id] = (ch[id] ?: 0) to (gr[id] ?: 0)
        return out
    }

    // ---------- groups / channels ----------

    fun groups(playlistId: Long, includeHidden: Boolean = false): List<Group> {
        val out = mutableListOf<Group>()
        readableDatabase.rawQuery(
            "SELECT id, playlist_id, name, sort, hidden FROM groups WHERE playlist_id=?" +
                (if (includeHidden) "" else " AND hidden=0") + " ORDER BY sort, name",
            arrayOf(playlistId.toString())
        ).use { c ->
            while (c.moveToNext()) out += Group(c.getLong(0), c.getLong(1), c.getString(2), c.getInt(3), c.getInt(4) == 1)
        }
        return out
    }

    fun channels(
        playlistId: Long,
        groupId: Long? = null,
        favoritesOnly: Boolean = false,
        includeHidden: Boolean = false,
    ): List<Channel> {
        val sb = StringBuilder(
            "SELECT id, playlist_id, group_id, num, name, logo, stream_url, tvg_id, favorite, " +
                "catchup_mode, catchup_days, catchup_source, archive_minutes, hidden FROM channels WHERE playlist_id=?"
        )
        val args = mutableListOf(playlistId.toString())
        if (!includeHidden) sb.append(" AND hidden=0")
        if (groupId != null) {
            sb.append(" AND group_id=?")
            args += groupId.toString()
        }
        if (favoritesOnly) {
            // «Избранное» — отмеченные ★ плюс чаще всего просматриваемые (статистика), максимум 10;
            // первый — самый частый просмотр.
            val vc = viewCounts().toMap()
            val ms = viewMs().toMap()
            return channels(playlistId, null, favoritesOnly = false, includeHidden = includeHidden)
                .filter { it.favorite || (vc[it.name] ?: 0) > 0 }
                .sortedWith(
                    compareByDescending<Channel> { ms[it.name] ?: 0L }
                        .thenByDescending { vc[it.name] ?: 0 }
                        .thenByDescending { it.favorite }
                        .thenBy { it.num }
                )
                .take(FAV_MAX)
        }
        sb.append(" ORDER BY num, name")
        val out = mutableListOf<Channel>()
        readableDatabase.rawQuery(sb.toString(), args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                out += Channel(
                    id = c.getLong(0), playlistId = c.getLong(1), groupId = c.getLong(2),
                    num = c.getInt(3), name = c.getString(4), logo = c.getString(5),
                    streamUrl = c.getString(6), tvgId = c.getString(7), favorite = c.getInt(8) == 1,
                    catchupMode = c.getString(9), catchupDays = c.getInt(10),
                    catchupSource = c.getString(11), archiveMinutes = c.getInt(12),
                    hidden = c.getInt(13) == 1
                )
            }
        }
        return out
    }

    fun channelById(id: Long): Channel? {
        readableDatabase.rawQuery(
            "SELECT id, playlist_id, group_id, num, name, logo, stream_url, tvg_id, favorite, " +
                "catchup_mode, catchup_days, catchup_source, archive_minutes FROM channels WHERE id=?",
            arrayOf(id.toString())
        ).use { c ->
            if (!c.moveToNext()) return null
            return Channel(
                id = c.getLong(0), playlistId = c.getLong(1), groupId = c.getLong(2),
                num = c.getInt(3), name = c.getString(4), logo = c.getString(5),
                streamUrl = c.getString(6), tvgId = c.getString(7), favorite = c.getInt(8) == 1,
                catchupMode = c.getString(9), catchupDays = c.getInt(10),
                catchupSource = c.getString(11), archiveMinutes = c.getInt(12)
            )
        }
    }

    fun setFavorite(channelId: Long, fav: Boolean) {
        val v = ContentValues()
        v.put("favorite", if (fav) 1 else 0)
        writableDatabase.update("channels", v, "id=?", arrayOf(channelId.toString()))
    }

    /**
     * Замена каналов плейлиста. Избранное переносится по имени канала (плейлисты
     * обновляются, id меняются). Возвращает число каналов.
     */
    fun channelByName(playlistId: Long, name: String): Channel? {
        if (name.isBlank()) return null
        readableDatabase.rawQuery(
            "SELECT id, playlist_id, group_id, num, name, logo, stream_url, tvg_id, favorite, " +
                "catchup_mode, catchup_days, catchup_source, archive_minutes FROM channels " +
                "WHERE playlist_id=? AND name=? ORDER BY id LIMIT 1",
            arrayOf(playlistId.toString(), name)
        ).use { c ->
            if (!c.moveToNext()) return null
            return Channel(
                id = c.getLong(0), playlistId = c.getLong(1), groupId = c.getLong(2),
                num = c.getInt(3), name = c.getString(4), logo = c.getString(5),
                streamUrl = c.getString(6), tvgId = c.getString(7), favorite = c.getInt(8) == 1,
                catchupMode = c.getString(9), catchupDays = c.getInt(10),
                catchupSource = c.getString(11), archiveMinutes = c.getInt(12)
            )
        }
    }

    fun replaceChannels(playlistId: Long, parsed: List<ParsedChannel>): Int {
        val db = writableDatabase
        db.beginTransaction()
        try {
            // Избранные имена до перезаписи
            val favNames = mutableSetOf<String>()
            val hiddenNames = mutableSetOf<String>()
            db.rawQuery("SELECT name FROM channels WHERE playlist_id=? AND favorite=1", arrayOf(playlistId.toString()))
                .use { c -> while (c.moveToNext()) favNames += c.getString(0) }
            db.rawQuery("SELECT name FROM channels WHERE playlist_id=? AND hidden=1", arrayOf(playlistId.toString()))
                .use { c -> while (c.moveToNext()) hiddenNames += c.getString(0) }
            val hiddenGroups = mutableSetOf<String>()
            db.rawQuery("SELECT name FROM groups WHERE playlist_id=? AND hidden=1", arrayOf(playlistId.toString()))
                .use { c -> while (c.moveToNext()) hiddenGroups += c.getString(0) }

            // Порядок и переименования групп: пользователь мог переставить группы и переименовать
            // их — обновление плейлиста не должно это сбрасывать. Ключ — исходное имя из плейлиста.
            class OldG(val name: String, val sort: Int, val userSort: Int, val hidden: Boolean)
            val oldByKey = HashMap<String, OldG>()
            var maxSort = -1
            db.rawQuery(
                "SELECT name, src_name, sort, user_sort, hidden FROM groups WHERE playlist_id=?",
                arrayOf(playlistId.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0)
                    val src = c.getString(1).ifBlank { name }
                    val sort = c.getInt(2)
                    if (sort > maxSort) maxSort = sort
                    oldByKey[src] = OldG(name, sort, c.getInt(3), c.getInt(4) == 1)
                    oldByKey.putIfAbsent(name, oldByKey[src]!!)
                }
            }
            val usersSorted = oldByKey.values.any { it.userSort == 1 }

            // Пользовательский порядок каналов внутри групп: num, назначенный «Выше/Ниже».
            val oldChByKey = HashMap<String, Pair<Int, Int>>()   // группа + имя → num, user_sort
            db.rawQuery(
                "SELECT c.name, c.num, c.user_sort, IFNULL(g.src_name,''), IFNULL(g.name,'') " +
                    "FROM channels c LEFT JOIN groups g ON g.id=c.group_id WHERE c.playlist_id=?",
                arrayOf(playlistId.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val src = c.getString(3).ifBlank { c.getString(4) }
                    oldChByKey[src + "\u0001" + c.getString(0)] = c.getInt(1) to c.getInt(2)
                }
            }

            // Старые каналы запоминаем вместе с программами: их не удаляем, а переносим на новые id
            // (иначе при ошибке сети EPG-программа исчезает до следующей загрузки).
            val oldChannels = ArrayList<Triple<Long, String, String>>()   // id, stream_url, tvg_id|name
            var maxOldId = 0L
            var maxOldGroup = 0L
            db.rawQuery("SELECT id, stream_url, tvg_id, name FROM channels WHERE playlist_id=?", arrayOf(playlistId.toString()))
                .use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        if (id > maxOldId) maxOldId = id
                        oldChannels += Triple(id, c.getString(1) ?: "", (c.getString(2) ?: "") + "|" + (c.getString(3) ?: ""))
                    }
                }
            db.rawQuery("SELECT id FROM groups WHERE playlist_id=?", arrayOf(playlistId.toString()))
                .use { c -> while (c.moveToNext()) { val id = c.getLong(0); if (id > maxOldGroup) maxOldGroup = id } }

            // Новые строки вставляются до удаления старых — их id заведомо больше, перенос программ не путается.
            val groupIds = HashMap<String, Long>()
            val newByUrl = HashMap<String, Long>()
            val newByKey = HashMap<String, Long>()
            var sort = maxSort + 1
            val usedSort = HashSet<Int>()
            parsed.forEachIndexed { idx, ch ->
                val gid = groupIds.getOrPut(ch.group) {
                    val old = oldByKey[ch.group]
                    val gv = ContentValues()
                    gv.put("playlist_id", playlistId)
                    // переименованная пользователем группа сохраняет своё имя
                    gv.put("name", old?.name?.takeIf { it.isNotBlank() } ?: ch.group)
                    gv.put("src_name", ch.group)
                    // если порядок задан пользователем — оставляем его, иначе порядок из плейлиста
                    val srt = if (usersSorted && old != null && usedSort.add(old.sort)) old.sort else sort++
                    gv.put("sort", srt)
                    gv.put("hidden", if (old?.hidden == true || ch.group in hiddenGroups) 1 else 0)
                    gv.put("user_sort", if (old?.userSort == 1) 1 else 0)
                    db.insertOrThrow("groups", null, gv)
                }
                val v = ContentValues()
                v.put("playlist_id", playlistId)
                v.put("group_id", gid)
                val oc = oldChByKey[ch.group + "\u0001" + ch.name]
                v.put("num", oc?.first ?: if (ch.num > 0) ch.num else idx + 1)
                v.put("user_sort", oc?.second ?: 0)
                v.put("name", ch.name)
                v.put("logo", ch.logo)
                v.put("stream_url", ch.streamUrl)
                v.put("tvg_id", ch.tvgId)
                v.put("favorite", if (ch.name in favNames) 1 else 0)
                v.put("catchup_mode", ch.catchupMode)
                v.put("catchup_days", ch.catchupDays)
                v.put("catchup_source", ch.catchupSource)
                v.put("archive_minutes", ch.archiveMinutes)
                v.put("hidden", if (ch.name in hiddenNames) 1 else 0)
                val newId = db.insertOrThrow("channels", null, v)
                if (newId > 0) {
                    if (ch.streamUrl.isNotBlank()) newByUrl.putIfAbsent(ch.streamUrl, newId)
                    newByKey.putIfAbsent((ch.tvgId ?: "") + "|" + ch.name, newId)
                }
            }

            // Программы: тем же каналам (по stream_url, затем tvg_id+имя) — новый channel_id,
            // исчезнувшим каналам — удаление.
            val upd = db.compileStatement("UPDATE programs SET channel_id=? WHERE channel_id=?")
            val del = db.compileStatement("DELETE FROM programs WHERE channel_id=?")
            for ((oldId, url, key) in oldChannels) {
                val nid = newByUrl[url] ?: newByKey[key]
                if (nid != null) {
                    if (nid != oldId) {
                        upd.clearBindings(); upd.bindLong(1, nid); upd.bindLong(2, oldId); upd.executeUpdateDelete()
                    }
                } else {
                    del.clearBindings(); del.bindLong(1, oldId); del.executeUpdateDelete()
                }
            }

            // Старые каналы и группы (все с id <= maxOld…) удаляем после переноса.
            if (maxOldId > 0) db.delete("channels", "playlist_id=? AND id<=?", arrayOf(playlistId.toString(), maxOldId.toString()))
            if (maxOldGroup > 0) db.delete("groups", "playlist_id=? AND id<=?", arrayOf(playlistId.toString(), maxOldGroup.toString()))
            db.setTransactionSuccessful()
            return parsed.size
        } finally {
            db.endTransaction()
        }
    }

    /** Разовое обновление флагов архива (tvg-rec) без перезаписи каналов и программ. */
    fun updateCatchup(playlistId: Long, parsed: List<ParsedChannel>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            parsed.forEach { ch ->
                if (ch.archiveMinutes <= 0 && ch.catchupMode.isBlank() && ch.catchupSource.isBlank()) return@forEach
                val v = ContentValues()
                v.put("catchup_mode", ch.catchupMode)
                v.put("catchup_days", ch.catchupDays)
                v.put("catchup_source", ch.catchupSource)
                v.put("archive_minutes", ch.archiveMinutes)
                db.update(
                    "channels", v, "playlist_id=? AND stream_url=?",
                    arrayOf(playlistId.toString(), ch.streamUrl)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- EPG ----------

    fun programCount(playlistId: Long): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM programs p JOIN channels c ON c.id=p.channel_id WHERE c.playlist_id=?",
            arrayOf(playlistId.toString())
        ).use { c -> return if (c.moveToNext()) c.getInt(0) else 0 }
    }

    /** Сколько передач ещё актуальны (конец в будущем) — «источник дал свежую программу». */
    fun livePrograms(playlistId: Long, now: Long = System.currentTimeMillis()): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM programs p JOIN channels c ON c.id=p.channel_id " +
                "WHERE c.playlist_id=? AND p.end_utc>?",
            arrayOf(playlistId.toString(), now.toString())
        ).use { c -> return if (c.moveToNext()) c.getInt(0) else 0 }
    }

    /** Логотипы из EPG: пишем только тем каналам, у которых логотипа ещё нет. */
    fun fillLogos(map: Map<Long, String>) {
        if (map.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement("UPDATE channels SET logo=? WHERE id=? AND (logo IS NULL OR logo='')")
            for ((id, url) in map) {
                st.clearBindings()
                st.bindString(1, url)
                st.bindLong(2, id)
                st.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clearPrograms(playlistId: Long) {
        writableDatabase.delete(
            "programs", "channel_id IN (SELECT id FROM channels WHERE playlist_id=?)",
            arrayOf(playlistId.toString())
        )
    }

    /**
     * Черновая таблица телепрограммы: новая программа пишется сюда, пока старая ещё в programs.
     * Транзакция на весь разбор XMLTV не нужна — иначе все чтения программ ждут блокировку.
     */
    fun createProgramsStaging() {
        val db = writableDatabase
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS programs_new(channel_id INTEGER NOT NULL, start_utc INTEGER NOT NULL, " +
                "end_utc INTEGER NOT NULL, title TEXT NOT NULL DEFAULT '', desc TEXT NOT NULL DEFAULT '')"
        )
        db.delete("programs_new", null, null)
    }

    /** Атомарно заменяет программу в диапазоне новой программы; более старые передачи (архив) остаются. */
    fun swapPrograms(playlistId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cutoff = db.rawQuery("SELECT MIN(start_utc) FROM programs_new", null).use { c ->
                if (c.moveToNext() && !c.isNull(0)) c.getLong(0) else Long.MIN_VALUE
            }
            if (cutoff == Long.MIN_VALUE) {
                // в черновике нет ни одной передачи: старую программу не трогаем
                db.setTransactionSuccessful()
                return
            } else {
                // старые передачи до начала нового расписания не трогаем — иначе каждый
                // рефреш EPG стирал бы историю и листать назад было бы некуда
                db.delete(
                    "programs",
                    "channel_id IN (SELECT id FROM channels WHERE playlist_id=?) AND start_utc >= ?",
                    arrayOf(playlistId.toString(), cutoff.toString())
                )
            }
            db.execSQL(
                "INSERT INTO programs(channel_id, start_utc, end_utc, title, desc) " +
                    "SELECT channel_id, start_utc, end_utc, title, desc FROM programs_new"
            )
            // старьё глубже 14 суток (архив максимум 7 дн., гид — 3 сут.) чистим, чтобы БД не росла вечно
            val keepFrom = System.currentTimeMillis() - 14L * 86_400_000L
            db.delete(
                "programs",
                "channel_id IN (SELECT id FROM channels WHERE playlist_id=?) AND end_utc < ?",
                arrayOf(playlistId.toString(), keepFrom.toString())
            )
            db.delete("programs_new", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Программы для списка каналов в окне [from, to). */
    fun programsFor(channelIds: List<Long>, from: Long, to: Long): Map<Long, List<Program>> {
        val out = HashMap<Long, MutableList<Program>>()
        if (channelIds.isEmpty()) return out
        val ids = channelIds.joinToString(",")
        readableDatabase.rawQuery(
            "SELECT channel_id, start_utc, end_utc, title, desc FROM programs " +
                "WHERE channel_id IN ($ids) AND end_utc > $from AND start_utc < $to ORDER BY start_utc",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val p = Program(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4))
                out.getOrPut(p.channelId) { mutableListOf() } += p
            }
        }
        return out
    }

    fun currentProgram(channelId: Long, now: Long): Program? {
        readableDatabase.rawQuery(
            "SELECT channel_id, start_utc, end_utc, title, desc FROM programs " +
                "WHERE channel_id=? AND start_utc<=? AND end_utc>? ORDER BY start_utc LIMIT 1",
            arrayOf(channelId.toString(), now.toString(), now.toString())
        ).use { c ->
            if (!c.moveToNext()) return null
            return Program(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4))
        }
    }

    /** Предыдущая передача канала до времени before (переход в начало архива). */
        /** Разово склеивает дубли-обрывки телепрограммы в уже загруженной базе.
     *  Потоково: в памяти только текущая группа и список склеек (тысячи), а не все 200+ тыс. передач. */
    fun mergeAdjacentPrograms(): Int {
        val re = Regex("[^a-zа-я0-9]")
        fun key(t: String) = re.replace(t.lowercase().replace("ё", "е"), "")
        val db = writableDatabase
        runCatching { db.execSQL("DROP TABLE IF EXISTS programs_m") }
        val del = ArrayList<Long>()
        val updSE = ArrayList<LongArray>()   // rowid, start, end
        val updDesc = ArrayList<String>()
        var total = 0
        var merged = 0
        var has = false
        var gRow = -1L
        var cCh = -1L; var cS = 0L; var cE = 0L
        var cK = ""; var cD = ""
        var gMerged = false
        fun closeGroup() {
            if (!has) return
            if (gMerged) {
                updSE += longArrayOf(gRow, cS, cE)
                updDesc += cD
            }
            has = false
        }
        db.rawQuery(
            "SELECT rowid, channel_id, start_utc, end_utc, title, desc FROM programs ORDER BY channel_id, start_utc",
            null
        ).use { c ->
            while (c.moveToNext()) {
                total += 1
                val rid = c.getLong(0)
                val ch = c.getLong(1); val st = c.getLong(2); val en = c.getLong(3)
                val t = c.getString(4) ?: ""; val d = c.getString(5) ?: ""
                val k = key(t)
                if (has && cCh == ch && cK == k && st <= cE + 60_000L && st >= cE - 120_000L &&
                    minOf(cE - cS, en - st) <= 15 * 60_000L
                ) {
                    if (st < cS) cS = st
                    if (en > cE) cE = en
                    if (d.length > cD.length) cD = d
                    del += rid
                    gMerged = true
                    merged += 1
                } else {
                    closeGroup()
                    gRow = rid; cCh = ch; cS = st; cE = en; cK = k; cD = d; has = true; gMerged = false
                }
            }
        }
        closeGroup()
        if (merged == 0) return 0
        db.beginTransaction()
        try {
            del.forEach { rid ->
                db.execSQL("DELETE FROM programs WHERE rowid=?", arrayOf(rid.toString()))
            }
            updSE.forEachIndexed { idx, a ->
                db.execSQL(
                    "UPDATE programs SET start_utc=?, end_utc=?, desc=? WHERE rowid=?",
                    arrayOf(a[1].toString(), a[2].toString(), updDesc[idx], a[0].toString())
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        android.util.Log.i("drtsTV", "epg merge: total=$total merged=$merged")
        return merged
    }

    fun prevProgram(channelId: Long, before: Long): Program? {
        readableDatabase.rawQuery(
            "SELECT channel_id, start_utc, end_utc, title, desc FROM programs " +
                "WHERE channel_id=? AND start_utc<? ORDER BY start_utc DESC LIMIT 1",
            arrayOf(channelId.toString(), before.toString())
        ).use { c ->
            if (!c.moveToNext()) return null
            return Program(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4))
        }
    }

    fun nextProgram(channelId: Long, now: Long): Program? {
        readableDatabase.rawQuery(
            "SELECT channel_id, start_utc, end_utc, title, desc FROM programs " +
                "WHERE channel_id=? AND start_utc>? ORDER BY start_utc LIMIT 1",
            arrayOf(channelId.toString(), now.toString())
        ).use { c ->
            if (!c.moveToNext()) return null
            return Program(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4))
        }
    }

    /** Каналы плейлиста для сопоставления с XMLTV: (id, tvg_id, name). */
    fun channelKeys(playlistId: Long): List<Triple<Long, String, String>> {
        val out = mutableListOf<Triple<Long, String, String>>()
        readableDatabase.rawQuery(
            "SELECT id, tvg_id, name FROM channels WHERE playlist_id=?",
            arrayOf(playlistId.toString())
        ).use { c ->
            while (c.moveToNext()) out += Triple(c.getLong(0), c.getString(1), c.getString(2))
        }
        return out
    }

    fun insertPrograms(rows: List<Program>, table: String = "programs") {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement(
                "INSERT INTO $table(channel_id, start_utc, end_utc, title, desc) VALUES(?,?,?,?,?)"
            )
            rows.forEach { p ->
                st.clearBindings()
                st.bindLong(1, p.channelId)
                st.bindLong(2, p.start)
                st.bindLong(3, p.end)
                st.bindString(4, p.title)
                st.bindString(5, p.desc)
                st.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Текущая передача для каждого канала (пачкой, для списка каналов). */
    fun currentPrograms(channelIds: List<Long>, now: Long): Map<Long, Program> {
        val out = HashMap<Long, Program>()
        if (channelIds.isEmpty()) return out
        channelIds.chunked(400).forEach { part ->
            val ids = part.joinToString(",")
            readableDatabase.rawQuery(
                "SELECT channel_id, start_utc, end_utc, title, desc FROM programs " +
                    "WHERE channel_id IN ($ids) AND start_utc<=? AND end_utc>? ORDER BY channel_id, start_utc",
                arrayOf(now.toString(), now.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val p = Program(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4))
                    if (!out.containsKey(p.channelId)) out[p.channelId] = p
                }
            }
        }
        return out
    }

    /** Число каналов: всего, в избранном и по группам. */
    // ---------- редактор каналов и групп ----------

    fun setChannelHidden(id: Long, hidden: Boolean) {
        val v = ContentValues(); v.put("hidden", if (hidden) 1 else 0)
        writableDatabase.update("channels", v, "id=?", arrayOf(id.toString()))
    }

    fun setGroupHidden(id: Long, hidden: Boolean) {
        val v = ContentValues(); v.put("hidden", if (hidden) 1 else 0)
        writableDatabase.update("groups", v, "id=?", arrayOf(id.toString()))
    }

    fun renameGroup(id: Long, name: String) {
        val v = ContentValues(); v.put("name", name)
        writableDatabase.update("groups", v, "id=?", arrayOf(id.toString()))
    }

    /** Переставить канал выше/ниже внутри его группы (пересчитываем num по порядку). */
    fun moveChannel(ch: Channel, up: Boolean) {
        val ids = ArrayList<Long>()
        val nums = ArrayList<Int>()
        readableDatabase.rawQuery(
            "SELECT id, num FROM channels WHERE playlist_id=? AND group_id=? ORDER BY num, name",
            arrayOf(ch.playlistId.toString(), ch.groupId.toString())
        ).use { c -> while (c.moveToNext()) { ids += c.getLong(0); nums += c.getInt(1) } }
        val i = ids.indexOf(ch.id)
        if (i < 0) return
        val j = if (up) i - 1 else i + 1
        if (j !in ids.indices) return
        val order = ids.toMutableList()
        val tmp = order[i]; order[i] = order[j]; order[j] = tmp
        val base = nums.minOrNull() ?: 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            order.forEachIndexed { k, id ->
                val v = ContentValues(); v.put("num", base + k); v.put("user_sort", 1)
                db.update("channels", v, "id=?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Переставить группу выше/ниже (пересчитываем sort). */
    fun moveGroup(g: Group, up: Boolean) {
        val ids = ArrayList<Long>()
        val sorts = ArrayList<Int>()
        readableDatabase.rawQuery(
            "SELECT id, sort FROM groups WHERE playlist_id=? ORDER BY sort, name",
            arrayOf(g.playlistId.toString())
        ).use { c -> while (c.moveToNext()) { ids += c.getLong(0); sorts += c.getInt(1) } }
        val i = ids.indexOf(g.id)
        if (i < 0) return
        val j = if (up) i - 1 else i + 1
        if (j !in ids.indices) return
        val order = ids.toMutableList()
        val tmp = order[i]; order[i] = order[j]; order[j] = tmp
        val base = sorts.minOrNull() ?: 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            order.forEachIndexed { k, id ->
                val v = ContentValues(); v.put("sort", base + k); v.put("user_sort", 1)
                db.update("groups", v, "id=?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun groupStats(playlistId: Long): GroupStats {
        var total = 0
        val per = HashMap<Long, Int>()
        readableDatabase.rawQuery(
            "SELECT group_id, COUNT(*) FROM channels WHERE playlist_id=? AND hidden=0 GROUP BY group_id",
            arrayOf(playlistId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val n = c.getInt(1)
                per[c.getLong(0)] = n
                total += n
            }
        }
        // «Избранное» — то же правило, что и в самом списке избранного:
        // отмеченные ★ плюс каналы с историей просмотров, не больше FAV_MAX
        val vc = viewCounts().toMap()
        var fav = 0
        readableDatabase.rawQuery(
            "SELECT name, favorite FROM channels WHERE playlist_id=? AND hidden=0",
            arrayOf(playlistId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                if (c.getInt(1) == 1 || (vc[c.getString(0)] ?: 0) > 0) fav++
            }
        }
        if (fav > FAV_MAX) fav = FAV_MAX
        return GroupStats(total, fav, per)
    }
    // ---------- статистика просмотров каналов (для «Избранного») ----------
    fun bumpView(name: String, at: Long = System.currentTimeMillis()) {
        // без UPSERT: на Android 9 SQLite 3.22 не понимает ON CONFLICT
        runCatching {
            val d = writableDatabase
            d.execSQL("INSERT OR IGNORE INTO views(name, cnt, last_at) VALUES(?, 0, 0)", arrayOf(name))
            d.execSQL("UPDATE views SET cnt = cnt + 1, last_at = ? WHERE name = ?", arrayOf(at.toString(), name))
        }.onFailure { android.util.Log.w("drtsTV", "bumpView error: $it") }
    }

    /** Время просмотра канала: прибавляем накопленные миллисекунды. */
    fun addViewMs(name: String, ms: Long) {
        if (ms <= 0) return
        runCatching {
            val d = writableDatabase
            d.execSQL("INSERT OR IGNORE INTO views(name, cnt, last_at, ms) VALUES(?, 0, 0, 0)", arrayOf(name))
            d.execSQL("UPDATE views SET ms = ms + ? WHERE name = ?", arrayOf(ms.toString(), name))
            val day = System.currentTimeMillis() / 86_400_000L
            d.execSQL("INSERT OR IGNORE INTO days(name, day, ms) VALUES(?, ?, 0)", arrayOf(name, day.toString()))
            d.execSQL("UPDATE days SET ms = ms + ? WHERE name = ? AND day = ?", arrayOf(ms.toString(), name, day.toString()))
        }.onFailure { android.util.Log.w("drtsTV", "addViewMs error: $it") }
    }

    /** Сбой воспроизведения канала (ошибка потока / переподключение). */
    fun addFail(name: String, kind: String = "") {
        if (name.isBlank()) return
        runCatching {
            writableDatabase.execSQL(
                "INSERT INTO fails(name, at, kind) VALUES(?, ?, ?)",
                arrayOf(name, System.currentTimeMillis().toString(), kind)
            )
        }.onFailure { android.util.Log.w("drtsTV", "addFail error: $it") }
    }

    /** Экран статистики: по каналу — сессии, время (мс), последний просмотр, сбои. */
    fun statsRows(): List<StatRow> {
        val fails = HashMap<String, Int>()
        runCatching {
            readableDatabase.rawQuery("SELECT name, COUNT(*) FROM fails GROUP BY name", null).use { c ->
                while (c.moveToNext()) fails[c.getString(0)] = c.getInt(1)
            }
        }
        val out = ArrayList<StatRow>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT name, cnt, ms, last_at FROM views ORDER BY ms DESC, cnt DESC", null
            ).use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0)
                    out += StatRow(n, c.getInt(1), c.getLong(2), c.getLong(3), fails[n] ?: 0)
                }
            }
        }
        return out
    }

    /** Время просмотра по дням за последние [daysN] дней: имя канала → список мс по дням (от старого к новому). */
    fun daysMs(daysN: Int = 14): Map<String, LongArray> {
        val today = System.currentTimeMillis() / 86_400_000L
        val from = today - daysN + 1
        val map = HashMap<String, LongArray>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT name, day, ms FROM days WHERE day >= ?", arrayOf(from.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0)
                    val idx = (c.getLong(1) - from).toInt()
                    if (idx in 0 until daysN) {
                        val arr = map.getOrPut(n) { LongArray(daysN) }
                        arr[idx] += c.getLong(2)
                    }
                }
            }
        }
        return map
    }

    /** Сбои по дням за последние [daysN] дней: имя канала → счётчики по дням. */
    fun failDays(daysN: Int = 14): Map<String, IntArray> {
        val today = System.currentTimeMillis() / 86_400_000L
        val from = today - daysN + 1
        val map = HashMap<String, IntArray>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT name, at FROM fails WHERE at >= ?", arrayOf((from * 86_400_000L).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0)
                    val idx = (c.getLong(1) / 86_400_000L - from).toInt()
                    if (idx in 0 until daysN) {
                        val arr = map.getOrPut(n) { IntArray(daysN) }
                        arr[idx] += 1
                    }
                }
            }
        }
        return map
    }

    /** Восстановление из бэкапа: playlists, views, fails (дополняем/заменяем). */
    /** Каналы со звёздочкой (ручное избранное) — по названиям, для синхронизации между ТВ. */
    fun favNames(): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery("SELECT DISTINCT name FROM channels WHERE favorite=1", null).use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        return out
    }

    /** Заменить ручное избранное набором названий каналов. */
    fun setFavorites(names: Collection<String>) {
        val db2 = writableDatabase
        db2.beginTransaction()
        try {
            db2.execSQL("UPDATE channels SET favorite=0")
            for (n in names) db2.execSQL("UPDATE channels SET favorite=1 WHERE name=?", arrayOf(n))
            db2.setTransactionSuccessful()
        } finally {
            db2.endTransaction()
        }
    }

    fun restorePlaylists(arr: org.json.JSONArray) {
        val d = writableDatabase
        d.beginTransaction()
        try {
            val cols = d.rawQuery("PRAGMA table_info(playlists)", null).use { c ->
                val l = ArrayList<String>()
                while (c.moveToNext()) l += c.getString(1)
                l
            }
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val v = ContentValues()
                cols.forEach { col -> if (o.has(col)) v.put(col, o.optString(col, "")) }
                // id из чужой базы ничего не значит: тем же плейлистом считаем совпадение по
                // виду + адресу/хосту + логину, тогда обновляем его, а не подменяем чужой id
                val kind = o.optString("kind", "")
                val url = o.optString("url", "")
                val host = o.optString("host", "")
                val user = o.optString("user_name", "")
                val same = if (kind == "XTREAM" || host.isNotBlank()) {
                    d.rawQuery(
                        "SELECT id FROM playlists WHERE kind = ? AND (host = ? OR url = ?) AND user_name = ? LIMIT 1",
                        arrayOf(kind, host, url, user)
                    )
                } else {
                    d.rawQuery("SELECT id FROM playlists WHERE kind = ? AND url = ? LIMIT 1", arrayOf(kind, url))
                }.use { c -> if (c.moveToNext()) c.getLong(0) else null }
                if (same != null) {
                    v.remove("id")
                    d.update("playlists", v, "id = ?", arrayOf(same.toString()))
                } else {
                    v.remove("id")
                    d.insertOrThrow("playlists", null, v)
                }
            }
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
    }

    fun restoreViews(arr: org.json.JSONArray) {
        val d = writableDatabase
        d.beginTransaction()
        try {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val n = o.optString("name", "")
                if (n.isBlank()) continue
                val cnt = o.optInt("cnt", 0)
                val ms = o.optLong("ms", 0L)
                val last = o.optLong("last_at", 0L)
                d.execSQL("INSERT OR IGNORE INTO views(name, cnt, last_at, ms) VALUES(?, 0, 0, 0)", arrayOf(n))
                // числа — числами: в SQLite MAX(100, '5') = '5' (TEXT всегда «больше»)
                d.execSQL("UPDATE views SET cnt = MAX(cnt, ?), ms = MAX(ms, ?), last_at = MAX(last_at, ?) WHERE name = ?",
                    arrayOf<Any>(cnt, ms, last, n))
            }
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
    }

    /** Имя канала → время просмотра в мс. */
    fun viewMs(): List<Pair<String, Long>> {
        val out = ArrayList<Pair<String, Long>>()
        runCatching {
            readableDatabase.rawQuery("SELECT name, ms FROM views ORDER BY ms DESC", null).use { c ->
                while (c.moveToNext()) out += c.getString(0) to c.getLong(1)
            }
        }
        return out
    }

    /** Имя канала → доля времени просмотра в процентах от общего времени. */
    fun viewShare(): Map<String, Int> {
        val rows = viewMs()
        val total = rows.sumOf { it.second }
        if (total <= 0L) return emptyMap()
        val m = HashMap<String, Int>()
        rows.forEach { (n, ms) ->
            if (ms > 0) m[n] = ((ms * 100.0) / total).toInt().coerceAtLeast(1)
        }
        return m
    }

    /** Имя канала → сколько раз смотрели (по убыванию частоты). */
    fun viewCounts(): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        runCatching {
            readableDatabase.rawQuery("SELECT name, cnt FROM views ORDER BY cnt DESC, last_at DESC", null).use { c ->
                while (c.moveToNext()) out += c.getString(0) to c.getInt(1)
            }
        }
        return out
    }

    /** Все строки playlists в JSON (для бэкапа настроек). */
    fun playlistsJson(): org.json.JSONArray {
        val arr = org.json.JSONArray()
        runCatching {
            readableDatabase.rawQuery("SELECT * FROM playlists ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    val o = org.json.JSONObject()
                    for (i in 0 until c.columnCount) o.put(c.getColumnName(i), c.getString(i) ?: "")
                    arr.put(o)
                }
            }
        }
        return arr
    }

    companion object {
        const val FAV_MAX = 10

        @Volatile private var inst: Db? = null

        /** Один экземпляр на процесс: иначе два пула соединений и «database is locked». */
        fun get(ctx: Context): Db = inst ?: synchronized(this) {
            inst ?: Db(ctx.applicationContext).also { inst = it }
        }
    }

}

/** Строка статистики канала. */
data class StatRow(val name: String, val cnt: Int, val ms: Long, val lastAt: Long, val fails: Int)

/** Счётчики каналов для меню групп. */
data class GroupStats(val total: Int, val favorites: Int, val perGroup: Map<Long, Int>)
