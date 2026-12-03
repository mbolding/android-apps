package com.markbolding.pixellog

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

// ===========================================================================
// Sensor metadata
// ===========================================================================

data class Rate(val label: String, val us: Int)

/** Requested sampling rates. Sensors may run a little faster or slower than asked. */
val RATES = listOf(
    Rate("1", 1_000_000),
    Rate("10", 100_000),
    Rate("50", 20_000),
    Rate("200", 5_000),
    Rate("max", 0),          // 0 µs = as fast as the sensor goes
)

/** Identifies a sensor in saved settings; wake-up variants often share a name with the plain one. */
fun sensorKey(s: Sensor) = "${s.stringType}|${s.name}|${if (s.isWakeUpSensor) "wake" else "plain"}"

fun unitsFor(type: Int): String = when (type) {
    Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GRAVITY, Sensor.TYPE_LINEAR_ACCELERATION,
    Sensor.TYPE_ACCELEROMETER_UNCALIBRATED -> "m/s²"
    Sensor.TYPE_GYROSCOPE, Sensor.TYPE_GYROSCOPE_UNCALIBRATED -> "rad/s"
    Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED -> "µT"
    Sensor.TYPE_PRESSURE -> "hPa"
    Sensor.TYPE_LIGHT -> "lux"
    Sensor.TYPE_PROXIMITY -> "cm"
    Sensor.TYPE_AMBIENT_TEMPERATURE -> "°C"
    Sensor.TYPE_RELATIVE_HUMIDITY -> "%"
    Sensor.TYPE_STEP_COUNTER -> "steps"
    Sensor.TYPE_HEART_RATE -> "bpm"
    Sensor.TYPE_HINGE_ANGLE -> "°"
    else -> ""
}

private val XYZ_TYPES = setOf(
    Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GRAVITY, Sensor.TYPE_LINEAR_ACCELERATION,
    Sensor.TYPE_GYROSCOPE, Sensor.TYPE_MAGNETIC_FIELD,
)
private val UNCAL_TYPES = setOf(
    Sensor.TYPE_ACCELEROMETER_UNCALIBRATED, Sensor.TYPE_GYROSCOPE_UNCALIBRATED,
    Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED,
)
private val ROTATION_TYPES = setOf(
    Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR,
)

/** Names for a sensor's values, used for the plot labels and the CSV header. */
fun axisNames(type: Int, n: Int): List<String> {
    val names = when {
        type in XYZ_TYPES -> listOf("x", "y", "z")
        type in UNCAL_TYPES -> listOf("x", "y", "z", "bias x", "bias y", "bias z")
        type in ROTATION_TYPES -> listOf("x", "y", "z", "w", "accuracy")
        n == 1 -> listOf("value")
        else -> emptyList()
    }
    return List(n) { names.getOrElse(it) { "v${it + 1}" } }
}

/** Sensors that stream values. One-shot and gesture-trigger sensors need a different API. */
fun streams(s: Sensor) = s.reportingMode == Sensor.REPORTING_MODE_CONTINUOUS ||
    s.reportingMode == Sensor.REPORTING_MODE_ON_CHANGE

const val MAX_AXES = 6
const val CSV_VALUES = 16                  // value columns in the CSV header (v1..v16)
const val RING = 300                       // samples kept for the plots
const val DISPLAY_NS = 33_000_000L         // keep at most ~30 points per second for the plots

// ===========================================================================
// One selected sensor: its latest values and a ring buffer for the plots.
// Written on the sensor thread, read by the UI. Torn reads only affect a frame.
// ===========================================================================

class Feed(val sensor: Sensor, val id: String) {
    val type = sensor.type
    val units = unitsFor(type)
    val ring = Array(MAX_AXES) { FloatArray(RING) }

    @Volatile var n = 0
    @Volatile var head = 0
    @Volatile var count = 0
    @Volatile var last = FloatArray(0)
    @Volatile var rateHz = 0f
    @Volatile var accuracy = 0

    private var lastTs = 0L
    private var lastPushTs = 0L

    fun idx(i: Int) = (head - count + i + RING) % RING

