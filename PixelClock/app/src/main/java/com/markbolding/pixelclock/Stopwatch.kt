package com.markbolding.pixelclock

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ===========================================================================
// Engine
// ===========================================================================

/**
 * The stopwatch. It stores when it started rather than counting, so it keeps time with the app
 * closed, and saves itself so it survives the app being killed or the phone restarting.
 */
object Stopwatch {
    var running by mutableStateOf(false)
        private set

    /** elapsedRealtime at which the reading was zero, while running. */
    var base by mutableLongStateOf(0L)
        private set

    /** The reading while stopped. */
    var acc by mutableLongStateOf(0L)
        private set

    /** Split times (since start) at each lap. */
    val laps = mutableStateListOf<Long>()

    private var loaded = false

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        running = p.getBoolean("s_running", false)
        acc = p.getLong("s_acc", 0L)
        base = p.getLong("s_base", 0L)
        laps.addAll((p.getString("s_laps", "") ?: "").split(',').mapNotNull { it.toLongOrNull() })
        if (running && p.getInt("s_boot", -1) != bootCount(ctx)) {
            // Restarted while running: elapsedRealtime began again at zero, so rebuild the start
            // from the wall-clock time it was saved with.
            val wallZero = p.getLong("s_wall", System.currentTimeMillis())
            base = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - wallZero)
            save(ctx)
        }
    }

    fun reading(now: Long = SystemClock.elapsedRealtime()): Long = if (running) now - base else acc

    fun toggle(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (running) {
            acc = now - base
            running = false
        } else {
            base = now - acc
            running = true
        }
        save(ctx)
    }

    fun lap(ctx: Context) {
        if (!running) return
        laps.add(reading())
        save(ctx)
    }

    fun reset(ctx: Context) {
        running = false
        acc = 0L
        base = 0L
        laps.clear()
        save(ctx)
    }

    private fun save(ctx: Context) {
        prefs(ctx).edit()
            .putBoolean("s_running", running)
            .putLong("s_acc", acc)
            .putLong("s_base", base)
            .putLong("s_wall", System.currentTimeMillis() - reading())
            .putInt("s_boot", bootCount(ctx))
            .putString("s_laps", laps.joinToString(","))
            .apply()
    }
}

fun swMain(ms: Long): String {
    val s = ms / 1000L
    val h = s / 3600L
    val m = (s / 60L) % 60L
    val sec = s % 60L
    return if (h > 0) fmt("%d:%02d:%02d", h, m, sec) else fmt("%d:%02d", m, sec)
}

fun swFrac(ms: Long): String = fmt(".%02d", (ms % 1000L) / 10L)

fun swText(ms: Long): String = swMain(ms) + swFrac(ms)

fun lapTimes(splits: List<Long>): List<Long> = splits.mapIndexed { i, t -> t - (if (i == 0) 0L else splits[i - 1]) }

// ===========================================================================
// Stopwatch tab
// ===========================================================================

