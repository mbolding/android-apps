package com.markbolding.mbcam

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

const val PORT = 8080

/** The newest live frame, for whoever is watching. A slow watcher skips frames, it never queues them. */
class Frames {
    private val lock = Object()
    private var seq = 0L
    private var jpeg: ByteArray? = null

    fun put(j: ByteArray) = synchronized(lock) { jpeg = j; seq++; lock.notifyAll() }

    /** Waits for a frame newer than [after]. Null if none came in [ms]. */
    fun next(after: Long, ms: Long): Pair<Long, ByteArray>? = synchronized(lock) {
        val end = System.nanoTime() + ms * 1_000_000
        while (seq <= after) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) return null
            lock.wait(left)
        }
        jpeg?.let { seq to it }
    }

    val latest: Long get() = synchronized(lock) { seq }
}

// ===========================================================================
// Who may connect
// ===========================================================================

/** Addresses a browser can use to reach this phone: (where, address). Mobile data is left out. */
fun reachableAt(): List<Pair<String, String>> = runCatching {
    Collections.list(NetworkInterface.getNetworkInterfaces())
        .filter { it.isUp && !it.isLoopback && localName(it.name) }
        .flatMap { ni ->
            Collections.list(ni.inetAddresses).filterIsInstance<Inet4Address>().map { a ->
                val where = when {
                    isTailscale(a) -> "Tailscale"
                    ni.name.startsWith("tun") -> "VPN"
                    ni.name.startsWith("wlan") -> "Wi-Fi"
                    else -> "network"
                }
                where to (a.hostAddress ?: "")
            }
        }
        .sortedBy { listOf("Wi-Fi", "network", "Tailscale", "VPN").indexOf(it.first) }
}.getOrDefault(emptyList())

/** Interfaces mbCam answers on. Anything else, mobile data above all, is refused. */
private fun localName(n: String) =
    listOf("wlan", "swlan", "ap", "eth", "usb", "rndis", "ncm", "tun", "lo").any { n.startsWith(it) }

private fun isTailscale(a: InetAddress): Boolean {
    val b = a.address
    return if (b.size == 4) b[0] == 100.toByte() && (b[1].toInt() and 0xC0) == 64
    else b[0] == 0xFD.toByte() && b[1] == 0x7A.toByte()
}

/** Is the other end on the home network, a VPN or this phone, as opposed to the open internet? */
fun isNearby(remote: InetAddress, local: InetAddress): Boolean {
    if (remote.isLoopbackAddress || remote.isSiteLocalAddress || remote.isLinkLocalAddress || isTailscale(remote)) return true
    if (remote !is Inet6Address) return false
    val r = remote.address
    if ((r[0].toInt() and 0xFE) == 0xFC) return true // private IPv6
    return local is Inet6Address && (0 until 8).all { r[it] == local.address[it] } // same home network
}

// ===========================================================================
// The web server
// ===========================================================================

private class Request(
    val method: String, val path: String, val query: Map<String, String>,
    val headers: Map<String, String>, val form: Map<String, String>, val from: InetAddress,
)

/**
 * A very small web server: one request per connection, a page, a live picture and a few actions.
 * Everything but the sign-in form needs the cookie that the password earns.
 */
class Server(private val cam: CamService) {
    private val ctx: Context = cam
    private val listener = ServerSocket()
    private val pool = Executors.newCachedThreadPool()
    private val slots = Semaphore(32)
    private val open: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    /** Live views and when each began its current write, so one that vanished can be cut off. */
    private val writing = ConcurrentHashMap<Socket, Long>()
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private val random = SecureRandom()
    private val sessions = Collections.synchronizedList(mutableListOf<String>())

    /** Throws if the port is taken. */
    fun start() {
        listener.reuseAddress = true
        listener.bind(InetSocketAddress(PORT))
        thread(name = "accept") {
            while (!listener.isClosed) {
                val s = try { listener.accept() } catch (e: IOException) {
                    if (listener.isClosed) break
                    Thread.sleep(200); continue
                }
                if (!allowed(s) || !slots.tryAcquire()) { runCatching { s.close() }; continue }
                open.add(s)
                pool.execute {
                    try { serve(s) } catch (_: IOException) {
                    } catch (e: Exception) { Log.w(TAG, "request failed", e)
                    } finally {
                        writing.remove(s)
                        open.remove(s)
                        runCatching { s.close() }
                        slots.release()
                    }
                }
            }
        }
        watchdog.scheduleWithFixedDelay({
            val now = System.nanoTime()
            writing.forEach { (s, since) -> if (now - since > 10_000_000_000L) runCatching { s.close() } }
        }, 5, 5, TimeUnit.SECONDS)
    }

    fun stop() {
        runCatching { listener.close() }
        open.forEach { runCatching { it.close() } }
        watchdog.shutdownNow()
        pool.shutdown()
    }

    /** Signs every browser out, for a new password. */
    fun forgetEveryone() { sessions.clear() }

