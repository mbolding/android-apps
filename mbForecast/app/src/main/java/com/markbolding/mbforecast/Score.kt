package com.markbolding.mbforecast

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

// The arithmetic behind the screens. A day with no forecast or no reading is left out, never counted as a miss.

/** What was said about a day, next to what happened. */
class Said(val said: Vals, val was: Vals)

/** Every day after [since] with a reading that was forecast [lead] days ahead. */
fun pairs(log: Log, lead: Int, since: LocalDate): List<Said> = log.actuals.tailMap(since, false).mapNotNull { (day, was) ->
    log.forecasts[day.minusDays(lead.toLong())]?.days?.get(day)?.let { Said(it, was) }
}

/** How close the forecasts came 8 times in 10, in degrees. This is the ± on the next page. */
fun usualMiss(ps: List<Said>, pick: (Vals) -> Int?): Int? {
    val off = ps.mapNotNull { p ->
        val f = pick(p.said) ?: return@mapNotNull null
        val a = pick(p.was) ?: return@mapNotNull null
        abs(f - a)
    }.sorted()
    return if (off.isEmpty()) null else off[ceil(off.size * 0.8).toInt() - 1]
}

/** Fewer times than this and a chance of rain isn't judged at all. */
const val ENOUGH = 15

/** All the times one chance of rain was given: [n] times, and it rained on [wet] of them. */
class Chance(val said: Int, val n: Int, val wet: Int) {
    val share get() = wet.toDouble() / n

    /** Further from what they said than luck explains, or than rounding a chance to the nearest ten does. */
    val off get() = n >= ENOUGH && said / 100.0 !in range && abs(share - said / 100.0) > 0.0501

    /** The range an honest forecast's true rate could sit in, 9 times in 10 (Wilson interval). */
    val range: ClosedFloatingPointRange<Double>
        get() {
            val z = 1.645
            val mid = (share + z * z / (2 * n)) / (1 + z * z / n)
            val half = z / (1 + z * z / n) * sqrt(share * (1 - share) / n + z * z / (4.0 * n * n))
            return (mid - half).coerceAtLeast(0.0)..(mid + half).coerceAtMost(1.0)
        }
}

/** Nights and days together: each is its own twelve-hour forecast. */
fun chances(ps: List<Said>): List<Chance> =
    ps.flatMap { p -> listOf(p.said.night to p.was.night, p.said.day to p.was.day) }
        .mapNotNull { (f, a) -> if (f == null || a == null) null else f to (a > 0) }
        .groupBy { it.first }.toSortedMap()
        .map { (said, g) -> Chance(said, g.size, g.count { it.second }) }
