package com.markbolding.pixelclock

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.IsoFields
import java.util.Date
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Clock face choices, shared by the Clock tab and desk mode. */
object ClockSettings {
    var face by mutableIntStateOf(0)        // 0 digits, 1 dial
    var h24 by mutableStateOf(false)
    var secs by mutableStateOf(true)
    private var loaded = false

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        face = p.getInt("c_face", 0)
        h24 = p.getBoolean("c_24", DateFormat.is24HourFormat(ctx))
        secs = p.getBoolean("c_secs", true)
    }

    fun save(ctx: Context) {
        prefs(ctx).edit().putInt("c_face", face).putBoolean("c_24", h24).putBoolean("c_secs", secs).apply()
    }
}

/** Wall-clock milliseconds, updated just after each second turns over while on screen. */
@Composable
fun rememberSecond(onScreen: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(onScreen) {
        now = System.currentTimeMillis()
        if (onScreen) {
            while (true) {
                delay(1000L - System.currentTimeMillis() % 1000L + 3L)
                now = System.currentTimeMillis()
            }
        }
    }
    return now
}

/** Milliseconds since local midnight. */
fun msOfDay(now: Long): Long = Math.floorMod(now + TimeZone.getDefault().getOffset(now), 86_400_000L)

// ===========================================================================
// Faces
// ===========================================================================

/** The chosen face, as large as fits in width x height. */
@Composable
fun ClockFace(now: Long, onScreen: Boolean, width: Dp, height: Dp, color: Color) {
    val c = ClockSettings
    if (c.face == 1) {
        AnalogClock(now, c.secs, onScreen, minOf(width, height), color)
    } else {
        // Hours and minutes are about 2.6 em wide in a serif with tabular figures; seconds and
        // am/pm sit stacked to the right at a third of the size.
        val factor = 2.62f + if (c.secs || !c.h24) 0.5f else 0f
        DigitalTime(now, c.h24, c.secs, minOf(width / factor, height / 1.15f), color)
    }
}

@Composable
fun DigitalTime(now: Long, h24: Boolean, secs: Boolean, em: Dp, color: Color) {
    val pal = LocalPal.current
    val d = LocalDensity.current
    val t = msOfDay(now) / 1000L
    val h = (t / 3600L).toInt()
    val m = ((t / 60L) % 60L).toInt()
    val s = (t % 60L).toInt()
    val hm = if (h24) fmt("%02d:%02d", h, m) else fmt("%d:%02d", (h + 11) % 12 + 1, m)
    val big = with(d) { em.toSp() }
    val small = with(d) { (em * 0.30f).toSp() }
    Row(verticalAlignment = Alignment.Bottom) {
        Text(hm, style = Num.copy(fontSize = big, lineHeight = big), color = color, maxLines = 1, softWrap = false)
        if (secs || !h24) {
            Column(Modifier.padding(start = em * 0.07f, bottom = em * 0.17f)) {
                if (!h24) {
                    Text(
                        if (h < 12) "am" else "pm",
                        style = Num.copy(fontSize = small, lineHeight = small),
                        color = pal.muted, maxLines = 1, softWrap = false
                    )
                }
                if (secs) {
                    Text(
                        fmt("%02d", s),
                        style = Num.copy(fontSize = small, lineHeight = small),
                        color = pal.muted, maxLines = 1, softWrap = false
                    )
                }
            }
        }
    }
}

/**
 * A plain dial: hairline minute ticks, four numerals, ink hands and a red sweep second hand.
 * With seconds on, the hand sweeps smoothly; the frame clock is read only in the draw phase,
 * so the rest of the screen isn't recomposed every frame.
 */
@Composable
fun AnalogClock(second: Long, secs: Boolean, onScreen: Boolean, dim: Dp, color: Color) {
    val pal = LocalPal.current
    val tm = rememberTextMeasurer()
    val frame = remember { mutableLongStateOf(second) }
    LaunchedEffect(secs, onScreen) {
        if (secs && onScreen) {
            while (true) {
                withFrameNanos { }
                frame.longValue = System.currentTimeMillis()
            }
        }
    }
    Canvas(Modifier.size(dim)) {
        val now = if (secs) frame.longValue else second
        val day = msOfDay(now)
        val hours = day / 3_600_000.0
        val minutes = (day % 3_600_000L) / 60_000.0
        val seconds = (day % 60_000L) / 1000.0
        val r = size.minDimension / 2f
        val c = center
        fun at(turn: Double, rad: Float) =
            Offset(c.x + rad * sin(2 * PI * turn).toFloat(), c.y - rad * cos(2 * PI * turn).toFloat())

        for (i in 0 until 60) {
            val hour = i % 5 == 0
            drawLine(
                if (hour) color else pal.muted,
                at(i / 60.0, if (hour) r * 0.86f else r * 0.92f),
                at(i / 60.0, r * 0.97f),
                if (hour) 2.dp.toPx() else 0.8.dp.toPx()
            )
        }
        val labelStyle = Num.copy(fontSize = (r * 0.13f).toSp(), color = pal.muted)
        listOf(12, 3, 6, 9).forEach { n ->
            val lay = tm.measure(AnnotatedString(n.toString()), labelStyle)
            val o = at((n % 12) / 12.0, r * 0.70f)
            drawText(lay, topLeft = Offset(o.x - lay.size.width / 2f, o.y - lay.size.height / 2f))
        }
        drawLine(color, c, at((hours % 12.0) / 12.0, r * 0.50f), r * 0.045f, cap = StrokeCap.Round)
        drawLine(color, c, at(minutes / 60.0, r * 0.80f), r * 0.028f, cap = StrokeCap.Round)
        if (secs) {
            drawLine(pal.accent, at(seconds / 60.0 + 0.5, r * 0.16f), at(seconds / 60.0, r * 0.90f), r * 0.010f + 0.6f, cap = StrokeCap.Round)
            drawCircle(pal.accent, r * 0.035f, c)
        } else {
            drawCircle(color, r * 0.04f, c)
        }
    }
}

