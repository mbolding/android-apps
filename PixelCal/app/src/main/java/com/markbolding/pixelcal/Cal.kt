package com.markbolding.pixelcal

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import android.text.format.DateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale

/** One occurrence of an event (repeating events come back once per occurrence). */
data class Ev(
    val id: Long,
    val title: String,
    val begin: Long,         // ms; for all-day events, local midnight of the first day
    val end: Long,           // ms, exclusive
    val allDay: Boolean,
    val location: String,
    val description: String,
    val calId: Long,
    val color: Int,          // ARGB
    val calName: String,
    val declined: Boolean,
)

/** [synced]: the phone downloads its events. Google calendars other than the main one start unsynced. */
data class CalInfo(val id: Long, val name: String, val account: String, val accountType: String, val color: Int, val synced: Boolean)

val zone: ZoneId get() = ZoneId.systemDefault()

fun LocalDate.startMs(): Long = atStartOfDay(zone).toInstant().toEpochMilli()

fun msToDate(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

/** Hours since local midnight of [day], as a fraction (can be below 0 or above 24). */
fun hourOf(ms: Long, day: LocalDate): Float = (ms - day.startMs()) / 3_600_000f

val firstDayOfWeek: DayOfWeek get() = WeekFields.of(Locale.getDefault()).firstDayOfWeek

fun weekStart(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(firstDayOfWeek))

/** The first day shown in a month grid: the start of the week holding the 1st. */
fun gridStart(m: YearMonth): LocalDate = weekStart(m.atDay(1))

/** Events that touch [day]. */
fun List<Ev>.on(day: LocalDate): List<Ev> {
    val a = day.startMs()
    val b = day.plusDays(1).startMs()
    return filter { it.begin < b && it.end > a }
}

object Cal {
    /**
     * Every calendar on the phone. Column names are the CalendarContract ones, written out:
     * _id, calendar_displayName, account_name, account_type, calendar_color, sync_events.
     */
    fun calendars(ctx: Context): List<CalInfo> {
        val out = mutableListOf<CalInfo>()
        try {
            ctx.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf("_id", "calendar_displayName", "account_name", "account_type", "calendar_color", "sync_events"),
                null, null, "account_name ASC, calendar_displayName ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    out += CalInfo(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "", c.getInt(4), c.getInt(5) != 0)
                }
            }
        } catch (e: SecurityException) {
        }
        return out
    }

    /**
     * Occurrences between [from] and [to] (ms), from CalendarContract.Instances, which expands
     * repeating events. All-day events are stored at UTC midnight; they're moved to local
     * midnight here so they land on the right day. Calendars in [hidden] are left out.
     * (The Calendar app's own show/hide switch is ignored; PixelCal keeps its own.)
     */
    fun events(ctx: Context, from: Long, to: Long, hidden: Set<Long>): List<Ev> {
        val day = 86_400_000L
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, from - day)
        ContentUris.appendId(b, to + day)
        val proj = arrayOf(
            "event_id", "begin", "end", "title", "eventLocation", "allDay", "calendar_id",
            "displayColor", "calendar_displayName", "selfAttendeeStatus", "description",
        )
        val out = mutableListOf<Ev>()
        try {
            ctx.contentResolver.query(b.build(), proj, null, null, "begin ASC")?.use { c ->
                while (c.moveToNext()) {
                    val calId = c.getLong(6)
                    if (calId in hidden) continue
                    val allDay = c.getInt(5) != 0
                    var begin = c.getLong(1)
                    var end = c.getLong(2)
                    if (allDay) {
                        begin = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate().startMs()
                        end = Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate().startMs()
                        if (end <= begin) end = msToDate(begin).plusDays(1).startMs()
                    }
                    if (end <= from || begin >= to) continue
                    out += Ev(
                        id = c.getLong(0),
                        title = c.getString(3)?.takeIf { it.isNotBlank() } ?: "(no title)",
                        begin = begin,
                        end = end,
                        allDay = allDay,
                        location = c.getString(4) ?: "",
                        description = c.getString(10) ?: "",
                        calId = calId,
                        color = c.getInt(7),
                        calName = c.getString(8) ?: "",
                        declined = c.getInt(9) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                    )
                }
            }
        } catch (e: SecurityException) {
        }
        return out.sortedWith(compareBy({ !it.allDay }, { it.begin }))
    }
}

/**
 * Switch a calendar's sync on (and make it visible), then ask the account to sync now. This
 * changes only the calendar's settings, never its events; it needs WRITE_CALENDAR.
 */
