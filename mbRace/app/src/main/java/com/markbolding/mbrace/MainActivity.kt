package com.markbolding.mbrace

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.time.LocalDate
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.min

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("mbrace", Context.MODE_PRIVATE)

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
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                color = if (sel) pal.ink else pal.muted,
                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                textDecoration = if (sel) TextDecoration.Underline else null,
                modifier = Modifier.clickable { onSelect(i) }.padding(horizontal = 4.dp, vertical = 6.dp)
            )
        }
    }
}

// ===========================================================================
// Best laps, one small file for each track: the time, then the path as x, y, heading
// ===========================================================================

object Bests {
    private fun file(ctx: Context, key: String) = File(ctx.filesDir, "best-$key.bin")

    fun load(ctx: Context, key: String): Pair<Float, FloatArray> = try {
        val b = ByteBuffer.wrap(file(ctx, key).readBytes()).asFloatBuffer()
        val time = b.get()
        time to FloatArray(b.remaining()).also { b.get(it) }
    } catch (_: Exception) { 0f to FloatArray(0) }

    fun save(ctx: Context, key: String, time: Float, path: FloatArray) {
        // Yesterday's page is gone for good, so its best lap can go too.
        if (key.startsWith("day")) ctx.filesDir.listFiles()?.forEach {
            if (it.name.startsWith("best-day") && it.name != "best-$key.bin") it.delete()
        }
        val b = ByteBuffer.allocate(4 + path.size * 4)
        b.asFloatBuffer().put(time).put(path)
        file(ctx, key).writeBytes(b.array())
    }
}

fun lapTime(s: Float): String {
    val h = (s * 100).toInt()
    return if (h >= 6000) String.format(Locale.US, "%d:%02d.%02d", h / 6000, h / 100 % 60, h % 100)
    else String.format(Locale.US, "%d.%02d", h / 100, h % 100)
}

fun nth(n: Int) = when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${n}th" }

// ===========================================================================
// Activity: full screen, on its side, awake while you race
// ===========================================================================

class MainActivity : ComponentActivity() {
    private lateinit var view: RaceView
    private lateinit var tilt: Tilt
    private val sound = Scratch()
    val halt = mutableStateOf(false)  // paused, by you or by something covering the game

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        volumeControlStream = AudioManager.STREAM_MUSIC
        val prefs = prefs(this)
        sound.on = prefs.getBoolean("sound", true)
        view = RaceView(this)
        view.sound = sound
        view.game.demo = intent.getBooleanExtra("demo", false)
        view.onBest = { key, time, path -> Bests.save(applicationContext, key, time, path) }
        tilt = Tilt(getSystemService(SENSOR_SERVICE) as SensorManager) { steer, roll ->
            view.game.tilt = steer; view.roll = roll
        }
        tilt.quick = prefs.getInt("quick", 1)

        setContent {
            var themeMode by remember { mutableIntStateOf(prefs.getInt("theme", 0)) }
            val dark = when (themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                view.dark = dark
                val t = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                hideBars()
            }
            val pal = if (dark) DarkPal else LightPal
            val typo = remember { serifTypography() }
            val scheme = if (dark) {
                darkColorScheme(background = pal.paper, surface = pal.paper, onBackground = pal.ink, onSurface = pal.ink)
            } else {
                lightColorScheme(background = pal.paper, surface = pal.paper, onBackground = pal.ink, onSurface = pal.ink)
            }
            CompositionLocalProvider(LocalPal provides pal, androidx.compose.material3.LocalContentColor provides pal.ink) {
                MaterialTheme(colorScheme = scheme, typography = typo) {
                    Race(view, tilt, sound, prefs, halt, ::hold, themeMode) { m ->
                        themeMode = m
                        prefs.edit().putInt("theme", m).apply()
                    }
                }
            }
        }
    }

    /** While racing: awake, and fixed whichever way up it is now, so tilting can't turn the picture over. */
    private fun hold(racing: Boolean) {
        @Suppress("DEPRECATION")
        tilt.rotation = windowManager.defaultDisplay.rotation
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (racing) window.addFlags(flag) else window.clearFlags(flag)
        requestedOrientation =
            if (racing) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun hideBars() = WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        view.game.demo = intent.getBooleanExtra("demo", false)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars() else stopShort()
    }

    private fun stopShort() {
        val m = view.board?.mode
        if (m == Game.Mode.RACE || m == Game.Mode.READY) { halt.value = true; view.paused = true }
    }

    override fun onResume() {
        super.onResume()
        view.onResume(); tilt.start(); sound.start()
    }

    override fun onPause() {
        super.onPause()
        stopShort()
        sound.stop(); tilt.stop(); view.onPause()
    }
}

// ===========================================================================
// The words around the race
// ===========================================================================

