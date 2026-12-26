package com.markbolding.pixelclock

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

// ===========================================================================
// Engine
// ===========================================================================

/**
 * One countdown timer. Its state is kept here and in shared preferences, so it survives the app
 * closing; AlarmManager holds the alarm and wakes [TimerReceiver] when time's up. Times are
 * measured on SystemClock.elapsedRealtime(), which keeps counting in deep sleep and doesn't jump
 * when the wall clock is changed.
 */
object TimerEngine {
    /** What the timer was set to, in ms. Reset goes back to this. */
    var total by mutableLongStateOf(5 * 60_000L)
        private set

    /** Time left while paused or not started, in ms. */
    var left by mutableLongStateOf(5 * 60_000L)
        private set

    /** elapsedRealtime when it rings, or 0 when it isn't running. */
    var end by mutableLongStateOf(0L)
        private set

    var ringing by mutableStateOf(false)
        private set

    private var loaded = false

    val running: Boolean get() = end > 0L
    val paused: Boolean get() = end == 0L && !ringing && left > 0L && left < total

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        total = p.getLong("t_total", 5 * 60_000L)
        left = p.getLong("t_left", total)
        end = p.getLong("t_end", 0L)
        ringing = p.getBoolean("t_ringing", false)
        if (end > 0L && p.getInt("t_boot", -1) != bootCount(ctx)) {
            // The phone restarted while the timer ran. That clears alarms and restarts the clock
            // the end time was measured on, so keep whatever time is left, paused.
            val wallLeft = p.getLong("t_wall_end", 0L) - System.currentTimeMillis()
            end = 0L
            left = if (wallLeft > 0L) wallLeft else total
            save(ctx)
        }
    }

    fun remaining(now: Long = SystemClock.elapsedRealtime()): Long =
        if (end > 0L) (end - now).coerceAtLeast(0L) else left

    /** Set a new time, and start it if asked. */
    fun set(ctx: Context, ms: Long, andStart: Boolean) {
        cancelAlarm(ctx)
        ringing = false
        end = 0L
        total = ms
        left = ms
        if (andStart && ms > 0L) {
            start(ctx)
        } else {
            save(ctx)
            Notify.update(ctx)
        }
    }

    fun start(ctx: Context) {
        if (running) return
        if (left <= 0L) left = total
        if (left <= 0L) return
        ringing = false
        end = SystemClock.elapsedRealtime() + left
        schedule(ctx)
        save(ctx)
        Notify.update(ctx)
    }

    fun pause(ctx: Context) {
        if (!running) return
        left = remaining()
        end = 0L
        cancelAlarm(ctx)
        save(ctx)
        Notify.update(ctx)
    }

    /** What tapping the dial does: stop ringing, pause, or start. */
    fun toggle(ctx: Context) {
        when {
            ringing -> reset(ctx)
            running -> pause(ctx)
            else -> start(ctx)
        }
    }

    /** Stop (and stop ringing), ready to run the same time again. */
    fun reset(ctx: Context) {
        cancelAlarm(ctx)
        end = 0L
        left = total
        ringing = false
        save(ctx)
        Notify.update(ctx)
    }

    /** Add time. While ringing, this starts a fresh timer of that length, like a snooze. */
    fun add(ctx: Context, ms: Long) {
        when {
            ringing -> set(ctx, ms, true)
            running -> {
                end += ms
                total += ms
                schedule(ctx)
                save(ctx)
                Notify.update(ctx)
            }
            else -> {
                left += ms
                total += ms
                save(ctx)
                Notify.update(ctx)
            }
        }
    }

    /** AlarmManager says time's up. */
    fun fire(ctx: Context) {
        if (!running) return
        // An alarm left over from before time was added: wait for the real one.
        if (end - SystemClock.elapsedRealtime() > 1_500L) {
            schedule(ctx)
            return
        }
        end = 0L
        left = 0L
        ringing = true
        save(ctx)
        Notify.update(ctx)
    }

    fun exactAllowed(ctx: Context): Boolean =
        ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun alarmIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0,
        Intent(ctx, TimerReceiver::class.java).setAction(TimerReceiver.FIRE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = alarmIntent(ctx)
        try {
            if (am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, end, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, end, pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, end, pi)
        }
    }

    private fun cancelAlarm(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java).cancel(alarmIntent(ctx))
    }

    private fun save(ctx: Context) {
        prefs(ctx).edit()
            .putLong("t_total", total)
            .putLong("t_left", left)
            .putLong("t_end", end)
            .putBoolean("t_ringing", ringing)
            .putLong("t_wall_end", if (end > 0L) System.currentTimeMillis() + remaining() else 0L)
            .putInt("t_boot", bootCount(ctx))
            .apply()
        DialWidget.update(ctx)
    }
}

