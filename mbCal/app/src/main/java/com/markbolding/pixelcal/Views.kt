package com.markbolding.pixelcal

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle as DayStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

/** An event's fill: its calendar colour, faint, so text stays ink on paper. */
fun evFill(e: Ev, dark: Boolean): Color = Color(e.color).copy(alpha = if (dark) 0.26f else 0.16f)

/** Draw text clipped to a box, ending in an ellipsis if it doesn't fit. */
fun DrawScope.boxText(tm: TextMeasurer, text: AnnotatedString, style: TextStyle, x: Float, y: Float, w: Float, h: Float) {
    if (w < 4f || h < 4f) return
    val probe = tm.measure(AnnotatedString("Ag"), style)
    val lines = maxOf(1, floor(h / probe.size.height).toInt())
    val lay = tm.measure(
        text, style, overflow = TextOverflow.Ellipsis, maxLines = lines,
        constraints = Constraints(maxWidth = w.toInt()),
    )
    drawText(lay, topLeft = Offset(x, y))
}

// ===========================================================================
// Day: a column of hours, events as tinted blocks, free time marked, a red now-line
// ===========================================================================

const val HOUR_DP = 64f
const val GUTTER_DP = 44f

@Composable
fun DayView(day: LocalDate, evs: List<Ev>, now: Long, dark: Boolean, onEvent: (Ev) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val density = LocalDensity.current.density
    val tm = rememberTextMeasurer()
    val h24 = DateFormat.is24HourFormat(ctx)
    val today = day == msToDate(now)
    val mine = evs.on(day)
    val allDay = mine.filter { it.allDay }
    val placed = remember(mine, day) { layoutDay(mine, day) }
    val busy = remember(mine, day) { busySpans(mine, day) }

    val labelStyle = TextStyle(fontFamily = Num.fontFamily, fontFeatureSettings = "lnum, tnum", fontSize = 11.sp, color = pal.muted)
    val titleStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, color = pal.ink, lineHeight = 17.sp)
    val freeStyle = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic, color = pal.muted, fontSize = 11.sp)

    Column(Modifier.fillMaxSize()) {
        if (allDay.isNotEmpty()) {
            allDay.forEach { e ->
                Row(
                    Modifier.fillMaxWidth().clickable { onEvent(e) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("●", color = Color(e.color), fontSize = 10.sp, modifier = Modifier.padding(end = 8.dp))
                    Text(
                        e.title, style = MaterialTheme.typography.bodyLarge,
                        color = if (e.declined) pal.muted else pal.ink,
                        textDecoration = if (e.declined) TextDecoration.LineThrough else null,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    val days = ((e.end - e.begin) / 86_400_000L).toInt()
                    if (days > 1) Text("  · $days days", style = MaterialTheme.typography.bodySmall, color = pal.muted)
                }
            }
            Hairline()
        }

        val scroll = rememberScrollState()
        // Open at the morning (or an hour before now, today), once the column has been measured.
        LaunchedEffect(day, mine.isEmpty()) {
            snapshotFlow { scroll.maxValue }.first { it > 0 }
            val firstEvent = placed.minOfOrNull { hourOf(it.begin, day) } ?: 8f
            val hour = if (today) hourOf(now, day) - 1f else minOf(8f, firstEvent - 0.5f)
            scroll.scrollTo((hour.coerceIn(0f, 23f) * HOUR_DP * density).toInt())
        }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height((24 * HOUR_DP).dp)
                    .pointerInput(placed) {
                        detectTapGestures { o ->
                            val g = GUTTER_DP * density
                            val w = (size.width - g - 4 * density)
                            val hit = placed.lastOrNull { p ->
                                val x0 = g + 4 * density + w * p.lane / p.lanes
                                val x1 = x0 + w / p.lanes
                                val y0 = hourOf(p.begin, day) * HOUR_DP * density
                                val y1 = hourOf(p.end, day) * HOUR_DP * density
                                o.x in x0..x1 && o.y in y0..y1
                            }
                            if (hit != null) onEvent(hit.ev)
                        }
                    }
            ) {
                val d = density
                val g = GUTTER_DP * d
                val hourPx = HOUR_DP * d
                val w = size.width - g - 4 * d

                for (h in 0..24) {
                    val y = h * hourPx
                    drawLine(pal.hair, Offset(g, y), Offset(size.width, y), 1f)
                    if (h in 1..23) {
                        val lay = tm.measure(AnnotatedString(hourLabel(h, h24)), labelStyle)
                        drawText(lay, topLeft = Offset(g - 6 * d - lay.size.width, y - lay.size.height / 2f))
                    }
                }

                // Free time in the working day (8 to 6), where there's half an hour or more.
                val workA = day.startMs() + 8 * 3_600_000L
                val workB = day.startMs() + 18 * 3_600_000L
                var cursor = workA
                (busy + (workB to workB)).forEach { (s, e) ->
                    val gapA = maxOf(cursor, workA)
                    val gapB = minOf(s, workB)
                    if (gapB - gapA >= 30 * 60_000L) {
                        val lay = tm.measure(AnnotatedString("free " + durText(gapB - gapA)), freeStyle)
                        val yMid = (hourOf(gapA, day) + hourOf(gapB, day)) / 2f * hourPx
                        drawText(lay, topLeft = Offset(g + 10 * d, yMid - lay.size.height / 2f))
                    }
                    cursor = maxOf(cursor, e)
                }

                placed.forEach { p ->
                    val x0 = g + 4 * d + w * p.lane / p.lanes
                    val bw = w / p.lanes - 3 * d
                    val y0 = hourOf(p.begin, day) * hourPx + 1 * d
                    val bh = (hourOf(p.end, day) - hourOf(p.begin, day)) * hourPx - 2 * d
                    drawRect(evFill(p.ev, dark), Offset(x0, y0), Size(bw, bh))
                    drawRect(Color(p.ev.color), Offset(x0, y0), Size(3 * d, bh))
                    val text = buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, textDecoration = if (p.ev.declined) TextDecoration.LineThrough else null)) {
                            append(p.ev.title)
                        }
                        withStyle(SpanStyle(color = pal.muted, fontSize = 12.sp)) {
                            append("\n" + shortTime(p.ev.begin, h24) + "–" + shortTime(p.ev.end, h24))
                            if (p.ev.location.isNotBlank()) append("  " + p.ev.location)
                        }
                    }
                    boxText(tm, text, titleStyle.copy(color = if (p.ev.declined) pal.muted else pal.ink), x0 + 7 * d, y0 + 2 * d, bw - 9 * d, bh - 3 * d)
                }

                if (today) {
                    val y = hourOf(now, day) * hourPx
                    drawLine(pal.accent, Offset(g, y), Offset(size.width, y), 1.5f * d)
                    drawCircle(pal.accent, 3.5f * d, Offset(g, y))
                }
            }
        }
    }
}

