package com.markbolding.pixelgopher

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("pixelgopher", Context.MODE_PRIVATE)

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

/** "Save as": a name and a MIME type in, the place the person chose out. */
class SaveDocument : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.second)
            .putExtra(Intent.EXTRA_TITLE, input.first)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

class MainActivity : ComponentActivity() {
    private lateinit var browser: Browser
    private val saver = registerForActivityResult(SaveDocument()) { uri -> browser.saveTo(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = prefs(this)
        KnownServers.prefs = getSharedPreferences("pixelgopher_servers", Context.MODE_PRIVATE)
        browser = Browser(applicationContext, prefs, lifecycleScope)
        browser.askWhereToSave = { name, mime -> saver.launch(name to mime) }
        browser.go(intent?.data?.toString() ?: prefs.getString("last", null) ?: browser.home)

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
                        BrowserScreen(browser, prefs, themeMode) { m ->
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
        intent.data?.let { browser.go(it.toString()) }
    }
}

// ===========================================================================
// Helpers
// ===========================================================================

fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("link", text))
}

fun shareText(ctx: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(send, null))
}

/** The mark beside a link, by where it goes. */
fun linkGlyph(url: String?, prompt: Boolean): String = when {
    prompt -> "✎"
    url == null -> "·"
    else -> when (url.substringBefore(':').lowercase()) {
        "gemini", "about" -> "→"
        "gopher" -> "▸"
        "spartan" -> "⇢"
        "finger" -> "☞"
        "ftp" -> "▤"
        "telnet", "tn3270" -> "⌁"
        else -> "↗"
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy")

fun day(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(dateFormat)

/** A lazy list as wide as its widest line, scrolled sideways as a whole, for menus and text kept as the server set it. */
@Composable
fun WideColumn(longest: Int, mono: TextStyle, spot: Spot, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val charPx = remember(mono) { measurer.measure("0000000000", mono).size.width / 10f }
    val wide: Dp = with(density) { (charPx * (longest + 3)).toDp() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = maxWidth
        Box(Modifier.fillMaxSize().horizontalScroll(spot.sideways)) {
            LazyColumn(Modifier.width(maxOf(wide, screen)).fillMaxHeight(), state = spot.list, content = content)
        }
    }
}

// ===========================================================================
// The browser
// ===========================================================================

private enum class Screen { BROWSE, MARKS, HISTORY }

@Composable
fun BrowserScreen(b: Browser, prefs: SharedPreferences, themeMode: Int, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val focusManager = LocalFocusManager.current

    var screen by remember { mutableStateOf(Screen.BROWSE) }
    var more by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<Visit?>(null) }
    var zoom by remember { mutableFloatStateOf(prefs.getFloat("zoom", 1f)) }
    var wrap by remember { mutableStateOf(prefs.getBoolean("wrap", true)) }

    val url = b.url ?: ""
    var addr by remember { mutableStateOf(url) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(url) { if (!editing) addr = url }

    val canGoBack = b.canGoBack
    BackHandler(enabled = held != null || screen != Screen.BROWSE || more || canGoBack) {
        when {
            held != null -> held = null
            screen != Screen.BROWSE -> screen = Screen.BROWSE
            more -> more = false
            else -> b.goBack()
        }
    }

    fun setZoom(z: Float) {
        zoom = z.coerceIn(0.7f, 1.8f)
        prefs.edit().putFloat("zoom", zoom).apply()
    }

    fun open(link: String, title: String) {
        held = null
        screen = Screen.BROWSE
        b.follow(link, title)
    }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 16.dp)
    ) {
        when (screen) {
            Screen.MARKS -> {
                MarksScreen(b, onOpen = { open(it.url, it.title) }) { screen = Screen.BROWSE }
                return@Column
            }
            Screen.HISTORY -> {
                HistoryScreen(b, onOpen = { open(it.url, it.title) }) { screen = Screen.BROWSE }
                return@Column
            }
            Screen.BROWSE -> {}
        }

        // The address.
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = addr,
                onValueChange = { addr = it },
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = pal.ink),
                cursorBrush = SolidColor(pal.accent),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = {
                    screen = Screen.BROWSE
                    b.go(addr)
                    focusManager.clearFocus()
                }),
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 10.dp)
                    .onFocusChanged {
                        editing = it.isFocused
                        if (!it.isFocused) addr = b.url ?: addr
                    },
            )
            if (editing) {
                ActionText("clear", pal.muted) { addr = "" }
                ActionText("go", pal.accent) {
                    b.go(addr)
                    focusManager.clearFocus()
                }
            }
        }
        Hairline()
        Text(
            b.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
        )

        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(b.pageId) {
                PageView(b, zoom, wrap) { held = it }
            }
        }

        Hairline()
        val status = when {
            b.loading && b.received > 0 -> "Loading… ${Net.size(b.received.toLong())}"
            b.loading -> "Connecting to ${b.location?.host ?: "the server"}…"
            else -> b.note
        }
        if (status != null) Hint(status)

        // A link held down: where it goes, and what to do with it.
        held?.let { h ->
            Text(
                h.url,
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                color = pal.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                ActionText("open", pal.accent) { open(h.url, h.title) }
                ActionText("copy", pal.ink) {
                    copyText(ctx, h.url)
                    held = null
                }
                ActionText("share", pal.ink) {
                    shareText(ctx, h.url)
                    held = null
                }
                val marked = b.bookmarks.contains(h.url)
                ActionText(if (marked) "unbookmark" else "bookmark", pal.ink) {
                    b.bookmarks.toggle(h.url, h.title)
                    held = null
                }
                ActionText("close", pal.muted) { held = null }
            }
            Hairline()
        }

        if (more) {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (b.loading) ActionText("stop", pal.accent) { b.stop() } else ActionText("reload", pal.ink) { b.reload() }
                if (b.ftpParent != null) ActionText("up", pal.ink) { b.goUp() }
                ActionText("copy", pal.ink) { b.url?.let { copyText(ctx, it) } }
                ActionText("share", pal.ink) { b.url?.let { shareText(ctx, it) } }
                if (b.canSave) ActionText("save", pal.ink) { b.save() }
                ActionText("set home", pal.ink) { b.setHome() }
                ActionText("A−", pal.ink) { setZoom(zoom - 0.1f) }
                ActionText("A+", pal.ink) { setZoom(zoom + 0.1f) }
                ActionText(if (wrap) "wrap" else "no wrap", pal.ink) {
                    wrap = !wrap
                    prefs.edit().putBoolean("wrap", wrap).apply()
                }
                val label = when (themeMode) {
                    1 -> "○"
                    2 -> "●"
                    else -> "◐"
                }
                ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            ActionText("‹", if (b.canGoBack) pal.ink else pal.hair) { b.goBack() }
            ActionText("›", if (b.canGoForward) pal.ink else pal.hair) { b.goForward() }
            ActionText("home", pal.ink) { b.goHome() }
            val marked = b.bookmarks.contains(b.url)
            ActionText(if (marked) "★" else "☆", if (marked) pal.accent else pal.ink) {
                b.bookmarks.toggle(b.url, b.title)
            }
            ActionText("marks", pal.ink) { screen = Screen.MARKS }
            ActionText("history", pal.ink) { screen = Screen.HISTORY }
            ActionText(if (more) "less" else "more", pal.muted) { more = !more }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PageView(b: Browser, zoom: Float, wrap: Boolean, onHold: (Visit) -> Unit) {
    val pal = LocalPal.current
    val haptic = LocalHapticFeedback.current
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = (12.5f * zoom).sp, lineHeight = (17f * zoom).sp, color = pal.ink)
    val body = MaterialTheme.typography.bodyLarge.copy(fontSize = (16f * zoom).sp, lineHeight = (23f * zoom).sp, color = pal.ink)

    fun hold(v: Visit) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        onHold(v)
    }

    // The browser keeps the scrolling with the page, so going back finds the same place.
    val spot = b.spot

    when (val p = b.page) {
        null -> Hint("Loading…")

        is Page.Menu -> {
            val longest = remember(p) { p.items.maxOfOrNull { it.display.length } ?: 0 }
            SelectionContainer { WideColumn(longest, mono, spot) {
                items(p.items, key = { it.id }) { item ->
                    val link = item.kind != Kind.INFO && item.kind != Kind.ERROR
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(
                                if (link) Modifier.combinedClickable(
                                    onClick = { b.open(item) },
                                    onLongClick = { hold(Visit(item.display.trim(), item.location)) },
                                ) else Modifier
                            )
                            .padding(vertical = if (link) 4.dp else 0.dp)
                    ) {
                        val line: @Composable () -> Unit = {
                            Text(item.kind.glyph, style = mono, color = pal.accent, modifier = Modifier.width((22f * zoom).dp))
                            Text(
                                item.display.ifEmpty { " " },
                                style = mono,
                                color = if (item.kind == Kind.ERROR) pal.accent else pal.ink,
                                softWrap = false,
                                maxLines = 1,
                            )
                        }
                        // Links keep tap and long-press for themselves; the rest of the page selects.
                        if (link) DisableSelection { line() } else line()
                    }
                }
            } }
        }

        is Page.Text -> {
            val lines = remember(p) { p.text.split("\n") }
            SelectionContainer {
                if (wrap) {
                    LazyColumn(Modifier.fillMaxSize(), state = spot.list) {
                        items(lines.size) { i -> Text(lines[i].ifEmpty { " " }, style = mono) }
                    }
                } else {
                    val longest = remember(p) { lines.maxOfOrNull { it.length } ?: 0 }
                    WideColumn(longest, mono, spot) {
                        items(lines.size) { i -> Text(lines[i].ifEmpty { " " }, style = mono, softWrap = false) }
                    }
                }
            }
        }

        is Page.Gemtext -> SelectionContainer { LazyColumn(Modifier.fillMaxSize(), state = spot.list, contentPadding = PaddingValues(bottom = 16.dp)) {
            items(p.lines.size) { i ->
                when (val line = p.lines[i]) {
                    is GemLine.Text ->
                        if (line.text.isBlank()) Spacer(Modifier.height((10f * zoom).dp))
                        else Text(line.text, style = body)
                    is GemLine.Link -> Row(
                        Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {
                                    if (line.url == null) b.note = "That link couldn't be read."
                                    else b.follow(line.url, line.label, line.prompt)
                                },
                                onLongClick = { line.url?.let { hold(Visit(line.label, it)) } },
                            )
                            .padding(vertical = 6.dp)
                    ) {
                        DisableSelection {
                            Text(linkGlyph(line.url, line.prompt), style = body, color = pal.accent, modifier = Modifier.width((24f * zoom).dp))
                            Text(line.label, style = body)
                        }
                    }
                    is GemLine.Heading -> Text(
                        line.text,
                        style = when (line.level) {
                            1 -> MaterialTheme.typography.headlineSmall
                            2 -> MaterialTheme.typography.titleLarge
                            else -> MaterialTheme.typography.titleMedium
                        }.let { it.copy(fontSize = it.fontSize * zoom) },
                        fontWeight = if (line.level == 3) FontWeight.Normal else FontWeight.SemiBold,
                        fontStyle = if (line.level == 3) FontStyle.Italic else FontStyle.Normal,
                        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
                    )
                    is GemLine.ListItem -> Row(Modifier.padding(vertical = 1.dp)) {
                        Text("•", style = body, color = pal.muted, modifier = Modifier.width((18f * zoom).dp))
                        Text(line.text, style = body)
                    }
                    is GemLine.Quote -> Row(Modifier.height(IntrinsicSize.Min).padding(vertical = 4.dp)) {
                        Box(Modifier.width(2.dp).fillMaxHeight().background(pal.hair))
                        Spacer(Modifier.width(10.dp))
                        Text(line.text, style = body, fontStyle = FontStyle.Italic, color = pal.muted)
                    }
                    is GemLine.Pre -> Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                        Text(line.text, style = mono, softWrap = false)
                    }
                }
            }
        } }

        is Page.Picture -> Column(Modifier.fillMaxSize().verticalScroll(spot.picture)) {
            Image(p.image, contentDescription = b.title, contentScale = ContentScale.Inside, modifier = Modifier.fillMaxWidth())
        }

        is Page.Folder -> {
            val folder = (b.location as? Location.FtpAt)?.link ?: ""
            val l = p.listing
            LazyColumn(Modifier.fillMaxSize(), state = spot.list) {
                if (l.message.isNotBlank()) item {
                    Text(l.message, style = mono.copy(color = pal.muted), modifier = Modifier.padding(bottom = 10.dp))
                }
                if (b.ftpParent != null) item {
                    Row(Modifier.fillMaxWidth().clickable { b.goUp() }.padding(vertical = 8.dp)) {
                        Text("▴", style = body, color = pal.accent, modifier = Modifier.width((24f * zoom).dp))
                        Text("..", style = body)
                    }
                }
                items(l.entries) { e ->
                    val glyph = when {
                        e.kind == FTP.EntryKind.DIRECTORY -> "▸"
                        e.kind == FTP.EntryKind.LINK -> "↪"
                        FTP.isViewable(e) -> "¶"
                        else -> "↓"
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { b.open(e) },
                                onLongClick = { hold(Visit(e.name, FTP.url(e, folder))) },
                            )
                            .padding(vertical = 6.dp)
                    ) {
                        Text(glyph, style = body, color = pal.accent, modifier = Modifier.width((24f * zoom).dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.name, style = body)
                            val facts = listOfNotNull(
                                e.size?.takeIf { e.kind == FTP.EntryKind.FILE }?.let { Net.size(it) },
                                e.modified?.let { day(it) },
                                e.target?.let { "→ $it" },
                            )
                            if (facts.isNotEmpty()) {
                                Text(facts.joinToString("  ·  "), style = Num.copy(fontSize = (12f * zoom).sp), color = pal.muted)
                            }
                        }
                    }
                }
                if (l.entries.isEmpty()) item { Hint("The folder is empty.") }
                if (l.unread.isNotEmpty()) item {
                    Column(Modifier.padding(top = 12.dp)) {
                        Hint("Lines the listing had that couldn't be read:")
                        Text(l.unread.joinToString("\n"), style = mono.copy(color = pal.muted))
                    }
                }
            }
        }

        is Page.Input -> {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Text(p.prompt, style = body)
                Spacer(Modifier.height(14.dp))
                BasicTextField(
                    value = b.inputWords,
                    onValueChange = { b.inputWords = it },
                    singleLine = true,
                    textStyle = body,
                    cursorBrush = SolidColor(pal.accent),
                    visualTransformation = if (p.sensitive) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = !p.sensitive),
                    keyboardActions = KeyboardActions(onSend = { b.submit() }),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).focusRequester(focus),
                )
                Hairline()
                Row { ActionText("send", pal.accent) { b.submit() } }
                if (p.sensitive) Hint("What you type is hidden, as the page asked.")
            }
        }

        is Page.File -> Column(Modifier.padding(top = 16.dp)) {
            Text("This is a ${p.type} file, ${Net.size(p.size)}.", style = body)
            Row { ActionText("save", pal.accent) { b.save() } }
        }

        is Page.Failure -> Column(Modifier.padding(top = 16.dp)) {
            Text(p.message, style = body)
            Row { ActionText("try again", pal.accent) { b.reload() } }
        }

        is Page.Changed -> Column(Modifier.padding(top = 16.dp)) {
            Text(p.change.message ?: "", style = body)
            Spacer(Modifier.height(8.dp))
            Hint(
                "Gemini servers mostly sign their own certificates, so mbGopher remembers the first one each server shows. " +
                    "This one is different, and Android doesn't vouch for it. Usually that's a renewed certificate, " +
                    "but it could be someone in the way."
            )
            Row { ActionText("trust the new certificate", pal.accent) { b.trust(p.change) } }
        }
    }
}

