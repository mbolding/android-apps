package com.markbolding.mbradio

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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

// ===========================================================================
// Stations: a fixed list, checked by hand. To change it, edit STATIONS.
// ===========================================================================

const val UA = "mbRadio/0.4 (Android; personal radio player)"

data class Station(
    val id: String,
    val name: String,
    val place: String,
    val group: String,
    val url: String,
    val site: String,
    val note: String = "",
    val hls: Boolean = false,
)

val GROUPS = listOf("Classical", "Eclectic", "Regional", "Niche", "Old time radio")

private const val ROKIT = "https://www.rokradio.com/"
private fun rokit(id: String, name: String, hostPort: String) = Station(
    id, name, "Vintage ROKiT", "Old time radio", "http://$hostPort/stream", ROKIT,
    note = "Shows from the golden age of radio",
)

val STATIONS = listOf(
    // Classical
    Station(
        "swissclassic", "Radio Swiss Classic", "Bern, Switzerland", "Classical",
        "https://stream.srg-ssr.ch/srgssr/rsc_de/aac/96", "https://www.radioswissclassic.ch/",
        note = "Classical music, little talk",
    ),
    Station(
        "wqxr", "WQXR", "New York", "Classical",
        "https://stream.wqxr.org/wqxr", "https://www.wqxr.org/",
        note = "New York's classical station",
    ),
    Station(
        "bbc3", "BBC Radio 3", "London", "Classical",
        "https://as-hls-ww-live.akamaized.net/pool_23461179/live/ww/bbc_radio_three/bbc_radio_three.isml/bbc_radio_three-audio%3d96000.norewind.m3u8",
        "https://www.bbc.co.uk/sounds/play/live:bbc_radio_three",
        note = "Classical, jazz and new music, the worldwide feed", hls = true,
    ),
    // Eclectic
    Station(
        "worldwidefm", "Worldwide FM", "London", "Eclectic",
        "https://worldwide-fm.radiocult.fm/stream", "https://worldwidefm.net/",
        note = "Global music, founded by Gilles Peterson",
    ),
    Station(
        "fip", "FIP", "Paris, France", "Eclectic",
        "https://icecast.radiofrance.fr/fip-hifi.aac", "https://www.radiofrance.fr/fip",
        note = "Radio France's eclectic music station",
    ),
    Station(
        "nts1", "NTS 1", "London, LA, Shanghai", "Eclectic",
        "https://stream-relay-geo.ntslive.net/stream", "https://www.nts.live/",
        note = "Independent radio, live shows",
    ),
    Station(
        "nts2", "NTS 2", "London, LA, Shanghai", "Eclectic",
        "https://stream-relay-geo.ntslive.net/stream2", "https://www.nts.live/",
        note = "NTS's second channel",
    ),
    Station(
        "kiosk", "Kiosk Radio", "Brussels, Belgium", "Eclectic",
        "https://kioskradiobxl.out.airtime.pro/kioskradiobxl_b", "https://kioskradio.com/",
        note = "Broadcast from a kiosk in the Parc Royal",
    ),
    // Regional
    Station(
        "alhara", "Radio Alhara", "Bethlehem, Palestine", "Regional",
        "https://stream.radioalhara.net/ra", "https://www.radioalhara.net/",
        note = "Community radio from Palestine",
    ),
    Station(
        "tsubaki", "Tsubaki FM", "Tokyo, Japan", "Regional",
        "https://edge.mixlr.com/channel/vgmet", "https://tsubakifm.com/",
        note = "Independent music from Tokyo, live only during shows",
    ),
    // Niche
    Station(
        "asp", "Ambient Sleeping Pill", "Online", "Niche",
        "https://radio.stereoscenic.com/asp-h", "https://ambientsleepingpill.com/",
        note = "Beatless ambient music, for sleep and work",
    ),
    Station(
        "tilde", "tilde.radio", "Online", "Niche",
        "https://azuracast.tilderadio.org/listen/tilderadio/320k.mp3", "https://tilderadio.org/",
        note = "Radio from the tildeverse, DJs and a music loop",
    ),
    // Old time radio (Vintage ROKiT). Hostnames match the IPs listed on rokradio.com.
    rokit("rok1940s", "1940s Radio", "streaming06.liveboxstream.uk:8256"),
    rokit("rokcomedy", "Comedy Gold", "streaming06.liveboxstream.uk:8150"),
    rokit("rokmystery", "Mystery Radio", "streaming06.liveboxstream.uk:8168"),
    rokit("rokscifi", "Science Fiction", "streaming05.liveboxstream.uk:8110"),
    rokit("rokjazz", "Jazz Central", "streaming06.liveboxstream.uk:8027"),
)