// ===========================================================================
// Week: seven narrow columns on one screen, like a printed week planner
// ===========================================================================

@Composable
fun WeekView(start: LocalDate, evs: List<Ev>, now: Long, dark: Boolean, onDay: (LocalDate) -> Unit, onEvent: (Ev) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val density = LocalDensity.current.density
    val tm = rememberTextMeasurer()
    val h24 = DateFormat.is24HourFormat(ctx)
    val todayDate = msToDate(now)
    val days = (0 until 7).map { start.plusDays(it.toLong()) }

    // The hours shown: 7 to 9 by default, stretched to fit any earlier or later events.
    val timed = evs.filter { !it.allDay }
    val firstH = days.flatMap { d -> timed.on(d).map { floor(hourOf(maxOf(it.begin, d.startMs()), d)).toInt() } }.minOrNull() ?: 7
    val lastH = days.flatMap { d -> timed.on(d).map { ceil(hourOf(minOf(it.end, d.plusDays(1).startMs()), d)).toInt() } }.maxOrNull() ?: 21
    val h0 = minOf(7, firstH).coerceAtLeast(0)
    val h1 = maxOf(21, lastH).coerceAtMost(24)
    val placed = remember(evs, start) { days.map { d -> layoutDay(evs.on(d), d) } }
    val allDays = days.map { d -> evs.on(d).filter { it.allDay } }
    val allRows = minOf(3, allDays.maxOfOrNull { it.size } ?: 0)

    val headStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, textAlign = TextAlign.Center)
    val numStyle = TextStyle(fontFamily = Num.fontFamily, fontFeatureSettings = "lnum, tnum", fontSize = 16.sp, textAlign = TextAlign.Center)
    val labelStyle = TextStyle(fontFamily = Num.fontFamily, fontFeatureSettings = "lnum, tnum", fontSize = 10.sp, color = pal.muted)
    val tinyStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, lineHeight = 12.sp, color = pal.ink)

    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(evs, start, h0, h1) {
                detectTapGestures { o ->
                    val d = density
                    val g = 26 * d
                    val colW = (size.width - g) / 7f
                    val col = ((o.x - g) / colW).toInt().coerceIn(0, 6)
                    val headH = 40 * d
                    val allH = allRows * 16 * d
                    if (o.y < headH) {
                        onDay(days[col])
                        return@detectTapGestures
                    }
                    if (o.y < headH + allH) {
                        val i = ((o.y - headH) / (16 * d)).toInt()
                        allDays[col].getOrNull(i)?.let { onEvent(it) } ?: onDay(days[col])
                        return@detectTapGestures
                    }
                    val top = headH + allH
                    val hourPx = (size.height - top) / (h1 - h0)
                    val hit = placed[col].lastOrNull { p ->
                        val x0 = g + col * colW + colW * p.lane / p.lanes
                        val x1 = x0 + colW / p.lanes
                        val y0 = top + (hourOf(p.begin, days[col]) - h0) * hourPx
                        val y1 = top + (hourOf(p.end, days[col]) - h0) * hourPx
                        o.x in x0..x1 && o.y in y0..y1
                    }
                    if (hit != null) onEvent(hit.ev) else onDay(days[col])
                }
            }
    ) {
        val d = density
        val g = 26 * d
        val colW = (size.width - g) / 7f
        val headH = 40 * d
        val allH = allRows * 16 * d
        val top = headH + allH
        val hourPx = (size.height - top) / (h1 - h0)

        days.forEachIndexed { i, day ->
            val x = g + i * colW
            val isToday = day == todayDate
            if (isToday) drawRect(pal.accent.copy(alpha = 0.05f), Offset(x, 0f), Size(colW, size.height))
            val wd = day.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault()).take(2)
            val wdLay = tm.measure(AnnotatedString(wd), headStyle.copy(color = if (isToday) pal.accent else pal.muted), constraints = Constraints.fixedWidth(colW.toInt()))
            drawText(wdLay, topLeft = Offset(x, 2 * d))
            val nLay = tm.measure(
                AnnotatedString(day.dayOfMonth.toString()),
                numStyle.copy(color = if (isToday) pal.accent else pal.ink, fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal),
                constraints = Constraints.fixedWidth(colW.toInt()),
            )
            drawText(nLay, topLeft = Offset(x, 16 * d))
            if (i > 0) drawLine(pal.hair, Offset(x, headH), Offset(x, size.height), 1f)

            allDays[i].take(allRows).forEachIndexed { r, e ->
                val y = headH + r * 16 * d
                drawRect(evFill(e, dark), Offset(x + 1 * d, y + 1 * d), Size(colW - 2 * d, 14 * d))
                boxText(tm, AnnotatedString(e.title), tinyStyle, x + 3 * d, y + 1.5f * d, colW - 5 * d, 13 * d)
            }
        }
        drawLine(pal.hair, Offset(0f, top), Offset(size.width, top), 1f)

        for (h in h0..h1) {
            val y = top + (h - h0) * hourPx
            drawLine(pal.hair.copy(alpha = 0.6f), Offset(g, y), Offset(size.width, y), 1f)
            if (h > h0 && h < h1 && (h - h0) % 2 == 0) {
                val lay = tm.measure(AnnotatedString(hourLabel(h, h24)), labelStyle)
                drawText(lay, topLeft = Offset(g - 3 * d - lay.size.width, y - lay.size.height / 2f))
            }
        }

        days.forEachIndexed { i, day ->
            val x = g + i * colW
            placed[i].forEach { p ->
                val x0 = x + 1 * d + colW * p.lane / p.lanes
                val bw = colW / p.lanes - 2 * d
                val y0 = top + (hourOf(p.begin, day) - h0) * hourPx + 0.5f * d
                val bh = (hourOf(p.end, day) - hourOf(p.begin, day)) * hourPx - 1 * d
                drawRect(evFill(p.ev, dark), Offset(x0, y0), Size(bw, bh))
                drawRect(Color(p.ev.color), Offset(x0, y0), Size(2 * d, bh))
                boxText(
                    tm, AnnotatedString(p.ev.title),
                    tinyStyle.copy(color = if (p.ev.declined) pal.muted else pal.ink),
                    x0 + 4 * d, y0 + 1 * d, bw - 5 * d, bh - 2 * d,
                )
            }
            if (day == todayDate) {
                val y = top + (hourOf(now, day) - h0) * hourPx
                if (y in top..size.height) {
                    drawLine(pal.accent, Offset(x, y), Offset(x + colW, y), 1.5f * d)
                    drawCircle(pal.accent, 3 * d, Offset(x, y))
                }
            }
        }
    }
}

