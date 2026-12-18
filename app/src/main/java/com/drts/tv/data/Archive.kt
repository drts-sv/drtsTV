package com.drts.tv.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ссылки на архив (catch-up) для прошедшей передачи: несколько вариантов, плеер пробует по очереди. */
object Archive {
    fun available(ch: Channel): Boolean =
        ch.archiveMinutes > 0 || ch.catchupSource.isNotBlank() || ch.catchupMode.isNotBlank()

    /** Передача уже прошла и ещё попадает в окно архива канала. */
    fun inWindow(ch: Channel, progEnd: Long, now: Long): Boolean {
        if (!available(ch) || progEnd > now) return false
        if (ch.catchupDays > 0) return progEnd >= now - ch.catchupDays * 86_400_000L
        if (ch.archiveMinutes > 0) return progEnd >= now - ch.archiveMinutes * 60_000L
        return true
    }

    fun urls(pl: Playlist, ch: Channel, prog: Program): List<String> {
        if (!available(ch)) return emptyList()
        if (prog.end > System.currentTimeMillis()) return emptyList()
        val out = LinkedHashSet<String>()
        val startSec = prog.start / 1000
        val endSec = prog.end / 1000
        val nowSec = System.currentTimeMillis() / 1000
        val durMin = ((prog.end - prog.start) / 60000).toInt().coerceAtLeast(1)

        if (pl.kind == "XTREAM" || ch.catchupMode.equals("xtream", true)) {
            val sid = ch.streamUrl.substringAfterLast('/').substringBefore('.').substringBefore('?')
            val base = pl.host.trimEnd('/')
            val u = enc(pl.user)
            val p = enc(pl.pass)
            out += Xtream.timeshiftUrl(base, pl.user, pl.pass, sid, startSec, durMin, m3u8 = false)
            out += Xtream.timeshiftUrl(base, pl.user, pl.pass, sid, startSec, durMin, m3u8 = true)
            val arch = if (ch.archiveMinutes > 0) ch.archiveMinutes else durMin
            out += Xtream.timeshiftUrl(base, pl.user, pl.pass, sid, startSec, arch, m3u8 = false)
            val dt = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US).format(Date(prog.start))
            out += "$base/timeshift/$u/$p/$durMin/$dt/$sid.ts"
        }

        val src = ch.catchupSource
        if (src.isNotBlank()) {
            if (src.contains("\${") || src.contains("\$(")) {
                out += src
                    .replace("\${start}", startSec.toString())
                    .replace("\${end}", endSec.toString())
                    .replace("\${duration}", durMin.toString())
                    .replace("\${lutc}", nowSec.toString())
                    .replace("\${utc}", nowSec.toString())
                    .replace("{start}", startSec.toString())
                    .replace("{end}", endSec.toString())
            } else {
                out += src
            }
        } else if (ch.streamUrl.isNotBlank() && pl.kind != "XTREAM") {
            // catchup="append": ?utc=start&lutc=now&duration=минуты (arnica/ilook-панели отдают окно архива)
            val sep = if (ch.streamUrl.contains("?")) "&" else "?"
            out += ch.streamUrl + sep + "utc=$startSec&lutc=$nowSec&duration=$durMin"
        }
        return out.toList()
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
}
