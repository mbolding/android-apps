package com.markbolding.mbcam

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// ===========================================================================
// Shared look
// ===========================================================================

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
                        CamScreen(themeMode, dark) { m ->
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
// The camera's own screen: start and stop, where to look, the password, aiming
// ===========================================================================

private fun has(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

private val ASK = if (Build.VERSION.SDK_INT >= 33)
    arrayOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS) else arrayOf(Manifest.permission.CAMERA)

@Composable
fun CamScreen(themeMode: Int, dark: Boolean, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val s by CamService.status.collectAsState()
    var refused by remember { mutableStateOf(false) }
    var canNotify by remember { mutableStateOf(true) }
    var addresses by remember { mutableStateOf(emptyList<Pair<String, String>>()) }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refused = !has(ctx, Manifest.permission.CAMERA)
        if (!refused) CamService.start(ctx)
    }
    fun openSettings() = ctx.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))

    val owner = ctx as LifecycleOwner
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                if (has(ctx, Manifest.permission.CAMERA)) refused = false
                canNotify = Build.VERSION.SDK_INT < 33 || has(ctx, Manifest.permission.POST_NOTIFICATIONS)
                addresses = withContext(Dispatchers.IO) { reachableAt() }
                delay(3_000)
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .safeDrawingPadding().padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("mbCam", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            ActionText(if (themeMode == 0) "◐" else if (dark) "●" else "○") { onTheme((themeMode + 1) % 3) }
        }
        Spacer(Modifier.height(4.dp))

        if (!s.running) {
            Text(
                "Serves this phone's camera to a browser on your own network. Nothing goes to the internet, " +
                    "and the camera is only on while someone is looking or a picture is being taken.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                "start",
                style = MaterialTheme.typography.headlineMedium,
                color = pal.accent,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .clickable { if (ASK.all { has(ctx, it) }) CamService.start(ctx) else ask.launch(ASK) }
                    .padding(vertical = 14.dp),
            )
            Hint("The address to open in a browser shows up here once it's started.")
            if (refused) {
                Hint("mbCam needs the camera. Android may not ask again, so allow it in settings.", pal.accent)
                Row(Modifier.offset(x = (-6).dp)) { ActionText("open settings") { openSettings() } }
            }
            s.problem?.let { Hint(it, pal.accent) }
        } else {
            Aim(s)
            if (s.lenses.size > 1) Row(Modifier.offset(x = (-6).dp)) {
                TokenPicker(s.lenses, s.lenses.firstOrNull { it.key == s.lens }, { it?.label ?: "" }) { l ->
                    l?.let { CamService.running?.pickLens(it.key) }
                }
            }
            Text(
                listOfNotNull(
                    if (s.cameraOn) "Camera on" else "Camera off",
                    when (s.watchers) { 0 -> "nobody watching"; 1 -> "1 browser watching"; else -> "${s.watchers} browsers watching" },
                    if (s.lapseEvery > 0) "time-lapse at ${s.lapseFrames} frames" else null,
                ).joinToString(", "),
                style = Num.copy(fontSize = 16.sp),
            )
            s.note?.let { Hint(it) }
            s.problem?.let { Hint(it, pal.accent) }
            if (!canNotify) {
                Hint("Notifications are off, so Android can't show you when mbCam is running.", pal.accent)
                Row(Modifier.offset(x = (-6).dp)) { ActionText("open settings") { openSettings() } }
            }
            Row(Modifier.offset(x = (-6).dp)) { ActionText("stop", pal.accent) { CamService.stop(ctx) } }
        }

        Spacer(Modifier.height(8.dp)); Hairline(); Spacer(Modifier.height(8.dp))
        // Only once the page is up: an address that refuses to connect is worse than none
        if (s.running) {
            Text("Open in a browser", style = MaterialTheme.typography.titleMedium)
            if (addresses.isEmpty()) Hint("No Wi-Fi. Join a network, or turn on Tailscale.")
            for ((where, a) in addresses) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    SelectionContainer {
                        Text("http://$a:$PORT", style = Num.copy(fontSize = 19.sp), modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
                Text(where, style = Num.copy(fontSize = 14.sp), color = pal.muted)
            }
            Spacer(Modifier.height(12.dp))
        }
        Password()
        Spacer(Modifier.height(8.dp))
        Hint("On Wi-Fi the page isn't encrypted, so someone on the same network could see the password and the picture. Over Tailscale it is.")
    }
}

/** What the camera sees, for pointing it. Off until asked for, so the phone can rest. */
@Composable
private fun Aim(s: Status) {
    val pal = LocalPal.current
    val owner = LocalContext.current as LifecycleOwner
    var on by rememberSaveable { mutableStateOf(false) }
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(on, owner) {
        if (!on) { picture = null; return@LaunchedEffect }
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val cam = CamService.running ?: return@repeatOnLifecycle
            cam.preview(true)
            try {
                withContext(Dispatchers.IO) {
                    var seq = cam.frames.latest
                    while (isActive) {
                        val (n, jpeg) = cam.frames.next(seq, 500) ?: continue
                        seq = n
                        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let { picture = it.asImageBitmap() }
                    }
                }
            } finally {
                cam.preview(false)
                picture = null
            }
        }
    }

    if (on) {
        val p = picture
        if (p != null) Image(p, "What the camera sees", Modifier.fillMaxWidth().heightIn(max = 400.dp), contentScale = ContentScale.Fit)
        else Box(Modifier.fillMaxWidth().height(200.dp).border(0.5.dp, pal.hair), contentAlignment = Alignment.Center) {
            Hint(s.problem ?: "Opening the camera…")
        }
    }
    Row(Modifier.offset(x = (-6).dp)) { ActionText(if (on) "hide the picture" else "show the picture, to aim it") { on = !on } }
}

@Composable
private fun Password() {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    var current by remember { mutableStateOf(password(ctx)) }
    var shown by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }

    Text("Password", style = MaterialTheme.typography.titleMedium)
    if (editing) {
        BasicTextField(
            draft, { draft = it.take(64) }, singleLine = true,
            textStyle = Num.copy(fontSize = 19.sp, color = pal.ink), cursorBrush = SolidColor(pal.accent),
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
        Hairline()
        val short = draft.trim().length < 8
        Hint(if (short) "At least 8 characters." else "Every browser will need to sign in again.")
        Row(Modifier.offset(x = (-6).dp)) {
            ActionText("save", if (short) pal.muted else Color.Unspecified) {
                if (!short) {
                    current = draft.trim()
                    prefs(ctx).edit().putString("password", current).commit()
                    CamService.running?.passwordChanged()
                    editing = false
                }
            }
            ActionText("cancel") { editing = false }
        }
    } else {
        Text(if (shown) current else "••••••••", style = Num.copy(fontSize = 19.sp), modifier = Modifier.padding(vertical = 4.dp))
        Row(Modifier.offset(x = (-6).dp)) {
            ActionText(if (shown) "hide" else "show") { shown = !shown }
            ActionText("change") { draft = ""; editing = true }
        }
    }
}
