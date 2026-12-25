package com.markbolding.mbforecast

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.TreeMap

// Reading the two sources. Plain Kotlin with no Android in it, so it can be run on a computer
// and compared with tools/build_history.py. The rules must match: change both together.
// Every time here is UTC. "Standard Time" is UTC minus six hours all year, as the Weather Service uses.

/** Low and high in °F, and rain for the night ending that morning and for the day.
 *  Rain is a chance in percent in a forecast, and hundredths of an inch in a reading. */
data class Vals(val low: Int?, val high: Int?, val night: Int?, val day: Int?) {
    val empty get() = low == null && high == null && night == null && day == null
    fun over(old: Vals?) = if (old == null) this
    else Vals(low ?: old.low, high ?: old.high, night ?: old.night, day ?: old.day)
}

/** One evening's forecast: when it was issued and what it said about each coming day. */
class Evening(val issued: LocalDateTime, val days: Map<LocalDate, Vals>)

object Parse {
    private const val PLACE = "Birmingham-Jefferson AL"
    private val ISSUED = Regex("""^(\d{1,2})(\d\d) ([AP])M (C[DS]T) \w{3} (\w{3}) +(\d+) (\d{4})""")
    private val DATE = Regex("""(\d\d)/(\d\d)/(\d\d)""")
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private fun offset(zone: String) = if (zone == "CDT") 5L else 6L

    /** One Point Forecast Matrices product, or null if Birmingham isn't in it or it doesn't add up. */
    fun forecast(product: String): Evening? {
        val all = product.lines()
        val from = all.indexOfFirst { it.startsWith(PLACE) }
        if (from < 0) return null
        val lines = all.drop(from).takeWhile { !it.startsWith("$$") }.map { it.trimEnd() }
        val issued = lines.take(6).firstNotNullOfOrNull { ISSUED.find(it) }?.destructured?.let { (h, m, ap, z, mon, d, y) ->
            val month = MONTHS.indexOf(mon) + 1
            if (month == 0) return null
            LocalDateTime.of(y.toInt(), month, d.toInt(), h.toInt() % 12 + (if (ap == "P") 12 else 0), m.toInt()).plusHours(offset(z))
        } ?: return null

        val out = TreeMap<LocalDate, Array<Int?>>()
        var cols = HashMap<Int, LocalDateTime>()     // the character a column ends at -> its time
        var last: LocalDateTime? = null
        var firstDate: LocalDate? = null
        var firstHour: Long? = null                  // the first column's local hour, as UTC hours past local midnight
        for (l in lines) {
            when {
                l.startsWith("Date") && firstDate == null ->
                    firstDate = DATE.find(l)?.destructured?.let { (m, d, y) -> LocalDate.of(2000 + y.toInt(), m.toInt(), d.toInt()) }
                l.matches(Regex("""C[DS]T \dhrly.*""")) && firstHour == null ->
                    firstHour = (Regex("""hrly +(\d\d)""").find(l)?.groupValues?.get(1)?.toLong() ?: return null) + offset(l.take(3))
                l.matches(Regex("""UTC \dhrly.*""")) -> {
                    cols = HashMap()
                    for (t in Regex("""\d\d""").findAll(l, 10)) {
                        val h = t.value.toInt()
                        val before = last
                        val at = if (before == null) {
                            val a = (firstDate ?: return null).atStartOfDay().plusHours(firstHour ?: return null)
                            if (a.hour != h || Duration.between(a, issued).abs() > Duration.ofHours(6)) return null
                            a
                        } else {
                            before.plusHours(((h - before.hour + 24) % 24).let { if (it == 0) 24 else it }.toLong())
                        }
                        last = at
                        cols[t.range.last + 1] = at
                    }
                }
                l.startsWith("Min/Max") || l.startsWith("Max/Min") || l.startsWith("PoP 12hr") -> {
                    val i = if (l.startsWith("PoP")) 2 else 0
                    for (t in Regex("""-?\d+""").findAll(l, 8)) {
                        val at = cols[t.range.last + 1] ?: continue
                        // A value at 12Z belongs to the night ending that morning, one at 00Z to the day just finished.
                        when (at.hour) {
                            12 -> out.getOrPut(at.toLocalDate()) { arrayOfNulls(4) }[i] = t.value.toInt()
                            0 -> out.getOrPut(at.toLocalDate().minusDays(1)) { arrayOfNulls(4) }[i + 1] = t.value.toInt()
                        }
                    }
                }
            }
        }
        return Evening(issued, out.mapValues { (_, v) -> Vals(v[0], v[1], v[2], v[3]) })
    }

