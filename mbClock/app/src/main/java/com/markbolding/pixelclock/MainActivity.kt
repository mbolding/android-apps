package com.markbolding.pixelclock

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.Locale

// ===========================================================================
// Shared helpers and look
// ===========================================================================

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("pixelclock", Context.MODE_PRIVATE)

/** Counts restarts, so saved SystemClock.elapsedRealtime() values can be checked after a reboot. */
fun bootCount(ctx: Context): Int = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, 0)

fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

const val EXTRA_TAB = "tab"

/** Start the timer, for the number of seconds (an int) in the "seconds" extra. mbHome's timer command sends it. */
const val ACTION_START_TIMER = "com.markbolding.action.START_TIMER"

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

/** A larger text button for the main controls (start, stop, lap). */
@Composable
fun BigAction(label: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.titleLarge,
        color = color,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 10.dp)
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
fun TabText(label: String, selected: Boolean, onClick: () -> Unit) {
    val pal = LocalPal.current
    Text(
        label,
        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "lnum, tnum"),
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
// Activity
// ===========================================================================

class MainActivity : ComponentActivity() {
    /** True between onResume and onPause; the clocks only tick then. */
    private var onScreen by mutableStateOf(false)

    /** A tab asked for by a notification tap, or -1. */
    private var tabRequest by mutableIntStateOf(-1)

    /** A timer asked for by another app, in ms, or 0. */
    private var timerRequest by mutableLongStateOf(0L)

    private fun takeTimer(i: Intent) {
        if (i.action != ACTION_START_TIMER) return
        val seconds = i.getIntExtra("seconds", 0)
        if (seconds !in 1..86_400) return
        tabRequest = 1
        timerRequest = seconds * 1000L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        TimerEngine.init(this)
        Stopwatch.init(this)
        ClockSettings.init(this)
        tabRequest = intent.getIntExtra(EXTRA_TAB, -1)
        // Not when Android rebuilds the screen or reopens it from recents: that timer already ran.
        if (savedInstanceState == null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            takeTimer(intent)
        }
        val prefs = prefs(this)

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
                        App(
                            onScreen = onScreen,
                            dark = dark,
                            themeMode = themeMode,
                            onTheme = { m ->
                                themeMode = m
                                prefs.edit().putInt("theme", m).apply()
                            },
                            tabRequest = tabRequest,
                            onTabHandled = { tabRequest = -1 },
                            timerRequest = timerRequest,
                            onTimerHandled = { timerRequest = 0L },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val t = intent.getIntExtra(EXTRA_TAB, -1)
        if (t >= 0) tabRequest = t
        takeTimer(intent)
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
// Shell: Clock, Timer and Stopwatch tabs, plus the full-screen desk clock
// ===========================================================================

@Composable
fun App(
    onScreen: Boolean,
    dark: Boolean,
    themeMode: Int,
    onTheme: (Int) -> Unit,
    tabRequest: Int,
    onTabHandled: () -> Unit,
    timerRequest: Long,
    onTimerHandled: () -> Unit,
) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val p = remember { prefs(ctx) }
    var tab by rememberSaveable { mutableIntStateOf(p.getInt("tab", 0)) }
    var desk by rememberSaveable { mutableStateOf(false) }
    var awake by remember { mutableStateOf(p.getBoolean("awake", false)) }

    LaunchedEffect(tabRequest) {
        if (tabRequest >= 0) {
            tab = tabRequest
            desk = false
            onTabHandled()
        }
    }
    LaunchedEffect(tab) { p.edit().putInt("tab", tab).apply() }

    // When a timer ends with the app open, show it, even from desk mode.
    val ringing = TimerEngine.ringing
    LaunchedEffect(ringing) {
        if (ringing) {
            desk = false
            tab = 1
        }
    }

    // If notifications are off, the "time's up" notification can't ring, so ring here instead
    // while the app is on screen.
    val nm = remember { ctx.getSystemService(NotificationManager::class.java) }
    val ringHere = ringing && onScreen && !nm.areNotificationsEnabled()
    DisposableEffect(ringHere) {
        var r: Ringtone? = null
        if (ringHere) {
            r = RingtoneManager.getRingtone(ctx, Notify.alarmSound())
            r?.audioAttributes = Notify.alarmAttrs
            r?.isLooping = true
            r?.play()
        }
        onDispose { r?.stop() }
    }

    val view = LocalView.current
    val keepOn = desk || awake
    DisposableEffect(keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    val activity = remember { ctx.findActivity() }
    DisposableEffect(desk) {
        val w = activity?.window
        if (w != null) {
            val c = WindowCompat.getInsetsController(w, w.decorView)
            if (desk) {
                c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                c.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }
    BackHandler(enabled = desk) { desk = false }

    if (desk) {
        DeskClock(onScreen, dark) { desk = false }
    } else {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TabText("Clock", tab == 0) { tab = 0 }
                Spacer(Modifier.width(16.dp))
                TimerTabLabel(tab == 1, onScreen) { tab = 1 }
                Spacer(Modifier.width(16.dp))
                TabText("Stopwatch", tab == 2) { tab = 2 }
                Spacer(Modifier.weight(1f))
                val label = when (themeMode) {
                    1 -> "○"
                    2 -> "●"
                    else -> "◐"
                }
                ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
            }
            Hairline()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> ClockTab(
                        onScreen = onScreen,
                        awake = awake,
                        onAwake = {
                            awake = it
                            p.edit().putBoolean("awake", it).apply()
                        },
                        onDesk = { desk = true },
                    )
                    1 -> TimerTab(onScreen, timerRequest, onTimerHandled)
                    else -> StopwatchTab(onScreen)
                }
            }
        }
    }
}
