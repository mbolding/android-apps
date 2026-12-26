package com.markbolding.pixelgopher

// Browser: the browsing itself, the page showing, back and forward, input for searches, and
// saving. Bookmarks and History are kept in the app's prefs as JSON.

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import kotlin.coroutines.cancellation.CancellationException

/** A place visited or saved, by name. */
data class Visit(val title: String, val url: String)

/** A page in any of the protocols. */
sealed class Location {
    data class GopherAt(val address: Address) : Location()
    data class GeminiAt(val link: String) : Location()
    data class SpartanAt(val link: String) : Location()
    data class FingerAt(val link: String) : Location()
    data class FtpAt(val link: String) : Location()
    /** One of the start pages built in, such as about:gemini. */
    data class StartAt(val key: String) : Location()

    val url: String
        get() = when (this) {
            is GopherAt -> address.url
            is GeminiAt -> link
            is SpartanAt -> link
            is FingerAt -> link
            is FtpAt -> link
            is StartAt -> "about:$key"
        }

    val host: String
        get() = when (this) {
            is GopherAt -> address.host
            is StartAt -> ""
            else -> Uris.parse(url)?.let { Uris.host(it) } ?: ""
        }

    /** What to call the page until it says otherwise: its server, or for finger, who's asked about. */
    val name: String
        get() = when (this) {
            is FingerAt -> Finger.user(link).let { if (it.isEmpty()) host else "$it@$host" }
            is StartAt -> StartPages.title(key)
            else -> host
        }

    companion object {
        /** The schemes whose pages open here rather than in another app. */
        val schemes = setOf("gopher", "gemini", "spartan", "finger", "ftp", "about")

        /** Reads a gemini://, spartan://, finger:// or ftp:// URL, a start page, or a gopher address with or without its scheme. */
        fun parse(input: String): Location? {
            val text = input.trim()
            if (text.lowercase().startsWith("about:")) {
                val name = text.drop(6).lowercase()
                return if (StartPages.has(name)) StartAt(name) else null
            }
            val sep = text.indexOf("://")
            val scheme = if (sep > 0) text.substring(0, sep).lowercase() else null
            if (scheme != null && scheme in setOf("gemini", "spartan", "finger", "ftp")) {
                val u = Uris.parse(text) ?: return null
                val host = Uris.host(u) ?: return null
                if (host.isEmpty()) return null
                var url = u.toString()
                // A bare server is asked for its root, as servers expect. Finger has no root: a
                // bare server lists who's on.
                if (scheme != "finger" && u.rawPath.isNullOrEmpty()) {
                    url = "${u.scheme}://${u.rawAuthority}/" + (u.rawQuery?.let { "?$it" } ?: "")
                }
                return when (scheme) {
                    "gemini" -> GeminiAt(url)
                    "spartan" -> SpartanAt(url)
                    "ftp" -> FtpAt(url)
                    else -> FingerAt(url)
                }
            }
            if (scheme != null && scheme != "gopher") return null
            return Address.parse(text)?.let { GopherAt(it) }
        }
    }
}

sealed class Page {
    class Menu(val items: List<Item>) : Page()
    class Gemtext(val lines: List<GemLine>) : Page()
    class Text(val text: String) : Page()
    class Picture(val image: ImageBitmap) : Page()
    /** An FTP folder. */
    class Folder(val listing: FTP.Listing) : Page()
    /** A search or other question, waiting for words to send. */
    class Input(val prompt: String, val sensitive: Boolean) : Page()
    /** Something to save rather than show. */
    class File(val type: String, val size: Long) : Page()
    class Failure(val message: String) : Page()
    class Changed(val change: CertificateChanged) : Page()
}

/** How far a page is scrolled: down its list, sideways for wide text, and down a picture. */
class Spot {
    val list = LazyListState()
    val sideways = ScrollState(0)
    val picture = ScrollState(0)
}

/**
 * A page behind or ahead of this one, kept with where it was scrolled to, so going back shows it
 * just as it was. [page] is null if it never arrived or was let go to save memory: it's fetched again.
 */
private class Place(val title: String, val url: String, var page: Page?, var raw: ByteArray, val spot: Spot) {
    /** Roughly the memory the page takes, in bytes. */
    val size: Long
        get() {
            val p = page ?: return 0L
            val shown = if (p is Page.Picture) p.image.width * p.image.height * 4L else raw.size * 4L
            return raw.size + shown
        }

    fun letGo() {
        page = null
        raw = ByteArray(0)
    }
}

