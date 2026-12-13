package com.markbolding.pixelgopher

// Gemini, gopher's successor (geminiprotocol.net): the same one request and one answer, but
// over TLS on port 1965, with a full URL as the request and a status line before the body. Its
// pages are gemtext, a line-based format of text, links, headings, lists, quotes and
// preformatted blocks. Spartan and finger, the two small protocols, are at the bottom.
//
// Most Gemini servers sign their own certificates, so they're trusted the way SSH trusts hosts:
// the first one seen for a server is remembered, and a different one later stops the request,
// unless Android itself trusts the new one, as it does a renewed Let's Encrypt certificate.

import android.content.SharedPreferences
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** A Gemini or Spartan answer, which have the same shape: a status, a line about it, and the body. */
class Reply(val status: Int, val meta: String, val body: ByteArray)

/** One line of a gemtext page, or a whole preformatted block. */
sealed class GemLine {
    data class Text(val text: String) : GemLine()
    /** `prompt` is a Spartan "=:" link, which asks for words to send before it's followed. */
    data class Link(val url: String?, val label: String, val prompt: Boolean) : GemLine()
    data class Heading(val level: Int, val text: String) : GemLine()
    data class ListItem(val text: String) : GemLine()
    data class Quote(val text: String) : GemLine()
    data class Pre(val alt: String, val text: String) : GemLine()
}

class CertificateChanged(val server: String, val fingerprint: String) :
    Exception("$server's certificate isn't the one it had before.")

/** Helpers for the URLs these protocols use, read with java.net.URI. */
object Uris {
    fun parse(text: String): URI? =
        runCatching { URI(text) }.getOrNull() ?: runCatching { URI(Url.loose(text)) }.getOrNull()

    /** The server's name, also for names URI won't take as a host (with underscores, say). */
    fun host(u: URI): String? {
        u.host?.let { return it.trim('[', ']') }
        val authority = u.rawAuthority ?: return null
        val hostPort = authority.substringAfterLast('@')
        val host = if (hostPort.startsWith("[")) hostPort.substringBefore(']').drop(1) else hostPort.substringBefore(':')
        return host.ifEmpty { null }
    }

    fun port(u: URI, default: Int): Int {
        if (u.port > 0) return u.port
        val authority = u.rawAuthority ?: return default
        val after = authority.substringAfterLast('@').substringAfterLast(']')
        return if (':' in after) after.substringAfterLast(':').toIntOrNull() ?: default else default
    }

    /** A link as written, made absolute, with any spaces or other loose characters escaped. */
    fun resolve(link: String, base: String): String? {
        val b = parse(base) ?: return null
        val l = parse(link) ?: return null
        if (l.isAbsolute) return l.toString()
        if (b.isOpaque) return null
        // java.net.URI drops the last path segment for a bare "?query"; RFC 3986 keeps it.
        if (link.startsWith("?")) {
            val s = b.toString()
            val cut = s.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) s.length else it }
            return s.substring(0, cut) + l.toString()
        }
        return runCatching { b.resolve(l).toString() }.getOrNull()
    }

    /** The URL with `words` as its query, as Gemini and Spartan send input. */
    fun withQuery(url: String, words: String): String {
        val cut = url.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) url.length else it }
        return url.substring(0, cut) + "?" + Url.escape(words, Url.QUERY)
    }
}

/** The certificate each Gemini server showed last, by "host:port". */
object KnownServers {
    lateinit var prefs: SharedPreferences

    fun fingerprint(server: String): String? = prefs.getString(server, null)

    fun remember(server: String, fingerprint: String) {
        prefs.edit().putString(server, fingerprint).apply()
    }
}

/** Checks one connection's certificate against the one remembered for its server. */
class Tofu(private val server: String) : X509TrustManager {
    /** The new certificate's fingerprint, when it didn't match. */
    @Volatile
    var changed: String? = null
        private set

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException()
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("No certificate")
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
            .joinToString("") { "%02x".format(it) }
        val known = KnownServers.fingerprint(server)
        if (known == null || known == fingerprint || systemTrusts(chain, authType ?: "")) {
            if (known != fingerprint) KnownServers.remember(server, fingerprint)
            return
        }
        changed = fingerprint
        throw CertificateException("The certificate changed")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()

    private fun systemTrusts(chain: Array<out X509Certificate>, authType: String): Boolean = try {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val system = factory.trustManagers.filterIsInstance<X509TrustManager>().first()
        @Suppress("UNCHECKED_CAST")
        system.checkServerTrusted(chain as Array<X509Certificate>, authType)
        true
    } catch (e: Exception) {
        false
    }
}

object Gemini {
    fun fetch(sockets: Sockets, url: String, progress: (Int) -> Unit): Reply {
        val u = Uris.parse(url) ?: throw NetFailure("That isn't an address that can be read.")
        val host = Uris.host(u) ?: throw NetFailure("That address has no server in it.")
        val port = Uris.port(u, 1965)
        val tofu = Tofu("${host.lowercase()}:$port")
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(tofu), null)

