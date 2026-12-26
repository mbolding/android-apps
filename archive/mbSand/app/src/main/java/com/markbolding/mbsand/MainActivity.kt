package com.markbolding.mbsand

import android.content.Context
import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("mbsand", Context.MODE_PRIVATE)

data class Pal(val paper: Color, val ink: Color, val muted: Color, val hair: Color, val accent: Color)

val LightPal = Pal(
    paper = Color(0xFFFFFFF8), ink = Color(0xFF111111), muted = Color(0xFF77756C),
    hair = Color(0xFFD9D6CA), accent = Color(0xFFC21F1F),
)

val DarkPal = Pal(
    paper = Color(0xFF151515), ink = Color(0xFFE8E6DF), muted = Color(0xFF8E8C85),
    hair = Color(0xFF3A3936), accent = Color(0xFFFF6B5E),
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
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp)
    )
}

@Composable
fun Hint(text: String, color: Color = LocalPal.current.muted) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontStyle = FontStyle.Italic,
        color = color,
        modifier = Modifier.padding(vertical = 3.dp)
    )
}

@Composable
fun TokenPicker(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val pal = LocalPal.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        options.forEachIndexed { i, label ->
            val sel = i == selected
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (sel) pal.ink else pal.muted,
                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                textDecoration = if (sel) TextDecoration.Underline else null,
                modifier = Modifier.clickable { onSelect(i) }.padding(horizontal = 6.dp, vertical = 8.dp)
            )
        }
    }
}

// ===========================================================================
// Activity: theme, the accelerometer, and the sand box
// ===========================================================================

class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var sand: SandView
    private lateinit var sensors: SensorManager
    private var gx = 0f
    private var gy = 1f
    private val flat = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sensors = getSystemService(SENSOR_SERVICE) as SensorManager
        val prefs = prefs(this)
        sand = SandView(this).apply {
            material = prefs.getInt("material", SAND)
            tool = prefs.getInt("tool", PUSH)
            tilt = prefs.getBoolean("tilt", true)
        }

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
                        SandScreen(sand, prefs, themeMode, flat.value) { m ->
                            themeMode = m
                            prefs.edit().putInt("theme", m).apply()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        sand.onResume()
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onPause() {
        super.onPause()
        sensors.unregisterListener(this)
        sand.saveNow()
        sand.onPause()
    }

    // The raw accelerometer, not the gravity sensor, so a shake sloshes things about.
    // It reads the push that holds the phone up; gravity is the opposite. Portrait is locked,
    // so the phone's x is screen right and its y is screen up.
    override fun onSensorChanged(e: SensorEvent) {
        val ax = -e.values[0] / SensorManager.GRAVITY_EARTH
        val ay = e.values[1] / SensorManager.GRAVITY_EARTH
        gx += (ax - gx) * 0.35f
        gy += (ay - gy) * 0.35f
        sand.gravX = gx
        sand.gravY = gy
        val f = kotlin.math.hypot(gx, gy) < 0.2f
        if (f != flat.value) flat.value = f
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

// ===========================================================================
// The screen
// ===========================================================================

private val MATERIALS = listOf(SAND to "sand", WATER to "water", MERCURY to "mercury", INK to "ink")

private fun swatch(m: Int, pal: Pal): Color = when (m) {
    SAND -> Color(0xFFD2AE6E)
    WATER -> Color(0xFF3E7DC8)
    MERCURY -> Color(0xFFA6ABB2)
    else -> pal.ink
}

@Composable
fun SandScreen(sand: SandView, prefs: SharedPreferences, themeMode: Int, flat: Boolean, onTheme: (Int) -> Unit) {
    val pal = LocalPal.current
    var material by remember { mutableIntStateOf(sand.material) }
    var tool by remember { mutableIntStateOf(sand.tool) }
    var tilt by remember { mutableStateOf(sand.tilt) }
    var confirmClear by remember { mutableStateOf(false) }

    SideEffect {
        sand.paper = pal.paper.toArgb()
        sand.ink = pal.ink.toArgb()
    }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            MATERIALS.forEach { (m, label) ->
                val sel = m == material
                Row(
                    Modifier
                        .clickable {
                            material = m
                            sand.material = m
                            if (tool == ERASE) {
                                tool = POUR
                                sand.tool = POUR
                                prefs.edit().putInt("tool", POUR).apply()
                            }
                            prefs.edit().putInt("material", m).apply()
                        }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(9.dp).background(swatch(m, pal), CircleShape))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (sel) pal.ink else pal.muted,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        textDecoration = if (sel) TextDecoration.Underline else null,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            val label = when (themeMode) {
                1 -> "○"
                2 -> "●"
                else -> "◐"
            }
            ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
        }
        Hairline()

        AndroidView(factory = { sand }, modifier = Modifier.fillMaxWidth().weight(1f))

        Hairline()
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TokenPicker(listOf("push", if (material == INK) "draw" else "pour", "erase"), tool) { t ->
                tool = t
                sand.tool = t
                confirmClear = false
                prefs.edit().putInt("tool", t).apply()
            }
            Spacer(Modifier.weight(1f))
            ActionText("tilt", if (tilt) pal.ink else pal.muted) {
                tilt = !tilt
                sand.tilt = tilt
                prefs.edit().putBoolean("tilt", tilt).apply()
            }
            if (material != INK) ActionText("drop", pal.muted) { sand.drop() }
            ActionText(if (confirmClear) "clear?" else "clear", if (confirmClear) pal.accent else pal.muted) {
                if (confirmClear) sand.clear()
                confirmClear = !confirmClear
            }
        }
        Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 4.dp)) {
        Hint(
            when {
                !tilt -> "Tilt is off: everything falls to the bottom of the screen."
                flat && tool == PUSH -> "Lying flat, nothing slides. Tilt the phone, or turn tilt off."
                tool == PUSH -> "Drag to push, flick to throw. Tilt the phone to pour it about."
                tool == ERASE -> "Drag to rub out, ink walls too."
                material == INK -> "Draw walls and cups. Push can't move them."
                else -> "Touch and hold to pour ${MATERIALS.first { it.first == material }.second}."
            },
            pal.muted
        )
        }
    }
}
