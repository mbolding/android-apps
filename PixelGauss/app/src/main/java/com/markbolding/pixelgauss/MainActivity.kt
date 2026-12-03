package com.markbolding.pixelgauss

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
// Data
// ---------------------------------------------------------------------------

data class Vec3(val x: Float, val y: Float, val z: Float) {
    val mag: Float get() = sqrt(x * x + y * y + z * z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
}

/**
 * Owns the magnetometer listener, the live state the UI draws, ring buffers
 * for the traces, and the CSV writer. Sensor callbacks arrive on the main
 * thread, so Compose state can be written directly.
 */
class MagRecorder(context: Context) : SensorEventListener {
    private val appContext = context.applicationContext
    private val sm = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    var b by mutableStateOf(Vec3(0f, 0f, 0f))
        private set
    var tare by mutableStateOf<Vec3?>(null)
        private set
    var accuracy by mutableIntStateOf(SensorManager.SENSOR_STATUS_UNRELIABLE)
        private set
    var rateHz by mutableFloatStateOf(0f)
        private set
    var recording by mutableStateOf(false)
        private set
    var rowsWritten by mutableIntStateOf(0)
        private set
    var tick by mutableIntStateOf(0)
        private set

    // Ring buffers of the displayed (tared) values.
    val hm = FloatArray(HISTORY)
    val hx = FloatArray(HISTORY)
    val hy = FloatArray(HISTORY)
    val hz = FloatArray(HISTORY)
    var head = 0
        private set
    var count = 0
        private set

    /** Buffer index of the i-th stored sample, oldest first (0 until count). */
    fun idx(i: Int) = (head - count + i + HISTORY) % HISTORY

    private var writer: BufferedWriter? = null
    private var t0Nanos = 0L
    private var lastNanos = 0L

    /** What the readout shows: raw field, or field minus the tare baseline. */
    val shown: Vec3 get() = tare?.let { b - it } ?: b

    fun start() {
        sensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sm.unregisterListener(this)
        lastNanos = 0L
    }

    fun toggleTare() {
        tare = if (tare == null) b else null
        head = 0
        count = 0
    }

    override fun onSensorChanged(e: SensorEvent) {
        val v = Vec3(e.values[0], e.values[1], e.values[2])
        b = v
        if (lastNanos != 0L) {
            val dt = (e.timestamp - lastNanos) / 1e9f
            if (dt > 0f) rateHz = if (rateHz == 0f) 1f / dt else 0.95f * rateHz + 0.05f * (1f / dt)
        }
        lastNanos = e.timestamp

        val s = shown
        hm[head] = s.mag
        hx[head] = s.x
        hy[head] = s.y
        hz[head] = s.z
        head = (head + 1) % HISTORY
        if (count < HISTORY) count++

        writer?.let { w ->
            val t = (e.timestamp - t0Nanos) / 1e9
            w.write(
                String.format(
                    Locale.US, "%.4f,%.3f,%.3f,%.3f,%.3f,%d\n",
                    t, v.x, v.y, v.z, v.mag, accuracy
                )
            )
            rowsWritten++
        }
        tick++
    }

    override fun onAccuracyChanged(s: Sensor, a: Int) {
        accuracy = a
    }

    fun startRecording(uri: Uri) {
        val os = appContext.contentResolver.openOutputStream(uri, "w") ?: return
        val w = BufferedWriter(OutputStreamWriter(os))
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        w.write("# PixelGauss magnetometer log, started $now\n")
        w.write("# sensor: ${sensor?.name}, raw values in uT (1 G = 100 uT)\n")
        w.write("t_s,bx_uT,by_uT,bz_uT,b_uT,accuracy\n")
        writer = w
        t0Nanos = SystemClock.elapsedRealtimeNanos()
        rowsWritten = 0
        recording = true
    }

    fun stopRecording() {
        writer?.let { runCatching { it.flush(); it.close() } }
        writer = null
        recording = false
    }

