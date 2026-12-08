package com.markbolding.pixelgopher

// Gopher, the protocol (RFC 1436): open a TCP connection, send a selector and a CRLF, read
// until the server closes. Addresses are gopher:// URLs as RFC 4266 writes them, and a menu is
// lines of a type character, then tab-separated display text, selector, host and port.

/**
 * Where a page lives: a server, a selector on it, and the type of what's there, which says how
 * to show it, since the server sends no headers. `query` is the words for a search (type 7).
 */
data class Address(
    val host: String,
    val port: Int = 70,
    val type: Char = '1',
    val selector: String = "",
    val query: String? = null,
) {
    val url: String
        get() {
            val server = if (':' in host) "[$host]" else host
            val sb = StringBuilder("gopher://").append(server)
            if (port != 70) sb.append(':').append(port)
            sb.append('/')
            if (type == '1' && selector.isEmpty() && query == null) return sb.toString()
            sb.append(type).append(Url.escape(selector, Url.PATH))
            if (query != null) sb.append("%09").append(Url.escape(query, Url.PATH))
            return sb.toString()
        }

    companion object {
        /** Reads `gopher://host[:port]/[type[selector]]`, the scheme optional, with `%09` before a search's words. */
        fun parse(text: String): Address? {
            var rest = text.trim()
            val scheme = rest.indexOf("://")
            if (scheme >= 0) {
                if (rest.substring(0, scheme).lowercase() != "gopher") return null
                rest = rest.substring(scheme + 3)
            }
            val slash = rest.indexOf('/').let { if (it < 0) rest.length else it }
            var server = rest.substring(0, slash)
            val path = if (slash < rest.length) rest.substring(slash + 1) else ""

            var port = 70
            val colon = server.lastIndexOf(':')
            if (colon >= 0 && !server.endsWith("]")) {
                val p = server.substring(colon + 1).toIntOrNull()
                if (p != null) {
                    port = p
                    server = server.substring(0, colon)
                }
            }
            if (server.isEmpty() || ' ' in server) return null
            val host = server.trim('[', ']')

            if (path.isEmpty()) return Address(host, port)
            val type = path[0]
            val selector = Url.unescape(path.substring(1))
            val tab = selector.indexOf('\t')
            return if (tab >= 0) {
                Address(host, port, type, selector.substring(0, tab), selector.substring(tab + 1))
            } else {
                Address(host, port, type, selector)
            }
        }
    }
}

/** How each item type is shown and opened. Types past RFC 1436's own are the ones servers settled on since. */
enum class Kind(val glyph: String, val label: String) {
    MENU("▸", "Menu"),
    TEXT("¶", "Text"),
    SEARCH("?", "Search"),
    IMAGE("▣", "Picture"),
    WEB("↗", "Web page"),
    DOWNLOAD("↓", "File to save"),
    TELNET("⌁", "Telnet session"),
    ERROR("!", "Error"),
    INFO("", ""),
    UNSUPPORTED("·", "Unknown type");

    companion object {
        fun of(type: Char): Kind = when (type) {
            '1', '+' -> MENU
            '0' -> TEXT
            '7' -> SEARCH
            'g', 'I', 'p' -> IMAGE
            'h' -> WEB
            '4', '5', '6', '9', 'd', 'P', 's', ';', 'r', 'x', 'c', 'M' -> DOWNLOAD
            '8', 'T' -> TELNET
            '3' -> ERROR
            'i' -> INFO
            else -> UNSUPPORTED
        }
    }
}

/** One line of a menu. */
data class Item(
    val id: Int,
    val type: Char,
    val display: String,
    val selector: String,
    val host: String,
    val port: Int,
) {
    val kind: Kind get() = Kind.of(type)
    val address: Address get() = Address(host, port, type, selector)

    /** For a web link, the page it points to, from the `URL:` selector servers use for them. */
    val webUrl: String?
        get() {
            if (kind != Kind.WEB) return null
            val s = selector.trimStart('/')
            return if (s.startsWith("URL:")) s.substring(4) else null
        }

    /** Where it goes, for the long-press panel and for copying. */
    val location: String
        get() {
            webUrl?.let { return it }
            if (kind == Kind.TELNET) {
                val user = if (selector.isEmpty()) "" else "$selector@"
                val scheme = if (type == 'T') "tn3270" else "telnet"
                return "$scheme://$user$host${if (port == 23) "" else ":$port"}"
            }
            return address.url
        }
}

object Gopher {
    fun lines(bytes: ByteArray): List<String> {
        val lines = Net.text(bytes).split("\n").map { it.removeSuffix("\r") }
        // A lone full stop ends the listing; anything after it is padding.
        val end = lines.indexOf(".")
        return if (end >= 0) lines.subList(0, end) else lines
    }

    fun menu(bytes: ByteArray): List<Item> {
        val all = lines(bytes)
        // Trailing blank lines are only the end of the file.
        val last = all.indexOfLast { it.isNotEmpty() }
        return all.subList(0, last + 1).mapIndexed { n, line ->
            if (line.isEmpty()) return@mapIndexed Item(n, 'i', "", "", "", 70)
            val type = line[0]
            val fields = line.substring(1).split('\t')
            // A line without the fields is read as plain text, as most clients do.
            if (fields.size < 4) {
                Item(n, 'i', line, "", "", 70)
            } else {
                Item(n, type, fields[0], fields[1], fields[2], fields[3].trim().toIntOrNull() ?: 70)
            }
        }
    }

    /** A text file, with the full stop that ends it taken off and doubled leading stops undone. */
    fun document(bytes: ByteArray): String =
        lines(bytes).joinToString("\n") { if (it.startsWith("..")) it.substring(1) else it }

    fun fetch(sockets: Sockets, address: Address, progress: (Int) -> Unit): ByteArray {
        val request = address.selector + (address.query?.let { "\t$it" } ?: "") + "\r\n"
        return Net.request(sockets, address.host, address.port, request.toByteArray(Charsets.UTF_8), progress = progress)
    }
}