/** Saved places, starting with SDF's gopherspace and Floodgap's, a few Gemini capsules, Spartan, finger and the start pages. */
class Bookmarks(private val prefs: SharedPreferences) {
    val all = mutableStateListOf<Visit>()

    init {
        val saved = prefs.getString("bookmarks", null)
        all.addAll(if (saved != null) decode(saved) else STARTING)
    }

    fun contains(url: String?): Boolean = all.any { it.url == url }

    fun toggle(url: String?, title: String) {
        if (url == null) return
        if (contains(url)) all.removeAll { it.url == url } else all.add(Visit(title, url))
        save()
    }

    fun rename(index: Int, title: String) {
        if (index in all.indices && title.isNotBlank()) {
            all[index] = all[index].copy(title = title.trim())
            save()
        }
    }

    fun move(index: Int, by: Int) {
        val to = index + by
        if (index in all.indices && to in all.indices) {
            val v = all.removeAt(index)
            all.add(to, v)
            save()
        }
    }

    fun remove(index: Int) {
        if (index in all.indices) {
            all.removeAt(index)
            save()
        }
    }

    private fun save() = prefs.edit().putString("bookmarks", encode(all)).apply()

    companion object {
        val STARTING = listOf(
            Visit("SDF Public Access UNIX System", "gopher://sdf.org/"),
            Visit("SDF Gopherspace, by member", "gopher://sdf.org/1/maps/"),
            Visit("SDF Phlogosphere", "gopher://gopher.club/1/phlogs/"),
            Visit("Floodgap Systems", "gopher://gopher.floodgap.com/"),
            Visit("Veronica-2 Search", "gopher://gopher.floodgap.com/7/v2/vs"),
            Visit("SDF Gemini", "gemini://sdf.org/"),
            Visit("Project Gemini", "gemini://geminiprotocol.net/"),
            Visit("Kennedy, a Gemini search", "gemini://kennedy.gemi.dev/search"),
            Visit("TLGS, a Gemini and Spartan search", "gemini://tlgs.one/"),
            Visit("Cosmos, new gemlog posts", "gemini://cosmos.skyjake.fi/"),
            Visit("Bubble, a Gemini BBS", "gemini://bbs.geminispace.org/"),
            Visit("Station, a small Gemini social site", "gemini://station.martinrue.com/"),
            Visit("Spartan, and the servers that speak it", "spartan://mozz.us/"),
            Visit("The Spartan Protocol", "spartan://spartan.mozz.us/"),
            Visit("SDF, by finger", "finger://sdf.org"),
            Visit("Geminispace, a start page", "about:gemini"),
            Visit("Anonymous FTP, a start page", "about:ftp"),
        )

        fun encode(list: List<Visit>): String = JSONArray().apply {
            list.forEach { put(JSONObject().put("title", it.title).put("url", it.url)) }
        }.toString()

        fun decode(s: String): List<Visit> = try {
            val a = JSONArray(s)
            (0 until a.length()).map { a.getJSONObject(it).let { o -> Visit(o.getString("title"), o.getString("url")) } }
        } catch (e: Exception) {
            emptyList()
        }
    }
}

/** The pages shown lately, newest first. */
class History(private val prefs: SharedPreferences) {
    val recent = mutableStateListOf<Visit>()

    init {
        recent.addAll(prefs.getString("history", null)?.let { Bookmarks.decode(it) } ?: emptyList())
    }

    fun add(v: Visit) {
        recent.removeAll { it.url == v.url }
        recent.add(0, v)
        while (recent.size > 100) recent.removeAt(recent.size - 1)
        prefs.edit().putString("history", Bookmarks.encode(recent)).apply()
    }

    fun clear() {
        recent.clear()
        prefs.edit().remove("history").apply()
    }
}

class Browser(private val ctx: Context, private val prefs: SharedPreferences, private val scope: CoroutineScope) {
    companion object {
        const val DEFAULT_HOME = "gopher://sdf.org/"
        /** How much memory pages behind and ahead may take, in bytes. */
        private const val KEPT = 48_000_000L
    }

    val bookmarks = Bookmarks(prefs)
    val history = History(prefs)

    var location by mutableStateOf<Location?>(null)
        private set
    var title by mutableStateOf("")
        private set
    var page by mutableStateOf<Page?>(null)
        private set
    /** Changes with every new page, to start it scrolled to its own [spot]. */
    var pageId by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(false)
        private set
    var received by mutableIntStateOf(0)
        private set
    /** A passing note in the status line, such as a file saved. */
    var note by mutableStateOf<String?>(null)
    var inputWords by mutableStateOf("")