/**
 * Sent by mbHome's "radio fip" and "soma groove" commands: the station in the "query" extra, and
 * "soma" in the "list" extra for a SomaFM channel. Without a query it only opens that list.
 */
const val ACTION_PLAY = "com.markbolding.action.PLAY"

internal fun squash(s: String) = s.lowercase(Locale.US).filter { it.isLetterOrDigit() }

/** Whether [q] starts a word in [name]. Case, spaces and punctuation don't count: "defcon" finds "DEF CON". */
internal fun startsAWord(name: String, q: String): Boolean {
    val words = name.split(' ', ',', '.', '-')
    return words.indices.any { squash(words.drop(it).joinToString("")).startsWith(q) }
}

/** What another app asked for by name. */
data class Asked(val query: String?, val soma: Boolean)

/** The station someone means by [query]: by name first, then by place or group; favorites win ties, then list order. */
fun findStation(query: String, favorites: Set<String>): Station? {
    val q = squash(query)
    if (q.isEmpty()) return null
    fun rank(s: Station) = when {
        s.id == q || squash(s.name) == q -> 0
        squash(s.name).startsWith(q) || s.id.startsWith(q) -> 1
        startsAWord(s.name, q) -> 2
        q in squash(s.name) -> 3
        startsAWord(s.place, q) || startsAWord(s.group, q) -> 4
        else -> 9
    }
    return STATIONS.filter { rank(it) < 9 }.minWithOrNull(compareBy({ rank(it) }, { it.id !in favorites }))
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

// NTS sends no titles in its stream, so ask its live API which show is on.
const val NTS_LIVE = "https://www.nts.live/api/v2/live"

/** Channel "1" or "2" to the current show's title. */
fun parseNts(json: String): Map<String, String> {
    val arr = JSONObject(json).optJSONArray("results") ?: return emptyMap()
    val out = mutableMapOf<String, String>()
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        val title = o.optJSONObject("now")?.optString("broadcast_title").orEmpty()
        if (title.isNotBlank()) out[o.optString("channel_name")] = title
    }
    return out
}

fun ntsChannel(id: String?) = when (id) {
    "nts1" -> "1"
    "nts2" -> "2"
    else -> null
}

// ===========================================================================
// Player state seen by the UI, kept in sync with the playback service
// ===========================================================================