@Composable
fun StopwatchTab(onScreen: Boolean) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val s = Stopwatch
    val frame = remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val running = s.running
    LaunchedEffect(running, onScreen) {
        frame.longValue = SystemClock.elapsedRealtime()
        if (running && onScreen) {
            while (true) {
                withFrameNanos { }
                frame.longValue = SystemClock.elapsedRealtime()
            }
        }
    }

    val actions: @Composable () -> Unit = {
        Row {
            val gap = 28.dp
            when {
                running -> {
                    BigAction("stop", pal.accent) { s.toggle(ctx) }
                    Spacer(Modifier.width(gap))
                    BigAction("lap") { s.lap(ctx) }
                }
                s.acc > 0L -> {
                    BigAction("start", pal.accent) { s.toggle(ctx) }
                    Spacer(Modifier.width(gap))
                    BigAction("reset", pal.muted) { s.reset(ctx) }
                }
                else -> BigAction("start", pal.accent) { s.toggle(ctx) }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            val em = minOf(maxWidth * 0.5f / 4.4f, maxHeight * 0.3f)
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                    SwReading(frame, em) { s.toggle(ctx) }
                    actions()
                    LapChart(Modifier.fillMaxWidth())
                }
                Spacer(Modifier.width(20.dp))
                LapList(frame, Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            val em = minOf(maxWidth / 4.4f, 100.dp)
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.height(20.dp))
                SwReading(frame, em) { s.toggle(ctx) }
                actions()
                LapChart(Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                LapList(frame, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

/** The big reading. Tapping it starts and stops, like the button on a real stopwatch. */
@Composable
fun SwReading(frame: MutableLongState, em: Dp, onTap: () -> Unit) {
    val pal = LocalPal.current
    val d = LocalDensity.current
    val ms = Stopwatch.reading(frame.longValue)
    val big = with(d) { em.toSp() }
    val small = with(d) { (em * 0.5f).toSp() }
    Row(Modifier.clickable(onClick = onTap)) {
        Text(
            swMain(ms), style = Num.copy(fontSize = big, lineHeight = big),
            maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline()
        )
        Text(
            swFrac(ms), style = Num.copy(fontSize = small, lineHeight = small), color = pal.muted,
            maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline()
        )
    }
}

/** Lap times as a small line chart: fastest lap in red, the mean as a hairline. */
@Composable
fun LapChart(modifier: Modifier) {
    val pal = LocalPal.current
    val splits = Stopwatch.laps
    if (splits.size >= 2) {
        val d = lapTimes(splits)
        val lo = d.min()
        val hi = d.max()
        val mean = d.average()
        val fast = d.indexOf(lo)
        val slow = d.indexOf(hi)
        Column(modifier.padding(top = 8.dp)) {
            Canvas(Modifier.fillMaxWidth().height(44.dp)) {
                val span = (hi - lo).coerceAtLeast(1L).toFloat()
                fun x(i: Int) = size.width * i / (d.size - 1)
                fun y(v: Double) = size.height * (0.1f + 0.8f * (1f - ((v - lo) / span).toFloat()))
                drawLine(pal.hair, Offset(0f, y(mean)), Offset(size.width, y(mean)), 1.dp.toPx())
                val path = Path()
                d.forEachIndexed { i, v ->
                    if (i == 0) path.moveTo(x(i), y(v.toDouble())) else path.lineTo(x(i), y(v.toDouble()))
                }
                drawPath(path, pal.muted, style = Stroke(1.dp.toPx()))
                d.forEachIndexed { i, v ->
                    val f = i == fast
                    drawCircle(if (f) pal.accent else pal.ink, if (f) 3.dp.toPx() else 2.dp.toPx(), Offset(x(i), y(v.toDouble())))
                }
            }
            Note(
                "fastest ${swText(lo)} (lap ${fast + 1}) · slowest ${swText(hi)} (lap ${slow + 1}) · mean ${swText(mean.toLong())}"
            )
        }
    }
}

@Composable
fun LapList(frame: MutableLongState, modifier: Modifier) {
    val pal = LocalPal.current
    val s = Stopwatch
    val splits = s.laps
    val d = lapTimes(splits)
    val lo = d.minOrNull() ?: 0L
    val hi = d.maxOrNull() ?: 1L
    val last = splits.lastOrNull() ?: 0L
    val live = splits.isNotEmpty() && (s.running || s.acc > last)
    LazyColumn(modifier) {
        if (splits.isNotEmpty()) {
            item(key = "head") {
                Column {
                    LapRow("lap", "time", "since start", null, pal.muted, header = true)
                    Hairline()
                }
            }
        }
        if (live) {
            item(key = "live") {
                Column { LiveLapRow(frame, splits.size + 1, last) }
            }
        }
        items(splits.size, key = { j -> splits.size - j }) { j ->
            val i = splits.size - 1 - j
            Column {
                LapRow(
                    "${i + 1}", swText(d[i]), swText(splits[i]),
                    d[i].toFloat() / hi.coerceAtLeast(1L).toFloat(),
                    if (d.size > 1 && d[i] == lo) pal.accent else pal.ink
                )
            }
        }
    }
}

/** The lap in progress, in grey, ticking. */
@Composable
fun LiveLapRow(frame: MutableLongState, n: Int, lastSplit: Long) {
    val t = Stopwatch.reading(frame.longValue)
    LapRow("$n", swText(t - lastSplit), swText(t), null, LocalPal.current.muted)
}

@Composable
fun LapRow(n: String, lap: String, split: String, frac: Float?, color: Color, header: Boolean = false) {
    val pal = LocalPal.current
    val st = if (header) {
        MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic)
    } else {
        Num.copy(fontSize = 17.sp)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(n, style = st, color = pal.muted, modifier = Modifier.width(40.dp))
        Text(lap, style = st, color = if (header) pal.muted else color, modifier = Modifier.width(104.dp))
        Text(split, style = st, color = pal.muted, modifier = Modifier.width(104.dp))
        if (frac != null) {
            Box(Modifier.width((56f * frac.coerceIn(0.02f, 1f)).dp).height(3.dp).background(color))
        }
    }
}
