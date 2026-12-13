package com.markbolding.pixelclock

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The home-screen dial timer. The system calls this; the work is in [DialWidget]. */
class DialWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        TimerEngine.init(context)
        DialWidget.update(context)
    }

    override fun onDisabled(context: Context) {
        DialWidget.cancelTick(context)
    }
}

/**
 * Draws the widget: the same red-wedge dial as the Timer tab (as a bitmap), with the time left
 * underneath. While a timer runs, the time is a countdown Chronometer, which ticks every second by
 * itself. The wedge is redrawn every few seconds by a non-waking alarm, so it costs nothing while
 * the screen is off and catches up when the screen comes on.
 */
object DialWidget {
    private const val SIZE = 540   // bitmap pixels; the launcher scales it to fit

    private fun ids(ctx: Context): IntArray =
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, DialWidgetProvider::class.java))

    /** Redraw every placed widget to match the timer. Called whenever the timer changes. */
    fun update(ctx: Context) {
        val ids = ids(ctx)
        if (ids.isEmpty()) {
            cancelTick(ctx)
            return
        }
        val e = TimerEngine
        val now = SystemClock.elapsedRealtime()
        val rem = e.remaining(now)
        val face = faceFor(ctx, maxOf(e.total, rem))

        val v = RemoteViews(ctx.packageName, R.layout.widget_dial)
        v.setImageViewBitmap(R.id.dial, drawDial(ctx, face, rem, e.ringing))
        if (e.running) {
            v.setViewVisibility(R.id.time, View.GONE)
            v.setViewVisibility(R.id.chrono, View.VISIBLE)
            // +999 so it rounds up like the app: 0:01 until the moment it rings.
            v.setChronometer(R.id.chrono, e.end + 999L, null, true)
            v.setChronometerCountDown(R.id.chrono, true)
        } else {
            v.setChronometer(R.id.chrono, now, null, false)
            v.setViewVisibility(R.id.chrono, View.GONE)
            v.setViewVisibility(R.id.time, View.VISIBLE)
            v.setTextViewText(R.id.time, if (e.ringing) "time's up" else timerText(rem))
            val color = when {
                e.ringing -> R.color.widget_accent
                e.paused -> R.color.widget_muted
                else -> R.color.widget_ink
            }
            v.setTextColor(R.id.time, ctx.getColor(color))
        }
        v.setOnClickPendingIntent(R.id.dial, toggleIntent(ctx))
        v.setOnClickPendingIntent(R.id.time, Notify.openTimer(ctx))
        v.setOnClickPendingIntent(R.id.chrono, Notify.openTimer(ctx))
        AppWidgetManager.getInstance(ctx).updateAppWidget(ids, v)

        if (e.running) scheduleTick(ctx, face, rem) else cancelTick(ctx)
    }

    /** The dial chosen in the app, or a bigger one if the time doesn't fit on it. */
    private fun faceFor(ctx: Context, ms: Long): Face {
        var ix = prefs(ctx).getInt("t_face", 2).coerceIn(0, FACES.lastIndex)
        while (ix < FACES.lastIndex && FACES[ix].minutes * 60_000L < ms) ix++
        return FACES[ix]
    }

    private fun drawDial(ctx: Context, face: Face, rem: Long, ringing: Boolean): Bitmap {
        val ink = ctx.getColor(R.color.widget_ink)
        val muted = ctx.getColor(R.color.widget_muted)
        val hair = ctx.getColor(R.color.widget_hair)
        val accent = ctx.getColor(R.color.widget_accent)

        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = SIZE / 2f
        val rw = r * 0.70f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        p.style = Paint.Style.STROKE
        p.strokeWidth = r * 0.008f
        p.color = hair
        c.drawCircle(r, r, rw, p)

        val full = face.minutes * 60_000L
        val frac = (rem.toFloat() / full).coerceIn(0f, 1f)
        if (frac > 0f) {
            p.style = Paint.Style.FILL
            p.color = accent
            c.drawArc(RectF(r - rw, r - rw, r + rw, r + rw), -90f, 360f * frac, true, p)
        }

        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = r * 0.13f
            typeface = Typeface.SERIF
            textAlign = Paint.Align.CENTER
            fontFeatureSettings = "lnum, tnum"
        }
        val textMid = (text.ascent() + text.descent()) / 2f
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.BUTT
        val n = face.minutes * 60 / face.tickSec
        for (i in 0 until n) {
            val sec = i * face.tickSec
            val major = sec % (face.labelEvery * 60) == 0
            val a = 2 * PI * i / n
            val s = sin(a).toFloat()
            val co = -cos(a).toFloat()
            val r0 = if (major) r * 0.73f else r * 0.76f
            val r1 = r * 0.80f
            p.color = if (major) ink else muted
            p.strokeWidth = if (major) r * 0.018f else r * 0.009f
            c.drawLine(r + s * r0, r + co * r0, r + s * r1, r + co * r1, p)
            if (major) {
                val rl = r * 0.91f
                c.drawText((sec / 60).toString(), r + s * rl, r + co * rl - textMid, text)
            }
        }

        p.style = Paint.Style.FILL
        p.color = ink
        c.drawCircle(r, r, r * 0.045f, p)
        if (ringing) {
            p.style = Paint.Style.STROKE
            p.color = accent
            p.strokeWidth = r * 0.03f
            c.drawCircle(r, r, rw, p)
        }
        return bmp
    }

    private fun toggleIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 2,
        Intent(ctx, TimerReceiver::class.java).setAction(TimerReceiver.TOGGLE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun tickIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 1,
        Intent(ctx, TimerReceiver::class.java).setAction(TimerReceiver.TICK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** Next wedge redraw: about every 2 degrees of dial, between 5 and 30 seconds apart. */
    private fun scheduleTick(ctx: Context, face: Face, rem: Long) {
        val step = (face.minutes * 60_000L / 180L).coerceIn(5_000L, 30_000L)
        val next = SystemClock.elapsedRealtime() + minOf(step, rem.coerceAtLeast(1_000L))
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = tickIntent(ctx)
        // ELAPSED_REALTIME (not _WAKEUP): never wakes the phone just to redraw.
        try {
            if (am.canScheduleExactAlarms()) am.setExact(AlarmManager.ELAPSED_REALTIME, next, pi)
            else am.set(AlarmManager.ELAPSED_REALTIME, next, pi)
        } catch (e: SecurityException) {
            am.set(AlarmManager.ELAPSED_REALTIME, next, pi)
        }
    }

    fun cancelTick(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java).cancel(tickIntent(ctx))
    }
}