    companion object {
        const val HISTORY = 500   // about 10 s at the ~50 Hz "game" rate
        const val TRAIL = 150     // vector-plot trail, about 3 s
    }
}

// ---------------------------------------------------------------------------
// Look: paper and ink, serif type, one accent color used sparingly
// ---------------------------------------------------------------------------

data class Pal(
    val paper: Color, val ink: Color, val muted: Color, val hair: Color,
    val accent: Color, val x: Color, val y: Color, val z: Color,
)

val LightPal = Pal(
    paper = Color(0xFFFFFFF8), ink = Color(0xFF111111), muted = Color(0xFF77756C),
    hair = Color(0xFFD9D6CA), accent = Color(0xFFC21F1F),
    x = Color(0xFFB06A2C), y = Color(0xFF4F7D4B), z = Color(0xFF3D628F),
)

val DarkPal = Pal(
    paper = Color(0xFF151515), ink = Color(0xFFE8E6DF), muted = Color(0xFF8E8C85),
    hair = Color(0xFF3A3936), accent = Color(0xFFFF6B5E),
    x = Color(0xFFE0A060), y = Color(0xFF8CC08A), z = Color(0xFF8FB1E0),
)

val LocalPal = staticCompositionLocalOf { LightPal }

/** Lining, tabular figures so digits don't jiggle as values change. */
val Num = TextStyle(fontFamily = FontFamily.Serif, fontFeatureSettings = "lnum, tnum")

fun serifTypography(): Typography {
    val t = Typography()
    fun s(x: TextStyle) = x.copy(fontFamily = FontFamily.Serif)
    return Typography(
        displayLarge = s(t.displayLarge), displayMedium = s(t.displayMedium), displaySmall = s(t.displaySmall),
        headlineLarge = s(t.headlineLarge), headlineMedium = s(t.headlineMedium), headlineSmall = s(t.headlineSmall),
        titleLarge = s(t.titleLarge), titleMedium = s(t.titleMedium), titleSmall = s(t.titleSmall),
        bodyLarge = s(t.bodyLarge), bodyMedium = s(t.bodyMedium), bodySmall = s(t.bodySmall),
        labelLarge = s(t.labelLarge), labelMedium = s(t.labelMedium), labelSmall = s(t.labelSmall),
    )
}

// ---------------------------------------------------------------------------
// Activity
// ---------------------------------------------------------------------------

class MainActivity : ComponentActivity() {
    private lateinit var mag: MagRecorder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        mag = MagRecorder(this)
        val prefs = getSharedPreferences("pixelgauss", MODE_PRIVATE)

        setContent {
            // 0 = follow system, 1 = light, 2 = dark
            var themeMode by remember { mutableIntStateOf(prefs.getInt("theme", 0)) }
            val dark = when (themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            val pal = if (dark) DarkPal else LightPal
            val typo = remember { serifTypography() }
            val scheme = if (dark) {
                darkColorScheme(
                    background = pal.paper, surface = pal.paper,
                    onBackground = pal.ink, onSurface = pal.ink, primary = pal.accent
                )
            } else {
                lightColorScheme(
                    background = pal.paper, surface = pal.paper,
                    onBackground = pal.ink, onSurface = pal.ink, primary = pal.accent
                )
            }
            CompositionLocalProvider(LocalPal provides pal) {
                MaterialTheme(colorScheme = scheme, typography = typo) {
                    Surface(Modifier.fillMaxSize(), color = pal.paper, contentColor = pal.ink) {
                        App(mag, themeMode) { m ->
                            themeMode = m
                            prefs.edit().putInt("theme", m).apply()
                        }
                    }
                }
            }
        }
    }

    // Android only delivers sensor events to the app on screen, so listen
    // while visible. A recording pauses while you're away and resumes after.
    override fun onResume() {
        super.onResume()
        mag.start()
    }

    override fun onPause() {
        super.onPause()
        mag.stop()
    }

    override fun onDestroy() {
        mag.stopRecording()
        super.onDestroy()
    }
}

// ---------------------------------------------------------------------------
// Shell
// ---------------------------------------------------------------------------

@Composable
fun App(mag: MagRecorder, themeMode: Int, onTheme: (Int) -> Unit) {
    val pal = LocalPal.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TabText("Gauss", tab == 0) { tab = 0 }
            Spacer(Modifier.width(20.dp))
            TabText("Sensors", tab == 1) { tab = 1 }
            Spacer(Modifier.weight(1f))
            val label = when (themeMode) {
                1 -> "○ light"
                2 -> "● dark"
                else -> "◐ auto"
            }
            Text(
                label,
                color = pal.muted,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.clickable { onTheme((themeMode + 1) % 3) }.padding(6.dp)
            )
        }
        Hairline()
        if (tab == 0) GaussScreen(mag) else SensorListScreen()
    }
}

