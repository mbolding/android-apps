package com.markbolding.mbyule

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("mbyule", Context.MODE_PRIVATE)

data class Pal(val paper: Color, val ink: Color, val muted: Color, val hair: Color, val accent: Color)

val DarkPal = Pal(
    paper = Color(0xFF151515), ink = Color(0xFFE8E6DF), muted = Color(0xFF8E8C85),
    hair = Color(0xFF3A3936), accent = Color(0xFFFF6B5E),
)

val LocalPal = staticCompositionLocalOf { DarkPal }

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
// Activity: full screen, awake, and as warm as the phone allows
// ===========================================================================

private val MINUTES = listOf(0, 30, 60, 120)

class MainActivity : ComponentActivity() {
    private lateinit var fire: FireView
    private val sound = Crackle()
    private val thermal = PowerManager.OnThermalStatusChangedListener { fire.thermal = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(clear), SystemBarStyle.dark(clear))
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        volumeControlStream = AudioManager.STREAM_MUSIC

        val prefs = prefs(this)
        sound.on = prefs.getBoolean("sound", true)
        fire = FireView(this).apply {
            level = prefs.getInt("level", 1)
            minutes = prefs.getInt("minutes", 0)
            sound = this@MainActivity.sound
        }
        setContent {
            val typo = remember { serifTypography() }
            val pal = DarkPal
            CompositionLocalProvider(LocalPal provides pal) {
                MaterialTheme(colorScheme = darkColorScheme(background = Color.Black, surface = Color.Black), typography = typo) {
                    FireScreen(fire, sound, prefs) { awake ->
                        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        if (awake) window.addFlags(flag) else window.clearFlags(flag)
                    }
                }
            }
        }
    }

    // Here rather than in onCreate, since the system puts the bars back after some interruptions.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onStart() {
        super.onStart()
        getSystemService(PowerManager::class.java).addThermalStatusListener(mainExecutor, thermal)
    }

    override fun onStop() {
        super.onStop()
        getSystemService(PowerManager::class.java).removeThermalStatusListener(thermal)
    }

    override fun onResume() {
        super.onResume()
        fire.onResume()
        sound.start()
    }

    override fun onPause() {
        super.onPause()
        sound.stop()
        fire.onPause()
    }
}

// ===========================================================================
// The screen: all fire, with a few words that come when you tap and then go
// ===========================================================================

@Composable
fun FireScreen(fire: FireView, sound: Crackle, prefs: SharedPreferences, keepAwake: (Boolean) -> Unit) {
    val pal = LocalPal.current
    var level by remember { mutableIntStateOf(fire.level) }
    var minutes by remember { mutableIntStateOf(fire.minutes) }
    var soundOn by remember { mutableStateOf(sound.on) }
    var words by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        fire.onTap = { words = !words; touched++ }
    }
    LaunchedEffect(words, touched) {
        if (words) {
            delay(7000)
            words = false
        }
    }
    // Awake while it burns. A good while after the last embers, the screen may sleep.
    LaunchedEffect(minutes) {
        while (true) {
            keepAwake(minutes == 0 || fire.burnt < 1.1f)
            delay(5000)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { fire }, modifier = Modifier.fillMaxSize())
        AnimatedVisibility(words, enter = fadeIn(), exit = fadeOut()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color(0x99000000), Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 14.dp)
                    .padding(top = 10.dp, bottom = 28.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TokenPicker(listOf("low", "medium", "high"), level) {
                        level = it; fire.level = it; touched++
                        prefs.edit().putInt("level", it).apply()
                    }
                    Spacer(Modifier.weight(1f))
                    ActionText(if (soundOn) "sound on" else "sound off", if (soundOn) pal.ink else pal.muted) {
                        soundOn = !soundOn; sound.on = soundOn; touched++
                        prefs.edit().putBoolean("sound", soundOn).apply()
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TokenPicker(listOf("keep burning", "30 min", "1 h", "2 h"), MINUTES.indexOf(minutes).coerceAtLeast(0)) {
                        val m = MINUTES[it]
                        if (minutes == 0) fire.burnt = 0f
                        minutes = m; fire.minutes = m; touched++
                        prefs.edit().putInt("minutes", m).apply()
                    }
                    Spacer(Modifier.weight(1f))
                    if (minutes > 0) ActionText("add a log", pal.accent) { fire.addLog(); touched++ }
                }
                Box(Modifier.padding(horizontal = 6.dp)) {
                    Hint(
                        if (minutes == 0) "Poke the logs for sparks. Tap above the fire to show or hide these words."
                        else "The logs burn down to embers, then the screen may sleep. Poke them for sparks."
                    )
                }
            }
        }
    }
}