@Composable
fun Race(
    view: RaceView, tilt: Tilt, sound: Scratch, prefs: SharedPreferences, halt: MutableState<Boolean>,
    hold: (Boolean) -> Unit, themeMode: Int, onTheme: (Int) -> Unit
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pal = LocalPal.current
    var board by remember { mutableStateOf<Board?>(null) }
    LaunchedEffect(Unit) {
        while (true) { withFrameNanos { board = view.board } }
    }

    var which by remember { mutableIntStateOf(prefs.getInt("track", 0)) }
    var alone by remember { mutableStateOf(prefs.getBoolean("alone", false)) }
    var rivals by remember { mutableIntStateOf(prefs.getInt("rivals", 0)) }
    var laps by remember { mutableIntStateOf(prefs.getInt("laps", 3)) }
    var drive by remember { mutableIntStateOf(prefs.getInt("drive", 0)) }
    var quick by remember { mutableIntStateOf(prefs.getInt("quick", 1)) }
    var level by remember { mutableStateOf(prefs.getBoolean("level", true)) }
    var soundOn by remember { mutableStateOf(sound.on) }
    var back by remember { mutableFloatStateOf(0f) }        // counting down after a pause

    fun load(day: Long) {
        val t = Track.make(which, day)
        val (time, path) = Bests.load(ctx, t.key)
        view.setTrack(t, time, path)
    }
    val today = LocalDate.now().toEpochDay()
    LaunchedEffect(which, today) { withContext(Dispatchers.Default) { load(today) } }
    LaunchedEffect(drive) { view.game.drive = drive }
    LaunchedEffect(level) { view.level = level }

    val b = board
    val mode = b?.mode ?: Game.Mode.PAGE
    val racing = mode == Game.Mode.READY || mode == Game.Mode.RACE
    LaunchedEffect(racing) { hold(racing) }

    // However you're holding it just before "go" is straight ahead.
    val count = if (mode == Game.Mode.READY && b != null) ceil(b.ready).toInt().coerceAtMost(3) else 0
    val settle = (mode == Game.Mode.READY && !halt.value) || back > 0f || !racing
    LaunchedEffect(settle) { tilt.settling = settle }
    LaunchedEffect(count, mode) {
        if (count > 0) sound.beep(false) else if (mode == Game.Mode.RACE) sound.beep(true)
    }

    // Feel the kerbs and knocks. This needs no permission.
    LaunchedEffect(racing) {
        while (racing) {
            val c = view.game.me
            if (!view.paused && c != null && c.speed > 4f) {
                if (view.game.bump > 0.25f) {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); delay(220)
                } else if (kotlin.math.abs(c.off) > HALF - 0.6f) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
            delay(60)
        }
    }

    fun go() {
        halt.value = false; view.paused = false
        view.race(alone, laps, rivals)
    }
    fun leave() { halt.value = false; view.paused = false; view.toPage() }
    BackHandler(racing || mode == Game.Mode.DONE) {
        if (!racing) leave()
        else if (halt.value) leave()
        else { halt.value = true; view.paused = true }
    }
    LaunchedEffect(back) {
        if (back > 0f) {
            delay(100)
            back = (back - 0.1f).coerceAtLeast(0f)
            if (back == 0f) view.paused = false
        }
    }
    LaunchedEffect(halt.value) { if (halt.value) back = 0f }

    Box(Modifier.fillMaxSize().background(pal.paper)) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())

        if (racing && b != null) {
            Pedals(view)
            Dials(view, b, onPause = { halt.value = true; view.paused = true })
            if (halt.value) Paused(onGo = { halt.value = false; back = 1.6f }, onAgain = ::go, onLeave = ::leave)
            else if (count > 0 || back > 0f) Middle(
                if (back > 0f) "ready" else "$count",
                "Hold it the way you like to. That's straight ahead."
            )
            else if (b.clock < 1f && mode == Game.Mode.RACE) Middle("go", "")
            else if (b.lifted) Middle("", "Too far off the road. The pen was lifted and put back.")
        }

        if (!racing) Row(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.42f)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))
                    .padding(start = 22.dp, top = 14.dp, bottom = 10.dp, end = 14.dp)
            ) {
                if (mode == Game.Mode.DONE && b != null) {
                    Results(b, onAgain = ::go, onLeave = ::leave)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("mbRace", style = MaterialTheme.typography.headlineMedium)
                        Spacer(Modifier.weight(1f))
                        ActionText(if (soundOn) "sound on" else "sound off", if (soundOn) pal.ink else pal.muted) {
                            soundOn = !soundOn; sound.on = soundOn
                            prefs.edit().putBoolean("sound", soundOn).apply()
                        }
                        ActionText(listOf("◐", "○", "●")[themeMode]) { onTheme((themeMode + 1) % 3) }
                    }
                    Hint("Your car is a pen. Tilt the phone to steer it.")
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Choice("track", Track.NAMES, which) { which = it; prefs.edit().putInt("track", it).apply() }
                        Choice("against", listOf("rivals", "your best lap"), if (alone) 1 else 0) {
                            alone = it == 1; prefs.edit().putBoolean("alone", alone).apply()
                        }
                        if (!alone) Choice("skill", listOf("easy", "fair", "hard"), rivals) {
                            rivals = it; prefs.edit().putInt("rivals", it).apply()
                        }
                        Choice("laps", listOf("1", "3", "5"), listOf(1, 3, 5).indexOf(laps)) {
                            laps = listOf(1, 3, 5)[it]; prefs.edit().putInt("laps", laps).apply()
                        }
                        Choice("brakes", listOf("by itself", "touch", "two pedals"), drive) {
                            drive = it; prefs.edit().putInt("drive", it).apply()
                        }
                        Choice("steering", listOf("gentle", "normal", "quick"), quick) {
                            quick = it; tilt.quick = it; prefs.edit().putInt("quick", it).apply()
                        }
                        Choice("horizon", listOf("stays level", "tilts"), if (level) 0 else 1) {
                            level = it == 0; prefs.edit().putBoolean("level", level).apply()
                        }
                        Hint(
                            when (drive) {
                                0 -> "The car slows for bends by itself. Touch the screen to slow more."
                                1 -> "Always on the gas. Touch anywhere to brake."
                                else -> "Right thumb for gas, left thumb to brake."
                            }
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "race", color = pal.accent, style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.clickable(onClick = ::go).padding(end = 24.dp, top = 8.dp, bottom = 8.dp)
                        )
                        if (b != null && b.best > 0f) Text("best lap ${lapTime(b.best)}", style = Num, color = pal.muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(name: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            name, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic,
            color = LocalPal.current.muted, modifier = Modifier.width(52.dp)
        )
        TokenPicker(options, selected, onSelect)
    }
}