    /** The last forecast issued from noon to 8 PM Standard Time, for each day in a batch of products. */
    fun evenings(text: String): Map<LocalDate, Evening> {
        val best = TreeMap<LocalDate, Evening>()
        for (p in text.split('\u0001')) {
            val e = forecast(p) ?: continue
            val local = e.issued.minusHours(6)
            if (local.hour !in 12..19) continue
            val had = best[local.toLocalDate()]
            if (had == null || e.issued > had.issued) best[local.toLocalDate()] = e
        }
        return best
    }

    private val TEMP = Regex("""\bT([01])(\d{3})[01]\d{3}\b""")
    private val RAIN = Regex("""\bP(\d{4})\b""")
    private val MAX6 = Regex(""" 1([01])(\d{3})(?= |$)""")
    private val MIN6 = Regex(""" 2([01])(\d{3})(?= |$)""")

    /** Tenths of a degree C, as an airport report writes them, to hundredths of a degree F. */
    private fun f(m: MatchResult) = (if (m.groupValues[1] == "1") -1 else 1) * m.groupValues[2].toInt() * 18 + 3200

    /** Airport reports to daily values, over the same hours the forecast is for. */
    fun observe(rows: List<Pair<LocalDateTime, String>>): Map<LocalDate, Vals> {
        val temps = TreeMap<LocalDateTime, Int>()
        val hourly = HashMap<LocalDateTime, Int>()
        val max6 = HashMap<LocalDateTime, Int>()
        val min6 = HashMap<LocalDateTime, Int>()
        for ((t, metar) in rows) {
            val rmk = metar.substringAfter(" RMK ", "")
            TEMP.find(rmk)?.let { temps[t] = f(it) }
            if (t.minute != 53) continue    // the hourly report; a special one just after it starts the next hour's rain
            val end = t.withMinute(0).plusHours(1)
            if ("PNO" !in rmk && "AO2" in rmk) hourly[end] = RAIN.find(rmk)?.groupValues?.get(1)?.toInt() ?: 0
            if (end.hour % 6 == 0) {
                MAX6.find(rmk)?.let { max6[end] = f(it) }
                MIN6.find(rmk)?.let { min6[end] = f(it) }
            }
        }
        val out = TreeMap<LocalDate, Vals>()
        if (temps.isEmpty()) return out
        val stop = temps.lastKey().plusMinutes(10)

        fun extreme(a: LocalDateTime, b: LocalDateTime, groups: Map<LocalDateTime, Int>, sign: Int): Int? {
            val inside = temps.subMap(a, true, b, true)
            val hours = inside.keys.filter { it.minute >= 50 }.map { it.withMinute(0) }.toSet().size
            if (hours < Duration.between(a, b).toHours() - 2) return null
            var best = inside.values.maxOf { it * sign }
            for ((e, v) in groups.toSortedMap()) {
                val s = e.minusHours(6)
                if (e <= a || s >= b) continue
                val spill = temps.subMap(s.minusMinutes(10), true, e, true).filterKeys { it < a || it > b }.values.map { it * sign }
                // A six-hour extreme that reaches outside the window counts only if the extra hours can't own it.
                if ((s >= a && e <= b) || (spill.isNotEmpty() && spill.max() < best)) best = maxOf(best, v * sign)
            }
            return Math.floorDiv(best * sign + 50, 100)
        }

        /** Hundredths of an inch in twelve hours. Every hour has to have reported: counting only the rain
         *  that was seen, and dropping the dry spells with a gap, would make it look wetter than it was. */
        fun rain(end: LocalDateTime): Int? {
            val hs = (0L..11L).map { hourly[end.minusHours(it)] }
            return if (null in hs) null else hs.sumOf { it ?: 0 }
        }

        var d = temps.firstKey().toLocalDate()
        while (d.atTime(14, 0) <= stop) {
            val m = d.atStartOfDay()
            val dayDone = m.plusHours(25) <= stop
            out[d] = Vals(
                low = extreme(m.plusHours(1), m.plusHours(14), min6, -1),
                high = if (dayDone) extreme(m.plusHours(13), m.plusHours(25), max6, 1) else null,
                night = rain(m.plusHours(12)),
                day = if (dayDone) rain(m.plusHours(24)) else null,
            )
            d = d.plusDays(1)
        }
        return out
    }
}