    fun onEvent(e: SensorEvent) {
        val m = minOf(e.values.size, MAX_AXES)
        if (lastTs != 0L) {
            val dt = (e.timestamp - lastTs) / 1e9f
            if (dt > 0f) rateHz = if (rateHz == 0f) 1f / dt else 0.97f * rateHz + 0.03f / dt
        }
        lastTs = e.timestamp
        accuracy = e.accuracy
        last = e.values.copyOf(m)
        n = m
        if (e.timestamp - lastPushTs >= DISPLAY_NS) {
            lastPushTs = e.timestamp
            for (i in 0 until m) ring[i][head] = e.values[i]
            head = (head + 1) % RING
            if (count < RING) count++
        }
    }

    fun reset() {
        head = 0
        count = 0
        rateHz = 0f
        lastTs = 0L
        lastPushTs = 0L
    }
}

// ===========================================================================
// The hub: one per process, shared by the screen and the logging service.
// Sensors stay registered while the app is visible or a recording is running.
// ===========================================================================

object Hub : SensorEventListener {
    private lateinit var app: Context
    private lateinit var sm: SensorManager
    private lateinit var prefs: SharedPreferences
    private val thread = HandlerThread("pixellog-sensors").apply { start() }
    private val handler = Handler(thread.looper)

    lateinit var all: List<Sensor>
        private set
    private val ids = HashMap<Sensor, String>()          // sensor -> short, unique CSV id

    val feeds = LinkedHashMap<String, Feed>()            // selected sensors, main thread only
    private val bySensor = ConcurrentHashMap<Sensor, Feed>()

    var selected by mutableStateOf(setOf<String>())
        private set
    var rateIdx by mutableIntStateOf(2)
        private set
    var recording by mutableStateOf(false)
        private set
    var fileLabel by mutableStateOf("")
        private set
    var problem by mutableStateOf<String?>(null)

    var visible = false
    @Volatile private var rec = false
    @Volatile var rows = 0L
        private set
    @Volatile var marks = 0
        private set
    var startedAtMs = 0L
        private set

    private val lock = Any()
    private var writer: BufferedWriter? = null
    private var t0Nanos = 0L
    private var lastFlushMs = 0L

    private var regKeys = emptySet<String>()
    private var regRate = -1

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        sm = app.getSystemService(SensorManager::class.java)
        prefs = app.getSharedPreferences("pixellog", Context.MODE_PRIVATE)
        all = sm.getSensorList(Sensor.TYPE_ALL).filter { streams(it) }
            .sortedWith(compareBy({ it.isWakeUpSensor }, { it.stringType }, { it.name }))

        // Short, unique, CSV-friendly ids: "accelerometer", "light_2", "gyroscope_wakeup"...
        val used = HashMap<String, Int>()
        for (s in all) {
            var base = s.stringType.substringAfterLast('.').lowercase().replace(Regex("[^a-z0-9_]"), "_")
            if (s.isWakeUpSensor) base += "_wakeup"
            val k = (used[base] ?: 0) + 1
            used[base] = k
            ids[s] = if (k == 1) base else "${base}_$k"
        }