@Composable
fun TabText(label: String, selected: Boolean, onClick: () -> Unit) {
    val pal = LocalPal.current
    Text(
        label,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        fontStyle = if (selected) FontStyle.Normal else FontStyle.Italic,
        color = if (selected) pal.ink else pal.muted,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 6.dp)
    )
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(0.5.dp).background(LocalPal.current.hair))
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontStyle = FontStyle.Italic,
        color = LocalPal.current.muted,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}

@Composable
fun ActionText(label: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 10.dp)
    )
}

// ---------------------------------------------------------------------------
// Gauss screen
// ---------------------------------------------------------------------------

/** Trace scale presets: full scale in µT, null = autoscale. */
val RANGES: List<Pair<String, Float?>> = listOf(
    "auto" to null,
    "100" to 100f,
    "500" to 500f,
    "1k" to 1000f,
    "5k" to 5000f,
)

@Composable
fun GaussScreen(mag: MagRecorder) {
    val pal = LocalPal.current
    val view = LocalView.current
    LaunchedEffect(mag.recording) { view.keepScreenOn = mag.recording }
    var rangeIdx by rememberSaveable { mutableIntStateOf(0) }

    // System "save as" dialog; you pick the folder, we get write access to that one file.
    val saveAs = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> if (uri != null) mag.startRecording(uri) }

    if (mag.sensor == null) {
        Text("No magnetometer on this device.", Modifier.padding(24.dp))
        return
    }

    val s = mag.shown
    val fullScale = RANGES[rangeIdx].second
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(String.format(Locale.US, "%.1f", s.mag), style = Num.copy(fontSize = 52.sp))
            Text(
                " µT",
                style = MaterialTheme.typography.titleLarge,
                color = pal.muted,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }
        Text(
            (if (mag.tare == null) "|B|, total field" else "|ΔB|, change from tare") +
                String.format(Locale.US, "  ·  %.4f G  ·  %.0f Hz  ·  ", s.mag / 100f, mag.rateHz) +
                accuracyLabel(mag.accuracy),
            style = MaterialTheme.typography.bodySmall,
            color = pal.muted
        )

        Spacer(Modifier.height(18.dp))
        MagnitudeTrace(mag, fullScale)
        TokenPicker("scale", RANGES.map { it.first }, rangeIdx, "µT") { rangeIdx = it }

        Spacer(Modifier.height(18.dp))
        ComponentSparks(mag, fullScale)

        Spacer(Modifier.height(18.dp))
        VectorView(mag, fullScale)

        Spacer(Modifier.height(14.dp))
        Hairline()
        Row {
            ActionText(if (mag.tare == null) "tare" else "clear tare") { mag.toggleTare() }
            Spacer(Modifier.width(28.dp))
            if (mag.recording) {
                ActionText("■ stop  ·  ${mag.rowsWritten} rows", pal.accent) { mag.stopRecording() }
            } else {
                ActionText("● record csv") { saveAs.launch("pixelgauss_${stamp()}.csv") }
            }
        }
        Text(
            "Tare zeroes out Earth's field (~50 µT here) so only the nearby source shows. " +
                "Slide a magnet around the phone to find where the sensor sits.",
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = pal.muted
        )
    }
}

/**
 * |B| sparkline with a range frame: the left rule spans only the data's own
 * min to max, min and max are marked, and the latest sample is the one red dot.
 */
