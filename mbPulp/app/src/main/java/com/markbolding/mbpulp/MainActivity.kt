package com.markbolding.mbpulp

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("mbpulp", Context.MODE_PRIVATE)

data class Pal(val paper: Color, val ink: Color, val muted: Color, val hair: Color, val accent: Color)

val LightPal = Pal(
    paper = Color(0xFFFFFFF8), ink = Color(0xFF111111), muted = Color(0xFF77756C),
    hair = Color(0xFFD9D6CA), accent = Color(0xFFC21F1F),
)

val DarkPal = Pal(
    paper = Color(0xFF151515), ink = Color(0xFFE8E6DF), muted = Color(0xFF8E8C85),
    hair = Color(0xFF3A3936), accent = Color(0xFFFF6B5E),
)

/** Only for reading: the web version's sepia page. */
val SepiaPal = Pal(
    paper = Color(0xFFF4ECD8), ink = Color(0xFF3B2F22), muted = Color(0xFF7A6A55),
    hair = Color(0xFFD9CBAA), accent = Color(0xFFC21F1F),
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
    /** A book handed over by another app, waiting to be copied in. */
    private val incoming = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Library.load(this)
        if (savedInstanceState == null) take(intent)
        val prefs = prefs(this)

        setContent {
            var themeMode by remember { mutableIntStateOf(prefs.getInt("theme", 0)) }
            var page by remember { mutableIntStateOf(prefs.getInt("page", 0)) }
            var openId by rememberSaveable { mutableStateOf<String?>(null) }

            val appDark = when (themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            // The page can have its own colours while a book is open.
            val pal = when (if (openId == null) 0 else page) {
                1 -> LightPal
                2 -> SepiaPal
                3 -> DarkPal
                else -> if (appDark) DarkPal else LightPal
            }
            val dark = pal === DarkPal
            LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            val typo = remember { serifTypography() }
            val scheme = if (dark) {
                darkColorScheme(background = pal.paper, surface = pal.paper, onBackground = pal.ink, onSurface = pal.ink)
            } else {
                lightColorScheme(background = pal.paper, surface = pal.paper, onBackground = pal.ink, onSurface = pal.ink)
            }
            CompositionLocalProvider(LocalPal provides pal) {
                MaterialTheme(colorScheme = scheme, typography = typo) {
                    Surface(Modifier.fillMaxSize(), color = pal.paper, contentColor = pal.ink) {
                        var message by remember { mutableStateOf<String?>(null) }
                        // Kept out here so the shelf keeps its place while you read.
                        val list = rememberLazyListState()
                        val uri = incoming.value
                        LaunchedEffect(uri) {
                            if (uri == null) return@LaunchedEffect
                            message = "Opening…"
                            message = try {
                                val book = withContext(Dispatchers.IO) { Library.copyIn(this@MainActivity, uri) }
                                Library.add(this@MainActivity, book)
                                // A list stays put when something is added above, which would hide the new book.
                                list.requestScrollToItem(0)
                                openId = book.id
                                null
                            } catch (e: EpubException) {
                                openId = null
                                e.message
                            } catch (e: java.io.IOException) {
                                openId = null
                                "That book couldn't be copied in. Is the phone's storage full?"
                            }
                            incoming.value = null
                        }
                        val id = openId
                        if (id != null && Library.books.value.any { it.id == id }) key(id) {
                            Reader(id, page, onPage = { p ->
                                page = p
                                prefs.edit().putInt("page", p).apply()
                            }) { problem ->
                                message = problem
                                openId = null
                            }
                        } else {
                            ShelfScreen(
                                list, themeMode, message,
                                onTheme = { m ->
                                    themeMode = m
                                    prefs.edit().putInt("theme", m).apply()
                                },
                                onPick = { incoming.value = it },
                                onOpen = {
                                    message = null
                                    openId = it
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        // Only files another app offers, never a path into this app's own files.
        if (uri != null && uri.scheme == "content") incoming.value = uri
    }
}

/** The system file picker, starting in Downloads, where a browser puts books. */
private class PickInDownloads : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"),
        )
}

fun browse(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(ctx, "No app here opens web links", Toast.LENGTH_SHORT).show()
    }
}

// ===========================================================================
// The shelf
// ===========================================================================

@Composable
fun ShelfScreen(
    list: androidx.compose.foundation.lazy.LazyListState, themeMode: Int, message: String?,
    onTheme: (Int) -> Unit, onPick: (Uri) -> Unit, onOpen: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val books = Library.books.value
    val picker = rememberLauncherForActivityResult(PickInDownloads()) { if (it != null) onPick(it) }
    var removing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(removing) {
        if (removing != null) {
            delay(4000L)
            removing = null
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Pulp shelf", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            ActionText("open an EPUB", pal.accent) {
                // Some file apps don't know what an EPUB is, so allow the vague type too.
                picker.launch(arrayOf("application/epub+zip", "application/octet-stream"))
            }
            val label = when (themeMode) {
                1 -> "○"
                2 -> "●"
                else -> "◐"
            }
            ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
        }
        Hairline()
        if (message != null) {
            Text(
                message,
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = FontStyle.Italic,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            Hairline()
        }
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            if (books.isEmpty()) item(key = "none") {
                Column(Modifier.padding(top = 10.dp)) {
                    Hint("Tap EPUB under a book to download it from Project Gutenberg, then read.")
                    Hint("Or press open an EPUB to pick one already on the phone. Books you open stay here.")
                }
            }
            items(books, key = { it.id }) { b ->
                Column {
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(b.id) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(b.title, style = MaterialTheme.typography.titleMedium)
                            val place = if (b.section == 0 && b.block == 0) "not started"
                            else "${b.percent}%"
                            Text(
                                listOf(b.author, place, b.chapter).filter { it.isNotBlank() }.joinToString("  ·  "),
                                style = Num.copy(fontSize = 13.sp),
                                color = pal.muted,
                            )
                        }
                        val sure = removing == b.id
                        ActionText(if (sure) "remove?" else "remove", if (sure) pal.accent else pal.muted) {
                            if (sure) {
                                Library.remove(ctx, b.id)
                                removing = null
                            } else {
                                removing = b.id
                            }
                        }
                    }
                    Hairline()
                }
            }
            for (g in SHELF) {
                item(key = g.name) {
                    Column(Modifier.padding(top = 26.dp, bottom = 4.dp)) {
                        Text(g.name, style = MaterialTheme.typography.titleLarge)
                        Hint(g.note)
                        Hairline()
                    }
                }
                items(g.books, key = { it.gutenberg }) { p -> PickRow(p, p.among(books), onOpen) }
            }
            item(key = "foot") {
                Column(Modifier.padding(top = 16.dp, bottom = 32.dp)) {
                    Hint("EPUB downloads Project Gutenberg's file. The other links open in your browser. Standard Ebooks pages have their own download buttons: open the download with mbPulp.")
                    Hint("Everything on this list is public domain in the US.")
                }
            }
        }
    }
}

@Composable
private fun PickRow(p: Pick, mine: Book?, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(p.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).alignByBaseline())
            Text("${p.year}", style = Num.copy(fontSize = 13.sp), color = pal.muted, modifier = Modifier.alignByBaseline())
        }
        Text(p.author, style = MaterialTheme.typography.bodyMedium, color = pal.muted)
        Text(p.about, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
        val state = Downloads.states[p.gutenberg]
        if (mine == null && state is Downloads.State.Failed) Hint(state.why, pal.accent)
        // Pulled left so the first word lines up with the text above it.
        Row(Modifier.offset(x = (-6).dp)) {
            if (mine != null) ActionText("read", pal.accent) { onOpen(mine.id) }
            else if (state is Downloads.State.Going) {
                val percent = state.percent
                ActionText(if (percent == null || percent < 0) "fetching, stop" else "$percent%, stop", pal.accent) { Downloads.cancel(p) }
            } else ActionText("EPUB", pal.ink) { Downloads.start(ctx, p) }
            p.standard?.let { url -> ActionText("Standard Ebooks", pal.muted) { browse(ctx, url) } }
            ActionText("Gutenberg", pal.muted) { browse(ctx, p.page) }
        }
        Hairline()
    }
}
