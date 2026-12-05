package com.markbolding.pixelclock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import java.util.Date

/** Runs the timer's notification buttons and the alarm itself, even when the app isn't open. */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        TimerEngine.init(context)
        when (intent.action) {
            FIRE -> TimerEngine.fire(context)
            STOP -> TimerEngine.reset(context)
            PAUSE -> TimerEngine.pause(context)
            RESUME -> TimerEngine.start(context)
            ADD -> TimerEngine.add(context, 60_000L)
            TOGGLE -> TimerEngine.toggle(context)
            TICK -> DialWidget.update(context)
        }
    }

    companion object {
        const val FIRE = "com.markbolding.pixelclock.FIRE"
        const val STOP = "com.markbolding.pixelclock.STOP"
        const val PAUSE = "com.markbolding.pixelclock.PAUSE"
        const val RESUME = "com.markbolding.pixelclock.RESUME"
        const val ADD = "com.markbolding.pixelclock.ADD"
        const val TOGGLE = "com.markbolding.pixelclock.TOGGLE"
        const val TICK = "com.markbolding.pixelclock.TICK"
    }
}

/** A wall-clock time in the phone's 12 or 24 hour style, e.g. "6:12 PM". */
fun clockText(ctx: Context, wall: Long): String =
    android.text.format.DateFormat.getTimeFormat(ctx).format(Date(wall))

/**
 * The timer's notifications: a quiet one with a live countdown while it runs (or paused), and a
 * loud one that rings, repeating, when time's up.
 */
object Notify {
    private const val CH_STATUS = "timer"
    private const val CH_RING = "ring"
    private const val ID_STATUS = 1
    private const val ID_RING = 2
    /** Stop ringing on its own after this long. */
    private const val RING_MS = 3 * 60_000L

    fun alarmSound(): Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

    val alarmAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun channels(nm: NotificationManager) {
        nm.createNotificationChannel(
            NotificationChannel(CH_STATUS, "Running timer", NotificationManager.IMPORTANCE_LOW).apply {
                description = "The countdown while a timer runs"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_RING, "Time's up", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Rings when a timer ends"
                setSound(alarmSound(), alarmAttrs)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 500, 500)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    /** Make the notifications match the timer's state. */
    fun update(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        try {
            channels(nm)
            val e = TimerEngine
            if (e.ringing) {
                nm.cancel(ID_STATUS)
                nm.notify(ID_RING, ring(ctx))
                return
            }
            nm.cancel(ID_RING)
            when {
                e.running -> nm.notify(ID_STATUS, running(ctx))
                e.paused -> nm.notify(ID_STATUS, paused(ctx))
                else -> nm.cancel(ID_STATUS)
            }
        } catch (e: SecurityException) {
            // Notifications not allowed; the app rings on screen instead.
        }
    }

    /** Opens PixelClock on the Timer tab. */
    fun openTimer(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 10,
        Intent(ctx, MainActivity::class.java)
            .putExtra(EXTRA_TAB, 1)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun broadcast(ctx: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, action.hashCode(),
        Intent(ctx, TimerReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun act(ctx: Context, label: String, action: String): Notification.Action =
        Notification.Action.Builder(null as Icon?, label, broadcast(ctx, action)).build()

    private fun base(ctx: Context, channel: String): Notification.Builder =
        Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setColor(0xFFC21F1F.toInt())
            .setContentIntent(openTimer(ctx))

    private fun running(ctx: Context): Notification {
        val wallEnd = System.currentTimeMillis() + TimerEngine.remaining()
        return base(ctx, CH_STATUS)
            .setContentTitle("Timer")
            .setContentText("rings at ${clockText(ctx, wallEnd)}")
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(wallEnd)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(act(ctx, "pause", TimerReceiver.PAUSE))
            .addAction(act(ctx, "+1 min", TimerReceiver.ADD))
            .addAction(act(ctx, "cancel", TimerReceiver.STOP))
            .build()
    }

    private fun paused(ctx: Context): Notification =
        base(ctx, CH_STATUS)
            .setContentTitle("Timer paused")
            .setContentText("${timerText(TimerEngine.left)} left")
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .addAction(act(ctx, "resume", TimerReceiver.RESUME))
            .addAction(act(ctx, "reset", TimerReceiver.STOP))
            .build()

    private fun ring(ctx: Context): Notification {
        val n = base(ctx, CH_RING)
            .setContentTitle("Time's up")
            .setContentText("${timerText(TimerEngine.total)} timer")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setDeleteIntent(broadcast(ctx, TimerReceiver.STOP))
            .setTimeoutAfter(RING_MS)
            .addAction(act(ctx, "stop", TimerReceiver.STOP))
            .addAction(act(ctx, "+1 min", TimerReceiver.ADD))
            .build()
        // Repeat the sound until it's stopped, like an alarm, rather than chiming once.
        n.flags = n.flags or Notification.FLAG_INSISTENT
        return n
    }
}
