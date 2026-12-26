package com.markbolding.pixelhome

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/**
 * Commands that reach into Mark's other apps: the words after the command go along with it.
 * Each is an ordinary intent aimed at one app by package name, so nothing else on the phone sees it.
 * - cap: ACTION_SEND, which mbCapture already takes from the Share sheet
 * - soma, radio: PLAY to mbRadio with a "query", and for soma its "list"; the app picks the station,
 *   since it has the lists. soma by itself opens that list, as there's no app of that name to find.
 * - cal: SHOW_DAY with a "day" (2027-01-08)
 * - timer: START_TIMER with "seconds", for mbClock (see [timer])
 */
object MbApps {
    private const val PLAY = "com.markbolding.action.PLAY"
    private const val SHOW_DAY = "com.markbolding.action.SHOW_DAY"

    private const val START_TIMER = "com.markbolding.action.START_TIMER"

    /** Start mbClock's dial timer. False if mbClock isn't on the phone, or is too old to know how. */
    fun timer(ctx: Context, seconds: Int): Boolean = try {
        ctx.startActivity(
            Intent(START_TIMER).setPackage("com.markbolding.pixelclock").putExtra("seconds", seconds)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    fun parse(word: String, rest: String): Cmd? {
        if (rest.isEmpty() && word == "soma") {
            return send("SomaFM in mbRadio", "mbRadio", "com.markbolding.mbradio", Intent(PLAY).putExtra("list", "soma"))
        }
        if (rest.isEmpty()) return null   // just the name: the app itself is in the list below
        return when (word) {
            "cap" -> send(
                "capture “$rest”", "mbCapture", "com.markbolding.pixelnotes",
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, rest)
            )
            "soma" -> send(
                "play “$rest” on SomaFM", "mbRadio", "com.markbolding.mbradio",
                Intent(PLAY).putExtra("list", "soma").putExtra("query", rest)
            )
            "radio" -> send(
                "play “$rest” in mbRadio", "mbRadio", "com.markbolding.mbradio",
                Intent(PLAY).putExtra("query", rest)
            )
            "cal" -> day(rest, LocalDate.now())?.let { d ->
                send("calendar for ${say(d)}", "mbCal", "com.markbolding.pixelcal", Intent(SHOW_DAY).putExtra("day", d.toString()))
            }
            else -> null
        }
    }

    private fun send(describe: String, app: String, pkg: String, i: Intent) = Cmd(describe) { ctx ->
        try {
            ctx.startActivity(i.setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (e: ActivityNotFoundException) {
            "$app isn't on this phone, or needs its update."
        }
    }

    private fun say(d: LocalDate): String {
        val pattern = if (d.year == LocalDate.now().year) "EEEE, MMMM d" else "EEEE, MMMM d, yyyy"
        return d.format(DateTimeFormatter.ofPattern(pattern, Locale.US))
    }

    private val DAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    private val MONTHS = listOf(
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december",
    )
    private val MONTH_DAY = Regex("""^([a-z]{3,})\.? (\d{1,2})(?:,? (\d{4}))?$""")
    private val DAY_MONTH = Regex("""^(\d{1,2}) ([a-z]{3,})\.?(?:,? (\d{4}))?$""")
    private val SLASHES = Regex("""^(\d{1,2})/(\d{1,2})(?:/(\d{4}))?$""")
    private val NUMBER = Regex("""^\d{1,2}$""")

    /**
     * today, tomorrow, fri (the next one, today included), 12, jan 12, 12 jan, 1/12 (month first),
     * jan 12 2027, 2027-01-12. Without a year or a month, it's the nearest such day, before or after.
     */
    fun day(text: String, today: LocalDate): LocalDate? {
        val s = text.trim().lowercase().replace(Regex("\\s+"), " ")
        when (s) {
            "today" -> return today
            "tomorrow", "tom" -> return today.plusDays(1)
            "yesterday" -> return today.minusDays(1)
        }
        if (s.length >= 3) {
            val i = DAYS.indexOfFirst { it.startsWith(s) }
            if (i >= 0) return today.plusDays(((i + 1 - today.dayOfWeek.value + 7) % 7).toLong())
        }
        MONTH_DAY.matchEntire(s)?.destructured?.let { (m, d, y) -> return date(month(m), d.toInt(), y, today) }
        DAY_MONTH.matchEntire(s)?.destructured?.let { (d, m, y) -> return date(month(m), d.toInt(), y, today) }
        SLASHES.matchEntire(s)?.destructured?.let { (m, d, y) -> return date(m.toInt(), d.toInt(), y, today) }
        if (NUMBER.matches(s)) {
            val first = today.withDayOfMonth(1)
            return nearest(today, (-2L..2L).map { first.plusMonths(it) }.mapNotNull { valid(it.year, it.monthValue, s.toInt()) })
        }
        return try {
            LocalDate.parse(s)
        } catch (e: DateTimeException) {
            null
        }
    }

    private fun month(name: String): Int = MONTHS.indexOfFirst { it.startsWith(name) } + 1   // 0, no such month, isn't valid

    private fun date(month: Int, day: Int, year: String, today: LocalDate): LocalDate? =
        if (year.isNotEmpty()) valid(year.toInt(), month, day)
        else nearest(today, (-1..1).mapNotNull { valid(today.year + it, month, day) })

    private fun nearest(today: LocalDate, days: List<LocalDate>) = days.minByOrNull { abs(ChronoUnit.DAYS.between(today, it)) }

    private fun valid(y: Int, m: Int, d: Int): LocalDate? = try {
        LocalDate.of(y, m, d)
    } catch (e: DateTimeException) {
        null
    }
}
