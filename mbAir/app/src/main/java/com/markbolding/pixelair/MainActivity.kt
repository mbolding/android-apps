package com.markbolding.pixelair

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale

// ===========================================================================
// Shared helpers and look
// ===========================================================================

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)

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
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 8.dp)
    )
}

@Composable
fun Note(text: String, color: Color = LocalPal.current.muted) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontStyle = FontStyle.Italic,
        color = color,
        modifier = Modifier.padding(vertical = 3.dp)
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)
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

/** Signal strength from −100 dBm (empty) to −30 dBm (full) as a short bar. */
@Composable
fun SignalBar(dbm: Int, color: Color) {
    val frac = ((dbm + 100) / 70f).coerceIn(0.02f, 1f)
    Box(Modifier.padding(top = 3.dp).width((56f * frac).dp).height(3.dp).background(color))
}

/** Sparkline that fills from the right; the latest sample is the red dot. */
@Composable
fun Spark(values: List<Float>, capacity: Int, modifier: Modifier) {
    val pal = LocalPal.current
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        var lo = values.min()
        var hi = values.max()
        if (hi - lo < 1f) {
            lo -= 0.5f
            hi += 0.5f
        }
        val start = capacity - values.size
        fun px(i: Int) = size.width * (start + i) / (capacity - 1)
        fun py(v: Float) = size.height * (0.08f + 0.84f * (1f - (v - lo) / (hi - lo)))
        val path = Path()
        values.forEachIndexed { i, v -> if (i == 0) path.moveTo(px(i), py(v)) else path.lineTo(px(i), py(v)) }
        drawPath(path, pal.ink, style = Stroke(1.dp.toPx()))
        drawCircle(pal.accent, 2.dp.toPx(), Offset(px(values.size - 1), py(values.last())))
    }
}

// ===========================================================================
// Permissions
// ===========================================================================

val PERMS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
    Manifest.permission.BLUETOOTH_SCAN,
    Manifest.permission.BLUETOOTH_CONNECT,
)

fun missingPerms(ctx: Context): List<String> =
    PERMS.filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }

fun locationOn(ctx: Context): Boolean =
    ctx.getSystemService(LocationManager::class.java)?.isLocationEnabled == true

// ===========================================================================
// Activity
// ===========================================================================

class MainActivity : ComponentActivity() {
    /** True between onResume and onPause; scanners run only then. */
    private var onScreen by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("pixelair", MODE_PRIVATE)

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
                        App(onScreen, themeMode) { m ->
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
        onScreen = true
    }

    override fun onPause() {
        onScreen = false
        super.onPause()
    }
}

// ===========================================================================
// Shell: four tabs. Only the visible tab scans, and only while on screen.
// ===========================================================================

@Composable
fun App(onScreen: Boolean, themeMode: Int, onTheme: (Int) -> Unit) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    var missing by remember { mutableStateOf(missingPerms(ctx)) }
    var locOn by remember { mutableStateOf(locationOn(ctx)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        missing = missingPerms(ctx)
    }
    LaunchedEffect(Unit) { if (missing.isNotEmpty()) ask.launch(PERMS) }
    LaunchedEffect(onScreen) {
        if (onScreen) {
            missing = missingPerms(ctx)
            locOn = locationOn(ctx)
        }
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("Wi-Fi", "Bluetooth", "NFC", "Cell").forEachIndexed { i, label ->
                TabText(label, tab == i) { tab = i }
                Spacer(Modifier.width(16.dp))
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

        if (missing.isNotEmpty() && tab != 2) {
            Note(
                "Scanning Wi-Fi, Bluetooth and cells needs the Location and Nearby devices permissions. " +
                    "Android treats nearby networks and towers as location data; nothing leaves the phone.",
                pal.accent
            )
            Row {
                ActionText("allow", pal.accent) { ask.launch(PERMS) }
                Spacer(Modifier.width(24.dp))
                ActionText("app settings", pal.muted) {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                    )
                }
            }
        } else if (!locOn && (tab == 0 || tab == 3)) {
            Note("Location is turned off, so Android returns no Wi-Fi or cell results.", pal.accent)
            ActionText("location settings", pal.accent) {
                ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> WifiTab(onScreen)
                1 -> BleTab(onScreen)
                2 -> NfcTab(onScreen)
                else -> CellTab(onScreen)
            }
        }
    }
}
