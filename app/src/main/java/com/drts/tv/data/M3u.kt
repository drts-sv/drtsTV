package com.drts.tv.data

/** Разбор M3U-плейлиста: #EXTINF атрибуты, #EXTGRP, catchup-атрибуты, url-tvg из шапки. */
object M3u {
    private val attrRe = Regex("""([A-Za-z][A-Za-z0-9_-]*)="([^"]*)"""")

    /** Индекс первой запятой вне кавычек (конец атрибутов EXTINF). */
    private fun titleComma(line: String): Int {
        var inQ = false
        for (i in line.indices) {
            val ch = line[i]
            if (ch == '"') inQ = !inQ
            else if (ch == ',' && !inQ) return i
        }
        return -1
    }

    fun parse(text: String): ParsedPlaylist {
        val channels = mutableListOf<ParsedChannel>()
        var header = emptyMap<String, String>()
        var pending: Map<String, String>? = null
        var pendingName = ""
        var pendingGroup = ""
        var extgrp = ""
        var auto = 0

        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim().removePrefix("\uFEFF")
            if (line.isEmpty()) return@forEach
            if (line.startsWith("#EXTM3U")) {
                header = attrRe.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            } else if (line.startsWith("#EXTINF")) {
                val attrs = attrRe.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                // разделитель — первая запятая вне кавычек: в названии могут быть свои запятые
                val comma = titleComma(line)
                pendingName = if (comma >= 0) line.substring(comma + 1).trim() else ""
                pending = attrs
                pendingGroup = ""
                extgrp = ""
            } else if (line.startsWith("#EXTGRP:")) {
                extgrp = line.removePrefix("#EXTGRP:").trim()
            } else if (line.startsWith("#")) {
                // прочие директивы игнорируем
            } else {
                val attrs = pending
                // строка-адрес без EXTINF — тоже канал (плейлист из одних ссылок)
                if (attrs == null) {
                    auto++
                    channels += ParsedChannel(
                        group = extgrp.ifBlank { "Без группы" }, num = auto,
                        name = "Канал $auto", logo = "", streamUrl = line
                    )
                } else if (attrs != null) {
                    auto++
                    val name = pendingName.ifBlank { attrs["tvg-name"].orEmpty().ifBlank { "Канал $auto" } }
                    val group = attrs["group-title"].orEmpty().ifBlank { extgrp }.ifBlank { "Без группы" }
                    val num = attrs["tvg-chno"]?.toIntOrNull() ?: auto
                    // tvg-rec="N" (дни архива) — так архив отдают панели вроде myprovider/ilook
                    val recDays = attrs["tvg-rec"]?.toIntOrNull() ?: 0
                    val cDays = attrs["catchup-days"]?.toIntOrNull() ?: recDays
                    val cMode = attrs["catchup"].orEmpty().ifBlank {
                        if (cDays > 0 || attrs["catchup-source"].orEmpty().isNotBlank()) "append" else ""
                    }
                    channels += ParsedChannel(
                        group = group,
                        num = num,
                        name = name,
                        logo = attrs["tvg-logo"].orEmpty(),
                        streamUrl = line,
                        tvgId = attrs["tvg-id"].orEmpty(),
                        catchupMode = cMode,
                        catchupDays = cDays,
                        catchupSource = attrs["catchup-source"].orEmpty(),
                        archiveMinutes = if (cDays > 0) cDays * 1440 else 0,
                    )
                }
                pending = null
            }
        }
        // Провайдеры называют атрибут по-разному.
        val epg = (header["url-tvg"] ?: header["x-tvg-url"] ?: header["tvg-url"] ?: header["epg-url"] ?: "")
            .split(',')?.firstOrNull()?.trim().orEmpty()
        return ParsedPlaylist(channels = channels, epgUrl = epg, header = header)
    }
}