        val data = try {
            Net.request(sockets, host, port, (url + "\r\n").toByteArray(Charsets.UTF_8), context.socketFactory, progress)
        } catch (e: Exception) {
            tofu.changed?.let { throw CertificateChanged("${host.lowercase()}:$port", it) }
            throw e
        }
        return header(data, "Gemini") { h -> h.take(2).toIntOrNull()?.takeIf { h.length >= 2 }?.let { it to h.drop(2) } }
    }

    /** Splits an answer into its status line and body. */
    fun header(data: ByteArray, protocol: String, status: (String) -> Pair<Int, String>?): Reply {
        val newline = data.indexOf(10.toByte())
        if (newline < 0) throw NetFailure("The server's answer had no status line.")
        val line = String(data, 0, newline, Charsets.UTF_8).removeSuffix("\r")
        val (code, meta) = status(line) ?: throw NetFailure("The server didn't answer in $protocol.")
        return Reply(code, meta.trim(), data.copyOfRange(newline + 1, data.size))
    }

    /** What a failure's status means, for servers that don't say. */
    fun describe(status: Int): String = when (status) {
        41 -> "The server is unavailable."
        42 -> "The server's script failed."
        43 -> "A proxy in the way failed."
        44 -> "The server asks you to slow down and try again later."
        51 -> "There's nothing at that address."
        52 -> "What was here is gone for good."
        53 -> "The server won't fetch pages for other servers."
        59 -> "The server didn't understand the request."
        in 40..49 -> "The server couldn't answer just now."
        else -> "The server couldn't answer."
    }

    // Gemtext

    fun gemtext(text: String, base: String): List<GemLine> {
        val lines = mutableListOf<GemLine>()
        var alt: String? = null
        val block = mutableListOf<String>()
        val spartan = base.lowercase().startsWith("spartan:")
        for (raw in text.split("\n")) {
            val line = raw.removeSuffix("\r")
            if (line.startsWith("```")) {
                if (alt != null) {
                    lines += GemLine.Pre(alt, block.joinToString("\n"))
                    block.clear()
                    alt = null
                } else {
                    alt = line.drop(3).trim()
                }
                continue
            }
            if (alt != null) {
                block += line
                continue
            }
            lines += kind(line, base, spartan)
        }
        if (alt != null) lines += GemLine.Pre(alt, block.joinToString("\n"))
        while (lines.lastOrNull().let { it is GemLine.Text && it.text.isBlank() }) lines.removeAt(lines.size - 1)
        return lines
    }

    private fun kind(line: String, base: String, spartan: Boolean): GemLine {
        val prompt = spartan && line.startsWith("=:")
        if (line.startsWith("=>") || prompt) {
            val rest = line.drop(2).trimStart(' ', '\t')
            val end = rest.indexOfFirst { it == ' ' || it == '\t' }.let { if (it < 0) rest.length else it }
            val link = rest.substring(0, end)
            val label = rest.substring(end).trim()
            return GemLine.Link(Uris.resolve(link, base), label.ifEmpty { link }, prompt)
        }
        for (level in 3 downTo 1) {
            if (line.startsWith("#".repeat(level))) return GemLine.Heading(level, line.drop(level).trim())
        }
        if (line.startsWith("* ")) return GemLine.ListItem(line.drop(2).trim())
        if (line.startsWith(">")) return GemLine.Quote(line.drop(1).trim())
        return GemLine.Text(line)
    }

    /** The title of a page: its first top-level heading. */
    fun title(lines: List<GemLine>): String? =
        lines.firstOrNull { it is GemLine.Heading && it.level == 1 && it.text.isNotEmpty() }?.let { (it as GemLine.Heading).text }
}

// Spartan, a smaller cousin of Gemini (spartan.mozz.us): gemtext pages over plain TCP on port
// 300. The request is the host, the path and the length of any data sent after it, and the
// answer starts with one digit: 2 for the page, 3 for a redirect on the same server, 4 and 5 for
// errors. A URL's query is sent as that data, and a "=:" line is a link that asks for it first.
object Spartan {
    fun fetch(sockets: Sockets, url: String, progress: (Int) -> Unit): Reply {
        val u = Uris.parse(url) ?: throw NetFailure("That isn't an address that can be read.")
        val host = Uris.host(u) ?: throw NetFailure("That address has no server in it.")
        val path = u.rawPath.orEmpty().ifEmpty { "/" }
        val data = (u.rawQuery?.let { Url.unescape(it) } ?: "").toByteArray(Charsets.UTF_8)
        val request = "$host $path ${data.size}\r\n".toByteArray(Charsets.UTF_8) + data
        val answer = Net.request(sockets, host, Uris.port(u, 300), request, progress = progress)
        return Gemini.header(answer, "Spartan") { h ->
            h.firstOrNull()?.digitToIntOrNull()?.takeIf { it in 2..5 }?.let { it to h.drop(1) }
        }
    }
}

// Finger, the oldest of them (RFC 1288): a name and a CRLF to port 79, and the server sends
// back what it says about that user, or about who's on if the name is left out. Addresses are
// finger://host/user, or finger://user@host as some write them.
object Finger {
    fun user(url: String): String {
        val u = Uris.parse(url) ?: return ""
        u.userInfo?.takeIf { it.isNotEmpty() }?.let { return it }
        return (u.path ?: "").trimStart('/')
    }

    fun fetch(sockets: Sockets, url: String, progress: (Int) -> Unit): ByteArray {
        val u = Uris.parse(url) ?: throw NetFailure("That isn't an address that can be read.")
        val host = Uris.host(u) ?: throw NetFailure("That address has no server in it.")
        return Net.request(sockets, host, Uris.port(u, 79), (user(url) + "\r\n").toByteArray(Charsets.UTF_8), progress = progress)
    }
}
