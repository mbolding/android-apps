package com.markbolding.pixellog

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

// ===========================================================================
// Helpers
// ===========================================================================

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)

fun num(v: Float?): String = when {
    v == null -> "–"
    abs(v) >= 1000f -> fmt("%.0f", v)
    abs(v) >= 100f -> fmt("%.1f", v)
    abs(v) >= 1f -> fmt("%.2f", v)
    else -> fmt("%.3f", v)
}

fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) fmt("%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60) else fmt("%d:%02d", s / 60, s % 60)
}

// ===========================================================================
// Look: same paper-and-ink style as the other apps
// ===========================================================================

data class Pal(
    val paper: Color, val ink: Color, val muted: Color, val hair: Color, val accent: Color,
    val x: Color, val y: Color, val z: Color,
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

/** x, y, z keep the same colors as PixelGauss; other values are ink, then grey. */
fun axisColor(pal: Pal, a: Int): Color = when (a) {
    0 -> pal.x
    1 -> pal.y
    2 -> pal.z
    else -> pal.muted
}

// ===========================================================================
// Activity
// ===========================================================================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Hub.init(this)
        val prefs = getSharedPreferences("pixellog_ui", MODE_PRIVATE)

        setContent {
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
                darkColorScheme(background = pal.paper, surface = pal.paper, onBackground = pal.ink, onSurface = pal.ink)
            } else {
                lightColorScheme(background = pal.paper, surface = pal.paper, onBackground = pal.ink, onSurface = pal.ink)
            }
            CompositionLocalProvider(LocalPal provides pal) {
                MaterialTheme(colorScheme = scheme, typography = typo) {
                    Surface(Modifier.fillMaxSize(), color = pal.paper, contentColor = pal.ink) {
                        App(themeMode) { m ->
                            themeMode = m
                            prefs.edit().putInt("theme", m).apply()
                        }
                    }
                }
            }
        }
    }

    // Sensors run while the screen is visible, and keep running through a recording.
    override fun onStart() {
        super.onStart()
        Hub.visible = true
        Hub.refresh()
    }

    override fun onStop() {
        Hub.visible = false
        Hub.refresh()
        super.onStop()
    }
}

// ===========================================================================
// Small pieces
// ===========================================================================

@Composable
fun Hairline() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(LocalPal.current.hair))
}

@Composable
fun ActionText(label: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 8.dp)
    )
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
fun TokenPicker(title: String, options: List<String>, selected: Int, suffix: String?, onSelect: (Int) -> Unit) {
    val pal = LocalPal.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = pal.muted)
        options.forEachIndexed { i, label ->
            val sel = i == selected
            Text(
                label,
                style = Num.copy(fontSize = 15.sp),
                color = if (sel) pal.ink else pal.muted,
                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                textDecoration = if (sel) TextDecoration.Underline else null,
                modifier = Modifier.clickable { onSelect(i) }.padding(horizontal = 9.dp, vertical = 8.dp)
            )
        }
        if (suffix != null) Text(suffix, style = MaterialTheme.typography.bodySmall, color = pal.muted)
    }
}

// ===========================================================================
// Screen
// ===========================================================================

@Composable
fun App(themeMode: Int, onTheme: (Int) -> Unit) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val view = LocalView.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var flash by remember { mutableStateOf<String?>(null) }
    var frame by remember { mutableIntStateOf(0) }

    // The plots redraw ~20 times a second, however fast the sensors run.
    LaunchedEffect(Unit) {
        while (true) {
            delay(50)
            frame++
        }
    }
    LaunchedEffect(flash) {
        if (flash != null) {
            delay(2500)
            flash = null
        }
    }

    // Ask once for notifications, so the "recording" notification is visible.
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) Hub.startRecording(uri)
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TabText("Live", tab == 0) { tab = 0 }
            Spacer(Modifier.width(20.dp))
            TabText("Sensors", tab == 1) { tab = 1 }
            Spacer(Modifier.weight(1f))
            val label = when (themeMode) {
                1 -> "○ light"
                2 -> "● dark"
                else -> "◐ auto"
            }
            ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
        }
        Hairline()

        TokenPicker("rate", RATES.map { it.label }, Hub.rateIdx, "Hz") {
            if (Hub.recording) flash = "stop recording to change the rate" else Hub.setRate(it)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (Hub.recording) {
                ActionText("■ stop", pal.accent) { Hub.stopRecording() }
                Spacer(Modifier.width(24.dp))
                ActionText("mark") {
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    Hub.mark()
                }
            } else {
                ActionText("● record csv") {
                    if (Hub.feeds.isEmpty()) {
                        flash = "pick at least one sensor first"
                    } else {
                        saveAs.launch("pixellog_${stamp()}.csv")
                    }
                }
            }
        }
        StatusLine(frame, flash)
        Hairline()

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == 0) LiveTab(frame) else SensorsTab { flash = it }
        }
    }
}

