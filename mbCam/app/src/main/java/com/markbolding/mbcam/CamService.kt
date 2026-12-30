package com.markbolding.mbcam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.OrientationEventListener
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("mbcam", Context.MODE_PRIVATE)

/** The page's password. The first one is made up, without letters that look alike. */
fun password(ctx: Context): String = synchronized(TAG) {
    prefs(ctx).getString("password", null) ?: run {
        val letters = "abcdefghjkmnpqrstuvwxyz23456789"
        val r = SecureRandom()
        val made = (1..3).joinToString("-") { (1..4).map { letters[r.nextInt(letters.length)] }.joinToString("") }
        prefs(ctx).edit().putString("password", made).commit()
        made
    }
}

/** What the app's own screen shows. */
data class Status(
    val running: Boolean = false,
    val cameraOn: Boolean = false,
    val watchers: Int = 0,
    val lens: String = "",
    val lenses: List<Lens> = emptyList(),
    val lapseEvery: Int = 0,
    val lapseFrames: Int = 0,
    val saving: Boolean = false,
    val note: String? = null,
    val problem: String? = null,
)

val LAPSE_EVERY = listOf(2, 5, 10, 30, 60, 300)

/**
 * Keeps mbCam going with the screen off. While it runs, the page is up; the camera itself is only
 * open while someone watches, or a still or time-lapse frame is being taken.
 */
