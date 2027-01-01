package com.drts.tv.data

import org.json.JSONArray
import org.json.JSONObject

/** Xtream Codes API: категории + live-потоки, архивные поля, EPG-ссылка. */
object Xtream {
    private fun api(host: String, user: String, pass: String, extra: String = ""): String {
        val base = host.trimEnd('/').let { if (it.startsWith("http")) it else "http://$it" }
        return "$base/player_api.php?username=${enc(user)}&password=${enc(pass)}$extra"
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    fun epgUrl(host: String, user: String, pass: String): String {
        val base = host.trimEnd('/').let { if (it.startsWith("http")) it else "http://$it" }
        return "$base/xmltv.php?username=${enc(user)}&password=${enc(pass)}"
    }

    /** Проверка доступа: вернуть строку-приветствие (статус, число каналов) либо бросить ошибку. */
    fun probe(host: String, user: String, pass: String): Playlist {
        val j = JSONObject(Net.getText(api(host, user, pass)))
        val ui = j.optJSONObject("user_info") ?: JSONObject()
        if (ui.optString("auth").let { it == "0" }) error("Логин или пароль неверны")
        if (ui.optString("status").let { it.isNotBlank() && it != "Active" && it != "Trial" && it != "Enabled" }) {
            error("Статус аккаунта: ${ui.optString("status")}")
        }
        val base = host.trimEnd('/').let { if (it.startsWith("http")) it else "http://$it" }
        // пояс сервера — нужен для ссылок архива формата timeshift/yyyy-MM-dd:HH-mm
        j.optJSONObject("server_info")?.let { si ->
            Archive.rememberTz(base, user, if (si.isNull("timezone")) "" else si.optString("timezone"))
        }
        return Playlist(
            kind = "XTREAM", name = "$user@${base.removePrefix("http://").removePrefix("https://")}",
            host = base, user = user, pass = pass, epgUrl = epgUrl(host, user, pass)
        )
    }

    fun parse(host: String, user: String, pass: String): ParsedPlaylist {
        val base = host.trimEnd('/').let { if (it.startsWith("http")) it else "http://$it" }
        val cats = HashMap<String, String>()
        JSONArray(Net.getText(api(host, user, pass, "&action=get_live_categories"))).let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                cats[o.optString("category_id")] = o.optString("category_name").ifBlank { "Без группы" }
            }
        }
        val out = mutableListOf<ParsedChannel>()
        JSONArray(Net.getText(api(host, user, pass, "&action=get_live_streams"))).let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("stream_id")
                // JSON null даёт строку "null" — проверяем isNull
                val name = str(o, "name").ifBlank { "Канал $id" }
                val group = cats[str(o, "category_id")].orEmpty().ifBlank { "Без группы" }
                val num = o.optString("num").toIntOrNull() ?: (i + 1)
                val archive = o.optString("tv_archive").let { it == "1" || it == "true" }
                val archDays = o.optString("tv_archive_duration").toIntOrNull() ?: 0
                out += ParsedChannel(
                    group = group,
                    num = num,
                    name = name,
                    logo = str(o, "stream_icon"),
                    streamUrl = "$base/live/${enc(user)}/${enc(pass)}/$id.m3u8",
                    tvgId = str(o, "epg_channel_id"),
                    catchupMode = if (archive && archDays > 0) "xtream" else "",
                    catchupDays = if (archive) archDays else 0,
                    catchupSource = "",
                    archiveMinutes = if (archive) archDays * 1440 else 0,
                )
            }
        }
        return ParsedPlaylist(
            channels = out,
            epgUrl = epgUrl(host, user, pass),
            header = mapOf("xtream_host" to base, "xtream_user" to user, "xtream_pass" to pass),
        )
    }

    /** Строковое поле JSON: null → "" (optString вернул бы "null"). */
    private fun str(o: org.json.JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k)

    /** Ссылка на архивный слот: длительность в минутах от начала передачи, startUtc — секунды epoch. */
    fun timeshiftUrl(host: String, user: String, pass: String, streamId: String, startUtcSec: Long, minutes: Int, m3u8: Boolean = false): String {
        val base = host.trimEnd('/').let { if (it.startsWith("http")) it else "http://$it" }
        val ext = if (m3u8) "m3u8" else "ts"
        return "$base/timeshift/${enc(user)}/${enc(pass)}/$minutes/$startUtcSec/$streamId.$ext"
    }
}
