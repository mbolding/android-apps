package com.markbolding.mbforecast

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

// The arithmetic behind the screens. A day with no forecast or no reading is left out, never counted as a miss.

/** One forecast next to what happened. [ref] is the evening's own day, for the "same as today" guess. */
class Pair3(val day: LocalDate, val said: Vals, val was: Vals, val ref: Vals?)

/** Every finished day after [since] that was forecast [lead] days ahead. */
fun pairs(log: Log, lead: Int, since: LocalDate): List<Pair3> = log.actuals.tailMap(since, false).mapNotNull { (day, was) ->
    val evening = day.minusDays(lead.toLong())
    val said = log.forecasts[evening]?.days?.get(day) ?: return@mapNotNull null
    Pair3(day, said, was, log.actuals[evening])
}

/** How far off a set of temperature forecasts was. [bias] above zero means they said too warm. */
class Temp(val n: Int, val miss: Double, val bias: Double, val within3: Int, val eightInTen: Int, val guess: Double?)

fun temp(ps: List<Pair3>, pick: (Vals) -> Int?): Temp? {
    // Both the forecast and the guess are scored on the same days.
    val rows = ps.mapNotNull { p ->
        val f = pick(p.said) ?: return@mapNotNull null
        val a = pick(p.was) ?: return@mapNotNull null
        val r = p.ref?.let(pick) ?: return@mapNotNull null
        Triple(f, a, r)
    }
    if (rows.isEmpty()) return null
    val off = rows.map { abs(it.first - it.second) }.sorted()
    return Temp(
        n = rows.size,
        miss = off.average(),
        bias = rows.map { it.first - it.second }.average(),
        within3 = Math.round(100.0 * off.count { it <= 3 } / off.size).toInt(),
        eightInTen = off[ceil(off.size * 0.8).toInt() - 1],
        guess = rows.map { abs(it.third - it.second) }.average(),
    )
}

/** Fewer times than this and a chance of rain isn't judged at all. */
const val ENOUGH = 15

/** All the times one chance of rain was given: [n] times, and it rained on [wet] of them. */
class Chance(val said: Int, val n: Int, val wet: Int) {
    val share get() = wet.toDouble() / n

    /** Further from what they said than luck explains, or than rounding a chance to the nearest ten does. */
    val off get() = n >= ENOUGH && said / 100.0 !in range && kotlin.math.abs(share - said / 100.0) > 0.0501

    /** The range an honest forecast's true rate could sit in, 9 times in 10 (Wilson interval). */
    val range: ClosedFloatingPointRange<Double>
        get() {
            val z = 1.645
            val mid = (share + z * z / (2 * n)) / (1 + z * z / n)
            val half = z / (1 + z * z / n) * sqrt(share * (1 - share) / n + z * z / (4.0 * n * n))
            return (mid - half).coerceAtLeast(0.0)..(mid + half).coerceAtMost(1.0)
        }
}

class Rain(val chances: List<Chance>, val n: Int, val wet: Int, val right: Int, val guessRight: Int, val dryRight: Int)

/** Nights and days together: each is its own twelve-hour forecast. */
fun rain(ps: List<Pair3>): Rain? {
    class R(val said: Int, val wet: Boolean, val ref: Boolean)
    val rows = ps.flatMap { p ->
        listOf<(Vals) -> Int?>({ it.night }, { it.day }).mapNotNull { pick ->
            val f = pick(p.said) ?: return@mapNotNull null
            val a = pick(p.was) ?: return@mapNotNull null
            val r = p.ref?.let(pick) ?: return@mapNotNull null
            R(f, a > 0, r > 0)
        }
    }
    if (rows.isEmpty()) return null
    fun pct(k: Int) = Math.round(100.0 * k / rows.size).toInt()
    return Rain(
        chances = rows.groupBy { it.said }.toSortedMap().map { (s, g) -> Chance(s, g.size, g.count { it.wet }) },
        n = rows.size,
        wet = rows.count { it.wet },
        right = pct(rows.count { (it.said >= 50) == it.wet }),
        guessRight = pct(rows.count { it.ref == it.wet }),
        dryRight = pct(rows.count { !it.wet }),
    )
}