/** Time left as m:ss or h:mm:ss, rounded up, so it reads 0:01 until the moment it rings. */
fun timerText(ms: Long): String {
    val s = (ms + 999L) / 1000L
    val h = s / 3600L
    val m = (s / 60L) % 60L
    val sec = s % 60L
    return if (h > 0) fmt("%d:%02d:%02d", h, m, sec) else fmt("%d:%02d", m, sec)
}

// ===========================================================================
// Dial
// ===========================================================================

/** A dial face: its full span, how often to label and tick it, and what dragging snaps to. */
data class Face(val minutes: Int, val labelEvery: Int, val tickSec: Int, val snapSec: Int)

val FACES = listOf(
    Face(minutes = 5, labelEvery = 1, tickSec = 10, snapSec = 5),
    Face(minutes = 15, labelEvery = 1, tickSec = 30, snapSec = 15),
    Face(minutes = 60, labelEvery = 5, tickSec = 60, snapSec = 60),
    Face(minutes = 120, labelEvery = 10, tickSec = 120, snapSec = 60),
)

val PRESETS = listOf(1, 3, 5, 10, 15, 25, 30, 60)

/**
 * A Time Timer style dial: the time left is a red wedge from twelve o'clock, shrinking back
 * toward twelve as it runs. Drag around the dial to set it; tap to start, pause or stop.
 * [remaining] is read only while drawing, so the wedge can move every frame without
 * recomposing anything else.
 */
@Composable
fun Dial(
    face: Face,
    remaining: () -> Long,
    ringing: Boolean,
    modifier: Modifier,
    onDrag: (Long) -> Unit,
    onRelease: () -> Unit,
    onTap: () -> Unit,
) {
    val pal = LocalPal.current
    val tm = rememberTextMeasurer()
    val labelStyle = Num.copy(fontSize = 14.sp, color = pal.muted)
    val dragCb by rememberUpdatedState(onDrag)
    val releaseCb by rememberUpdatedState(onRelease)
    val tapCb by rememberUpdatedState(onTap)
    val full = face.minutes * 60_000L
    val snap = face.snapSec * 1000L

    Canvas(
        modifier
            .pointerInput(Unit) { detectTapGestures { tapCb() } }
            .pointerInput(face) {
                var prev = -1L
                fun valueAt(p: Offset): Long {
                    val dx = p.x - size.width / 2f
                    val dy = p.y - size.height / 2f
                    var a = atan2(dx.toDouble(), (-dy).toDouble())   // 0 at twelve, clockwise
                    if (a < 0) a += 2 * PI
                    var v = (a / (2 * PI) * full).toLong()
                    v = (v + snap / 2) / snap * snap
                    // Don't wrap past twelve: sliding through the top pins at full or at zero.
                    if (prev >= 0L) {
                        if (prev > full * 3 / 4 && v < full / 4) v = full
                        else if (prev < full / 4 && v > full * 3 / 4) v = 0L
                    }
                    v = v.coerceIn(0L, full)
                    prev = v
                    return v
                }
                detectDragGestures(
                    onDragStart = { o ->
                        prev = -1L
                        dragCb(valueAt(o))
                    },
                    onDragEnd = { releaseCb() },
                    onDragCancel = { releaseCb() },
                ) { change, _ ->
                    change.consume()
                    dragCb(valueAt(change.position))
                }
            }
    ) {
        val r = size.minDimension / 2f
        val c = center
        val rw = r * 0.70f
        fun at(turn: Double, rad: Float) =
            Offset(c.x + rad * sin(2 * PI * turn).toFloat(), c.y - rad * cos(2 * PI * turn).toFloat())

        drawCircle(pal.hair, rw, c, style = Stroke(1.dp.toPx()))
        val frac = (remaining().toFloat() / full).coerceIn(0f, 1f)
        if (frac > 0f) {
            drawArc(
                pal.accent, -90f, 360f * frac, true,
                topLeft = Offset(c.x - rw, c.y - rw), size = Size(2 * rw, 2 * rw)
            )
        }

        val nTicks = face.minutes * 60 / face.tickSec
        for (i in 0 until nTicks) {
            val sec = i * face.tickSec
            val major = sec % (face.labelEvery * 60) == 0
            val turn = i.toDouble() / nTicks
            drawLine(
                if (major) pal.ink else pal.muted,
                at(turn, if (major) r * 0.73f else r * 0.76f),
                at(turn, r * 0.80f),
                if (major) 1.6.dp.toPx() else 0.8.dp.toPx()
            )
            if (major) {
                val lay = tm.measure(AnnotatedString((sec / 60).toString()), labelStyle)
                val o = at(turn, r * 0.90f)
                drawText(lay, topLeft = Offset(o.x - lay.size.width / 2f, o.y - lay.size.height / 2f))
            }
        }
        drawCircle(pal.ink, r * 0.045f, c)
        if (ringing) drawCircle(pal.accent, rw, c, style = Stroke(2.5.dp.toPx()))
    }
}

