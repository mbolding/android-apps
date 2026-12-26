package com.markbolding.pixelsoma

import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.withTimeoutOrNull

// ===========================================================================
// SomaFM data
// ===========================================================================

const val UA = "mbSoma/0.1 (Android; personal SomaFM player)"
const val CHANNELS_URL = "https://api.somafm.com/channels.json"
const val SUPPORT_URL = "https://somafm.com/support/"
fun songsUrl(id: String) = "https://somafm.com/songs/$id.json"

data class Playlist(val url: String, val format: String, val quality: String)

data class Channel(
    val id: String,
    val title: String,
    val description: String,
    val dj: String,
    val genre: String,
    val image: String,
    val listeners: Int,
    val lastPlaying: String,
    val playlists: List<Playlist>,
)

data class Song(val title: String, val artist: String, val album: String, val date: Long)

fun parseChannels(json: String): List<Channel> {
    val arr = JSONObject(json).getJSONArray("channels")
    return List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        val pls = o.optJSONArray("playlists")
        Channel(
            id = o.optString("id"),
            title = o.optString("title"),
            description = o.optString("description"),
            dj = o.optString("dj"),
            genre = o.optString("genre").replace("|", ", "),
            image = o.optString("xlimage").ifBlank { o.optString("largeimage").ifBlank { o.optString("image") } },
            listeners = o.optString("listeners").toIntOrNull() ?: 0,   // SomaFM sends this as text
            lastPlaying = o.optString("lastPlaying"),
            playlists = if (pls == null) emptyList() else List(pls.length()) { j ->
                val p = pls.getJSONObject(j)
                Playlist(p.optString("url"), p.optString("format"), p.optString("quality"))
            },
        )
    }.filter { it.id.isNotBlank() }
}

fun parseSongs(json: String): List<Song> {
    val arr = JSONObject(json).optJSONArray("songs") ?: return emptyList()
    return List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        Song(o.optString("title"), o.optString("artist"), o.optString("album"), o.optString("date").toLongOrNull() ?: 0L)
    }
}

suspend fun httpGet(url: String): String = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 10_000
    c.readTimeout = 15_000
    c.setRequestProperty("User-Agent", UA)
    try {
        val code = c.responseCode
        if (code !in 200..299) throw IOException("HTTP $code")
        c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

/** Best stream: AAC at SomaFM's highest quality, then MP3 highest, then whatever is listed. */
fun pickPlaylist(ch: Channel): Playlist? =
    ch.playlists.firstOrNull { it.format == "aac" && it.quality == "highest" }
        ?: ch.playlists.firstOrNull { it.format == "mp3" && it.quality == "highest" }
        ?: ch.playlists.firstOrNull()

/** Sent by mbHome's "soma groove" command, with the station in the "query" extra. */
const val ACTION_PLAY = "com.markbolding.action.PLAY"

private fun squash(s: String) = s.lowercase(Locale.US).filter { it.isLetterOrDigit() }

/** Whether [q] starts a word in [name]. Case, spaces and punctuation don't count: "defcon" finds "DEF CON". */
private fun startsAWord(name: String, q: String): Boolean {
    val words = name.split(' ', ',', '.', '-')
    return words.indices.any { squash(words.drop(it).joinToString("")).startsWith(q) }
}

/** The channel someone means by [query]: by name first, then by genre; favorites, then the busiest, win ties. */
fun findChannel(query: String, channels: List<Channel>, favorites: Set<String>): Channel? {
    val q = squash(query)
    if (q.isEmpty()) return null
    fun rank(c: Channel) = when {
        c.id == q || squash(c.title) == q -> 0
        squash(c.title).startsWith(q) || c.id.startsWith(q) -> 1
        startsAWord(c.title, q) -> 2
        q in squash(c.title) -> 3
        startsAWord(c.genre, q) -> 4
        else -> 9
    }
    return channels.filter { rank(it) < 9 }
        .minWithOrNull(compareBy({ rank(it) }, { it.id !in favorites }, { -it.listeners }))
}

/** Channels list .pls playlists; the player needs the stream URL inside. */
suspend fun resolveStream(ch: Channel): String {
    val pl = pickPlaylist(ch) ?: throw IOException("no stream listed")
    if (!pl.url.endsWith(".pls")) return pl.url
    val text = httpGet(pl.url)
    return Regex("""(?m)^File\d+=(\S+)""").find(text)?.groupValues?.get(1)
        ?: throw IOException("empty playlist")
}

fun ago(unixSeconds: Long): String {
    if (unixSeconds <= 0) return ""
    val m = (System.currentTimeMillis() / 1000 - unixSeconds) / 60
    return when {
        m < 1 -> "now"
        m < 60 -> "$m min"
        else -> "${m / 60} h"
    }
}

// ===========================================================================
// Player state seen by the UI, kept in sync with the playback service
// ===========================================================================

class PlayerUi {
    var playing by mutableStateOf(false)
    var buffering by mutableStateOf(false)
    var channelId by mutableStateOf<String?>(null)
    var streamTitle by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)

    fun sync(p: Player) {
        playing = p.isPlaying
        buffering = p.playbackState == Player.STATE_BUFFERING
        channelId = p.currentMediaItem?.mediaId
        // The stream's ICY metadata replaces the station name with "Artist - Title".
        val t = p.mediaMetadata.title?.toString()
        val station = p.currentMediaItem?.mediaMetadata?.title?.toString()
        streamTitle = if (!t.isNullOrBlank() && t != station) t else null
        if (p.isPlaying) error = null
    }
}

