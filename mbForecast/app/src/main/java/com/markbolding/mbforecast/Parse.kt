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
data class Vals(
    val low: Int?, val high: Int?, val night: Int?, val day: Int?,
    val nightSky: Sky? = null, val daySky: Sky? = null,
) {
    val empty get() = low == null && high == null && night == null && day == null && nightSky == null && daySky == null
    fun over(old: Vals?) = if (old == null) this
    else Vals(low ?: old.low, high ?: old.high, night ?: old.night, day ?: old.day, nightSky ?: old.nightSky, daySky ?: old.daySky)
}

/** Twelve hours of sky: the average cloud cover in percent, and what falls if anything does:
 *  'r' rain, 't' thunderstorms, 's' snow, 'i' ice or a mix. Written "60t" in the files. */
data class Sky(val cover: Int?, val falls: Char?) {
    override fun toString() = "${cover ?: ""}${falls ?: ""}"

    companion object {
        fun read(s: String): Sky? {
            val cover = s.takeWhile { it.isDigit() }.toIntOrNull()
            val falls = s.lastOrNull()?.takeIf { it in "rtsi" }
            return if (cover == null && falls == null) null else Sky(cover, falls)
        }
    }
}

/** One evening's forecast: when it was issued and what it said about each coming day. */
class Evening(val issued: LocalDateTime, val days: Map<LocalDate, Vals>)

object Parse {
    private const val PLACE = "Birmingham-Jefferson AL"
    private val ISSUED = Regex("""^(\d{1,2})(\d\d) ([AP])M (C[DS]T) \w{3} (\w{3}) +(\d+) (\d{4})""")
    private val DATE = Regex("""(\d\d)/(\d\d)/(\d\d)""")
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    /** Cloud codes, as the middle of the range each one stands for. */
    private val CLOUDS = mapOf("CL" to 2, "FW" to 15, "SC" to 37, "B1" to 60, "B2" to 78, "OV" to 94)
    private val WET = mapOf(
        "Rain shwrs" to 'r', "Rain" to 'r', "Drizzle" to 'r', "Sprinkles" to 'r', "Tstms" to 't',
        "Snow" to 's', "Snowshwrs" to 's', "Flurries" to 's', "Sleet" to 'i', "Frzg rain" to 'i', "Frzg drzl" to 'i',
    )

    /** One letter for everything in the list. */
    private fun falls(kinds: Set<Char>): Char? = when {
        't' in kinds -> 't'
        'i' in kinds || ('s' in kinds && 'r' in kinds) -> 'i'
        's' in kinds -> 's'
        'r' in kinds -> 'r'
        else -> null
    }

    /** The half day an hour belongs to: 1 to 12Z is the night ending that morning (0), 13 to 00Z the day (1). */
    private fun half(at: LocalDateTime): Pair<LocalDate, Int> {
        val t = at.minusHours(1)
        return t.toLocalDate() to if (t.hour < 12) 0 else 1
    }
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
        val covers = HashMap<Pair<LocalDate, Int>, MutableList<Int>>()
        val likely = HashMap<Pair<LocalDate, Int>, MutableSet<Char>>()
        val slight = HashMap<Pair<LocalDate, Int>, MutableSet<Char>>()
        for (l in lines) {
            val name = l.take(12).trim().split("  ")[0]
            when {
                l.startsWith("Clouds") || l.startsWith("Avg clouds") -> for (t in WORD.findAll(l.drop(12))) {
                    val at = cols[t.range.last + 13] ?: continue
                    CLOUDS[t.value]?.let { covers.getOrPut(half(at)) { ArrayList() }.add(it) }
                }
                name in WET -> for (t in WORD.findAll(l.drop(12))) {
                    val at = cols[t.range.last + 13] ?: continue
                    // S is a slight chance and IS isolated. Anything stronger outranks them.
                    (if (t.value == "S" || t.value == "IS") slight else likely).getOrPut(half(at)) { HashSet() }.add(WET.getValue(name))
                }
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
        fun sky(d: LocalDate, i: Int): Sky? {
            val c = covers[d to i]?.let { (2 * it.sum() + it.size) / (2 * it.size) }
            val f = falls(likely[d to i] ?: slight[d to i] ?: emptySet())
            return if (c == null && f == null) null else Sky(c, f)
        }
        return Evening(issued, out.mapValues { (d, v) -> Vals(v[0], v[1], v[2], v[3], sky(d, 0), sky(d, 1)) })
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

    private val WORD = Regex("""\S+""")
    private val LAYER = Regex("""^(CLR|SKC|FEW|SCT|BKN|OVC|VV)""")
    private val COVER = mapOf("CLR" to 0, "SKC" to 0, "FEW" to 19, "SCT" to 44, "BKN" to 75, "OVC" to 100, "VV" to 100)
    private val WEATHER = Regex("""^[-+]?(TS|SH|FZ|RA|SN|DZ|PL|SG|GS|GR|IC|UP)+$""")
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
        val skies = HashMap<LocalDateTime, Int>()
        val seen = HashMap<Pair<LocalDate, Int>, MutableSet<Char>>()
        for ((t, metar) in rows) {
            val body = metar.substringBefore(" RMK ").split(' ')
            for (w in body) if (WEATHER.matches(w)) {      // "VCTS", thunder in the vicinity, doesn't match
                val kinds = seen.getOrPut(half(t.plusMinutes(60L - t.minute))) { HashSet() }
                if ("TS" in w) kinds.add('t')
                if ("RA" in w || "DZ" in w) kinds.add(if ("FZ" in w) 'i' else 'r')
                if ("SN" in w || "SG" in w) kinds.add('s')
                if ("PL" in w || "IC" in w) kinds.add('i')
            }
            val rmk = metar.substringAfter(" RMK ", "")
            TEMP.find(rmk)?.let { temps[t] = f(it) }
            if (t.minute != 53) continue    // the hourly report; a special one just after it starts the next hour's rain
            val end = t.withMinute(0).plusHours(1)
            body.mapNotNull { LAYER.find(it)?.value }.maxOfOrNull { COVER.getValue(it) }?.let { skies[end] = it }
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

        fun sky(d: LocalDate, i: Int): Sky? {
            val end = d.atTime(12, 0).plusHours(12L * i)
            val c = (0L..11L).mapNotNull { skies[end.minusHours(it)] }
            if (c.size < 10) return null
            return Sky((2 * c.sum() + c.size) / (2 * c.size), falls(seen[d to i] ?: emptySet()))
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
                nightSky = sky(d, 0),
                daySky = if (dayDone) sky(d, 1) else null,
            )
            d = d.plusDays(1)
        }
        return out
    }
}