// ===========================================================================
// Bookmarks and history
// ===========================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarksScreen(b: Browser, onOpen: (Visit) -> Unit, onDone: () -> Unit) {
    val pal = LocalPal.current
    var menuFor by remember { mutableIntStateOf(-1) }
    var renaming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Bookmarks", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text("  ${b.bookmarks.all.size}", style = Num.copy(fontSize = 15.sp), color = pal.muted)
        Spacer(Modifier.weight(1f))
        ActionText("done", pal.accent, onDone)
    }
    Hairline()
    if (b.bookmarks.all.isEmpty()) {
        Spacer(Modifier.height(16.dp))
        Hint("No bookmarks. Tap ☆ on a page to keep it here.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(b.bookmarks.all) { i, v ->
            Column {
                if (menuFor == i && renaming) {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                    BasicTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = pal.ink),
                        cursorBrush = SolidColor(pal.accent),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).focusRequester(focus),
                    )
                    Row {
                        ActionText("save", pal.accent) {
                            b.bookmarks.rename(i, name)
                            renaming = false
                            menuFor = -1
                        }
                        ActionText("cancel", pal.muted) { renaming = false }
                    }
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(if (menuFor == i) pal.hair.copy(alpha = 0.35f) else Color.Transparent)
                            .combinedClickable(
                                onClick = { menuFor = -1; onOpen(v) },
                                onLongClick = { menuFor = if (menuFor == i) -1 else i },
                            )
                            .padding(vertical = 9.dp)
                    ) {
                        Text(v.title, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            v.url,
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                            color = pal.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (menuFor == i) {
                        Row(Modifier.padding(bottom = 6.dp)) {
                            ActionText("rename", pal.ink) {
                                name = v.title
                                renaming = true
                            }
                            if (i > 0) ActionText("up", pal.ink) { b.bookmarks.move(i, -1); menuFor = i - 1 }
                            if (i < b.bookmarks.all.size - 1) ActionText("down", pal.ink) { b.bookmarks.move(i, 1); menuFor = i + 1 }
                            Spacer(Modifier.weight(1f))
                            ActionText("delete", pal.accent) {
                                b.bookmarks.remove(i)
                                menuFor = -1
                            }
                        }
                    }
                }
                Hairline()
            }
        }
        item { Hint("Long press a bookmark to rename, move or delete it.") }
    }
}

@Composable
fun HistoryScreen(b: Browser, onOpen: (Visit) -> Unit, onDone: () -> Unit) {
    val pal = LocalPal.current
    var confirm by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("History", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        if (b.history.recent.isNotEmpty()) {
            ActionText(if (confirm) "clear?" else "clear", if (confirm) pal.accent else pal.muted) {
                if (confirm) {
                    b.history.clear()
                    confirm = false
                } else {
                    confirm = true
                }
            }
        }
        ActionText("done", pal.accent, onDone)
    }
    Hairline()
    if (b.history.recent.isEmpty()) {
        Spacer(Modifier.height(16.dp))
        Hint("Pages you visit are listed here, the last hundred.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(b.history.recent) { v ->
            Column {
                Column(Modifier.fillMaxWidth().clickable { onOpen(v) }.padding(vertical = 9.dp)) {
                    Text(v.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        v.url,
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        color = pal.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Hairline()
            }
        }
    }
}
