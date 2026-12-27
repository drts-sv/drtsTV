package com.drts.tv.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

/** XMLTV EPG: потоковый разбор, сопоставление каналов по tvg-id и по имени. */
object Epg {
    data class Result(val programs: Int, val matchedChannels: Int)

    private fun parseTime(s: String?): Long {
        val t = s?.trim().orEmpty()
        if (t.length < 8 || !t[0].isDigit()) return 0
        return try {
            val digits = t.takeWhile { it.isDigit() }
            if (digits.length < 8) return 0
            val y = digits.substring(0, 4).toInt()
            val mo = digits.substring(4, 6).toInt()
            val d = digits.substring(6, 8).toInt()
            val h = if (digits.length >= 10) digits.substring(8, 10).toInt() else 0
            val mi = if (digits.length >= 12) digits.substring(10, 12).toInt() else 0
            val se = if (digits.length >= 14) digits.substring(12, 14).toInt() else 0
            var tzMin = 0
            val rest = t.substring(digits.length).trim()
            if (rest.length >= 5 && (rest[0] == '+' || rest[0] == '-')) {
                val sign = if (rest[0] == '-') -1 else 1
                val hh = rest.substring(1, 3).toIntOrNull() ?: 0
                val mm = if (rest.length >= 5) rest.substring(3, 5).toIntOrNull() ?: 0 else 0
                tzMin = sign * (hh * 60 + mm)
            }
            val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"), Locale.US)
            cal.clear()
            cal.set(y, mo - 1, d, h, mi, se)
            cal.timeInMillis - tzMin * 60000L
        } catch (e: Exception) {
            0
        }
    }

    private val cleanRe = Regex("[^a-zа-я0-9]")

    private fun normName(s: String) = s.lowercase().replace("ё", "е").replace(cleanRe, "")

    private val qualityRe = Regex("""(?i)\b(hd|fhd|uhd|4k|sd|orig|fullhd|hq|lq|1080|720|50|60|hevc|h265|h264)\b""")
    private val bracketRe = Regex("""\([^)]*\)|\[[^]]*]""")

    /** Ключи сопоставления: полное нормализованное имя + имя без качества/пометок. */
    private fun strippedKey(s: String) = normName(qualityRe.replace(bracketRe.replace(s, " "), " "))

    private class Def(val id: String, val names: List<String>, val icon: String)

    /**
     * Один EPG-канал -> список каналов плейлиста. Каждый канал плейлиста получает
     * ровно один EPG-канал (сначала tvg-id, затем точное имя, затем имя без качества),
     * чтобы дубли/региональные версии в XMLTV не смешивались в одной колонке.
     */
    private fun buildMapping(
        defs: List<Def>,
        channelKeys: List<Triple<Long, String, String>>,
    ): Pair<HashMap<String, List<Long>>, HashMap<Long, String>> {
        val byId = HashMap<String, Def>()
        val exact = HashMap<String, ArrayList<Def>>()
        val keyed = HashMap<String, ArrayList<Def>>()
        for (d in defs) {
            if (d.id.isNotBlank()) byId.putIfAbsent(d.id.lowercase(), d)
            for (n in d.names) {
                val nn = normName(n)
                if (nn.isNotEmpty()) {
                    val l = exact.getOrPut(nn) { ArrayList(1) }
                    if (l.none { it.id == d.id }) l += d
                }
                val kk = strippedKey(n)
                if (kk.isNotEmpty()) {
                    val l = keyed.getOrPut(kk) { ArrayList(1) }
                    if (l.none { it.id == d.id }) l += d
                }
            }
        }
        val byEpg = HashMap<String, MutableList<Long>>()
        val icons = HashMap<Long, String>()
        for ((pid, tvgId, name) in channelKeys) {
            val pn = normName(name)
            val pk = strippedKey(name)
            var chosen: Def? = if (tvgId.isNotBlank()) byId[tvgId.lowercase()] else null
            if (chosen == null) {
                val ce = exact[pn]
                chosen = ce?.firstOrNull { d -> d.names.any { it.trim().equals(name.trim(), ignoreCase = true) } }
                    ?: ce?.firstOrNull()
            }
            if (chosen == null) {
                val ck = keyed[pk]
                chosen = ck?.firstOrNull { d -> d.names.any { normName(it) == pk } } ?: ck?.firstOrNull()
            }
            if (chosen != null) {
                byEpg.getOrPut(chosen.id) { mutableListOf() } += pid
                if (chosen.icon.isNotBlank()) icons[pid] = chosen.icon
            }
        }
        return HashMap<String, List<Long>>(byEpg) to icons
    }

    /** Поток с подсчётом прочитанных байтов: отдаёт процент готовности (0..100). */
    private class PercentStream(
        private val inner: java.io.InputStream,
        private val total: Long,
        private val onPercent: (Int) -> Unit,
    ) : java.io.InputStream() {
        private var count = 0L
        private var last = -1
        private fun tick() {
            if (total <= 0) return
            val p = ((count * 100) / total).toInt().coerceIn(0, 100)
            if (p != last) { last = p; onPercent(p) }
        }
        override fun read(): Int {
            val b = inner.read()
            if (b >= 0) { count += 1; tick() }
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = inner.read(b, off, len)
            if (n > 0) { count += n; tick() }
            return n
        }
        override fun available(): Int = inner.available()
        override fun close() = inner.close()
    }