class CamService : Service() {
    companion object {
        val status = MutableStateFlow(Status())
        @Volatile var running: CamService? = null
            private set
        private const val STOP = "com.markbolding.mbcam.STOP"
        private const val CHANNEL = "camera"

        fun start(ctx: Context) {
            status.value = Status()
            ContextCompat.startForegroundService(ctx, Intent(ctx, CamService::class.java))
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, CamService::class.java)) }
    }

    val frames = Frames()
    private val main = Handler(Looper.getMainLooper())
    private var eye: Eye? = null
    private var server: Server? = null
    private var wake: PowerManager.WakeLock? = null
    private var tilt: OrientationEventListener? = null
    private val watchers = AtomicInteger()
    @Volatile private var previewing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        if (eye != null) return START_NOT_STICKY
        try {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Camera", NotificationManager.IMPORTANCE_LOW))
            ServiceCompat.startForeground(this, 1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
            val e = Eye(this, frames::put, ::changed)
            eye = e
            prefs(this).getString("lens", null)?.let { k -> e.lenses.firstOrNull { it.key == k } }?.let { e.pick(it) }
            tilt = object : OrientationEventListener(this) {
                override fun onOrientationChanged(d: Int) {
                    if (d == ORIENTATION_UNKNOWN) return // lying flat, keep the last one
                    // Turn only once it's clearly past the corner, so it doesn't flicker at 45 degrees
                    val off = Math.floorMod(d - e.held + 180, 360) - 180
                    if (off > 55 || off < -55) e.held = (d + 45) / 90 * 90 % 360
                }
            }.apply { enable() }
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mbCam:serving").apply { acquire() }
            server = Server(this).apply { start() }
            running = this
            e.onFrames { rescue() }
            changed()
        } catch (x: Exception) {
            Log.w(TAG, "couldn't start", x)
            status.value = Status(problem = when (x) {
                is java.net.BindException -> "Another app is using port $PORT, so the page can't start."
                else -> x.message ?: "The camera couldn't start."
            })
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = null
        server?.stop()
        stopLapse()
        tilt?.disable()
        eye?.release()
        wake?.let { if (it.isHeld) it.release() }
        main.removeCallbacksAndMessages(null)
        status.value = Status(problem = status.value.problem.takeIf { eye == null || server == null })
        super.onDestroy()
    }

    // ---- Who's looking ---------------------------------------------------

    fun watching(change: Int) { watchers.addAndGet(change); lookAgain() }

    /** The app's own preview, while its screen is showing. */
    fun preview(on: Boolean) { previewing = on; lookAgain() }

    private fun lookAgain() {
        synchronized(watchers) { eye?.setLive(watchers.get() > 0 || previewing) }
        changed()
    }

    // ---- What the page can do --------------------------------------------

    /** Null when it worked, otherwise what to say. */
    fun pickLens(key: String): String? {
        val e = eye ?: return "mbCam is stopping"
        val l = e.lenses.firstOrNull { it.key == key } ?: return "No such lens"
        if (lapse != null && l != e.lens) return "The time-lapse is using this lens. Stop it first."
        e.pick(l)
        prefs(this).edit().putString("lens", key).apply()
        changed()
        return null
    }

    /** Waits for the picture. Gives its name, or what went wrong. */
    fun takeStill(): Pair<String?, String?> {
        val e = eye ?: return null to "mbCam is stopping"
        val done = CountDownLatch(1)
        var result: Pair<String?, String?> = null to "The camera didn't answer"
        e.shoot(Kind.STILL) { image, problem ->
            result = if (image == null) null to problem else try {
                val b = image.planes[0].buffer
                val name = saveStill(this, ByteArray(b.remaining()).also { b.get(it) })
                name to (if (name == null) "The phone couldn't save it" else null)
            } catch (x: Exception) {
                Log.w(TAG, "still not saved", x)
                null to "The phone couldn't save it"
            }
            done.countDown()
        }
        done.await(25, TimeUnit.SECONDS)
        result.first?.let { note = "Saved $it" }
        changed()
        return result
    }

    // ---- Time-lapse ------------------------------------------------------

    private class Running(val lapse: Lapse, val raw: File, val every: Int) {
        @Volatile var busy = false
        var due = SystemClock.uptimeMillis()
    }
    @Volatile private var lapse: Running? = null
    @Volatile private var saving = false
    @Volatile private var note: String? = null
    @Volatile private var lapseProblem: String? = null
    private fun lapseDir() = File(filesDir, "lapse").apply { mkdirs() }

    @Synchronized
    fun startLapse(every: Int): String? {
        val e = eye ?: return "mbCam is stopping"
        if (every !in LAPSE_EVERY) return "Pick how often"
        if (lapse != null) return "A time-lapse is already going"
        if (lapseDir().usableSpace < LOW_SPACE) return "The phone is nearly full"
        val raw = File(lapseDir(), "${System.currentTimeMillis()}.raw")
        val r = Running(Lapse(raw, e.turn), raw, every)
        lapse = r
        note = null
        lapseProblem = null
        // Close together, keep the camera open between frames. Far apart, let it rest and stay cool.
        e.lingerMs = if (every <= 30) every * 1000L + 4_000 else 3_000
        main.post { tick(r) }
        changed()
        return null
    }

    private fun tick(r: Running) {
        val e = eye ?: return
        if (lapse !== r) return
        if (r.raw.parentFile!!.usableSpace < LOW_SPACE) {
            stopLapse()
            lapseProblem = "The time-lapse stopped because the phone is nearly full."
            changed()
            return
        }
        if (!r.busy) {
            r.busy = true
            e.shoot(Kind.LAPSE) { image, problem ->
                lapseProblem = if (image == null) problem else try {
                    r.lapse.add(image); null
                } catch (x: Exception) {
                    Log.w(TAG, "time-lapse frame lost", x)
                    "A time-lapse frame couldn't be saved"
                }
                r.busy = false
                changed()
            }
        }
        do r.due += r.every * 1000L while (r.due < SystemClock.uptimeMillis())
        main.postAtTime({ tick(r) }, r.due)
    }

    @Synchronized
    fun stopLapse() {
        val r = lapse ?: return
        lapse = null
        saving = true
        eye?.lingerMs = 3_000
        eye?.onFrames {
            r.lapse.finish()
            keep(r.raw, "Saved")
            saving = false
            changed()
        }
        changed()
    }

    private fun keep(raw: File, how: String) {
        try {
            saveLapse(this, raw)?.let { note = "$how $it" }
            raw.delete()
        } catch (e: Exception) {
            Log.w(TAG, "time-lapse not saved, will try again next start", e)
            lapseProblem = "The time-lapse couldn't be saved. mbCam will try again next time it starts."
        }
    }

    /** Time-lapses cut short by a crash or a flat battery become videos the next time mbCam starts. */
    private fun rescue() {
        val left = lapseDir().listFiles().orEmpty().filter { it != lapse?.raw }
        left.forEach { keep(it, "Rescued") }
        if (left.isNotEmpty()) changed()
    }

    // ---- Telling people --------------------------------------------------

    fun passwordChanged() { server?.forgetEveryone() }

    private fun now(): Status {
        val e = eye
        val l = lapse
        return Status(
            running = running === this, cameraOn = e?.isOpen == true, watchers = watchers.get(),
            lens = e?.lens?.key ?: "", lenses = e?.lenses ?: emptyList(),
            lapseEvery = l?.every ?: 0, lapseFrames = l?.lapse?.frames ?: 0, saving = saving,
            note = note, problem = e?.problem ?: lapseProblem,
        )
    }

    private var shown = ""

    private fun changed() {
        main.post {
            if (running !== this) return@post
            val s = now()
            status.value = s
            val line = line(s)
            if (line != shown) {
                shown = line
                getSystemService(NotificationManager::class.java).notify(1, notification(line))
            }
        }
    }

    private fun line(s: Status): String {
        val who = if (s.watchers == 1) "1 watching" else "${s.watchers} watching"
        return listOfNotNull(
            if (s.cameraOn) "Camera on" else "Camera off, page ready",
            who.takeIf { s.watchers > 0 },
            "time-lapse running".takeIf { s.lapseEvery > 0 },
        ).joinToString(", ")
    }

    private fun notification(text: String = "Starting"): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, CamService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_cam)
            .setContentTitle("mbCam")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", stop)
            .build()
    }

    fun stateJson(): JSONObject {
        val s = now()
        val b = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.let { 100 * it.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100) }
        return JSONObject()
            .put("camera", s.cameraOn)
            .put("watchers", s.watchers)
            .put("lens", s.lens)
            .put("lenses", JSONArray(s.lenses.map { JSONObject().put("key", it.key).put("label", it.label) }))
            .put("every", s.lapseEvery)
            .put("frames", s.lapseFrames)
            .put("saving", s.saving)
            .put("note", s.note ?: JSONObject.NULL)
            .put("problem", s.problem ?: JSONObject.NULL)
            .put("battery", level ?: JSONObject.NULL)
            .put("plugged", (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0)
            .put("warmth", (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10)
    }
}

private const val LOW_SPACE = 500_000_000L