class PlayerUi {
    var playing by mutableStateOf(false)
    var buffering by mutableStateOf(false)
    var stationId by mutableStateOf<String?>(null)
    var streamTitle by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)

    fun sync(p: Player) {
        playing = p.isPlaying
        buffering = p.playbackState == Player.STATE_BUFFERING
        stationId = p.currentMediaItem?.mediaId
        // Many streams send ICY metadata ("Artist - Title"), which replaces the station name.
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
// Activity: connects a MediaController to the playback service
// ===========================================================================

class MainActivity : ComponentActivity() {
    private var future: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)

    /** A station asked for by name from another app, such as mbHome's "radio fip" command. */
    private var asked by mutableStateOf<Asked?>(null)

    private fun takeAsked(i: Intent) {
        if (i.action != ACTION_PLAY) return
        val query = i.getStringExtra("query")?.trim()?.take(100)?.ifEmpty { null }
        val soma = i.getStringExtra("list") == "soma"
        if (query != null || soma) asked = Asked(query, soma)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeAsked(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("mbradio", MODE_PRIVATE)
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

    // The controller stays connected for the activity's whole life, not just while visible.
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
fun Hint(text: String, color: Color = LocalPal.current.muted) {
    Text(text, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = color)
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

private const val SOMA_DOWN = "couldn't load SomaFM's channels, trying again"

/** The words above the list. Each shows its own short list; the player above stays the same. */
enum class Page(val word: String) { STARRED("★"), RADIO("radio"), SOMA("soma") }

// ===========================================================================
// Screen
// ===========================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun App(
    controller: MediaController?,
    prefs: SharedPreferences,
    themeMode: Int,
    asked: Asked?,
    onAsked: () -> Unit,
    onTheme: (Int) -> Unit,
) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val ui = remember { PlayerUi() }

    var favorites by remember { mutableStateOf(prefs.getStringSet("favorites", emptySet())!!.toSet()) }
    var status by remember { mutableStateOf<String?>(null) }
    var channels by remember {
        mutableStateOf(prefs.getString("channels", null)?.let { runCatching { parseChannels(it) }.getOrNull() } ?: emptyList())
    }
    var channelsAt by remember { mutableLongStateOf(0L) }          // when they last came in, 0 for the saved copy
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var showSongs by remember { mutableStateOf(false) }
    var allChannels by remember { mutableStateOf(false) }
    var page by remember {
        mutableStateOf(
            if (favorites.isNotEmpty()) Page.STARRED
            else Page.entries.firstOrNull { it.name == prefs.getString("page", null) } ?: Page.RADIO
        )
    }
    // What the ★ list holds: a station you unstar stays until you leave the list, so a slip is easy to undo.
    var starred by remember { mutableStateOf(favorites) }
    var connecting by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var ntsShows by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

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
                    ui.error = when (error.errorCode) {
                        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                            "the station isn't streaming right now, it may be off air"
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                            "couldn't reach the station, check the connection"
                        else -> "stream stopped: ${error.errorCodeName}"
                    }
                }
            }
            c.addListener(listener)
            onDispose { c.removeListener(listener) }
        }
    }

    fun openUrl(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    val shownId = ui.stationId ?: prefs.getString("last", null)
    val station = STATIONS.firstOrNull { it.id == shownId }
    val channel = channels.firstOrNull { it.key == shownId }

    // SomaFM's channels, every two minutes (listener counts and last tracks change),
    // but only while the app is on screen and something from SomaFM is.
    val activity = ctx as ComponentActivity
    val needSoma = page == Page.SOMA ||
        asked?.let { it.soma || findStation(it.query.orEmpty(), favorites) == null } == true || shownId?.startsWith(SOMA) == true ||
        (page == Page.STARRED && starred.any { it.startsWith(SOMA) })
    LaunchedEffect(needSoma) {
        if (!needSoma) return@LaunchedEffect
        activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val age = SystemClock.elapsedRealtime() - channelsAt
                if (channelsAt != 0L && age < 120_000) delay(120_000 - age)
                try {
                    val json = httpGet(CHANNELS_URL)
                    channels = parseChannels(json)
                    channelsAt = SystemClock.elapsedRealtime()
                    if (status == SOMA_DOWN) status = null
                    prefs.edit().putString("channels", json).apply()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (channels.isEmpty()) status = SOMA_DOWN
                    delay(30_000)
                }
            }
        }
    }

    // The shown channel's recent tracks, every 30 seconds.
    val songsFor = channel?.id
    LaunchedEffect(songsFor) {
        songs = emptyList()
        val id = songsFor ?: return@LaunchedEffect
        activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                try {
                    songs = parseSongs(httpGet(songsUrl(id)))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // keep the ones we have
                }
                delay(30_000)
            }
        }
    }

    // NTS show names, every minute while an NTS channel is shown.
    val ntsShown = ntsChannel(shownId) != null
    LaunchedEffect(ntsShown) {
        if (!ntsShown) return@LaunchedEffect
        while (true) {
            ntsShows = try {
                parseNts(httpGet(NTS_LIVE))
            } catch (e: Exception) {
                ntsShows
            }
            delay(60_000)
        }
    }

    val currentController by rememberUpdatedState(controller)

    fun play(st: Station) {
        val c = controller
        if (c == null) {
            status = "player is still starting, try again"
            return
        }
        val meta = MediaMetadata.Builder()
            .setTitle(st.name)
            .setArtist("${st.name} · ${st.place}")
            .setGenre(st.group)
            .build()
        val item = MediaItem.Builder()
            .setMediaId(st.id)
            .setUri(st.url)
            .setMediaMetadata(meta)
            .apply { if (st.hls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .build()
        connecting?.cancel()
        connecting = null
        ui.error = null
        c.setMediaItem(item)
        c.prepare()
        c.play()
        prefs.edit().putString("last", st.id).apply()
        status = null
    }

    fun play(ch: Channel) {
        val c = controller
        if (c == null) {
            status = "player is still starting, try again"
            return
        }
        connecting?.cancel()                               // the last tap wins
        connecting = scope.launch {
            status = null
            val url = try {
                resolveStream(ch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "couldn't reach SomaFM, check the connection"
                connecting = null
                return@launch
            }
            val meta = MediaMetadata.Builder()
                .setTitle(ch.title)
                .setArtist("SomaFM · ${ch.title}")
                .setGenre(ch.genre)
                .apply { if (ch.image.isNotBlank()) setArtworkUri(Uri.parse(ch.image)) }
                .build()
            ui.error = null
            c.setMediaItem(MediaItem.Builder().setMediaId(ch.key).setUri(url).setMediaMetadata(meta).build())
            c.prepare()
            c.play()
            prefs.edit().putString("last", ch.key).apply()
            status = null
            connecting = null
        }
    }

    fun show(p: Page) {
        if (p == Page.STARRED) starred = favorites
        allChannels = false
        page = p
        prefs.edit().putString("page", p.name).apply()
        // Scrolled down, the words are pinned at the top: start the new list from its beginning.
        if (listState.firstVisibleItemIndex >= 2) scope.launch { listState.scrollToItem(2) }
    }

    // A station asked for by name: wait for the player, then play it.
    // Not for long, so music doesn't start by surprise minutes later.
    val playStation by rememberUpdatedState { st: Station -> play(st) }
    val playChannel by rememberUpdatedState { ch: Channel -> play(ch) }
    LaunchedEffect(asked) {
        val a = asked ?: return@LaunchedEffect
        show(if (a.soma) Page.SOMA else Page.RADIO)
        val q = a.query
        if (q == null) {
            onAsked()
            return@LaunchedEffect
        }
        val st = if (a.soma) null else findStation(q, favorites)
        // Not a station here? It may still be a SomaFM channel.
        val ready = withTimeoutOrNull(20_000) {
            snapshotFlow { currentController != null && (st != null || channels.isNotEmpty()) }.first { it }
        } != null
        val somaStars = favorites.filter { it.startsWith(SOMA) }.map { it.removePrefix(SOMA) }.toSet()
        val ch = if (st == null) findChannel(q, channels, somaStars) else null
        if (ch != null && !a.soma) show(Page.SOMA)
        val id = st?.id ?: ch?.key
        when {
            !ready -> status = "couldn't start “$q”, try again"
            id == null -> status = "no ${if (a.soma) "channel" else "station"} like “$q”, pick one below"
            id == ui.stationId && (ui.playing || ui.buffering) -> status = null   // already on
            st != null -> playStation(st)
            ch != null -> playChannel(ch)
        }
        onAsked()
    }

    fun toggle() {
        val c = controller ?: return
        if (ui.playing || ui.buffering || connecting != null) {
            connecting?.cancel()
            connecting = null
            status = null
            c.stop()                                   // live radio: stop, then rejoin live on play
        } else if (station != null) {
            play(station)
        } else if (channel != null) {
            play(channel)
        }
    }

    fun toggleFavorite(id: String) {
        favorites = if (id in favorites) favorites - id else favorites + id
        starred = starred + favorites
        prefs.edit().putStringSet("favorites", favorites).apply()
    }

    val maxListeners = (channels.maxOfOrNull { it.listeners } ?: 1).coerceAtLeast(1)
    // Picked when the list opens, so channels don't trade places under your finger as counts change.
    val busiest = remember(page, channelsAt != 0L, channels.isEmpty()) {
        channels.sortedByDescending { it.listeners }.take(BUSIEST).map { it.id }
    }

    val stationRow: @Composable (Station) -> Unit = { st ->
        StationRow(
            st.name, st.id in favorites, st.id == ui.stationId, st.note, null,
            onStar = { toggleFavorite(st.id) }, onPlay = { play(st) },
        ) {
            Text(
                st.place,
                style = MaterialTheme.typography.bodySmall,
                color = pal.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
    val channelRow: @Composable (Channel, Boolean) -> Unit = { ch, track ->
        val current = ch.key == ui.stationId
        StationRow(
            ch.title, ch.key in favorites, current, ch.description, ch.lastPlaying.takeIf { track },
            onStar = { toggleFavorite(ch.key) }, onPlay = { play(ch) },
        ) {
            Column(Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End) {
                Text("${ch.listeners}", style = Num.copy(fontSize = 13.sp))
                Box(
                    Modifier
                        .padding(top = 3.dp)
                        .width((56f * ch.listeners / maxListeners).coerceAtLeast(1f).dp)
                        .height(3.dp)
                        .background(if (current) pal.accent else pal.muted)
                )
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding(),
        state = listState,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)
    ) {
        // ---- header ----
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("mbRadio", style = MaterialTheme.typography.titleMedium, color = pal.muted)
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
                if (station == null && channel == null) {
                    Text(
                        "Pick a station below.",
                        style = MaterialTheme.typography.titleLarge,
                        fontStyle = FontStyle.Italic,
                        color = pal.muted,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    Text(station?.name ?: channel!!.title, style = Num.copy(fontSize = 32.sp), modifier = Modifier.padding(top = 4.dp))
                    Text(
                        if (station != null) "${station.place} · ${station.group}"
                        else listOf("SomaFM", channel!!.genre, channel.dj).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                        color = pal.muted
                    )
                    // The stream's own title, or the best other word on what's on.
                    val otherwise = if (station != null) ntsChannel(station.id)?.let { ntsShows[it] }
                    else songs.firstOrNull()?.let { "${it.artist} - ${it.title}" } ?: channel!!.lastPlaying
                    val nowOn = (if (ui.stationId == shownId) ui.streamTitle else null) ?: otherwise
                    // Always a line, even an empty one, so the list below doesn't shift when the station changes.
                    Text(
                        if (nowOn.isNullOrBlank()) " " else nowOn,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        val busy = ui.playing || ui.buffering || connecting != null
                        ActionText(if (busy) "■ stop" else "▶ play", pal.accent) { toggle() }
                        Spacer(Modifier.width(16.dp))
                        Hint(
                            when {
                                connecting != null -> "connecting…"
                                ui.buffering -> "buffering…"
                                ui.playing -> "playing live"
                                else -> ""
                            }
                        )
                    }
                    TokenPicker(
                        "sleep", SLEEP_MINUTES.map { if (it == 0) "off" else "$it" },
                        SLEEP_MINUTES.indexOf(SleepTimer.minutes), "min",
                    ) { SleepTimer.set(SLEEP_MINUTES[it]) }
                    if (SleepTimer.minutes > 0) {
                        val left = (SleepTimer.left - 1).coerceAtLeast(0L) / 60_000L + 1
                        Hint("stops in about $left min")
                    }
                    Row(Modifier.fillMaxWidth()) {
                        if (songs.isNotEmpty()) {
                            ActionText(if (showSongs) "recently played ▾" else "recently played ▸", pal.muted) { showSongs = !showSongs }
                        }
                        Spacer(Modifier.weight(1f))
                        ActionText("website ↗", pal.muted) { openUrl(station?.site ?: channel!!.site) }
                    }
                    if (showSongs) RecentSongs(songs)
                }
                val msg = status ?: ui.error
                if (msg != null) {
                    Box(Modifier.padding(top = 4.dp)) { Hint(msg, pal.accent) }
                }
            }
            Hairline()
        }

        // ---- the words, pinned while the list scrolls ----
        stickyHeader(key = "words") {
            Column(Modifier.fillMaxWidth().background(pal.paper)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (p in Page.entries) {
                        val sel = p == page
                        Text(
                            p.word,
                            style = MaterialTheme.typography.titleLarge,
                            color = if (sel) pal.ink else pal.muted,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            textDecoration = if (sel) TextDecoration.Underline else null,
                            modifier = Modifier
                                .clickable { show(p) }
                                .semantics { if (p == Page.STARRED) contentDescription = "favorites" }
                                .padding(end = 18.dp, top = 10.dp, bottom = 10.dp)
                        )
                    }
                }
                Hairline()
            }
        }

        // ---- the list ----
        when (page) {
            Page.STARRED -> {
                val list = STATIONS.filter { it.id in starred }.map { it.name to it.id } +
                    channels.filter { it.key in starred }.map { it.title to it.key }
                items(list.sortedBy { it.first.lowercase(Locale.US) }, key = { "star:${it.second}" }) { (_, id) ->
                    STATIONS.firstOrNull { it.id == id }?.let { stationRow(it) }
                        ?: channels.firstOrNull { it.key == id }?.let { channelRow(it, true) }
                }
                if (list.isEmpty()) item { Foot("Tap ☆ next to a station, in radio or soma, and it's kept here.") }
            }
            Page.RADIO -> {
                for (g in GROUPS) {
                    item(key = "h:$g") {
                        Text(
                            g,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)
                        )
                    }
                    items(STATIONS.filter { it.group == g }, key = { it.id }) { stationRow(it) }
                }
            }
            Page.SOMA -> {
                val list = if (allChannels) channels.sortedBy { it.title.lowercase(Locale.US) }
                else busiest.mapNotNull { id -> channels.firstOrNull { it.id == id } }
                item(key = "soma head") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Hint(
                            when {
                                channels.isEmpty() -> "Loading SomaFM's channels…"
                                allChannels -> "all ${channels.size} channels, A to Z"
                                else -> "busiest now, by listeners"
                            }
                        )
                        Spacer(Modifier.weight(1f))
                        if (allChannels) ActionText("fewer ▴", pal.muted) { allChannels = false }
                        else Spacer(Modifier.height(36.dp))
                    }
                }
                items(list, key = { it.key }) { channelRow(it, false) }
                item(key = "soma foot") {
                    Column(Modifier.padding(top = 6.dp)) {
                        if (!allChannels && channels.size > list.size) {
                            ActionText("all ${channels.size} channels ▸") { allChannels = true }
                        }
                        ActionText("support SomaFM, listener-funded radio ↗", pal.muted) { openUrl(SUPPORT_URL) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun Foot(text: String) {
    Box(Modifier.padding(top = 14.dp)) { Hint(text) }
}

/** One station or channel: ☆, its name and a line about it, and at the right its place or listeners. */
@Composable
private fun StationRow(
    name: String,
    fav: Boolean,
    current: Boolean,
    note: String,
    track: String?,
    onStar: () -> Unit,
    onPlay: () -> Unit,
    side: @Composable () -> Unit,
) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(vertical = 9.dp), verticalAlignment = Alignment.Top) {
            Text(
                if (fav) "★" else "☆",
                color = if (fav) pal.accent else pal.muted,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.clickable(onClick = onStar).padding(end = 10.dp)
            )
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (current) {
                        Box(Modifier.width(7.dp).height(7.dp).background(pal.accent))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
                for ((line, italic) in listOf(note to false, track.orEmpty() to true)) {
                    if (line.isNotBlank()) {
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                            color = pal.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            side()
        }
        Hairline()
    }
}

/** The last eight tracks on a SomaFM channel, with how long ago each played. */
@Composable
private fun RecentSongs(songs: List<Song>) {
    val pal = LocalPal.current
    for (s in songs.take(8)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(ago(s.date), modifier = Modifier.width(52.dp), style = Num.copy(fontSize = 13.sp), color = pal.muted)
            Column(Modifier.weight(1f)) {
                Text("${s.artist} - ${s.title}", style = MaterialTheme.typography.bodyMedium)
                if (s.album.isNotBlank()) {
                    Text(s.album, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = pal.muted)
                }
            }
        }
    }
}
