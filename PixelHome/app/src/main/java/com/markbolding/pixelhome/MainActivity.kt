package com.markbolding.pixelhome

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// ===========================================================================
// Shared helpers and look
// ===========================================================================

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("pixelhome", Context.MODE_PRIVATE)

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
fun Hairline(modifier: Modifier = Modifier.fillMaxWidth()) {
    Box(modifier.height(0.5.dp).background(LocalPal.current.hair))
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

/**
 * An app as a line of text. Tap opens it; long-press shows its actions underneath
 * (pin, move up, hide, info, uninstall) as words, like everything else here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppRow(
    a: AppEntry,
    big: Boolean,
    expanded: Boolean,
    onExpand: (Boolean) -> Unit,
    onLaunched: () -> Unit,
    dim: Boolean = false,
    highlight: Boolean = false,
) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val haptic = LocalHapticFeedback.current
    val style = if (big) {
        MaterialTheme.typography.headlineSmall
    } else {
        MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp)
    }
    Column(Modifier.fillMaxWidth()) {
        Text(
            a.label + if (a.work) "  · work" else "",
            style = style,
            color = if (dim) pal.muted else pal.ink,
            textDecoration = if (highlight) TextDecoration.Underline else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { if (Apps.launch(ctx, a)) onLaunched() },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onExpand(!expanded)
                    },
                )
                .padding(vertical = if (big) 9.dp else 7.dp)
        )
        if (expanded) {
            val fav = a.key in Apps.favorites
            val hid = a.key in Apps.hidden
            Row(Modifier.padding(bottom = 6.dp)) {
                val gap = 22.dp
                ActionText(if (fav) "unpin" else "pin", pal.accent) {
                    Apps.toggleFavorite(ctx, a.key)
                    onExpand(false)
                }
                if (fav && big && Apps.favorites.firstOrNull() != a.key) {
                    Spacer(Modifier.width(gap))
                    ActionText("move up") { Apps.moveUp(ctx, a.key) }
                }
                if (!big) {
                    Spacer(Modifier.width(gap))
                    ActionText(if (hid) "unhide" else "hide") {
                        Apps.toggleHidden(ctx, a.key)
                        onExpand(false)
                    }
                }
                Spacer(Modifier.width(gap))
                ActionText("info") {
                    Apps.info(ctx, a)
                    onExpand(false)
                }
                if (!a.work) {
                    Spacer(Modifier.width(gap))
                    ActionText("uninstall", pal.muted) {
                        Apps.uninstall(ctx, a)
                        onExpand(false)
                    }
                }
            }
        }
    }
}

// ===========================================================================
// Activity
// ===========================================================================

class MainActivity : ComponentActivity() {
    private var onScreen by mutableStateOf(false)

    /** Bumped each time Home is pressed while we're already the home app, to go back to the home screen. */
    private var homeTick by mutableIntStateOf(0)

    /** Text shared to PixelHome (PixelNotes' Assist, or Share from any app), shown as a command. */
    private var shared by mutableStateOf("")
    private var sharedTick by mutableIntStateOf(0)

    private fun takeShared(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_SEND) return false
        val t = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.lines()?.firstOrNull { it.isNotBlank() } ?: return false
        shared = t.take(200)
        sharedTick++
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Apps.start(this)
        Commands.load(this)
        takeShared(intent)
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
                        App(onScreen, homeTick, shared, sharedTick, themeMode) { m ->
                            themeMode = m
                            prefs.edit().putInt("theme", m).apply()
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!takeShared(intent)) homeTick++
    }

    override fun onResume() {
        super.onResume()
        onScreen = true
        Commands.resumeTick++
    }

    override fun onPause() {
        onScreen = false
        super.onPause()
    }
}

@Composable
fun App(onScreen: Boolean, homeTick: Int, shared: String, sharedTick: Int, themeMode: Int, onTheme: (Int) -> Unit) {
    var screen by rememberSaveable { mutableIntStateOf(HOME) }
    var prefill by rememberSaveable { mutableStateOf("") }
    // The Home button always comes back here (the editor saves itself on the way out).
    LaunchedEffect(homeTick) { screen = HOME }
    // Shared text opens search with it typed in, so you see what it would do before running it.
    LaunchedEffect(sharedTick) {
        if (sharedTick > 0) {
            prefill = shared
            screen = SEARCH
        }
    }
    // A home screen has nowhere to go back to.
    BackHandler(enabled = screen == HOME) { }
    when (screen) {
        // Keyed, so newly shared text replaces what's in an already open search.
        SEARCH -> key(sharedTick, prefill) {
            DrawerScreen(prefill, onClose = { screen = HOME }, onLaunched = { screen = HOME })
        }
        EDIT -> EditorScreen(onClose = { screen = HOME })
        else -> HomeScreen(
            onScreen, themeMode, onTheme,
            onOpenDrawer = {
                prefill = it
                screen = SEARCH
            },
            onEdit = { screen = EDIT },
        )
    }
}

const val HOME = 0
const val SEARCH = 1
const val EDIT = 2