fun turnOnSync(ctx: Context, cal: CalInfo): Boolean {
    return try {
        val v = android.content.ContentValues().apply {
            put("sync_events", 1)
            put("visible", 1)
        }
        val uri = ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, cal.id)
        val n = ctx.contentResolver.update(uri, v, null, null)
        try {
            val extras = android.os.Bundle().apply {
                putBoolean(android.content.ContentResolver.SYNC_EXTRAS_MANUAL, true)
                putBoolean(android.content.ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
            }
            android.content.ContentResolver.requestSync(
                android.accounts.Account(cal.account, cal.accountType), CalendarContract.AUTHORITY, extras
            )
        } catch (e: Exception) {
        }
        n > 0
    } catch (e: Exception) {
        false
    }
}

// ---- formatting ---------------------------------------------------------------

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)

/** "6:30 PM" or "18:30", the phone's own style. */
fun clockText(ctx: Context, ms: Long): String = DateFormat.getTimeFormat(ctx).format(Date(ms))

/** Short times for small spaces: "6:30", "6p", "18:30". */
fun shortTime(ms: Long, h24: Boolean): String {
    val t = Instant.ofEpochMilli(ms).atZone(zone)
    return if (h24) fmt("%d:%02d", t.hour, t.minute) else {
        val h = (t.hour + 11) % 12 + 1
        val ap = if (t.hour < 12) "a" else "p"
        if (t.minute == 0) "$h$ap" else fmt("%d:%02d%s", h, t.minute, ap)
    }
}

fun hourLabel(h: Int, h24: Boolean): String = if (h24) fmt("%02d", h % 24) else when (h % 24) {
    0 -> "12a"
    12 -> "noon"
    else -> "${(h + 11) % 12 + 1}${if (h % 24 < 12) "a" else "p"}"
}

fun durText(ms: Long): String {
    val m = (ms / 60_000L).toInt()
    return when {
        m < 60 -> "$m m"
        m % 60 == 0 -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} m"
    }
}

// ---- overlapping events side by side ------------------------------------------

/** An event placed in a day column: its visible start and end (clipped to the day), and its lane. */
data class Placed(val ev: Ev, val begin: Long, val end: Long, val lane: Int, val lanes: Int)

/**
 * Lays out one day's timed events: overlapping events share the width in lanes, the way paper
 * planners do. Very short events count as at least 20 minutes so their labels have room.
 */
fun layoutDay(evs: List<Ev>, day: LocalDate): List<Placed> {
    val a = day.startMs()
    val b = day.plusDays(1).startMs()
    val minLen = 20 * 60_000L
    val items = evs.filter { !it.allDay }.map { e ->
        val s = maxOf(e.begin, a)
        Triple(e, s, maxOf(minOf(e.end, b), s + minLen))
    }.sortedBy { it.second }

    val out = mutableListOf<Placed>()
    var cluster = mutableListOf<Triple<Ev, Long, Long>>()
    var lanesOf = mutableListOf<Int>()
    var laneEnds = mutableListOf<Long>()
    var clusterEnd = Long.MIN_VALUE

    fun flush() {
        val n = laneEnds.size
        cluster.forEachIndexed { i, t -> out += Placed(t.first, t.second, t.third, lanesOf[i], n) }
        cluster = mutableListOf()
        lanesOf = mutableListOf()
        laneEnds = mutableListOf()
        clusterEnd = Long.MIN_VALUE
    }

    for (t in items) {
        if (cluster.isNotEmpty() && t.second >= clusterEnd) flush()
        var lane = laneEnds.indexOfFirst { it <= t.second }
        if (lane < 0) {
            lane = laneEnds.size
            laneEnds.add(t.third)
        } else {
            laneEnds[lane] = t.third
        }
        cluster.add(t)
        lanesOf.add(lane)
        clusterEnd = maxOf(clusterEnd, t.third)
    }
    flush()
    return out
}

/** Busy time on [day] as merged (start, end) spans, ignoring declined and all-day events. */
fun busySpans(evs: List<Ev>, day: LocalDate): List<Pair<Long, Long>> {
    val a = day.startMs()
    val b = day.plusDays(1).startMs()
    val spans = evs.filter { !it.allDay && !it.declined }
        .map { maxOf(it.begin, a) to minOf(it.end, b) }
        .filter { it.second > it.first }
        .sortedBy { it.first }
    val merged = mutableListOf<Pair<Long, Long>>()
    for (s in spans) {
        val last = merged.lastOrNull()
        if (last != null && s.first <= last.second) merged[merged.lastIndex] = last.first to maxOf(last.second, s.second)
        else merged += s
    }
    return merged
}

/** Events sorted into the days they touch, for [days] days from [from]. Faster than [on] for a year. */
fun bucket(evs: List<Ev>, from: LocalDate, days: Int): Map<LocalDate, List<Ev>> {
    val out = HashMap<LocalDate, MutableList<Ev>>()
    val last = from.plusDays(days.toLong() - 1)
    for (e in evs) {
        var d = maxOf(msToDate(e.begin), from)
        val end = minOf(msToDate(e.end - 1), last)
        while (!d.isAfter(end)) {
            out.getOrPut(d) { mutableListOf() }.add(e)
            d = d.plusDays(1)
        }
    }
    return out
}
