package com.markbolding.mbcat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("mbcat", Context.MODE_PRIVATE)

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

/** Underlined text picker: the chosen one in ink and underlined, the rest muted. */
@Composable
fun <T> TokenPicker(options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    val pal = LocalPal.current
    Row {
        for (o in options) {
            val on = o == selected
            Text(
                label(o),
                style = Num.copy(fontSize = 15.sp),
                color = if (on) pal.ink else pal.muted,
                textDecoration = if (on) TextDecoration.Underline else null,
                modifier = Modifier.clickable { onPick(o) }.padding(horizontal = 6.dp, vertical = 8.dp)
            )
        }
    }
}

// ===========================================================================
// Activity
// ===========================================================================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                        CatScreen(themeMode, dark) { m ->
                            themeMode = m
                            prefs.edit().putInt("theme", m).apply()
                        }
                    }
                }
            }
        }
    }
}

// ===========================================================================
// The cat spotter
// ===========================================================================

/** A cat seen again after this long without one counts as a new sighting. */
const val GAP_MS = 3_000L

/** How much history the sparkline shows. */
const val SPARK_MS = 60_000L

@Composable
fun CatScreen(themeMode: Int, dark: Boolean, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val prefs = remember { prefs(ctx) }
    val scope = rememberCoroutineScope()

    fun hasCamera() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(hasCamera()) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        asked = true
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    var front by remember { mutableStateOf(prefs.getBoolean("front", false)) }
    var showAll by remember { mutableStateOf(prefs.getBoolean("all", false)) }
    var sure by remember { mutableIntStateOf(prefs.getInt("sure", 50)) }
    var total by remember { mutableIntStateOf(prefs.getInt("total", 0)) }

    var frame by remember { mutableStateOf<Frame?>(null) }
    var hist by remember { mutableStateOf(listOf<Pair<Long, Float>>()) }
    val sightings = remember { mutableStateListOf<Long>() }
    var lastCatAt by remember { mutableLongStateOf(0L) }
    var error by remember { mutableStateOf<String?>(null) }

    val detector = remember {
        try {
            CatDetector(ctx)
        } catch (e: Exception) {
            error = "The cat model didn't load: ${e.message}"
            null
        }
    }
    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose {
            executor.execute { detector?.close() }
            executor.shutdown()
        }
    }

    // Each frame's result lands here on the main thread.
    val sureNow by rememberUpdatedState(sure)
    LaunchedEffect(detector) {
        val main = ContextCompat.getMainExecutor(ctx)
        detector?.onFrame = { f ->
            main.execute {
                frame = f
                val now = SystemClock.elapsedRealtime()
                val best = f.dets.filter { it.label == "cat" }.maxOfOrNull { it.score } ?: 0f
                if (best * 100 >= sureNow) {
                    if (now - lastCatAt > GAP_MS) {
                        sightings.add(0, System.currentTimeMillis())
                        if (sightings.size > 12) sightings.removeAt(sightings.lastIndex)
                        total += 1
                        prefs.edit().putInt("total", total).apply()
                    }
                    lastCatAt = now
                }
                hist = hist.dropWhile { now - it.first > SPARK_MS } + (now to best)
            }
        }
    }

    val previewView = remember {
        PreviewView(ctx).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    // Bind the preview and the analyzer to the activity; rebind when the camera flips.
    DisposableEffect(granted, front, detector) {
        if (!granted || detector == null) return@DisposableEffect onDispose { }
        detector.front = front
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        var gone = false
        future.addListener({
            if (gone) return@addListener
            val p = future.get()
            provider = p
            val selector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                )
                .build()
            val preview = Preview.Builder().setResolutionSelector(selector).build()
            preview.setSurfaceProvider(previewView.surfaceProvider)
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(selector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(executor, detector)
            val lens = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            try {
                p.unbindAll()
                p.bindToLifecycle(ctx as LifecycleOwner, lens, preview, analysis)
                error = null
            } catch (e: Exception) {
                error = "The camera didn't start: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            gone = true
            provider?.unbindAll()
            frame = null
        }
    }

    fun snap() {
        val last = detector?.last
        if (last == null) {
            Toast.makeText(ctx, "No picture yet", Toast.LENGTH_SHORT).show()
            return
        }
        val all = showAll
        val s = sure / 100f
        scope.launch {
            val name = withContext(Dispatchers.IO) { saveSnapshot(ctx, last.first, last.second, s, all, dark) }
            Toast.makeText(
                ctx,
                if (name != null) "Saved to Pictures/mbCat" else "Couldn't save the picture",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Cats", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (sightings.isNotEmpty()) {
                Text("  ${sightings.size}", style = Num.copy(fontSize = 15.sp), color = pal.muted)
            }
            Spacer(Modifier.weight(1f))
            if (granted) {
                ActionText("snap", pal.accent) { snap() }
                ActionText(if (front) "front" else "back", pal.muted) {
                    front = !front
                    prefs.edit().putBoolean("front", front).apply()
                }
                ActionText(if (showAll) "all" else "cats", pal.muted) {
                    showAll = !showAll
                    prefs.edit().putBoolean("all", showAll).apply()
                }
            }
            val label = when (themeMode) {
                1 -> "○"
                2 -> "●"
                else -> "◐"
            }
            ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
        }
        Hairline()

        if (!granted) {
            Spacer(Modifier.height(24.dp))
            Text("mbCat needs the camera to look for cats.", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(8.dp))
            Hint("Everything runs on the phone. No picture leaves it, and the app has no internet access.")
            Spacer(Modifier.height(8.dp))
            Row {
                ActionText("allow camera", pal.accent) { launcher.launch(Manifest.permission.CAMERA) }
                if (asked) {
                    ActionText("open settings", pal.muted) {
                        ctx.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                        )
                    }
                }
            }
            if (asked) Hint("If Android won't ask again, turn on Camera under Permissions in settings.")
            return@Column
        }

        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).background(pal.hair)) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            Boxes(frame, sure / 100f, showAll)
        }

        // What's in view right now.
        val f = frame
        val cats = f?.dets?.filter { it.label == "cat" && it.score * 100 >= sure }.orEmpty()
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            when {
                error != null -> Text(error ?: "", style = MaterialTheme.typography.bodyLarge, color = pal.accent)
                f == null -> Hint("Starting the camera…")
                cats.isNotEmpty() -> {
                    val best = cats.maxOf { it.score }
                    Text(
                        if (cats.size == 1) "Cat" else "${cats.size} cats",
                        style = MaterialTheme.typography.headlineSmall,
                        color = pal.accent,
                    )
                    Text("  ${(best * 100).toInt()}%", style = Num.copy(fontSize = 22.sp), color = pal.accent)
                }
                else -> Text("No cat", style = MaterialTheme.typography.headlineSmall, fontStyle = FontStyle.Italic, color = pal.muted)
            }
            Spacer(Modifier.weight(1f))
            if (f != null) Text("${f.ms} ms", style = Num.copy(fontSize = 13.sp), color = pal.muted)
        }

        Spacer(Modifier.height(6.dp))
        Sparkline(hist, sure / 100f)
        Row(Modifier.fillMaxWidth()) {
            Text("cat, last minute", style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = pal.muted)
            Spacer(Modifier.weight(1f))
            Text("now", style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = pal.muted)
        }

        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("sure at", style = MaterialTheme.typography.bodyMedium, color = pal.muted)
            TokenPicker(listOf(30, 50, 70, 90), sure, { "$it%" }) {
                sure = it
                prefs.edit().putInt("sure", it).apply()
            }
        }
        Hairline()
        Spacer(Modifier.height(6.dp))
        if (sightings.isEmpty()) {
            Hint("Point the camera at a cat. Each time one comes into view it counts as a sighting.")
        } else {
            val fmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
            Text(
                sightings.joinToString("   ") { fmt.format(Date(it)) },
                style = Num.copy(fontSize = 14.sp),
                maxLines = 2,
            )
        }
        Hint("$total sightings since installed")
    }
}

