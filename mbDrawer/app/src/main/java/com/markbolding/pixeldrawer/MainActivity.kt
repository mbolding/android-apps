package com.markbolding.pixeldrawer

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("pixeldrawer", Context.MODE_PRIVATE)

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

// ===========================================================================
// Activity
// ===========================================================================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Cards.load(this)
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
                        Drawer(themeMode) { m ->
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
// The drawer
// ===========================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Drawer(themeMode: Int, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val tick = Cards.tick.intValue
    val cards = remember(tick) { Cards.all }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            now = System.currentTimeMillis()
        }
    }
    LaunchedEffect(tick) { now = System.currentTimeMillis() }

    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1200L)
            copied = null
        }
    }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var dropping by remember { mutableStateOf(false) }

    BackHandler(enabled = menuFor != null || editing != null || confirmClear) {
        menuFor = null
        editing = null
        confirmClear = false
    }

    val scope = rememberCoroutineScope()

    /** Copy pictures in, off the main thread, with the first one ending up on top. */
    fun takePictures(uris: List<Uri>, done: () -> Unit = {}) {
        scope.launch {
            val names = withContext(Dispatchers.IO) { uris.map { Pictures.keep(ctx, it) } }
            names.filterNotNull().reversed().forEach { Cards.addPicture(ctx, it, null) }
            if (names.any { it == null }) Toast.makeText(ctx, "A picture couldn't be read", Toast.LENGTH_SHORT).show()
            done()
        }
    }

    fun paste() {
        val pictures = Pictures.onClipboard(ctx)
        if (pictures.isNotEmpty()) return takePictures(pictures)
        val text = clipboardText(ctx)
        if (text == null) Toast.makeText(ctx, "Nothing copied to paste", Toast.LENGTH_SHORT).show()
        else Cards.add(ctx, text, null)
    }

    // Text or pictures dragged in from another app, side by side in split screen, like dropping on the Mac's tab.
    val dropTarget = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropping = false
                val clip = event.toAndroidDragEvent().clipData ?: return false
                if (clip.itemCount == 0) return false
                // Asking for the right to read what was dropped has to come first.
                val rights = ctx.findActivity()?.requestDragAndDropPermissions(event.toAndroidDragEvent())
                val pictures = Pictures.inClip(ctx, clip)
                if (pictures.isNotEmpty()) {
                    takePictures(pictures) { rights?.release() }
                    return true
                }
                val text = try {
                    clip.getItemAt(0).coerceToText(ctx)?.toString()
                } catch (e: Exception) {
                    null
                }
                return text != null && Cards.add(ctx, text, null)
            }

            override fun onEntered(event: DragAndDropEvent) {
                dropping = true
            }

            override fun onExited(event: DragAndDropEvent) {
                dropping = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                dropping = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .dragAndDropTarget(
                shouldStartDragAndDrop = { e -> e.mimeTypes().any { it.startsWith("text/") || it.startsWith("image/") } },
                target = dropTarget,
            )
            .then(if (dropping) Modifier.border(2.dp, pal.accent) else Modifier)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Drawer", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (cards.isNotEmpty()) {
                Text("  ${cards.size}", style = Num.copy(fontSize = 15.sp), color = pal.muted)
            }
            Spacer(Modifier.weight(1f))
            ActionText("paste", pal.accent) { paste() }
            if (cards.any { !it.pinned }) {
                ActionText(if (confirmClear) "clear?" else "clear", if (confirmClear) pal.accent else pal.muted) {
                    if (confirmClear) {
                        Cards.clearUnpinned(ctx)
                        confirmClear = false
                    } else {
                        confirmClear = true
                    }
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

        val gone = remember(tick) { Cards.gone }
        if (gone.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (gone.size == 1) "1 card deleted" else "${gone.size} cards deleted",
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = pal.muted,
                )
                Spacer(Modifier.weight(1f))
                ActionText("undo", pal.ink) { Cards.undo(ctx) }
            }
            Hairline()
        }

        if (cards.isEmpty()) {
            Spacer(Modifier.height(24.dp))
            Text(
                "Nothing in the drawer yet.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(8.dp))
            Hint("Share text or a picture from any app and choose Drawer.")
            Hint("Or press paste here, or add the Paste to Drawer tile to Quick Settings.")
            Hint("In split screen, drag text or a picture onto this window.")
            Hint("The last ${Cards.LIMIT} are kept, plus any you pin. Tap a card to copy it.")
            return@Column
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(cards, key = { it.id }) { c ->
                Column {
                    if (editing == c.id) {
                        CardEditor(c.text, onSave = { t ->
                            Cards.edit(ctx, c.id, t)
                            editing = null
                        }) { editing = null }
                    } else {
                        CardRow(
                            c, now,
                            isCopied = copied == c.id,
                            menuOpen = menuFor == c.id,
                            onTap = {
                                menuFor = null
                                copyCard(ctx, c)
                                copied = c.id
                            },
                            onLong = { menuFor = if (menuFor == c.id) null else c.id },
                        )
                    }
                    if (menuFor == c.id && editing != c.id) {
                        Row(Modifier.padding(bottom = 8.dp)) {
                            ActionText(if (c.pinned) "unpin" else "pin", pal.ink) {
                                Cards.togglePin(ctx, c.id)
                                menuFor = null
                            }
                            if (c.picture == null) {
                                ActionText("edit", pal.ink) {
                                    editing = c.id
                                    menuFor = null
                                }
                            }
                            ActionText("share", pal.ink) {
                                menuFor = null
                                shareCard(ctx, c)
                            }
                            Spacer(Modifier.weight(1f))
                            ActionText("delete", pal.accent) {
                                Cards.remove(ctx, c.id)
                                menuFor = null
                            }
                        }
                    }
                    Hairline()
                }
            }
        }
    }
}

