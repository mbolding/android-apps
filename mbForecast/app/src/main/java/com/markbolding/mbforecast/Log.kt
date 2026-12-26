package com.markbolding.mbforecast

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.TreeMap

/** The whole log: what each evening's forecast said, and what the airport measured. */
class Log(val forecasts: TreeMap<LocalDate, Evening>, val actuals: TreeMap<LocalDate, Vals>)

/** The current day in Standard Time, which is how the log counts days. */
fun standardNow(): LocalDateTime = LocalDateTime.now(ZoneOffset.UTC).minusHours(6)

/**
 * The past year ships in assets. Anything newer is fetched from the Iowa Environmental Mesonet's
 * archive when the app is opened, however long it's been, and kept in two files of the same format.
 */
object Store {
    private const val HOST = "https://mesonet.agron.iastate.edu/cgi-bin"
    private const val AGENT = "mbForecast (Android app)"

    fun load(ctx: Context): Log {
        val log = Log(TreeMap(), TreeMap())
        for (name in listOf("forecasts.csv", "actuals.csv")) {
            val shipped = ctx.assets.open(name).bufferedReader().use { it.readLines() }
            val file = File(ctx.filesDir, name)
            val own = if (file.exists()) file.readLines() else emptyList()
            if (name == "forecasts.csv") {
                readForecasts(shipped, log)
                readForecasts(own, log)
            } else {
                readActuals(shipped, log)
                readActuals(own, log)
            }
        }
        return log
    }

    private fun vals(p: List<String>, i: Int) =
        Vals(p[i].toIntOrNull(), p[i + 1].toIntOrNull(), p[i + 2].toIntOrNull(), p[i + 3].toIntOrNull(),
            p.getOrNull(i + 4)?.let { Sky.read(it) }, p.getOrNull(i + 5)?.let { Sky.read(it) })

    private fun readForecasts(lines: List<String>, log: Log) {
        lines.map { it.split(',') }.filter { it.size >= 7 }.groupBy { it[0] }.forEach { (d, rows) ->
            // Files saved by 0.1 have no sky. The shipped copy of the same forecast does, so it stays.
            val had = log.forecasts[LocalDate.parse(d)]
            if (rows[0].size == 7 && had != null && had.issued >= LocalDateTime.parse(rows[0][1])) return@forEach
            log.forecasts[LocalDate.parse(d)] =
                Evening(LocalDateTime.parse(rows[0][1]), rows.associate { LocalDate.parse(it[2]) to vals(it, 3) })
        }
    }

    private fun readActuals(lines: List<String>, log: Log) {
        for (l in lines) {
            val p = l.split(',')
            if (p.size < 5) continue
            val d = LocalDate.parse(p[0])
            log.actuals[d] = vals(p, 1).over(log.actuals[d])
        }
    }

    private fun s(v: Vals) = listOf(v.low, v.high, v.night, v.day, v.nightSky, v.daySky).joinToString(",") { it?.toString() ?: "" }

    private fun save(ctx: Context, log: Log) {
        write(ctx, "forecasts.csv", log.forecasts.entries.joinToString("") { (d, e) ->
            e.days.entries.joinToString("") { (t, v) -> "$d,${e.issued},$t,${s(v)}\n" }
        })
        write(ctx, "actuals.csv", log.actuals.entries.joinToString("") { (d, v) -> "$d,${s(v)}\n" })
    }

    /** Written beside the old file and swapped in, so a crash can't leave half a log. */
    private fun write(ctx: Context, name: String, text: String) {
        val tmp = File(ctx.filesDir, "$name.new")
        tmp.writeText(text)
        if (!tmp.renameTo(File(ctx.filesDir, name))) throw IOException("could not save $name")
    }

    /** Text at an address, or null if the archive says it has nothing for it. */
    private fun get(path: String): String? {
        val c = URL("$HOST/$path").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 45_000
            c.setRequestProperty("User-Agent", AGENT)
            val code = c.responseCode
            if (code == 404) return null
            if (code != 200) throw IOException("the archive answered $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /**
     * Fetch what's missing since [lastCheck]. The day before it is fetched again, because the forecast
     * held for it may have been replaced later that evening. Saves whatever arrived even if a later
     * request fails. [progress] gets the number of days still to fetch.
     */
    fun update(ctx: Context, lastCheck: LocalDate?, progress: (Int) -> Unit): Log {
        val log = load(ctx)
        val today = standardNow().toLocalDate()
        val newest = log.forecasts.lastKey()
        val start = minOf(newest, lastCheck ?: newest, today).minusDays(1)
        try {
            var d = start
            while (d <= today) {
                progress((today.toEpochDay() - d.toEpochDay()).toInt() + 1)
                // Noon to 8 PM Standard Time is 18Z to 02Z.
                val text = get("afos/retrieve.py?pil=PFMBMX&sdate=${d}T18:00Z&edate=${d.plusDays(1)}T02:00Z&limit=9999&fmt=text")
                if (text != null) Parse.evenings(text)[d]?.let { e ->
                    val coming = e.days.filterKeys { it > d && it <= d.plusDays(7) }
                    if (coming.isNotEmpty()) log.forecasts[d] = Evening(e.issued, coming)
                }
                d = d.plusDays(1)
            }
            // A few days back as well, since late reports can fill a gap.
            val text = get(
                "request/asos.py?station=BHM&data=metar&sts=${start.minusDays(3)}T00:00Z&ets=${today.plusDays(2)}T00:00Z" +
                    "&tz=Etc/UTC&format=onlycomma&missing=M&trace=T&report_type=3&report_type=4"
            ) ?: throw IOException("the archive had no airport readings")
            val rows = text.lines().drop(1).mapNotNull { l ->
                val p = l.split(',', limit = 3)
                if (p.size == 3) LocalDateTime.parse(p[1].replace(' ', 'T')) to p[2] else null
            }
            for ((day, v) in Parse.observe(rows)) if (!v.empty) log.actuals[day] = v.over(log.actuals[day])
        } finally {
            save(ctx, log)
        }
        return log
    }
}