        rateIdx = prefs.getInt("rate", 2).coerceIn(0, RATES.lastIndex)
        val saved = prefs.getStringSet("selected", null)
        selected = saved?.toSet() ?: defaultSelection()
        rebuildFeeds()
    }

    private fun defaultSelection(): Set<String> {
        val wanted = listOf(
            Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_MAGNETIC_FIELD,
            Sensor.TYPE_PRESSURE, Sensor.TYPE_LIGHT,
        )
        return wanted.mapNotNull { t -> all.firstOrNull { it.type == t && !it.isWakeUpSensor } }
            .map { sensorKey(it) }.toSet()
    }

    fun idOf(s: Sensor): String = ids[s] ?: "sensor"

    private fun rebuildFeeds() {
        feeds.clear()
        bySensor.clear()
        for (s in all) {
            val key = sensorKey(s)
            if (key in selected) {
                val f = Feed(s, idOf(s))
                feeds[key] = f
                bySensor[s] = f
            }
        }
    }

    fun toggle(key: String) {
        if (recording) return
        selected = if (key in selected) selected - key else selected + key
        prefs.edit().putStringSet("selected", selected).apply()
        rebuildFeeds()
        refresh()
    }

    fun setRate(i: Int) {
        if (recording || i == rateIdx) return
        rateIdx = i
        prefs.edit().putInt("rate", i).apply()
        feeds.values.forEach { it.reset() }
        refresh()
    }

    /** (Re)register sensors to match what's selected and whether anyone needs them. */
    fun refresh() {
        if (!::app.isInitialized) return
        val want = visible || recording
        val keys = if (want) feeds.keys.toSet() else emptySet()
        if (keys == regKeys && rateIdx == regRate) return
        sm.unregisterListener(this)
        for (k in keys) {
            val f = feeds[k] ?: continue
            sm.registerListener(this, f.sensor, RATES[rateIdx].us, 0, handler)
        }
        regKeys = keys
        regRate = rateIdx
    }

    override fun onSensorChanged(e: SensorEvent) {
        val f = bySensor[e.sensor] ?: return
        f.onEvent(e)
        if (rec) writeRow(f, e)
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}

    // ---- recording ----

    private fun writeRow(f: Feed, e: SensorEvent) {
        synchronized(lock) {
            val w = writer ?: return
            val sb = StringBuilder(96)
            sb.append(String.format(Locale.US, "%.6f", (e.timestamp - t0Nanos) / 1e9))
                .append(',').append(f.id).append(',').append(e.accuracy)
            val m = minOf(e.values.size, CSV_VALUES)
            for (i in 0 until m) sb.append(',').append(e.values[i])
            sb.append('\n')
            try {
                w.write(sb.toString())
                rows++
                val now = SystemClock.elapsedRealtime()
                if (now - lastFlushMs > 1000) {
                    w.flush()
                    lastFlushMs = now
                }
            } catch (ex: Exception) {
                problem = "write failed: ${ex.message}"
            }
        }
    }

    /** Write a timestamped marker row, e.g. "walked through the door now". */
    fun mark() {
        synchronized(lock) {
            val w = writer ?: return
            marks++
            val t = (SystemClock.elapsedRealtimeNanos() - t0Nanos) / 1e9
            runCatching { w.write(String.format(Locale.US, "%.6f,mark,,%d\n", t, marks)) }
        }
    }

    private fun displayName(uri: Uri): String = try {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "CSV file"
    } catch (e: Exception) {
        "CSV file"
    }

    fun startRecording(uri: Uri): Boolean {
        if (recording || feeds.isEmpty()) return false
        val os = try {
            app.contentResolver.openOutputStream(uri, "w")
        } catch (e: Exception) {
            null
        }
        if (os == null) {
            problem = "couldn't open that file for writing"
            return false
        }
        val w = BufferedWriter(OutputStreamWriter(os), 1 shl 16)
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        w.write("# PixelLog sensor log\n")
        w.write("# phone: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE}\n")
        w.write("# started: $now (local time)\n")
        w.write("# requested rate: ${RATES[rateIdx].label}${if (RATES[rateIdx].us > 0) " Hz" else ""} per sensor; sensors may run faster or slower\n")
        w.write("# one row per sensor event: t_s (seconds since start), sensor id, accuracy (0 unreliable to 3 high), then that sensor's values in v1, v2, ... (rows stop after the sensor's last value)\n")
        w.write("# 'mark' rows are markers from the mark button, numbered from 1\n")
        for (f in feeds.values) {
            val s = f.sensor
            val n = if (f.n > 0) f.n else 0
            val names = if (n > 0) axisNames(f.type, n).joinToString(",") else "see data"
            w.write("# sensor ${f.id}: ${s.name} | ${s.vendor} | units ${f.units.ifBlank { "-" }} | values $names | range ${s.maximumRange} | resolution ${s.resolution}\n")
        }
        w.write("t_s,sensor,accuracy," + (1..CSV_VALUES).joinToString(",") { "v$it" } + "\n")

        synchronized(lock) {
            writer = w
            rows = 0
            marks = 0
            t0Nanos = SystemClock.elapsedRealtimeNanos()
            lastFlushMs = SystemClock.elapsedRealtime()
        }
        startedAtMs = SystemClock.elapsedRealtime()
        fileLabel = displayName(uri)
        problem = null
        rec = true
        recording = true
        try {
            app.startForegroundService(Intent(app, LogService::class.java))
        } catch (e: Exception) {
            problem = "couldn't start background logging: ${e.message}"
        }
        refresh()
        return true
    }

    fun stopRecording() {
        if (!recording) return
        rec = false
        recording = false
        synchronized(lock) {
            writer?.let { w -> runCatching { w.flush(); w.close() } }
            writer = null
        }
        app.stopService(Intent(app, LogService::class.java))
        refresh()
    }
}