// ===========================================================================
// Month: small multiples, each day a tiny timeline of its busy hours plus its first titles
// ===========================================================================

@Composable
fun MonthView(month: YearMonth, evs: List<Ev>, now: Long, onDay: (LocalDate) -> Unit) {
    val pal = LocalPal.current
    val density = LocalDensity.current.density
    val tm = rememberTextMeasurer()
    val first = gridStart(month)
    val days = (0 until 42).map { first.plusDays(it.toLong()) }
    val todayDate = msToDate(now)
    val headStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, color = pal.muted, textAlign = TextAlign.Center)
    val numStyle = TextStyle(fontFamily = Num.fontFamily, fontFeatureSettings = "lnum, tnum", fontSize = 13.sp)
    val tinyStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp, lineHeight = 11.sp, color = pal.ink)
    val perDay = remember(evs, month) { days.map { evs.on(it) } }
    val busy = remember(evs, month) { days.map { busySpans(evs.on(it), it) } }

    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(month) {
                detectTapGestures { o ->
                    val headH = 20 * density
                    val cw = size.width / 7f
                    val ch = (size.height - headH) / 6f
                    if (o.y < headH) return@detectTapGestures
                    val col = (o.x / cw).toInt().coerceIn(0, 6)
                    val row = ((o.y - headH) / ch).toInt().coerceIn(0, 5)
                    onDay(days[row * 7 + col])
                }
            }
    ) {
        val d = density
        val headH = 20 * d
        val cw = size.width / 7f
        val ch = (size.height - headH) / 6f

        for (c in 0 until 7) {
            val wd = days[c].dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault()).take(2)
            val lay = tm.measure(AnnotatedString(wd), headStyle, constraints = Constraints.fixedWidth(cw.toInt()))
            drawText(lay, topLeft = Offset(c * cw, 2 * d))
        }

        days.forEachIndexed { i, day ->
            val x = (i % 7) * cw
            val y = headH + (i / 7) * ch
            val inMonth = YearMonth.from(day) == month
            val isToday = day == todayDate
            drawLine(pal.hair, Offset(x, y), Offset(x + cw, y), 1f)
            if (i % 7 > 0) drawLine(pal.hair, Offset(x, y), Offset(x, y + ch), 1f)
            if (isToday) drawRect(pal.accent.copy(alpha = 0.06f), Offset(x, y), Size(cw, ch))

            val nLay = tm.measure(
                AnnotatedString(day.dayOfMonth.toString()),
                numStyle.copy(
                    color = when {
                        isToday -> pal.accent
                        inMonth -> pal.ink
                        else -> pal.muted.copy(alpha = 0.6f)
                    },
                    fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal,
                ),
            )
            drawText(nLay, topLeft = Offset(x + 4 * d, y + 2 * d))

            // The day's busy hours, 7 to 9, as ink on a hairline.
            val bx0 = x + 4 * d
            val bx1 = x + cw - 4 * d
            val by = y + 24 * d
            drawLine(pal.hair, Offset(bx0, by), Offset(bx1, by), 1f)
            busy[i].forEach { (s, e) ->
                val f0 = ((hourOf(s, day) - 7f) / 14f).coerceIn(0f, 1f)
                val f1 = ((hourOf(e, day) - 7f) / 14f).coerceIn(0f, 1f)
                if (f1 > f0) {
                    drawLine(
                        if (inMonth) pal.ink else pal.muted, Offset(bx0 + (bx1 - bx0) * f0, by),
                        Offset(bx0 + (bx1 - bx0) * maxOf(f1, f0 + 0.02f), by), 3 * d
                    )
                }
            }

            // As many titles as fit, then "+n".
            val list = perDay[i]
            val lineH = 11 * d
            val room = floor((ch - 30 * d) / lineH).toInt().coerceAtLeast(0)
            val shown = if (list.size > room) maxOf(0, room - 1) else list.size
            list.take(shown).forEachIndexed { k, e ->
                boxText(
                    tm, AnnotatedString(e.title),
                    tinyStyle.copy(color = if (inMonth && !e.declined) pal.ink else pal.muted),
                    x + 3 * d, y + 29 * d + k * lineH, cw - 5 * d, lineH,
                )
            }
            if (list.size > shown && room > 0) {
                val more = tm.measure(AnnotatedString("+${list.size - shown}"), tinyStyle.copy(color = pal.muted))
                drawText(more, topLeft = Offset(x + 3 * d, y + 29 * d + shown * lineH))
            }
        }
    }
}

