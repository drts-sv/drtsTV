package com.drts.tv.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Локальная база: плейлисты, группы, каналы, EPG. Без Room — один файл, ручной SQL. */
class Db(context: Context) : SQLiteOpenHelper(context.applicationContext, "drts_tv.db", null, 2) {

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
                sort INTEGER NOT NULL DEFAULT 0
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
                archive_minutes INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_ch_pl ON channels(playlist_id)")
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Только дополняем схему: телепрограмма большая, пересоздавать таблицы дорого.
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE playlists ADD COLUMN tag TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE playlists ADD COLUMN epg_pl_url TEXT NOT NULL DEFAULT ''") }
        }
        db.execSQL("DROP TABLE IF EXISTS programs_new")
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
        return writableDatabase.insert("playlists", null, v)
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

    fun groups(playlistId: Long): List<Group> {
        val out = mutableListOf<Group>()
        readableDatabase.rawQuery(
            "SELECT id, playlist_id, name, sort FROM groups WHERE playlist_id=? ORDER BY sort, name",
            arrayOf(playlistId.toString())
        ).use { c ->
            while (c.moveToNext()) out += Group(c.getLong(0), c.getLong(1), c.getString(2), c.getInt(3))
        }
        return out
    }

    fun channels(
        playlistId: Long,
        groupId: Long? = null,
        favoritesOnly: Boolean = false,
    ): List<Channel> {
        val sb = StringBuilder(
            "SELECT id, playlist_id, group_id, num, name, logo, stream_url, tvg_id, favorite, " +
                "catchup_mode, catchup_days, catchup_source, archive_minutes FROM channels WHERE playlist_id=?"
        )
        val args = mutableListOf(playlistId.toString())
        if (groupId != null) {
            sb.append(" AND group_id=?")
            args += groupId.toString()
        }
        if (favoritesOnly) sb.append(" AND favorite=1")
        sb.append(" ORDER BY num, name")
        val out = mutableListOf<Channel>()
        readableDatabase.rawQuery(sb.toString(), args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                out += Channel(
                    id = c.getLong(0), playlistId = c.getLong(1), groupId = c.getLong(2),
                    num = c.getInt(3), name = c.getString(4), logo = c.getString(5),
                    streamUrl = c.getString(6), tvgId = c.getString(7), favorite = c.getInt(8) == 1,
                    catchupMode = c.getString(9), catchupDays = c.getInt(10),
                    catchupSource = c.getString(11), archiveMinutes = c.getInt(12)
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
            db.rawQuery("SELECT name FROM channels WHERE playlist_id=? AND favorite=1", arrayOf(playlistId.toString()))
                .use { c -> while (c.moveToNext()) favNames += c.getString(0) }

            db.delete("programs", "channel_id IN (SELECT id FROM channels WHERE playlist_id=?)", arrayOf(playlistId.toString()))
            db.delete("channels", "playlist_id=?", arrayOf(playlistId.toString()))
            db.delete("groups", "playlist_id=?", arrayOf(playlistId.toString()))

            val groupIds = HashMap<String, Long>()
            var sort = 0
            parsed.forEachIndexed { idx, ch ->
                val gid = groupIds.getOrPut(ch.group) {
                    val gv = ContentValues()
                    gv.put("playlist_id", playlistId)
                    gv.put("name", ch.group)
                    gv.put("sort", sort++)
                    db.insert("groups", null, gv)
                }
                val v = ContentValues()
                v.put("playlist_id", playlistId)
                v.put("group_id", gid)
                v.put("num", if (ch.num > 0) ch.num else idx + 1)
                v.put("name", ch.name)
                v.put("logo", ch.logo)
                v.put("stream_url", ch.streamUrl)
                v.put("tvg_id", ch.tvgId)
                v.put("favorite", if (ch.name in favNames) 1 else 0)
                v.put("catchup_mode", ch.catchupMode)
                v.put("catchup_days", ch.catchupDays)
                v.put("catchup_source", ch.catchupSource)
                v.put("archive_minutes", ch.archiveMinutes)
                db.insert("channels", null, v)
            }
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

    /** Атомарно заменяет старую программу новой из programs_new. */
    fun swapPrograms(playlistId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(
                "programs", "channel_id IN (SELECT id FROM channels WHERE playlist_id=?)",
                arrayOf(playlistId.toString())
            )
            db.execSQL(
                "INSERT INTO programs(channel_id, start_utc, end_utc, title, desc) " +
                    "SELECT channel_id, start_utc, end_utc, title, desc FROM programs_new"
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
                "WHERE channel_id=? AND start_utc<=? AND end_utc>? LIMIT 1",
            arrayOf(channelId.toString(), now.toString(), now.toString())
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
                    "WHERE channel_id IN ($ids) AND start_utc<=? AND end_utc>?",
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
    fun groupStats(playlistId: Long): GroupStats {
        var total = 0
        var fav = 0
        val per = HashMap<Long, Int>()
        readableDatabase.rawQuery(
            "SELECT group_id, COUNT(*), SUM(favorite) FROM channels WHERE playlist_id=? GROUP BY group_id",
            arrayOf(playlistId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val n = c.getInt(1)
                per[c.getLong(0)] = n
                total += n
                fav += c.getInt(2)
            }
        }
        return GroupStats(total, fav, per)
    }
}

/** Счётчики каналов для меню групп. */
data class GroupStats(val total: Int, val favorites: Int, val perGroup: Map<Long, Int>)