    /** Where the page showing is scrolled to. */
    var spot = Spot()
        private set
    /** Where the page on its way will be scrolled to. */
    private var nextSpot = Spot()
    /** The address [page] came from. While another page loads, [location] is already the new one. */
    private var pageUrl: String? = null

    private val back = mutableStateListOf<Place>()
    private val forward = mutableStateListOf<Place>()
    private var raw = ByteArray(0)
    private var job: Job? = null
    /** Spartan addresses reached by a "=:" link, which ask for words before they're fetched. */
    private val prompts = mutableSetOf<String>()

    /** Asks the person where to save a file: a name and a MIME type. Set by the activity. */
    var askWhereToSave: (String, String) -> Unit = { _, _ -> }
    private var pendingSave: ((Sockets, OutputStream) -> Long)? = null
    private var pendingName = ""

    val canGoBack: Boolean get() = back.isNotEmpty()
    val canGoForward: Boolean get() = forward.isNotEmpty()
    val url: String? get() = location?.url
    val home: String get() = prefs.getString("home", null) ?: DEFAULT_HOME

    // Going places

    /** Goes to what's typed in the address field. */
    fun go(text: String) {
        val t = text.trim()
        if (t.isNotEmpty()) follow(t, "")
    }

    /**
     * Goes to a gopher, Gemini, Spartan, finger or FTP address or a start page here, and hands
     * anything else (the web, mail, telnet) to the app on the phone that opens it.
     */
    fun follow(text: String, title: String, prompt: Boolean = false) {
        val loc = Location.parse(text)
        if (loc != null) {
            if (prompt && loc is Location.SpartanAt) prompts += loc.link
            visit(loc, title.ifEmpty { loc.name })
            return
        }
        val scheme = text.substringBefore(':', "").lowercase()
        if (scheme.isNotEmpty() && scheme !in Location.schemes) {
            openElsewhere(text)
        } else {
            note = "That isn't an address mbGopher can open."
        }
    }