/** The whole screen is pedals. The nearer half matters only with two of them. */
@Composable
private fun Pedals(view: RaceView) {
    DisposableEffect(Unit) { onDispose { view.game.brakeDown = false; view.game.gasDown = false } }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val down = awaitPointerEvent().changes.filter { it.pressed }
                val two = view.game.drive == 2
                view.game.brakeDown = down.any { !two || it.position.x < size.width / 2 }
                view.game.gasDown = down.any { it.position.x >= size.width / 2 }
            }
        }
    })
}

@Composable
private fun Dials(view: RaceView, b: Board, onPause: () -> Unit) {
    val pal = LocalPal.current
    val time = if (b.mode == Game.Mode.READY || (b.alone && b.lapFrom == 0f)) 0f else b.clock - b.lapFrom
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 22.dp, vertical = 12.dp)
    ) {
        Column(Modifier.align(Alignment.TopStart)) {
            if (!b.alone) Text(nth(b.place), style = Num.copy(fontSize = 34.sp), color = pal.ink)
            Text("lap ${b.lap} of ${b.laps}", style = Num.copy(fontSize = 16.sp), color = pal.muted)
        }
        Column(Modifier.align(Alignment.TopEnd), horizontalAlignment = Alignment.End) {
            Text(lapTime(time.coerceAtLeast(0f)), style = Num.copy(fontSize = 28.sp), color = pal.ink)
            b.lapTimes.lastOrNull()?.let {
                Text(
                    "last ${lapTime(it)}", style = Num.copy(fontSize = 16.sp),
                    color = if (b.bestIsNew && it == b.best) pal.accent else pal.muted
                )
            }
            if (b.best > 0f) Text("best ${lapTime(b.best)}", style = Num.copy(fontSize = 16.sp), color = pal.muted)
        }
        Box(Modifier.align(Alignment.TopCenter)) { ActionText("pause", pal.muted, onPause) }
        Text(
            "${(b.speed * 2.23694f).toInt()} mph", style = Num.copy(fontSize = 22.sp), color = pal.ink,
            modifier = Modifier.align(Alignment.BottomStart).background(pal.paper.copy(alpha = 0.8f)).padding(horizontal = 6.dp)
        )
        // Where the wheel is: a rule, its middle, and a red mark
        Canvas(Modifier.align(Alignment.BottomCenter).size(150.dp, 14.dp)) {
            val y = size.height / 2
            drawLine(pal.muted, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            drawLine(pal.muted, Offset(size.width / 2, y - 5.dp.toPx()), Offset(size.width / 2, y + 5.dp.toPx()), 1.dp.toPx())
            val x = size.width / 2 * (1 + view.game.tilt * (if (b.clock >= 0f) 1f else 0f))
            drawLine(pal.accent, Offset(x, 0f), Offset(x, size.height), 3.dp.toPx())
        }
        LittleMap(view.course, b, Modifier.align(Alignment.BottomEnd).size(130.dp, 74.dp))
    }
}