    private fun allowed(s: Socket): Boolean = runCatching {
        val local = s.localAddress
        val ni = NetworkInterface.getByInetAddress(local)
        isNearby(s.inetAddress, local) && (local.isLoopbackAddress || (ni != null && localName(ni.name)))
    }.getOrDefault(false)

    // ---- One request -----------------------------------------------------

    private fun serve(s: Socket) {
        s.soTimeout = 10_000
        s.sendBufferSize = 256 * 1024
        val out = s.getOutputStream()
        val r = read(BufferedInputStream(s.getInputStream()), s.inetAddress) ?: return text(out, 400, "Bad request")

        if (r.method == "POST") {
            // Only mbCam's own page may press its buttons
            val origin = r.headers["origin"]
            if (origin != null && origin.substringAfter("://") != r.headers["host"]) return text(out, 403, "Not from here")
        } else if (r.method != "GET") return text(out, 405, "Not that")

        if (r.path == "/login" && r.method == "POST") return login(r, out)
        if (r.path == "/login") return head(out, 303, "text/plain", 0, "Location: /") // reloading after a wrong try
        val token = r.headers["cookie"]?.split(";")?.map { it.trim() }
            ?.firstOrNull { it.startsWith("mbcam=") }?.removePrefix("mbcam=")
        if (token == null || token !in sessions) {
            return if (r.method == "GET" && r.path == "/") page(out, "login.html", "") else text(out, 401, "Sign in first")
        }

        when (r.method + " " + r.path) {
            "GET /" -> page(out, "page.html", null)
            "GET /live" -> live(s, out, token)
            "GET /state" -> json(out, cam.stateJson())
            "GET /shots" -> json(out, JSONObject().put("shots", JSONArray(recentShots(ctx, 24).map {
                JSONObject().put("id", it.id).put("name", it.name).put("video", it.video).put("at", it.addedAt)
            })))
            "GET /file" -> file(r, out)
            "GET /thumb" -> thumb(r, out)
            "POST /lens" -> answer(out, cam.pickLens(r.form["lens"] ?: ""))
            "POST /still" -> cam.takeStill().let { (name, problem) ->
                json(out, JSONObject().put("name", name ?: JSONObject.NULL).put("problem", problem ?: JSONObject.NULL))
            }
            "POST /lapse" -> answer(out, cam.startLapse(r.form["every"]?.toIntOrNull() ?: 0))
            "POST /lapse/stop" -> { cam.stopLapse(); answer(out, null) }
            "POST /logout" -> { sessions.remove(token); redirect(out, "mbcam=; Path=/; Max-Age=0") }
            else -> text(out, 404, "Nothing here")
        }
    }

    private fun read(i: InputStream, from: InetAddress): Request? {
        fun line(): String? {
            val b = ByteArrayOutputStream()
            while (true) {
                val c = i.read()
                if (c < 0) return null
                if (c == '\n'.code) return b.toString("ISO-8859-1").trimEnd('\r')
                if (b.size() > 8_000) return null
                b.write(c)
            }
        }
        val first = line()?.split(" ") ?: return null
        if (first.size != 3 || !first[2].startsWith("HTTP/1")) return null
        val headers = HashMap<String, String>()
        while (true) {
            val l = line() ?: return null
            if (l.isEmpty()) break
            if (headers.size > 80) return null
            headers[l.substringBefore(':').trim().lowercase()] = l.substringAfter(':', "").trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length !in 0..4_000) return null
        val body = ByteArray(length)
        var got = 0
        while (got < length) {
            val n = i.read(body, got, length - got)
            if (n < 0) return null
            got += n
        }
        val target = first[1]
        return Request(first[0], target.substringBefore('?'), pairs(target.substringAfter('?', "")), headers,
            pairs(String(body, Charsets.ISO_8859_1)), from)
    }

    private fun pairs(s: String): Map<String, String> = s.split('&').filter { '=' in it }.associate {
        fun d(x: String) = runCatching { URLDecoder.decode(x, "UTF-8") }.getOrDefault("")
        d(it.substringBefore('=')) to d(it.substringAfter('='))
    }

    // ---- Signing in ------------------------------------------------------