    /**
     * Читает XMLTV из потока и пишет программы в базу батчами.
     * @param channelKeys (channelId, tvgId, name) — каналы плейлиста.
     * @param totalBytes размер файла (для процента готовности), 0 — не считать.
     */
    fun loadInto(
        ins: java.io.InputStream,
        channelKeys: List<Triple<Long, String, String>>,
        db: Db,
        onProgress: (Int) -> Unit = {},
        totalBytes: Long = 0,
        onPercent: (Int) -> Unit = {},
        insert: (List<Program>) -> Unit = { db.insertPrograms(it) },
    ): Result {
        val src: java.io.InputStream = if (totalBytes > 0) PercentStream(ins, totalBytes, onPercent) else ins
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(src, null)

        val now = System.currentTimeMillis()
        val from = now - 1L * 24 * 3600 * 1000
        val to = now + 3L * 24 * 3600 * 1000
        val batch = ArrayList<Program>(2000)
        var total = 0
        val matched = HashSet<Long>()

        var event = parser.eventType
        val defs = ArrayList<Def>()
        var curChannelId = ""
        val curDisplayNames = ArrayList<String>()
        var curIcon = ""
        var inChannel = false
        var mapping: HashMap<String, List<Long>>? = null
        var icons: HashMap<Long, String> = HashMap()
        var progStart = 0L
        var progEnd = 0L
        val progTitles = ArrayList<String>()
        val progDescs = ArrayList<String>()
        var progChannel = ""
        var inTitle = false
        var inDesc = false

        fun flush() {
            if (batch.size >= 2000) {
                insert(batch); total += batch.size; batch.clear(); onProgress(total)
            }
        }

        // EPG-источник отдаёт одну передачу кусками: запись «на 1 минуту» с тем же названием
        // рядом с полной записью. Склеиваем такие соседние куски в одну передачу.
        class Pending(val key: String, val title: String, var start: Long, var end: Long, var desc: String)
        val pending = HashMap<String, Pending>()

        fun emit(key: String, p: Pending) {
            if (p.end <= from || p.start >= to) return
            val ids = mapping?.get(key) ?: return
            if (ids.isEmpty()) return
            ids.forEach { cid ->
                batch += Program(cid, p.start, p.end, p.title, p.desc)
                matched += cid
            }
            flush()
        }

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "channel" -> {
                        inChannel = true
                        curChannelId = parser.getAttributeValue(null, "id").orEmpty()
                        curDisplayNames.clear()
                        curIcon = ""
                    }
                    "display-name" -> if (inChannel) {
                        val dn = parser.nextText().trim()
                        if (dn.isNotEmpty()) curDisplayNames += dn
                    }
                    "icon" -> if (inChannel) {
                        curIcon = parser.getAttributeValue(null, "src").orEmpty()
                    }
                    "programme" -> {
                        if (mapping == null) {
                            val (m, ic) = buildMapping(defs, channelKeys)
                            mapping = m; icons = ic
                            defs.clear()
                        }
                        progStart = parseTime(parser.getAttributeValue(null, "start"))
                        progEnd = parseTime(parser.getAttributeValue(null, "stop"))
                        progChannel = parser.getAttributeValue(null, "channel").orEmpty()
                        progTitles.clear(); progDescs.clear()
                    }
                    "title" -> inTitle = true
                    "desc" -> inDesc = true
                }
                XmlPullParser.TEXT -> {
                    if (inTitle) progTitles += parser.text.trim()
                    if (inDesc) progDescs += parser.text.trim()
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "channel" -> {
                        inChannel = false
                        if (curChannelId.isNotBlank()) {
                            defs += Def(curChannelId, curDisplayNames.toList(), curIcon)
                        }
                    }
                    "title" -> inTitle = false
                    "desc" -> inDesc = false
                    "programme" -> {
                        if (progStart > 0 && progEnd > progStart && progChannel.isNotBlank() &&
                            mapping?.containsKey(progChannel) == true) {
                            val title = progTitles.joinToString(" ").trim()
                            val desc = progDescs.joinToString(" ").trim()
                            val key = normName(title)
                            val prev = pending[progChannel]
                            val adjacent = prev != null && key == prev.key &&
                                progStart <= prev.end + 60_000L && progStart >= prev.end - 120_000L &&
                                minOf(prev.end - prev.start, progEnd - progStart) <= 15 * 60_000L
                            if (adjacent && prev != null) {
                                if (progStart < prev.start) prev.start = progStart
                                if (progEnd > prev.end) prev.end = progEnd
                                if (desc.length > prev.desc.length) prev.desc = desc
                            } else {
                                if (prev != null) emit(progChannel, prev)
                                pending[progChannel] = Pending(key, title, progStart, progEnd, desc)
                            }
                            flush()
                        }
                    }
                }
            }
            event = parser.next()
        }
        pending.forEach { (k, p) -> emit(k, p) }
        pending.clear()
        if (batch.isNotEmpty()) { insert(batch); total += batch.size; onProgress(total) }
        if (icons.isNotEmpty()) {
            try { db.fillLogos(icons) } catch (e: Exception) { android.util.Log.w("drtsTV", "logos: ${e.message}") }
        }
        return Result(total, matched.size)
    }
}