// ===========================================================================
// Look: same paper-and-ink style as the other apps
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

// ===========================================================================
// Activity: connects a MediaController to the playback service while visible
// ===========================================================================

class MainActivity : ComponentActivity() {
    private var future: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)

    /** A station asked for by name from another app, such as mbHome's "soma groove" command. */
    private var asked by mutableStateOf<String?>(null)

    private fun takeAsked(i: Intent) {
        if (i.action == ACTION_PLAY) asked = i.getStringExtra("query")?.trim()?.take(100)?.ifEmpty { null }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeAsked(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("pixelsoma", MODE_PRIVATE)
        connect()
        // Not when Android rebuilds the screen or reopens it from recents: that one already played.
        if (savedInstanceState == null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            takeAsked(intent)
        }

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
                        App(controller, prefs, themeMode, asked, onAsked = { asked = null }) { m ->
                            themeMode = m
                            prefs.edit().putInt("theme", m).apply()
                        }
                    }
                }
            }
        }
    }

    // The controller stays connected for the activity's whole life, not just while
    // visible, so the sleep timer can still stop playback with the screen off.
    private fun connect() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val f = MediaController.Builder(this, token).buildAsync()
        future = f
        f.addListener({
            controller = try {
                f.get()
            } catch (e: Exception) {
                null
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onDestroy() {
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
        super.onDestroy()
    }
}

// ===========================================================================
// Small pieces
// ===========================================================================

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

val SLEEP_MINUTES = listOf(0, 15, 30, 60, 90)

// ===========================================================================
// Screen
// ===========================================================================

@Composable
fun App(
    controller: MediaController?,
    prefs: SharedPreferences,
    themeMode: Int,
    asked: String?,
    onAsked: () -> Unit,
    onTheme: (Int) -> Unit,
) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui = remember { PlayerUi() }

    var channels by remember {
        mutableStateOf(prefs.getString("channels", null)?.let { runCatching { parseChannels(it) }.getOrNull() } ?: emptyList())
    }
    var favorites by remember { mutableStateOf(prefs.getStringSet("favorites", emptySet())!!.toSet()) }
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var sleepEnd by remember { mutableStateOf<Long?>(null) }
    var sleepIdx by remember { mutableIntStateOf(0) }
    var nowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }

    // Follow the player.
    DisposableEffect(controller) {
        val c = controller
        if (c == null) {
            onDispose { }
        } else {
            ui.sync(c)
            val listener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = ui.sync(player)
                override fun onPlayerError(error: PlaybackException) {
                    ui.error = "stream stopped: ${error.errorCodeName}"
                }
            }
            c.addListener(listener)
            onDispose { c.removeListener(listener) }
        }
    }

    // Channel list now and every two minutes (listener counts and last tracks change).
    LaunchedEffect(Unit) {
        while (true) {
            try {
                val json = httpGet(CHANNELS_URL)
                channels = parseChannels(json)
                prefs.edit().putString("channels", json).apply()
            } catch (e: Exception) {
                if (channels.isEmpty()) status = "couldn't load the channel list (${e.message})"
            }
            delay(120_000)
        }
    }

    val lastId = prefs.getString("last", null)
    val shownId = ui.channelId ?: lastId
    val shown = channels.firstOrNull { it.id == shownId }

    // Recent tracks for the shown channel, every 30 seconds.
    LaunchedEffect(shownId) {
        songs = emptyList()
        val id = shownId ?: return@LaunchedEffect
        while (true) {
            songs = try {
                parseSongs(httpGet(songsUrl(id)))
            } catch (e: Exception) {
                songs
            }
            delay(30_000)
        }
    }

    // Sleep timer. Runs while the activity exists, including with the screen off.
    val currentController by rememberUpdatedState(controller)
    LaunchedEffect(sleepEnd) {
        val end = sleepEnd ?: return@LaunchedEffect
        while (true) {
            nowMs = SystemClock.elapsedRealtime()
            val left = end - nowMs
            if (left <= 0) {
                currentController?.stop()
                sleepIdx = 0
                sleepEnd = null
                break
            }
            delay(minOf(left, 15_000L))
        }
    }

    fun play(ch: Channel) {
        val c = controller
        if (c == null) {
            status = "player is still starting, try again"
            return
        }
        scope.launch {
            status = "connecting to ${ch.title}…"
            val url = try {
                resolveStream(ch)
            } catch (e: Exception) {
                status = "couldn't reach SomaFM (${e.message})"
                return@launch
            }
            val meta = MediaMetadata.Builder()
                .setTitle(ch.title)
                .setArtist("SomaFM · ${ch.title}")
                .setGenre(ch.genre)
                .apply { if (ch.image.isNotBlank()) setArtworkUri(Uri.parse(ch.image)) }
                .build()
            c.setMediaItem(MediaItem.Builder().setMediaId(ch.id).setUri(url).setMediaMetadata(meta).build())
            c.prepare()
            c.play()
            prefs.edit().putString("last", ch.id).apply()
            status = null
        }
    }

    // A channel asked for by name: wait for the player and the channel list, then play it.
    // Not for long, so music doesn't start by surprise minutes later.
    val playNow by rememberUpdatedState { ch: Channel -> play(ch) }
    LaunchedEffect(asked) {
        val q = asked ?: return@LaunchedEffect
        val ready = withTimeoutOrNull(20_000) {
            snapshotFlow { currentController != null && channels.isNotEmpty() }.first { it }
        } != null
        val ch = findChannel(q, channels, favorites)
        when {
            !ready -> status = "couldn't start “$q”, try again"
            ch == null -> status = "no channel like “$q”, pick one below"
            ch.id == ui.channelId && (ui.playing || ui.buffering) -> status = null   // already on
            else -> playNow(ch)
        }
        onAsked()
    }

    fun toggle() {
        val c = controller ?: return
        val ch = shown ?: return
        if (ui.playing || ui.buffering) {
            c.stop()                                   // live radio: stop, then rejoin live on play
        } else if (c.currentMediaItem?.mediaId == ch.id) {
            c.prepare()
            c.play()
        } else {
            play(ch)
        }
    }

    val maxListeners = (channels.maxOfOrNull { it.listeners } ?: 1).coerceAtLeast(1)
    val sorted = channels.sortedWith(compareBy({ it.id !in favorites }, { it.title.lowercase(Locale.US) }))

    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)
    ) {
        // ---- header ----
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("mbSoma", style = MaterialTheme.typography.titleMedium, color = pal.muted)
                Spacer(Modifier.weight(1f))
                val label = when (themeMode) {
                    1 -> "○ light"
                    2 -> "● dark"
                    else -> "◐ auto"
                }
                ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
            }
        }

        // ---- now playing ----
        item {
            Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                if (shown == null) {
                    Text(
                        if (channels.isEmpty()) "Loading SomaFM's channels…" else "Pick a channel below.",
                        style = MaterialTheme.typography.titleLarge,
                        fontStyle = FontStyle.Italic,
                        color = pal.muted,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    Text(shown.title, style = Num.copy(fontSize = 32.sp), modifier = Modifier.padding(top = 4.dp))
                    Text(
                        listOf(shown.genre, shown.dj).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                        color = pal.muted
                    )
                    val song = ui.streamTitle ?: songs.firstOrNull()?.let { "${it.artist} - ${it.title}" } ?: shown.lastPlaying
                    if (song.isNotBlank()) {
                        Text(song, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        val busy = ui.playing || ui.buffering
                        ActionText(if (busy) "■ stop" else "▶ play", pal.accent) { toggle() }
                        Spacer(Modifier.width(16.dp))
                        val state = when {
                            ui.buffering -> "buffering…"
                            ui.playing -> "playing live"
                            else -> ""
                        }
                        Text(state, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = pal.muted)
                    }
                    TokenPicker("sleep", SLEEP_MINUTES.map { if (it == 0) "off" else "$it" }, sleepIdx, "min") { i ->
                        sleepIdx = i
                        sleepEnd = if (SLEEP_MINUTES[i] == 0) null else SystemClock.elapsedRealtime() + SLEEP_MINUTES[i] * 60_000L
                    }
                    sleepEnd?.let { end ->
                        val left = ((end - nowMs) / 60_000L).coerceAtLeast(0L) + 1
                        Text(
                            "stops in about $left min",
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = pal.muted
                        )
                    }
                }
                val msg = status ?: ui.error
                if (msg != null) {
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = pal.accent,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                if (songs.isNotEmpty()) {
                    Text(
                        "Recently played",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)
                    )
                    for (s in songs.take(8)) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(
                                ago(s.date),
                                modifier = Modifier.width(52.dp),
                                style = Num.copy(fontSize = 13.sp),
                                color = pal.muted
                            )
                            Column(Modifier.weight(1f)) {
                                Text("${s.artist} — ${s.title}", style = MaterialTheme.typography.bodyMedium)
                                if (s.album.isNotBlank()) {
                                    Text(
                                        s.album,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontStyle = FontStyle.Italic,
                                        color = pal.muted
                                    )
                                }
                            }
                        }
                    }
                }
                ActionText("support SomaFM, listener-funded radio ↗", pal.muted) {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_URL))) }
                }
            }
            Hairline()
        }

        // ---- channels ----
        item {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp)) {
                Text(
                    "${channels.size} channels",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "★ favorites first · listeners now",
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = pal.muted
                )
            }
        }
        items(sorted, key = { it.id }) { ch ->
            val fav = ch.id in favorites
            val current = ch.id == ui.channelId
            Row(
                Modifier.fillMaxWidth().clickable { play(ch) }.padding(vertical = 9.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    if (fav) "★" else "☆",
                    color = if (fav) pal.accent else pal.muted,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .clickable {
                            favorites = if (fav) favorites - ch.id else favorites + ch.id
                            prefs.edit().putStringSet("favorites", favorites).apply()
                        }
                        .padding(end = 10.dp)
                )
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (current) {
                            Box(Modifier.width(7.dp).height(7.dp).background(pal.accent))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            ch.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                    Text(
                        ch.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (ch.lastPlaying.isNotBlank()) {
                        Text(
                            ch.lastPlaying,
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = pal.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Column(Modifier.width(64.dp).padding(start = 8.dp), horizontalAlignment = Alignment.End) {
                    Text("${ch.listeners}", style = Num.copy(fontSize = 13.sp), textAlign = TextAlign.End)
                    Box(
                        Modifier
                            .padding(top = 3.dp)
                            .width((56f * ch.listeners / maxListeners).coerceAtLeast(1f).dp)
                            .height(3.dp)
                            .background(if (current) pal.accent else pal.muted)
                    )
                }
            }
            Hairline()
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