@Composable
fun StatusLine(frame: Int, flash: String?) {
    val pal = LocalPal.current
    val problem = Hub.problem
    val text = when {
        flash != null -> flash
        problem != null -> problem
        Hub.recording -> fmt(
            "recording · %,d rows · %s · %d marks · %s",
            Hub.rows, clock(SystemClock.elapsedRealtime() - Hub.startedAtMs), Hub.marks, Hub.fileLabel
        )
        else -> "${Hub.feeds.size} sensors shown · records keep going with the screen off"
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontStyle = FontStyle.Italic,
        color = if (flash != null || problem != null || Hub.recording) pal.accent else pal.muted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}

// ===========================================================================
// Live tab: one block per selected sensor, its values as small multiples
// sharing that sensor's scale
// ===========================================================================

@Composable
fun LiveTab(frame: Int) {
    val pal = LocalPal.current
    val sel = Hub.selected
    val feeds = remember(sel) { Hub.feeds.values.toList() }
    if (feeds.isEmpty()) {
        Text(
            "No sensors picked. Choose some on the Sensors tab.",
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            color = pal.muted,
            modifier = Modifier.padding(top = 16.dp)
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(feeds, key = { it.id }) { f -> SensorBlock(f, frame) }
        item {
            Text(
                "about the last 10 s, at most 30 points a second on screen; the CSV gets every sample",
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = pal.muted,
                modifier = Modifier.padding(top = 10.dp)
            )
        }
    }
}

@Composable
fun SensorBlock(f: Feed, frame: Int) {
    val pal = LocalPal.current
    val n = f.n
    val names = axisNames(f.type, n)
    val count = f.count

    // One scale for all of this sensor's values, so x, y and z compare directly.
    var lo = Float.MAX_VALUE
    var hi = -Float.MAX_VALUE
    for (a in 0 until n) {
        for (i in 0 until count) {
            val v = f.ring[a][f.idx(i)]
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
    }
    if (count == 0 || lo > hi) {
        lo = 0f
        hi = 1f
    }
    if (hi - lo < 1e-6f) {
        lo -= 0.5f
        hi += 0.5f
    }

    Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(f.id, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(10.dp))
            val rate = if (f.rateHz > 0f) fmt("%.0f Hz", f.rateHz) else ""
            Text(
                listOf(f.units, rate).filter { it.isNotBlank() }.joinToString(" · "),
                style = Num.copy(fontSize = 13.sp),
                color = pal.muted
            )
        }
        Text(
            "${f.sensor.name} · ${f.sensor.vendor}",
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = pal.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (n == 0) {
            Text(
                "waiting for data (some sensors only report when something changes)",
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = pal.muted,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        for (a in 0 until n) AxisRow(f, a, names.getOrElse(a) { "v${a + 1}" }, lo, hi, frame)
        if (n > 0) {
            Text(
                "scale ${num(lo)} to ${num(hi)}",
                style = Num.copy(fontSize = 11.sp),
                color = pal.muted
            )
        }
        if (f.type == Sensor.TYPE_PRESSURE) {
            f.last.getOrNull(0)?.let { p ->
                val alt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, p)
                Text(
                    fmt("≈ %.0f m altitude by the standard atmosphere (weather moves this)", alt),
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = pal.muted
                )
            }
        }
    }
    Hairline()
}

@Composable
fun AxisRow(f: Feed, a: Int, name: String, lo: Float, hi: Float, frame: Int) {
    val pal = LocalPal.current
    val color = if (f.n == 1) pal.ink else axisColor(pal, a)
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            name,
            modifier = Modifier.width(58.dp),
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = color,
            maxLines = 1
        )
        Canvas(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            if (frame < 0) return@Canvas          // reading frame here redraws this plot every frame
            val count = f.count
            fun px(i: Int) = size.width * i / (RING - 1)
            fun py(v: Float) = size.height * (0.08f + 0.84f * (1f - (v - lo) / (hi - lo)))
            if (lo < 0f && hi > 0f) {
                val y0 = py(0f)
                drawLine(pal.hair, Offset(0f, y0), Offset(size.width, y0), 1f)
            }
            if (count < 2) return@Canvas
            val path = Path()
            for (i in 0 until count) {
                val x = px(i)
                val y = py(f.ring[a][f.idx(i)])
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(1.25.dp.toPx()))
            drawCircle(pal.accent, 2.5.dp.toPx(), Offset(px(count - 1), py(f.ring[a][f.idx(count - 1)])))
        }
        Text(
            num(f.last.getOrNull(a)),
            modifier = Modifier.width(78.dp),
            style = Num.copy(fontSize = 14.sp),
            textAlign = TextAlign.End
        )
    }
}

// ===========================================================================
// Sensors tab: every streaming sensor, tap to show and record
// ===========================================================================

@Composable
fun SensorsTab(onBlocked: (String) -> Unit) {
    val pal = LocalPal.current
    val sel = Hub.selected
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)) {
        item {
            Text(
                "${Hub.all.size} streaming sensors. Tap to show and record; ● = picked. " +
                    "Wake-up versions also run while the phone sleeps.",
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = pal.muted,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        items(Hub.all, key = { Hub.idOf(it) }) { s ->
            val key = sensorKey(s)
            val on = key in sel
            Row(
                Modifier.fillMaxWidth()
                    .clickable { if (Hub.recording) onBlocked("stop recording to change sensors") else Hub.toggle(key) }
                    .padding(vertical = 8.dp)
            ) {
                Text(
                    if (on) "●" else "○",
                    color = if (on) pal.accent else pal.muted,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.width(26.dp)
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        Hub.idOf(s),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal
                    )
                    Text(
                        "${s.name} · ${s.vendor}",
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = pal.muted
                    )
                    val maxRate = if (s.minDelay > 0) fmt("%.0f Hz max", 1e6 / s.minDelay) else "on change"
                    val units = unitsFor(s.type)
                    Text(
                        listOfNotNull(
                            units.ifBlank { null },
                            maxRate,
                            "range ${num(s.maximumRange)}",
                            "res ${num(s.resolution)}",
                            fmt("%.2f mA", s.power),
                        ).joinToString(" · "),
                        style = Num.copy(fontSize = 12.sp),
                        color = pal.muted
                    )
                }
            }
            Hairline()
        }
    }
}