    private class Tries(var wrong: Int = 0, var until: Long = 0)
    private val tries = object : LinkedHashMap<InetAddress, Tries>() {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<InetAddress, Tries>) = size > 500
    }

    private fun login(r: Request, out: OutputStream) {
        val now = System.nanoTime() / 1_000_000
        val t = synchronized(tries) { tries.getOrPut(r.from) { Tries() } }
        // One at a time, so guesses sent together still count one by one
        synchronized(t) {
            if (now < t.until) return page(out, "login.html", "Too many wrong tries. Wait half a minute.", 429)
            fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            if (!MessageDigest.isEqual(hash(r.form["password"] ?: ""), hash(password(ctx)))) {
                t.wrong++
                if (t.wrong >= 5) { t.wrong = 0; t.until = now + 30_000 }
                return page(out, "login.html", "That isn't the password.", 401)
            }
            t.wrong = 0
        }
        val token = ByteArray(24).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        synchronized(sessions) {
            sessions.add(token)
            while (sessions.size > 20) sessions.removeAt(0)
        }
        redirect(out, "mbcam=$token; Path=/; Max-Age=2592000; HttpOnly; SameSite=Strict")
    }

    // ---- Answers ---------------------------------------------------------

    private fun head(out: OutputStream, code: Int, type: String, length: Long?, vararg more: String) {
        val b = StringBuilder("HTTP/1.1 $code ${if (code < 400) "OK" else "Error"}\r\n")
        b.append("Content-Type: $type\r\n")
        if (length != null) b.append("Content-Length: $length\r\n")
        b.append("Connection: close\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: same-origin\r\n")
        if (more.none { it.startsWith("Cache-Control") }) b.append("Cache-Control: no-store\r\n")
        more.forEach { b.append(it).append("\r\n") }
        out.write(b.append("\r\n").toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun send(out: OutputStream, code: Int, type: String, body: ByteArray, vararg more: String) {
        head(out, code, type, body.size.toLong(), *more)
        out.write(body)
        out.flush()
    }

    private fun text(out: OutputStream, code: Int, s: String) = send(out, code, "text/plain; charset=utf-8", s.toByteArray())
    private fun json(out: OutputStream, o: JSONObject) = send(out, 200, "application/json", o.toString().toByteArray())
    private fun answer(out: OutputStream, problem: String?) =
        json(out, JSONObject().put("problem", problem ?: JSONObject.NULL))
    private fun redirect(out: OutputStream, cookie: String) = head(out, 303, "text/plain", 0, "Location: /", "Set-Cookie: $cookie")

    private fun page(out: OutputStream, name: String, message: String?, code: Int = 200) {
        var html = ctx.assets.open(name).use { it.readBytes() }.decodeToString()
        if (message != null) html = html.replace("{{message}}", message)
        send(out, code, "text/html; charset=utf-8", html.toByteArray(),
            "Content-Security-Policy: default-src 'self' 'unsafe-inline'; frame-ancestors 'none'")
    }

    /** Motion JPEG: one long answer whose picture keeps being replaced. Every browser shows it in an <img>. */
    private fun live(s: Socket, out: OutputStream, token: String) {
        cam.watching(+1)
        try {
            writing[s] = System.nanoTime()
            head(out, 200, "multipart/x-mixed-replace; boundary=frame", null)
            out.write("--frame\r\n".toByteArray())
            var seq = cam.frames.latest // not a leftover from the last time someone looked
            while (token in sessions) {
                writing.remove(s)
                val (n, jpeg) = cam.frames.next(seq, 20_000) ?: return
                seq = n
                writing[s] = System.nanoTime()
                out.write("Content-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n".toByteArray())
                out.write(jpeg)
                out.write("\r\n--frame\r\n".toByteArray())
                out.flush()
            }
        } finally {
            cam.watching(-1)
        }
    }

    private fun shot(r: Request): Saved? =
        r.query["id"]?.toLongOrNull()?.let { findShot(ctx, r.query["video"] == "1", it) }

    private fun thumb(r: Request, out: OutputStream) {
        val s = shot(r) ?: return text(out, 404, "Gone")
        val b = runCatching { ctx.contentResolver.loadThumbnail(s.uri, Size(480, 480), null) }.getOrNull()
            ?: return text(out, 404, "No picture")
        val j = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        send(out, 200, "image/jpeg", j.toByteArray(), "Cache-Control: private, max-age=86400")
    }

    /** A saved file, or the piece of it a video player asks for. */
    private fun file(r: Request, out: OutputStream) {
        val s = shot(r) ?: return text(out, 404, "Gone")
        val fd = runCatching { ctx.contentResolver.openFileDescriptor(s.uri, "r") }.getOrNull() ?: return text(out, 404, "Gone")
        fd.use {
            val size = fd.statSize
            val how = if (r.query["save"] == "1") "attachment" else "inline"
            val more = mutableListOf("Accept-Ranges: bytes", "Content-Disposition: $how; filename=\"${s.name}\"")
            var from = 0L
            var to = size - 1
            val range = r.headers["range"]?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it) }
            if (range != null) {
                val a = range.groupValues[1].toLongOrNull()
                val b = range.groupValues[2].toLongOrNull()
                if (a != null) { from = a; if (b != null) to = minOf(b, size - 1) }
                else if (b != null) from = maxOf(0, size - b)
                if (from > to) return head(out, 416, "text/plain", 0, "Content-Range: bytes */$size")
                more += "Content-Range: bytes $from-$to/$size"
            }
            head(out, if (range != null) 206 else 200, if (s.video) "video/mp4" else "image/jpeg", to - from + 1, *more.toTypedArray())
            FileInputStream(fd.fileDescriptor).use { i ->
                i.channel.position(from)
                val buf = ByteArray(64 * 1024)
                var left = to - from + 1
                while (left > 0) {
                    val n = i.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n)
                    left -= n
                }
                out.flush()
            }
        }
    }
}