    private fun openElsewhere(url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            val scheme = url.substringBefore(':').lowercase()
            note = if (scheme == "telnet" || scheme == "tn3270") {
                "There's no telnet app on the phone to open this with."
            } else {
                "No app on the phone opens $scheme links."
            }
        }
    }

    /** Follows a link in a gopher menu. */
    fun open(item: Item) {
        val t = item.display.trim()
        when (item.kind) {
            Kind.INFO, Kind.ERROR -> {}
            Kind.MENU, Kind.TEXT, Kind.IMAGE, Kind.SEARCH -> visit(Location.GopherAt(item.address), t)
            Kind.WEB -> item.webUrl?.let { follow(it, t) } ?: visit(Location.GopherAt(item.address), t)
            Kind.DOWNLOAD, Kind.UNSUPPORTED -> download(item.address, t)
            Kind.TELNET -> openElsewhere(item.location)
        }
    }

    /** Follows an entry in an FTP folder: folders and links open here, and so do text and pictures; anything else is saved. */
    fun open(entry: FTP.Entry) {
        val folder = (location as? Location.FtpAt)?.link ?: return
        val link = FTP.url(entry, folder)
        if (entry.kind != FTP.EntryKind.FILE || FTP.isViewable(entry)) {
            visit(Location.FtpAt(link), entry.name)
        } else {
            saveFtp(link, entry.name)
        }
    }

    /** The FTP folder above this one. */
    val ftpParent: String? get() = (location as? Location.FtpAt)?.let { FTP.parent(it.link) }

    fun goUp() {
        ftpParent?.let { visit(Location.FtpAt(it), "") }
    }

    private fun visit(loc: Location, title: String) {
        if (loc is Location.GopherAt && Kind.of(loc.address.type) == Kind.DOWNLOAD) {
            download(loc.address, title)
            return
        }
        here()?.let {
            back.add(it)
            forward.clear()
            trim()
        }
        load(loc, title)
    }

    /** The place being left. A page that failed isn't kept, so coming back to it tries again. */
    private fun here(): Place? {
        val url = location?.url ?: return null
        val arrived = pageUrl == url
        val keep = page?.takeIf { arrived && it !is Page.Failure && it !is Page.Changed }
        return Place(title, url, keep, if (keep != null) raw else ByteArray(0), if (arrived) spot else nextSpot)
    }

    /** Lets go of the pages furthest away once the kept ones take too much memory. */
    private fun trim() {
        var total = 0L
        for (i in 0 until maxOf(back.size, forward.size)) {
            for (place in listOfNotNull(back.getOrNull(back.lastIndex - i), forward.getOrNull(forward.lastIndex - i))) {
                total += place.size
                if (total > KEPT) place.letGo()
            }
        }
    }

    /** Shows a place again as it was left, or fetches it if its page wasn't kept. */
    private fun show(place: Place, loc: Location) {
        val kept = place.page
        if (kept == null) {
            load(loc, place.title, place.spot)
            return
        }
        stop()
        note = null
        inputWords = ""
        arrive(loc, place.title)
        // Still on screen if the page left behind never arrived.
        if (kept === page) pageUrl = loc.url
        else {
            nextSpot = place.spot
            show(kept, place.raw)
        }
    }

    fun goBack() {
        val previous = back.removeLastOrNull() ?: return
        val loc = Location.parse(previous.url) ?: return
        here()?.let { forward.add(it) }
        trim()
        show(previous, loc)
    }

    fun goForward() {
        val next = forward.removeLastOrNull() ?: return
        val loc = Location.parse(next.url) ?: return
        here()?.let { back.add(it) }
        trim()
        show(next, loc)
    }

    fun reload() {
        val failed = page is Page.Failure || page is Page.Changed
        location?.let { load(it, title, if (failed) spot else Spot()) }
    }

    fun stop() {
        job?.cancel()
        job = null
        loading = false
    }

    fun goHome() = go(home)

    fun setHome() {
        url?.let {
            prefs.edit().putString("home", it).apply()
            note = "This page is now the home page."
        }
    }

    private fun load(loc: Location, title: String, at: Spot = Spot()) {
        job?.cancel()
        nextSpot = at
        arrive(loc, title)
        loading = true
        received = 0
        note = null
        job = scope.launch {
            try {
                when (loc) {
                    is Location.GopherAt -> loadGopher(loc.address)
                    is Location.GeminiAt -> loadGemini(loc.link)
                    is Location.SpartanAt -> loadSpartan(loc.link)
                    is Location.FingerAt -> loadFinger(loc.link)
                    is Location.FtpAt -> loadFtp(loc.link)
                    is Location.StartAt -> {
                        val text = StartPages.text(loc.key)
                        show(Page.Gemtext(Gemini.gemtext(text, "about:${loc.key}")), text.toByteArray())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CertificateChanged) {
                ensureActive()
                show(Page.Changed(e))
            } catch (e: Exception) {
                ensureActive()
                show(Page.Failure(Net.describe(e)))
            }
            loading = false
        }
    }

    private fun arrive(loc: Location, title: String) {
        location = loc
        this.title = title.ifEmpty { loc.name }
        prefs.edit().putString("last", loc.url).apply()
    }

    private fun show(p: Page, bytes: ByteArray = ByteArray(0)) {
        page = p
        raw = bytes
        spot = nextSpot
        pageUrl = location?.url
        pageId++
        val loc = location ?: return
        if (p !is Page.Failure && p !is Page.Changed && p !is Page.Input) history.add(Visit(title, loc.url))
    }

    private val progress: (Int) -> Unit = { received = it }

    private suspend fun loadGopher(address: Address) {
        // A search with no words yet asks for them before going to the server.
        if (address.type == '7' && address.query == null) {
            inputWords = ""
            show(Page.Input("Search $title", false))
            return
        }
        val data = Net.withSockets { Gopher.fetch(it, address, progress) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        when (Kind.of(address.type)) {
            Kind.MENU, Kind.SEARCH -> show(Page.Menu(Gopher.menu(data)), data)
            Kind.IMAGE -> picture(data)?.let { show(Page.Picture(it), data) }
                ?: show(Page.Failure("The server sent something that isn't a picture."))
            else -> show(Page.Text(Gopher.document(data)), data)
        }
    }

    private suspend fun loadGemini(start: String) {
        var link = start
        repeat(5) {
            val r = Net.withSockets { Gemini.fetch(it, link, progress) }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            when (r.status / 10) {
                1 -> {
                    inputWords = ""
                    show(Page.Input(r.meta.ifEmpty { "The page asks for some words." }, r.status == 11))
                }
                2 -> showDocument(r, link)
                3 -> {
                    val next = Uris.resolve(r.meta, link)
                    if (next == null) {
                        show(Page.Failure("The server sent a redirect that doesn't say where to."))
                        return
                    }
                    if (next.lowercase().startsWith("gemini://")) {
                        link = next
                        arrive(Location.GeminiAt(next), title)
                        return@repeat
                    }
                    show(Page.Failure("The server sent this on to $next."))
                }
                4, 5 -> show(Page.Failure("${r.meta.ifEmpty { Gemini.describe(r.status) }} (${r.status})"))
                6 -> show(Page.Failure("The page asks for a client certificate, which mbGopher doesn't have."))
                else -> show(Page.Failure("The server sent a status Gemini doesn't have (${r.status})."))
            }
            return
        }
        show(Page.Failure("The server redirected too many times."))
    }

    /** Spartan's answers are like Gemini's: a type, then the page, gemtext unless it says otherwise. */
    private suspend fun loadSpartan(start: String) {
        if (start in prompts && !start.contains('?')) {
            inputWords = ""
            show(Page.Input(title, false))
            return
        }
        var link = start
        repeat(5) {
            val r = Net.withSockets { Spartan.fetch(it, link, progress) }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            when (r.status) {
                2 -> showDocument(r, link)
                3 -> {
                    // Redirects stay on the same server; the spec gives them only a path.
                    val next = Uris.resolve(r.meta, link)
                    val a = Uris.parse(link)
                    val b = next?.let { Uris.parse(it) }
                    if (b == null || a == null || b.scheme?.lowercase() != "spartan" ||
                        Uris.host(a) != Uris.host(b) || a.port != b.port
                    ) {
                        show(Page.Failure("The server sent a redirect that doesn't stay on the server."))
                        return
                    }
                    link = next
                    arrive(Location.SpartanAt(next), title)
                    return@repeat
                }
                else -> {
                    val reason = r.meta.ifEmpty {
                        if (r.status == 4) "The server couldn't find or wouldn't send that." else "The server failed."
                    }
                    show(Page.Failure("$reason (${r.status})"))
                }
            }
            return
        }
        show(Page.Failure("The server redirected too many times."))
    }

    private suspend fun loadFinger(link: String) {
        val data = Net.withSockets { Finger.fetch(it, link, progress) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val text = Net.text(data).replace("\r\n", "\n")
        show(Page.Text(text.ifEmpty { "The server had nothing to say about $title." }), data)
    }

    private suspend fun loadFtp(link: String) {
        val result = Net.withSockets { FTP.fetch(it, link, progress) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        when (result) {
            is FTP.Result.Folder -> {
                // A folder's address ends in a slash, as links in it are made from it.
                if (Uris.parse(link)?.rawPath?.endsWith("/") != true) {
                    arrive(Location.FtpAt(FTP.folder(link, result.listing.path)), title)
                }
                show(Page.Folder(result.listing), result.raw)
            }
            is FTP.Result.File -> {
                val data = result.data
                val text = FTP.looksLikeText(data)
                val image = if (text) null else picture(data)
                when {
                    image != null -> show(Page.Picture(image), data)
                    text -> show(Page.Text(Net.text(data).replace("\r\n", "\n")), data)
                    else -> show(Page.File(fileType(link), data.size.toLong()), data)
                }
            }
            is FTP.Result.Large -> show(Page.File(fileType(link), result.size))
        }
    }

    /** What to call a file in "This is a … file": its extension, or just "binary". */
    private fun fileType(link: String): String =
        FTP.extension(link.substringAfterLast('/')).uppercase().ifEmpty { "binary" }

    private fun showDocument(r: Reply, link: String) {
        val mime = r.meta.substringBefore(';').trim().lowercase().ifEmpty { "text/gemini" }
        when {
            mime == "text/gemini" -> {
                val lines = Gemini.gemtext(Net.text(r.body), link)
                Gemini.title(lines)?.let { title = it }
                show(Page.Gemtext(lines), r.body)
            }
            // Servers that don't know a type call it octet-stream, as Spartan's echo does; if
            // it's plain text, it's shown.
            mime.startsWith("text/") || (mime == "application/octet-stream" && isPlainText(r.body)) ->
                show(Page.Text(Net.text(r.body)), r.body)
            mime.startsWith("image/") && picture(r.body) != null -> show(Page.Picture(picture(r.body)!!), r.body)
            else -> show(Page.File(mime, r.body.size.toLong()), r.body)
        }
    }

    /** Decodes a picture, scaled down if it's bigger than the screen could use. */
    private fun picture(data: ByteArray): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(data, 0, data.size, opts)?.asImageBitmap()
    }

    /** Short UTF-8 with no control characters but tabs and line breaks. */
    private fun isPlainText(data: ByteArray): Boolean {
        if (data.size >= 1 shl 20) return false
        return data.none { val c = it.toInt() and 0xff; c < 32 && c != 9 && c != 10 && c != 13 }
    }

    // Input

    /** Sends the words typed on an input page: after a tab to a gopher server, or as the URL's query to Gemini or Spartan. */
    fun submit() {
        val words = inputWords.trim()
        val loc = location ?: return
        if (words.isEmpty()) return
        when (loc) {
            is Location.GopherAt -> visit(Location.GopherAt(loc.address.copy(query = words)), "$title: $words")
            is Location.GeminiAt -> visit(Location.GeminiAt(Uris.withQuery(loc.link, words)), title)
            is Location.SpartanAt -> visit(Location.SpartanAt(Uris.withQuery(loc.link, words)), title)
            else -> return
        }
        inputWords = ""
    }

    /** Trusts a Gemini server's new certificate, then tries the page again. */
    fun trust(change: CertificateChanged) {
        KnownServers.remember(change.server, change.fingerprint)
        reload()
    }

    // Saving

    private fun fileName(path: String, fallback: String): String {
        val last = Url.unescape(path.trimEnd('/').substringAfterLast('/'))
        return last.ifEmpty { fallback }.replace(':', '-').replace('/', '-').trim().ifEmpty { "page" }
    }

    /** Asks where to save a gopher file, then fetches it there. */
    private fun download(address: Address, name: String) {
        ask(fileName(address.selector, name.ifEmpty { address.host })) { s, out ->
            val data = Gopher.fetch(s, address) { n -> note = "Saving… ${Net.size(n.toLong())}" }
            out.write(data)
            data.size.toLong()
        }
    }

    /** Asks where to save an FTP file, then fetches it straight there, however large. */
    private fun saveFtp(link: String, name: String) {
        val path = Uris.parse(link)?.path ?: ""
        ask(fileName(path, name)) { s, out ->
            FTP.download(s, link, out) { n, size ->
                note = "Saving… ${Net.size(n)}" + (size?.let { " of ${Net.size(it)}" } ?: "")
            }
        }
    }

    private fun ask(name: String, writer: (Sockets, OutputStream) -> Long) {
        pendingSave = writer
        pendingName = name
        askWhereToSave(name, "application/octet-stream")
    }

    /** An FTP file too big to show, which is fetched when saved. */
    private val isLargeFtpFile: Boolean get() = location is Location.FtpAt && page is Page.File && raw.isEmpty()

    val canSave: Boolean get() = raw.isNotEmpty() || isLargeFtpFile

    /** Saves the page as the server sent it. */
    fun save() {
        val loc = location ?: return
        if (!canSave) return
        if (isLargeFtpFile) {
            saveFtp((loc as Location.FtpAt).link, title)
            return
        }
        val path = Uris.parse(loc.url)?.path ?: ""
        val name = when (loc) {
            is Location.GopherAt -> fileName(loc.address.selector, title).let {
                if (Kind.of(loc.address.type) == Kind.MENU && !it.endsWith(".txt")) "$it.txt" else it
            }
            is Location.GeminiAt, is Location.SpartanAt -> fileName(path, title).let {
                if (page is Page.Gemtext && !it.endsWith(".gmi")) "$it.gmi" else it
            }
            is Location.FingerAt -> loc.name + ".txt"
            is Location.FtpAt -> if (page is Page.Folder) fileName(path, loc.host) + ".txt" else fileName(path, title)
            is Location.StartAt -> loc.key + ".gmi"
        }
        val bytes = raw
        ask(name) { _, out ->
            out.write(bytes)
            bytes.size.toLong()
        }
    }

    /** The person chose where to save (or didn't): writes the file there. */
    fun saveTo(uri: Uri?) {
        val writer = pendingSave ?: return
        pendingSave = null
        if (uri == null) return
        val name = pendingName
        note = "Saving $name…"
        scope.launch {
            try {
                val count = Net.withSockets { s ->
                    ctx.contentResolver.openOutputStream(uri)?.use { writer(s, it) }
                        ?: throw NetFailure("The phone wouldn't open that file to write.")
                }
                note = "Saved $name, ${Net.size(count)}."
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
                note = if (e is CancellationException) null else "Couldn't save $name: ${Net.describe(e)}"
                if (e is CancellationException) throw e
            }
        }
    }
}