@Composable
private fun LittleMap(t: Track, b: Board, modifier: Modifier) {
    val pal = LocalPal.current
    val lo = remember(t) { t.x.min() }; val hi = remember(t) { t.x.max() }
    val bo = remember(t) { t.y.min() }; val to = remember(t) { t.y.max() }
    Canvas(modifier) {
        val k = min(size.width / (hi - lo), size.height / (to - bo))
        fun at(x: Float, y: Float) = Offset(size.width - (hi - x) * k, size.height - (y - bo) * k)
        val p = Path()
        for (i in 0 until t.n step 2) at(t.x[i], t.y[i]).let { if (i == 0) p.moveTo(it.x, it.y) else p.lineTo(it.x, it.y) }
        p.close()
        drawPath(p, pal.muted, style = Stroke(1.2.dp.toPx()))
        for (i in b.dots.indices step 3) {
            val me = b.dots[i + 2] == 0f
            drawCircle(if (me) pal.accent else pal.ink, (if (me) 4.dp else 2.5.dp).toPx(), at(b.dots[i], b.dots[i + 1]))
        }
    }
}

@Composable
private fun Middle(big: String, small: String) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxSize().padding(top = 58.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (big.isNotEmpty()) Text(big, style = Num.copy(fontSize = 64.sp), color = pal.accent)
        if (small.isNotEmpty()) Text(
            small, style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic, color = pal.ink,
            modifier = Modifier.background(pal.paper.copy(alpha = 0.85f)).padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun Paused(onGo: () -> Unit, onAgain: () -> Unit, onLeave: () -> Unit) {
    val pal = LocalPal.current
    Box(Modifier.fillMaxSize().background(pal.paper.copy(alpha = 0.82f)).pointerInput(Unit) {}, Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("paused", style = MaterialTheme.typography.headlineMedium)
            Row(Modifier.padding(top = 10.dp)) {
                ActionText("go on", pal.accent, onGo)
                Spacer(Modifier.width(22.dp))
                ActionText("start again", onClick = onAgain)
                Spacer(Modifier.width(22.dp))
                ActionText("leave", onClick = onLeave)
            }
        }
    }
}

@Composable
private fun Results(b: Board, onAgain: () -> Unit, onLeave: () -> Unit) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxSize()) {
        Text(
            if (b.alone) "Finished" else "${nth(b.place)} of ${b.order.size}",
            style = Num.copy(fontSize = 32.sp), color = pal.ink
        )
        Hint(if (b.alone) "Your lines, over your best lap in pencil." else "Your line is the red one.")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (!b.alone) {
                Spacer(Modifier.height(4.dp))
                for (r in b.order) Row(Modifier.fillMaxWidth(0.92f).padding(vertical = 2.dp)) {
                    val c = if (r.who == 0) pal.accent else pal.ink
                    Text(r.name, Modifier.weight(1f), color = c, style = Num.copy(fontSize = 16.sp))
                    Text(if (r.finish > 0f) lapTime(r.finish) else "still going", color = if (r.finish > 0f) c else pal.muted, style = Num.copy(fontSize = 16.sp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Hairline()
            Spacer(Modifier.height(6.dp))
            b.lapTimes.forEachIndexed { i, t ->
                Row(Modifier.fillMaxWidth(0.92f).padding(vertical = 2.dp)) {
                    Text("lap ${i + 1}", Modifier.weight(1f), color = pal.muted, style = Num.copy(fontSize = 16.sp))
                    Text(lapTime(t), style = Num.copy(fontSize = 16.sp), color = pal.ink, fontWeight = if (t == b.lapTimes.min()) FontWeight.SemiBold else null)
                }
            }
            if (b.bestIsNew) Text(
                "Your best lap here yet, ${lapTime(b.best)}", color = pal.accent, style = Num.copy(fontSize = 16.sp),
                modifier = Modifier.padding(top = 4.dp)
            ) else if (b.best > 0f) Text(
                "Your best here is ${lapTime(b.best)}", color = pal.muted, style = Num.copy(fontSize = 16.sp),
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Row {
            Text(
                "again", color = pal.accent, style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.clickable(onClick = onAgain).padding(end = 28.dp, top = 8.dp, bottom = 8.dp)
            )
            Text(
                "menu", style = MaterialTheme.typography.headlineSmall, color = pal.ink,
                modifier = Modifier.clickable(onClick = onLeave).padding(end = 12.dp, top = 8.dp, bottom = 8.dp)
            )
        }
    }
}