/** Boxes over the preview, mapped the way PreviewView's FILL_CENTER maps the frame. */
@Composable
fun Boxes(frame: Frame?, sure: Float, showAll: Boolean) {
    val pal = LocalPal.current
    val measurer = rememberTextMeasurer()
    val labelStyle = Num.copy(fontSize = 13.sp)
    Canvas(Modifier.fillMaxSize()) {
        val f = frame ?: return@Canvas
        val scale = maxOf(size.width / f.w, size.height / f.h)
        val dx = (size.width - f.w * scale) / 2f
        val dy = (size.height - f.h * scale) / 2f
        for (d in f.dets) {
            if (d.score < sure) continue
            val isCat = d.label == "cat"
            if (!isCat && !showAll) continue
            val color = if (isCat) pal.accent else pal.paper
            val tl = Offset(dx + d.box.left * scale, dy + d.box.top * scale)
            val sz = GSize(d.box.width() * scale, d.box.height() * scale)
            drawRect(color, tl, sz, style = Stroke(width = (if (isCat) 2.5f else 1.2f).dp.toPx()))
            val text = measurer.measure("${d.label} ${(d.score * 100).toInt()}%", labelStyle.copy(color = if (isCat) pal.accent else pal.ink))
            val y = (tl.y - text.size.height).coerceAtLeast(0f)
            val pad = 3.dp.toPx()
            drawRect(pal.paper, Offset(tl.x, y), GSize(text.size.width + 2 * pad, text.size.height.toFloat()))
            drawText(text, topLeft = Offset(tl.x + pad, y))
        }
    }
}

/** The best cat score over the last minute, with the "sure at" level as a dashed hairline. */
@Composable
fun Sparkline(hist: List<Pair<Long, Float>>, sure: Float) {
    val pal = LocalPal.current
    Canvas(Modifier.fillMaxWidth().height(36.dp)) {
        val h = size.height
        val w = size.width
        val ty = h - sure * h
        drawLine(
            pal.muted, Offset(0f, ty), Offset(w, ty), strokeWidth = 0.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
        )
        drawLine(pal.hair, Offset(0f, h), Offset(w, h), strokeWidth = 0.5.dp.toPx())
        if (hist.size < 2) return@Canvas
        val end = hist.last().first
        fun x(t: Long) = w - (end - t).toFloat() / SPARK_MS * w
        var prev: Offset? = null
        for ((t, s) in hist) {
            val p = Offset(x(t), h - s * h)
            prev?.let { drawLine(if (s >= sure) pal.accent else pal.ink, it, p, strokeWidth = 1.2.dp.toPx()) }
            prev = p
        }
        val last = hist.last()
        drawCircle(if (last.second >= sure) pal.accent else pal.ink, 2.dp.toPx(), Offset(w, h - last.second * h))
    }
}