// ===========================================================================
// Timer tab
// ===========================================================================

@Composable
fun TimerTab(onScreen: Boolean, request: Long, onRequestHandled: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val e = TimerEngine
    val p = remember { prefs(ctx) }
    var faceIx by remember { mutableIntStateOf(p.getInt("t_face", 2).coerceIn(0, FACES.lastIndex)) }
    var drag by remember { mutableStateOf<Long?>(null) }

    val nm = remember { ctx.getSystemService(NotificationManager::class.java) }
    var notifOn by remember { mutableStateOf(nm.areNotificationsEnabled()) }
    var exact by remember { mutableStateOf(TimerEngine.exactAllowed(ctx)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifOn = nm.areNotificationsEnabled()
        Notify.update(ctx)
    }
    LaunchedEffect(onScreen) {
        if (onScreen) {
            notifOn = nm.areNotificationsEnabled()
            exact = TimerEngine.exactAllowed(ctx)
        }
    }

    fun askNotif() {
        if (!notifOn && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    fun pickFace(ix: Int) {
        faceIx = ix
        p.edit().putInt("t_face", ix).apply()
        DialWidget.update(ctx)
    }
    fun go(ms: Long) {
        if (ms > 0L) askNotif()
        e.set(ctx, ms, andStart = ms > 0L)
    }
    /** Start [ms] on the smallest dial that holds it, so short times get a big wedge. */
    fun goFitted(ms: Long) {
        val fit = FACES.indexOfFirst { it.minutes * 60_000L >= ms }
        pickFace(if (fit < 0) FACES.lastIndex else fit)
        go(ms)
    }
    fun tap() {
        if (!e.ringing && !e.running) askNotif()
        e.toggle(ctx)
    }

    // A timer asked for by another app, such as mbHome's "timer 5".
    LaunchedEffect(request) {
        if (request > 0L) {
            goFitted(request)
            onRequestHandled()
        }
    }

    // Two clocks: every frame for the wedge (read only while drawing), and ten times a second
    // for the numbers.
    val frame = remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val running = e.running
    LaunchedEffect(running, onScreen) {
        val t0 = SystemClock.elapsedRealtime()
        frame.longValue = t0
        tick = t0
        if (running && onScreen) {
            while (true) {
                withFrameNanos { }
                val t = SystemClock.elapsedRealtime()
                frame.longValue = t
                if (t - tick >= 100L) tick = t
            }
        }
    }
    val shown = drag ?: e.remaining(tick)
    val face = FACES[faceIx]

    val dial: @Composable (Modifier) -> Unit = { m ->
        Dial(
            face = face,
            remaining = { drag ?: e.remaining(frame.longValue) },
            ringing = e.ringing,
            modifier = m,
            onDrag = { drag = it },
            onRelease = {
                val v = drag
                drag = null
                if (v != null) go(v)
            },
            onTap = { tap() },
        )
    }

    val info: @Composable () -> Unit = {
        val big = 60.sp
        Text(
            if (e.ringing && drag == null) "time's up" else timerText(shown),
            style = Num.copy(fontSize = big, lineHeight = big),
            color = if (e.ringing && drag == null) pal.accent else pal.ink,
            maxLines = 1,
            softWrap = false,
        )
        val note = when {
            drag != null -> "release to start"
            e.ringing -> "tap the dial to stop"
            e.running -> "rings at ${clockText(ctx, System.currentTimeMillis() + e.remaining(tick))}"
            e.paused -> "paused · tap the dial to carry on"
            e.total > 0L -> "tap the dial to start, or drag around it to set a time"
            else -> "drag around the dial from twelve to set a time"
        }
        Note(note)
        Row {
            val gap = 28.dp
            when {
                e.ringing -> {
                    BigAction("stop", pal.accent) { e.reset(ctx) }
                    Spacer(Modifier.width(gap))
                    BigAction("+1 min") { e.add(ctx, 60_000L) }
                }
                e.running -> {
                    BigAction("pause") { e.pause(ctx) }
                    Spacer(Modifier.width(gap))
                    BigAction("+1 min") { e.add(ctx, 60_000L) }
                    Spacer(Modifier.width(gap))
                    BigAction("reset", pal.muted) { e.reset(ctx) }
                }
                e.paused -> {
                    BigAction("resume", pal.accent) {
                        askNotif()
                        e.start(ctx)
                    }
                    Spacer(Modifier.width(gap))
                    BigAction("reset", pal.muted) { e.reset(ctx) }
                }
                e.total > 0L -> BigAction("start", pal.accent) {
                    askNotif()
                    e.start(ctx)
                }
            }
        }
        Hairline()
        val presetIx = if (e.total % 60_000L == 0L) PRESETS.indexOf((e.total / 60_000L).toInt()) else -1
        TokenPicker("start", PRESETS.map { it.toString() }, presetIx, "min") { i ->
            goFitted(PRESETS[i] * 60_000L)
        }
        TokenPicker("dial", FACES.map { it.minutes.toString() }, faceIx, "min") { pickFace(it) }
        if (!notifOn) {
            Note(
                "Notifications are off, so the timer can only ring while mbClock is on screen. " +
                    "Allow them to hear it anywhere, even with the phone locked.",
                pal.accent
            )
            Row {
                if (Build.VERSION.SDK_INT >= 33) {
                    ActionText("allow", pal.accent) { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    Spacer(Modifier.width(24.dp))
                }
                ActionText("notification settings", pal.muted) {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    )
                }
            }
        }
        if (!exact) {
            Note("Exact alarms are off for mbClock, so a timer may ring a little late.", pal.accent)
        }
        Spacer(Modifier.height(16.dp))
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            val s = minOf(maxHeight * 0.94f, maxWidth * 0.5f)
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                dial(Modifier.size(s))
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { info() }
            }
        } else {
            val s = minOf(maxWidth, maxHeight * 0.55f)
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(6.dp))
                dial(Modifier.size(s))
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) { info() }
            }
        }
    }
}

/** The Timer tab's title, with the time left while a timer runs and another tab is showing. */
@Composable
fun TimerTabLabel(selected: Boolean, onScreen: Boolean, onClick: () -> Unit) {
    val e = TimerEngine
    val live = e.running && !selected && onScreen
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(live) {
        now = SystemClock.elapsedRealtime()
        while (live) {
            kotlinx.coroutines.delay(250L)
            now = SystemClock.elapsedRealtime()
        }
    }
    val t = now
    val label = when {
        e.ringing && !selected -> "Timer ●"
        live -> "Timer " + timerText(e.remaining(t))
        else -> "Timer"
    }
    TabText(label, selected, onClick)
}