// ===========================================================================
// Clock tab
// ===========================================================================

@Composable
fun ClockTab(onScreen: Boolean, awake: Boolean, onAwake: (Boolean) -> Unit, onDesk: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val c = ClockSettings
    val now = rememberSecond(onScreen)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth
        val h = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().clickable { onDesk() }, contentAlignment = Alignment.Center) {
                ClockFace(now, onScreen, w, if (w > h) h * 0.62f else h * 0.42f, pal.ink)
            }
            Spacer(Modifier.height(12.dp))
            DateLines(now)
            Spacer(Modifier.height(10.dp))
            DayLine(now, c.h24)
            Spacer(Modifier.height(6.dp))
            Hairline()
            TokenPicker("face", listOf("digits", "dial"), c.face, null) {
                c.face = it
                c.save(ctx)
            }
            TokenPicker("hours", listOf("12", "24"), if (c.h24) 1 else 0, null) {
                c.h24 = it == 1
                c.save(ctx)
            }
            TokenPicker("seconds", listOf("off", "on"), if (c.secs) 1 else 0, null) {
                c.secs = it == 1
                c.save(ctx)
            }
            TokenPicker("screen", listOf("sleeps", "stays on"), if (awake) 1 else 0, null) { onAwake(it == 1) }
            ActionText("desk mode", pal.accent) { onDesk() }
            Note(
                "Desk mode fills the screen with the clock and keeps it on. Tap it or swipe back to leave " +
                    "(tapping the clock above starts it too). It moves the clock a few pixels each minute so " +
                    "the screen doesn't burn in, and dims it in dark mode. Turn the phone sideways for a bigger clock."
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun DateLines(now: Long) {
    val pal = LocalPal.current
    val z = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    Text(z.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), style = MaterialTheme.typography.titleLarge)

    val tz = TimeZone.getDefault()
    val zoneName = tz.getDisplayName(tz.inDaylightTime(Date(now)), TimeZone.LONG)
    val off = z.offset.totalSeconds / 60
    val offText = "UTC" + (if (off < 0) "−" else "+") + (abs(off) / 60) +
        (if (abs(off) % 60 != 0) fmt(":%02d", abs(off) % 60) else "")
    val utc = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC)
    val small = Num.copy(fontSize = 15.sp)
    Text(
        "$zoneName, $offText · UTC now ${fmt("%02d:%02d", utc.hour, utc.minute)}",
        style = small, color = pal.muted, modifier = Modifier.padding(top = 2.dp)
    )
    Text(
        "day ${z.dayOfYear} of ${z.toLocalDate().lengthOfYear()} · week ${z.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}",
        style = small, color = pal.muted
    )
}

/** The day as a line from midnight to midnight: the part already gone in ink, now as a red dot. */
@Composable
fun DayLine(now: Long, h24: Boolean) {
    val pal = LocalPal.current
    val tm = rememberTextMeasurer()
    val labelStyle = Num.copy(fontSize = 12.sp, color = pal.muted)
    val labels = if (h24) listOf("0", "6", "12", "18", "24") else listOf("12am", "6am", "noon", "6pm", "12am")
    Canvas(Modifier.fillMaxWidth().height(34.dp)) {
        val frac = msOfDay(now) / 86_400_000f
        val y = 8.dp.toPx()
        val w = size.width
        drawLine(pal.hair, Offset(0f, y), Offset(w, y), 1.dp.toPx())
        drawLine(pal.ink, Offset(0f, y), Offset(w * frac, y), 2.dp.toPx())
        for (hh in 0..24 step 3) {
            val x = w * hh / 24f
            val t = if (hh % 6 == 0) 4.dp.toPx() else 2.dp.toPx()
            drawLine(pal.muted, Offset(x, y - t), Offset(x, y + t), 1.dp.toPx())
        }
        labels.forEachIndexed { i, s ->
            val lay = tm.measure(AnnotatedString(s), labelStyle)
            val x = (w * i / 4f - lay.size.width / 2f).coerceIn(0f, w - lay.size.width)
            drawText(lay, topLeft = Offset(x, y + 6.dp.toPx()))
        }
        drawCircle(pal.accent, 3.5.dp.toPx(), Offset(w * frac, y))
    }
}

// ===========================================================================
// Desk mode
// ===========================================================================

@Composable
fun DeskClock(onScreen: Boolean, dark: Boolean, onExit: () -> Unit) {
    val pal = LocalPal.current
    val now = rememberSecond(onScreen)
    // Dim in dark mode, for a bedside or a bench at night.
    val color = if (dark) pal.muted else pal.ink
    // Shift a few pixels each minute, around a 5 x 5 grid, so no pixel stays lit for hours (OLED burn-in).
    val m = (now / 60_000L).toInt()
    val dx = ((m % 5) - 2) * 3
    val dy = (((m / 5) % 5) - 2) * 3
    BoxWithConstraints(
        Modifier.fillMaxSize().background(pal.paper).clickable { onExit() },
        contentAlignment = Alignment.Center
    ) {
        val w = maxWidth * 0.92f
        val h = maxHeight * 0.92f
        Column(Modifier.offset(dx.dp, dy.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ClockFace(now, onScreen, w, h * 0.80f, color)
            val z = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
            Text(
                z.format(DateTimeFormatter.ofPattern("EEEE, MMMM d")),
                style = MaterialTheme.typography.titleLarge,
                color = pal.muted
            )
        }
    }
}