fun shareCard(ctx: Context, c: Card) {
    val send = Intent(Intent.ACTION_SEND)
    if (c.picture == null) {
        send.setType("text/plain").putExtra(Intent.EXTRA_TEXT, c.text)
    } else {
        val uri = Pictures.uri(ctx, c.picture)
        send.setType(ctx.contentResolver.getType(uri) ?: "image/*").putExtra(Intent.EXTRA_STREAM, uri)
        send.clipData = ClipData.newRawUri(null, uri)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(
        Intent.createChooser(send, null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(ctx, TakeActivity::class.java)))
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** A card's picture: small in the list, as wide as the page while its menu is open. */
@Composable
private fun CardPicture(name: String, large: Boolean) {
    val ctx = LocalContext.current
    val small by produceState<ImageBitmap?>(null, name) {
        value = withContext(Dispatchers.IO) { Pictures.thumb(ctx, name)?.asImageBitmap() }
    }
    val full by produceState<ImageBitmap?>(null, name, large) {
        value = if (!large) null else withContext(Dispatchers.IO) {
            try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(Pictures.file(ctx, name))) { d, info, _ ->
                    val s = 1440f / maxOf(info.size.width, info.size.height)
                    if (s < 1f) d.setTargetSize(maxOf(1, (info.size.width * s).toInt()), maxOf(1, (info.size.height * s).toInt()))
                }.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
    val m = if (large) Modifier.fillMaxWidth().heightIn(max = 480.dp) else Modifier.heightIn(max = 120.dp)
    val b = full ?: small
    if (b == null) {
        Box(Modifier.height(120.dp))
    } else {
        Image(b, "picture", m, alignment = Alignment.CenterStart, contentScale = ContentScale.Fit)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CardRow(c: Card, now: Long, isCopied: Boolean, menuOpen: Boolean, onTap: () -> Unit, onLong: () -> Unit) {
    val pal = LocalPal.current
    val haptic = LocalHapticFeedback.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (menuOpen) pal.hair.copy(alpha = 0.35f) else Color.Transparent)
            .combinedClickable(
                onClick = onTap,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLong()
                },
            )
            .padding(vertical = 10.dp)
    ) {
        if (c.picture != null) {
            CardPicture(c.picture, large = menuOpen)
        } else {
            Text(
                c.text,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = if (menuOpen) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (c.pinned) {
                Text("pinned  ·  ", style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = pal.accent)
            }
            Text(
                if (isCopied) "copied" else caption(c, now),
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = if (isCopied) pal.accent else pal.muted,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun CardEditor(start: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    val pal = LocalPal.current
    var text by remember { mutableStateOf(start) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = pal.ink),
            cursorBrush = SolidColor(pal.accent),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Row {
            ActionText("save", pal.accent) { onSave(text) }
            ActionText("cancel", pal.muted, onCancel)
        }
    }
}