// ===========================================================================
// Year: twelve small months, each day a square shaded by how many hours are booked
// ===========================================================================

@Composable
fun YearView(year: Int, evs: List<Ev>, now: Long, onMonth: (LocalDate) -> Unit, onDay: (LocalDate) -> Unit) {
    val pal = LocalPal.current
    val density = LocalDensity.current.density
    val tm = rememberTextMeasurer()
    val todayDate = msToDate(now)
    val jan1 = LocalDate.of(year, 1, 1)
    // Hours booked per day, and which days have only all-day events.
    val stats = remember(evs, year) {
        val byDay = bucket(evs, jan1, jan1.lengthOfYear())
        byDay.mapValues { (d, list) ->
            val h = busySpans(list, d).sumOf { it.second - it.first } / 3_600_000f
            h to list.any { it.allDay && !it.declined }
        }
    }
    val monthStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    val headStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 8.sp, color = pal.muted, textAlign = TextAlign.Center)
    val numStyle = TextStyle(fontFamily = Num.fontFamily, fontFeatureSettings = "lnum, tnum", fontSize = 9.sp, textAlign = TextAlign.Center)
    val keyStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, color = pal.muted, fontStyle = FontStyle.Italic)

    // Geometry shared by drawing and tapping: 3 columns by 4 rows of months, with a key at the bottom.
    class Geo(w: Float, h: Float, d: Float) {
        val keyH = 22 * d
        val gapX = 10 * d
        val gapY = 6 * d
        val bw = (w - 2 * gapX) / 3f
        val bh = (h - keyH - 3 * gapY) / 4f
        val labelH = 18 * d
        val headH = 11 * d
        val cell = minOf(bw / 7f, (bh - labelH - headH) / 6f)
        fun x(col: Int) = col * (bw + gapX)
        fun y(row: Int) = row * (bh + gapY)
    }
    fun shade(hours: Float): Float = if (hours <= 0f) 0f else (0.12f + 0.73f * minOf(hours, 8f) / 8f)

    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(year) {
                detectTapGestures { o ->
                    val g = Geo(size.width.toFloat(), size.height.toFloat(), density)
                    val col = (o.x / (g.bw + g.gapX)).toInt().coerceIn(0, 2)
                    val row = (o.y / (g.bh + g.gapY)).toInt()
                    if (row > 3) return@detectTapGestures
                    val m = YearMonth.of(year, row * 3 + col + 1)
                    val lx = o.x - g.x(col)
                    val ly = o.y - g.y(row)
                    if (ly < g.labelH + g.headH) {
                        onMonth(m.atDay(1))
                        return@detectTapGestures
                    }
                    val c = (lx / g.cell).toInt()
                    val r = ((ly - g.labelH - g.headH) / g.cell).toInt()
                    if (c !in 0..6 || r !in 0..5) {
                        onMonth(m.atDay(1))
                        return@detectTapGestures
                    }
                    val day = gridStart(m).plusDays((r * 7 + c).toLong())
                    if (YearMonth.from(day) == m) onDay(day) else onMonth(m.atDay(1))
                }
            }
    ) {
        val d = density
        val g = Geo(size.width, size.height, d)
        for (i in 0 until 12) {
            val col = i % 3
            val row = i / 3
            val m = YearMonth.of(year, i + 1)
            val x0 = g.x(col)
            val y0 = g.y(row)
            val thisMonth = m == YearMonth.from(todayDate)
            val name = m.month.getDisplayName(DayStyle.FULL, Locale.getDefault())
            drawText(tm.measure(AnnotatedString(name), monthStyle.copy(color = if (thisMonth) pal.accent else pal.ink)), topLeft = Offset(x0 + 1 * d, y0))

            val first = gridStart(m)
            for (c in 0 until 7) {
                val wd = first.plusDays(c.toLong()).dayOfWeek.getDisplayName(DayStyle.NARROW, Locale.getDefault())
                val lay = tm.measure(AnnotatedString(wd), headStyle, constraints = Constraints.fixedWidth(g.cell.toInt()))
                drawText(lay, topLeft = Offset(x0 + c * g.cell, y0 + g.labelH))
            }
            for (k in 0 until 42) {
                val day = first.plusDays(k.toLong())
                if (YearMonth.from(day) != m) continue
                val cx = x0 + (k % 7) * g.cell
                val cy = y0 + g.labelH + g.headH + (k / 7) * g.cell
                val (hours, allDay) = stats[day] ?: (0f to false)
                val a = shade(hours)
                val inset = 1 * d
                if (a > 0f) drawRect(pal.ink.copy(alpha = a), Offset(cx + inset, cy + inset), Size(g.cell - 2 * inset, g.cell - 2 * inset))
                val lay = tm.measure(
                    AnnotatedString(day.dayOfMonth.toString()),
                    numStyle.copy(color = if (a > 0.5f) pal.paper else if (day.isBefore(todayDate)) pal.muted else pal.ink),
                    constraints = Constraints.fixedWidth(g.cell.toInt()),
                )
                drawText(lay, topLeft = Offset(cx, cy + (g.cell - lay.size.height) / 2f))
                if (allDay) {
                    drawLine(pal.accent.copy(alpha = 0.7f), Offset(cx + 3 * d, cy + g.cell - 2 * d), Offset(cx + g.cell - 3 * d, cy + g.cell - 2 * d), 1.2f * d)
                }
                if (day == todayDate) {
                    drawRect(
                        pal.accent, Offset(cx + 0.5f * d, cy + 0.5f * d), Size(g.cell - d, g.cell - d),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f * d),
                    )
                }
            }
        }

        // Key: the shades for 1, 2, 4 and 8+ hours booked, and the all-day mark.
        val ky = size.height - g.keyH + 6 * d
        var kx = 0f
        val s = 11 * d
        val lead = tm.measure(AnnotatedString("booked"), keyStyle)
        drawText(lead, topLeft = Offset(kx, ky - 1 * d))
        kx += lead.size.width + 6 * d
        listOf(1f to "1", 2f to "2", 4f to "4", 8f to "8+ h").forEach { (h, label) ->
            drawRect(pal.ink.copy(alpha = shade(h)), Offset(kx, ky), Size(s, s))
            kx += s + 3 * d
            val l = tm.measure(AnnotatedString(label), keyStyle)
            drawText(l, topLeft = Offset(kx, ky - 1 * d))
            kx += l.size.width + 8 * d
        }
        kx += 4 * d
        drawLine(pal.accent.copy(alpha = 0.7f), Offset(kx, ky + s - 2 * d), Offset(kx + s, ky + s - 2 * d), 1.2f * d)
        kx += s + 4 * d
        drawText(tm.measure(AnnotatedString("all day"), keyStyle), topLeft = Offset(kx, ky - 1 * d))
    }
}