@Composable
fun MagnitudeTrace(mag: MagRecorder, fullScale: Float?) {
    val pal = LocalPal.current
    @Suppress("UNUSED_VARIABLE")
    val redraw = mag.tick   // reading this state recomposes on every sample
    val n = mag.count

    var dmin = Float.MAX_VALUE
    var dmax = -Float.MAX_VALUE
    var iMin = 0
    var iMax = 0
    for (i in 0 until n) {
        val v = mag.hm[mag.idx(i)]
        if (v < dmin) { dmin = v; iMin = i }
        if (v > dmax) { dmax = v; iMax = i }
    }
    val lo: Float
    val hi: Float
    if (fullScale != null) {
        lo = 0f
        hi = fullScale
    } else if (n == 0) {
        lo = 0f
        hi = 100f
    } else {
        val pad = maxOf((dmax - dmin) * 0.08f, 0.5f)
        lo = dmin - pad
        hi = dmax + pad
    }
    val over = fullScale != null && n > 0 && mag.hm[mag.idx(n - 1)] > fullScale

    Row(Modifier.fillMaxWidth().height(110.dp)) {
        Canvas(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            // Reading the sample counter inside the draw block redraws this plot on
            // every sample, even when Compose would otherwise skip it as unchanged.
            if (mag.tick < 0) return@Canvas
            val left = 6.dp.toPx()
            val w = size.width - left - 4.dp.toPx()
            fun px(i: Int) = left + w * i / (MagRecorder.HISTORY - 1)
            fun py(v: Float) = size.height * (1f - ((v - lo) / (hi - lo)).coerceIn(0f, 1f))

            if (fullScale != null) {   // zero is meaningful on a fixed scale
                drawLine(pal.hair, Offset(left, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
            }
            if (n < 2) return@Canvas

            drawLine(pal.muted, Offset(1f, py(dmax)), Offset(1f, py(dmin)), 1.5.dp.toPx())

            val path = Path()
            for (i in 0 until n) {
                val x = px(i)
                val y = py(mag.hm[mag.idx(i)])
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, pal.ink, style = Stroke(1.25.dp.toPx()))

            drawCircle(pal.muted, 2.dp.toPx(), Offset(px(iMin), py(dmin)))
            drawCircle(pal.muted, 2.dp.toPx(), Offset(px(iMax), py(dmax)))
            drawCircle(pal.accent, 3.dp.toPx(), Offset(px(n - 1), py(mag.hm[mag.idx(n - 1)])))
        }
        Column(
            Modifier.width(58.dp).fillMaxHeight().padding(start = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                fmtScale(hi) + if (over) " over" else "",
                style = Num.copy(fontSize = 11.sp),
                color = if (over) pal.accent else pal.muted
            )
            Text(fmtScale(lo), style = Num.copy(fontSize = 11.sp), color = pal.muted)
        }
    }
    if (n > 1) {
        val secs = if (mag.rateHz > 0f) n / mag.rateHz else 0f
        Text(
            String.format(Locale.US, "min %.1f   max %.1f µT   ·   last %.0f s", dmin, dmax, secs),
            style = Num.copy(fontSize = 12.sp),
            color = pal.muted,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

fun fmtScale(v: Float): String =
    if (abs(v) >= 100f) String.format(Locale.US, "%.0f", v)
    else String.format(Locale.US, "%.1f", v)

/** A row of text choices, the selected one in ink and underlined. */
@Composable
fun TokenPicker(
    title: String,
    options: List<String>,
    selected: Int,
    suffix: String? = null,
    onSelect: (Int) -> Unit,
) {
    val pal = LocalPal.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = pal.muted
        )
        options.forEachIndexed { i, label ->
            val sel = i == selected
            Text(
                label,
                style = Num.copy(fontSize = 15.sp),
                color = if (sel) pal.ink else pal.muted,
                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                textDecoration = if (sel) TextDecoration.Underline else null,
                modifier = Modifier.clickable { onSelect(i) }.padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
        if (suffix != null) {
            Text(suffix, style = MaterialTheme.typography.bodySmall, color = pal.muted)
        }
    }
}

/** X, Y, Z as small multiples on one shared, symmetric scale. */
@Composable
fun ComponentSparks(mag: MagRecorder, fullScale: Float?) {
    val pal = LocalPal.current
    @Suppress("UNUSED_VARIABLE")
    val redraw = mag.tick
    val n = mag.count
    var m = 1f
    if (fullScale != null) {
        m = fullScale
    } else {
        for (i in 0 until n) {
            val k = mag.idx(i)
            m = maxOf(m, abs(mag.hx[k]), abs(mag.hy[k]), abs(mag.hz[k]))
        }
        m *= 1.08f
    }
    val scale = m

    SectionLabel(String.format(Locale.US, "Components, shared scale ±%s µT", fmtScale(scale)))
    val rows = listOf(
        Triple("x", mag.hx, pal.x),
        Triple("y", mag.hy, pal.y),
        Triple("z", mag.hz, pal.z),
    )
    for ((label, arr, color) in rows) {
        Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = FontStyle.Italic,
                color = color,
                modifier = Modifier.width(18.dp)
            )
            Canvas(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                // Reading the sample counter inside the draw block redraws this plot on
                // every sample, even when Compose would otherwise skip it as unchanged.
                if (mag.tick < 0) return@Canvas
                val mid = size.height / 2f
                drawLine(pal.hair, Offset(0f, mid), Offset(size.width, mid), 1f)
                if (n < 2) return@Canvas
                fun px(i: Int) = size.width * i / (MagRecorder.HISTORY - 1)
                fun py(v: Float) = mid - (v / scale).coerceIn(-1f, 1f) * mid * 0.95f
                val path = Path()
                for (i in 0 until n) {
                    val x = px(i)
                    val y = py(arr[mag.idx(i)])
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color, style = Stroke(1.25.dp.toPx()))
                drawCircle(color, 2.5.dp.toPx(), Offset(px(n - 1), py(arr[mag.idx(n - 1)])))
            }
            val last = if (n > 0) arr[mag.idx(n - 1)] else 0f
            Text(
                String.format(Locale.US, "%+.1f", last),
                style = Num.copy(fontSize = 15.sp),
                textAlign = TextAlign.End,
                modifier = Modifier.width(64.dp)
            )
        }
    }
}

/** A viewing direction: which axes run across and up the screen, and which points at you. */
data class ViewSpec(
    val label: String,
    val desc: String,
    val h: Char, val hSign: Float,
    val v: Char, val vSign: Float,
    val out: Char,
)

// Right-handed in every view: (hSign·h) × (vSign·v) = +out. So a positive
// out-of-plane component points toward you (⊙) and a negative one away (⊗).
val VIEWS = listOf(
    ViewSpec("face", "looking at the screen", 'x', 1f, 'y', 1f, 'z'),
    ViewSpec("top", "looking down at the top edge", 'x', 1f, 'z', -1f, 'y'),
    ViewSpec("side", "looking at the right edge", 'z', -1f, 'y', 1f, 'x'),
)

fun MagRecorder.series(c: Char): FloatArray = when (c) {
    'x' -> hx
    'y' -> hy
    else -> hz
}

fun Pal.axis(c: Char): Color = when (c) {
    'x' -> x
    'y' -> y
    else -> z
}

/**
 * The field vector seen from one selectable direction. The in-plane part is
 * an arrow, with a faint trail of where its tip has been. The part along your
 * line of sight sits at the origin as ⊙ (toward you) or ⊗ (away from you),
 * and the symbol grows with its size.
 */
@Composable
fun VectorView(mag: MagRecorder, fullScale: Float?) {
    val pal = LocalPal.current
    var viewIdx by rememberSaveable { mutableIntStateOf(0) }
    val view = VIEWS[viewIdx]
    @Suppress("UNUSED_VARIABLE")
    val redraw = mag.tick
    val n = mag.count
    val trail = minOf(n, MagRecorder.TRAIL)
    val hArr = mag.series(view.h)
    val vArr = mag.series(view.v)
    val oArr = mag.series(view.out)

    var m = 1f
    if (fullScale != null) {
        m = fullScale
    } else {
        for (i in n - trail until n) {
            val k = mag.idx(i)
            m = maxOf(m, hypot(hArr[k], vArr[k]), abs(oArr[k]))
        }
        m *= 1.1f
    }
    val scale = m
    val secs = if (mag.rateHz > 0f) trail / mag.rateHz else 0f

    SectionLabel(
        String.format(Locale.US, "Field vector, circle = %s µT, trail %.0f s", fmtScale(scale), secs)
    )
    TokenPicker("view", VIEWS.map { it.label }, viewIdx) { viewIdx = it }
    Text(
        "${view.desc}, +${view.out} toward you",
        style = MaterialTheme.typography.bodySmall,
        fontStyle = FontStyle.Italic,
        color = pal.muted
    )

    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth(0.75f).aspectRatio(1f)) {
            Canvas(Modifier.fillMaxSize().clipToBounds()) {
                // Reading the sample counter inside the draw block redraws this plot on
                // every sample, even when Compose would otherwise skip it as unchanged.
                if (mag.tick < 0) return@Canvas
                val cx = size.width / 2f
                val cy = size.height / 2f
                val r = minOf(cx, cy) * 0.86f
                drawLine(pal.hair, Offset(cx - r, cy), Offset(cx + r, cy), 1f)
                drawLine(pal.hair, Offset(cx, cy - r), Offset(cx, cy + r), 1f)
                drawCircle(pal.hair, r, Offset(cx, cy), style = Stroke(1f))
                if (n == 0) return@Canvas

                fun pt(k: Int) = Offset(
                    cx + view.hSign * hArr[k] / scale * r,
                    cy - view.vSign * vArr[k] / scale * r
                )
                if (trail > 1) {
                    val path = Path()
                    for (i in 0 until trail) {
                        val p = pt(mag.idx(n - trail + i))
                        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                    }
                    drawPath(path, pal.muted.copy(alpha = 0.4f), style = Stroke(1.dp.toPx()))
                }

                val k = mag.idx(n - 1)
                val o = oArr[k]
                val frac = (abs(o) / scale).coerceIn(0f, 1f)
                val gr = (5f + 13f * frac).dp.toPx()
                val gColor = pal.axis(view.out)
                val stroke = 1.5.dp.toPx()

                // In-plane arrow, starting at the edge of the origin glyph.
                val tip = pt(k)
                val dx = tip.x - cx
                val dy = tip.y - cy
                val len = hypot(dx, dy)
                if (len > gr + 2f) {
                    val ux = dx / len
                    val uy = dy / len
                    drawLine(pal.ink, Offset(cx + ux * gr, cy + uy * gr), tip, stroke)
                    val hl = minOf(9.dp.toPx(), (len - gr) * 0.6f)
                    val hw = hl * 0.45f
                    val baseX = tip.x - ux * hl
                    val baseY = tip.y - uy * hl
                    val head = Path().apply {
                        moveTo(tip.x, tip.y)
                        lineTo(baseX - uy * hw, baseY + ux * hw)
                        lineTo(baseX + uy * hw, baseY - ux * hw)
                        close()
                    }
                    drawPath(head, pal.ink)
                }

                // Out-of-plane glyph at the origin: ⊙ toward you, ⊗ away.
                val c = Offset(cx, cy)
                drawCircle(pal.paper, gr, c)
                drawCircle(gColor, gr, c, style = Stroke(stroke))
                if (o >= 0f) {
                    drawCircle(gColor, maxOf(gr * 0.28f, 1.5.dp.toPx()), c)
                } else {
                    val d = gr * 0.6f
                    drawLine(gColor, Offset(cx - d, cy - d), Offset(cx + d, cy + d), stroke)
                    drawLine(gColor, Offset(cx - d, cy + d), Offset(cx + d, cy - d), stroke)
                }
            }
            Text(
                view.h.toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
                color = pal.axis(view.h),
                modifier = Modifier
                    .align(if (view.hSign > 0f) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(bottom = 22.dp)
            )
            Text(
                view.v.toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
                color = pal.axis(view.v),
                modifier = Modifier
                    .align(if (view.vSign > 0f) Alignment.TopCenter else Alignment.BottomCenter)
                    .padding(start = 18.dp)
            )
        }
    }

    if (n > 0) {
        val k = mag.idx(n - 1)
        val hh = view.hSign * hArr[k]
        val vv = view.vSign * vArr[k]
        val o = oArr[k]
        val ang = Math.toDegrees(atan2(vv, hh).toDouble())
        Text(
            String.format(
                Locale.US, "in plane %.1f µT at %.0f°   ·   %c %+.1f µT %s",
                hypot(hh, vv), ang, view.out, o, if (o >= 0f) "⊙ toward you" else "⊗ away"
            ),
            style = Num.copy(fontSize = 12.sp),
            color = pal.muted
        )
    }
}

// ---------------------------------------------------------------------------
// Sensors screen
// ---------------------------------------------------------------------------

@Composable
fun SensorListScreen() {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val sensors = remember {
        (ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager)
            .getSensorList(Sensor.TYPE_ALL)
            .sortedBy { it.stringType }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)
    ) {
        item {
            SectionLabel("${sensors.size} sensors on this phone")
        }
        items(sensors) { s ->
            val maxRate = if (s.minDelay > 0) {
                String.format(Locale.US, "%.0f Hz max", 1e6 / s.minDelay)
            } else "on change"
            Column(Modifier.padding(vertical = 8.dp)) {
                Text(s.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "${s.stringType.removePrefix("android.sensor.")}  ·  ${s.vendor}",
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = pal.muted
                )
                Text(
                    "range ${s.maximumRange}  ·  res ${s.resolution}  ·  $maxRate  ·  ${s.power} mA",
                    style = Num.copy(fontSize = 12.sp),
                    color = pal.muted
                )
            }
            Hairline()
        }
    }
}

// ---------------------------------------------------------------------------

fun accuracyLabel(a: Int): String = when (a) {
    SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "calibration high"
    SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "calibration medium"
    else -> "calibration low, wave in a figure 8"
}

fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
