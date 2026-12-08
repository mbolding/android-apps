package com.markbolding.pixelgopher

// FTP, the File Transfer Protocol (RFC 959), the way the great archives were reached before the
// web: anonymous and read-only. A control connection to port 21 carries commands and numbered
// replies; each listing or file comes over a second connection the server opens for it, in
// passive mode (EPSV, or PASV on older servers). Listings come as MLSD's facts where the server
// has it, and otherwise as LIST's `ls -l` (or DOS) lines, read as best they can be. Only
// anonymous logins: FTP sends passwords unencrypted.

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

object FTP {
    enum class EntryKind { DIRECTORY, FILE, LINK }

    data class Entry(
        val name: String,
        val kind: EntryKind,
        val size: Long? = null,
        /** Milliseconds since 1970. */
        val modified: Long? = null,
        /** Where a symbolic link points, if the listing says. */
        val target: String? = null,
    )

    data class Listing(
        /** The folder, from the server's root, ending in a slash. */
        val path: String,
        val entries: List<Entry>,
        /** What the server says on arriving: its welcome at the top, a folder's note below. */
        val message: String,
        /** Lines of the listing that couldn't be read, shown as they came. */
        val unread: List<String>,
    )

    sealed class Result {
        class Folder(val listing: Listing, val raw: ByteArray) : Result()
        class File(val data: ByteArray) : Result()
        /** A file too big to show, by the size the server gave; it's saved instead. */
        class Large(val size: Long) : Result()
    }

    /** Files bigger than this are saved rather than shown. */
    const val SHOW_LIMIT = 32 shl 20

    class Rejected(val code: Int, message: String) : Exception(message)

    // Fetching

    /**
     * A folder's listing or a file, whichever the address turns out to be: the server is asked
     * to change to it first, and if it can't, it's fetched as a file.
     */
    fun fetch(sockets: Sockets, url: String, progress: (Int) -> Unit): Result {
        val u = Uris.parse(url) ?: throw NetFailure("That isn't an address that can be read.")
        val session = Session.open(sockets, u)
        try {
            val path = path(u)
            val cwd = session.command("CWD $path")
            if (cwd.code / 100 == 2) {
                var message = cwd.note
                if (path == "/") message = listOf(session.welcome, message).filter { it.isNotEmpty() }.joinToString("\n\n")
                val raw = ByteArrayOutputStream()
                var machine = true
                try {
                    session.transfer("MLSD") { b, n -> raw.write(b, 0, n); progress(raw.size()) }
                } catch (e: Rejected) {
                    if (e.code / 100 != 5) throw e
                    machine = false
                    raw.reset()
                    session.transfer("LIST") { b, n -> raw.write(b, 0, n); progress(raw.size()) }
                }
                val bytes = raw.toByteArray()
                val parsed = if (machine) machineListing(bytes) else listing(bytes)
                val listing = parsed.copy(path = if (path.endsWith("/")) path else "$path/", message = message)
                return Result.Folder(listing, bytes)
            }

            // Not a folder, so a file. A server that knows its size says so before it's sent.
            val size = session.size(path)
            if (size != null && size > SHOW_LIMIT) return Result.Large(size)
            val data = ByteArrayOutputStream()
            try {
                session.transfer("RETR $path") { b, n ->
                    data.write(b, 0, n)
                    if (data.size() > SHOW_LIMIT) {
                        throw NetFailure("It's larger than ${SHOW_LIMIT shr 20} MB, too big to show. Save it instead.")
                    }
                    progress(data.size())
                }
            } catch (e: Rejected) {
                throw NetFailure(if (cwd.code == 550 && e.code == 550) "There's nothing at that address." else e.message ?: "")
            }
            return Result.File(data.toByteArray())
        } finally {
            session.close()
        }
    }

    /** Saves a file to `out` as it comes, however large. `progress` hears the bytes so far and the size, if known. */
    fun download(sockets: Sockets, url: String, out: OutputStream, progress: (Long, Long?) -> Unit): Long {
        val u = Uris.parse(url) ?: throw NetFailure("That isn't an address that can be read.")
        val session = Session.open(sockets, u)
        try {
            val path = path(u)
            val size = session.size(path)
            var count = 0L
            try {
                session.transfer("RETR $path") { b, n ->
                    out.write(b, 0, n)
                    count += n
                    progress(count, size)
                }
            } catch (e: Rejected) {
                throw NetFailure(e.message ?: "The server wouldn't send it.")
            }
            return count
        } finally {
            session.close()
        }
    }

    /** The path on the server an ftp:// URL names, from the root. */
    fun path(u: URI): String = u.path.orEmpty().ifEmpty { "/" }

    private fun build(u: URI, path: String): String =
        URI(u.scheme, u.userInfo, Uris.host(u), u.port, path, null, null).toASCIIString()

    /** The address of something in a listing. */
    fun url(entry: Entry, folder: String): String {
        val u = Uris.parse(folder) ?: return folder
        var path = path(u)
        if (!path.endsWith("/")) path += "/"
        path += entry.name + if (entry.kind == EntryKind.DIRECTORY) "/" else ""
        return build(u, path)
    }

    /** The folder above, or null at the root. */
    fun parent(url: String): String? {
        val u = Uris.parse(url) ?: return null
        val path = path(u).trimEnd('/')
        if (path.isEmpty()) return null
        return build(u, path.substring(0, path.lastIndexOf('/') + 1).ifEmpty { "/" })
    }

    /** The folder an address names, ending in a slash, as links in it are made from it. */
    fun folder(url: String, path: String): String {
        val u = Uris.parse(url) ?: return url
        return build(u, path)
    }

    private val textExtensions = setOf(
        "txt", "text", "md", "me", "1st", "nfo", "diz", "asc", "readme", "msg", "lsm", "faq", "log", "lst",
        "c", "h", "cc", "cpp", "py", "pl", "sh", "rb", "s", "asm", "bas", "pas", "f", "lisp", "el", "tcl",
        "ini", "cfg", "conf", "csv", "tsv", "json", "xml", "htm", "html", "gmi", "tex", "bib", "diff", "patch",
        "md5", "sha1", "sha256", "sha512", "sum", "sums", "sig", "rfc", "man", "1", "2", "3", "4", "5", "6", "7", "8",
    )
    private val imageExtensions = setOf("gif", "jpg", "jpeg", "png", "bmp", "webp", "heic", "ico")

    fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) "" else name.substring(dot + 1).lowercase()
    }

    /** Whether to open it here: text and pictures not too big to show, and files with no extension, as READMEs often are. */
    fun isViewable(entry: Entry): Boolean {
        if ((entry.size ?: 0) > SHOW_LIMIT) return false
        val ext = extension(entry.name)
        if (ext.isEmpty() || entry.name.startsWith(".")) return (entry.size ?: 0) < 4 shl 20
        return ext in textExtensions || ext in imageExtensions
    }

    /** Mostly printable, with no NULs: plain text, whatever its encoding. */
    fun looksLikeText(data: ByteArray): Boolean {
        val n = minOf(data.size, 8192)
        var controls = 0
        for (i in 0 until n) {
            val c = data[i].toInt() and 0xff
            if (c == 0) return false
            if (c < 32 && c !in setOf(9, 10, 12, 13, 27)) controls++
        }
        return controls * 50 < maxOf(n, 1)
    }

    // Listings

    /** MLSD: `fact=value;fact=value; name`, with the type, size and time as facts. */
    fun machineListing(data: ByteArray): Listing {
        val entries = mutableListOf<Entry>()
        val unread = mutableListOf<String>()
        for (line in lines(data)) {
            val space = line.indexOf(' ')
            if (space < 0) {
                unread += line
                continue
            }
            val name = line.substring(space + 1)
            val facts = mutableMapOf<String, String>()
            for (fact in line.substring(0, space).split(';')) {
                val pair = fact.split('=', limit = 2)
                if (pair.size == 2) facts[pair[0].lowercase()] = pair[1]
            }
            val type = facts["type"]?.lowercase() ?: ""
            if (type == "cdir" || type == "pdir" || name == "." || name == "..") continue
            val kind = when {
                type == "dir" -> EntryKind.DIRECTORY
                "slink" in type -> EntryKind.LINK
                else -> EntryKind.FILE
            }
            entries += Entry(name, kind, (facts["size"] ?: facts["sizd"])?.toLongOrNull(), facts["modify"]?.let(::machineTime))
        }
        return Listing("/", sorted(entries), "", unread)
    }

    /** LIST: no standard at all, but nearly every server sends `ls -l` lines, and a few DOS ones. */
    fun listing(data: ByteArray): Listing {
        val entries = mutableListOf<Entry>()
        val unread = mutableListOf<String>()
        for (line in lines(data)) {
            if (line.startsWith("total ")) continue
            val entry = unixEntry(line) ?: dosEntry(line)
            if (entry != null) {
                if (entry.name != "." && entry.name != "..") entries += entry
            } else if (line.isNotBlank()) {
                unread += line
            }
        }
        return Listing("/", sorted(entries), "", unread)
    }

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private val unixLine = Regex(
        """^([-dlbcpsD])\S*\s+(?:\d+\s+)?(?:\S+\s+){0,2}?(\d+)\s+([A-Za-z]{3})\s+(\d{1,2})\s+(\d{1,2}:\d{2}|\d{4})\s+(.*)$"""
    )

    private fun unixEntry(line: String): Entry? {
        val m = unixLine.find(line) ?: return null
        val g = m.groupValues
        val month = months.indexOf(g[3].lowercase())
        if (month < 0) return null
        var name = g[6]
        var target: String? = null
        val type = g[1]
        if (type == "l") {
            val arrow = name.indexOf(" -> ")
            if (arrow >= 0) {
                target = name.substring(arrow + 4)
                name = name.substring(0, arrow)
            }
        }
        if (name.isEmpty()) return null
        val day = g[4].toIntOrNull() ?: 1
        val yearOrTime = g[5]
        val time = try {
            if (':' in yearOrTime) {
                // A time instead of a year means within the last six months or so.
                val (h, mi) = yearOrTime.split(':').map { it.toInt() }
                val now = LocalDateTime.now()
                var date = LocalDateTime.of(now.year, month + 1, day, h, mi)
                if (date.isAfter(now.plusDays(2))) date = date.minusYears(1)
                date.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            } else {
                LocalDateTime.of(yearOrTime.toInt(), month + 1, day, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
        } catch (e: Exception) {
            null
        }
        val kind = when (type) {
            "d", "D" -> EntryKind.DIRECTORY
            "l" -> EntryKind.LINK
            else -> EntryKind.FILE
        }
        return Entry(name, kind, g[2].toLongOrNull(), time, target)
    }

    private val dosLine = Regex("""^(\d{2})-(\d{2})-(\d{2,4})\s+(\d{1,2}):(\d{2})\s*([AaPp][Mm])?\s+(<DIR>|\d+)\s+(.*)$""")

    private fun dosEntry(line: String): Entry? {
        val g = dosLine.find(line)?.groupValues ?: return null
        var year = g[3].toIntOrNull() ?: 1970
        if (year < 100) year += if (year < 70) 2000 else 1900
        var hour = g[4].toIntOrNull() ?: 0
        val half = g[6].lowercase()
        if (half == "pm" && hour < 12) hour += 12 else if (half == "am" && hour == 12) hour = 0
        val time = try {
            LocalDateTime.of(year, g[1].toInt(), g[2].toInt(), hour, g[5].toInt())
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        } catch (e: Exception) {
            null
        }
        val size = g[7]
        return Entry(g[8], if (size == "<DIR>") EntryKind.DIRECTORY else EntryKind.FILE, size.toLongOrNull(), time)
    }

    /** MLSD's YYYYMMDDHHMMSS, in UTC. */
    private fun machineTime(s: String): Long? {
        val d = s.take(14)
        if (d.length != 14 || !d.all { it.isDigit() }) return null
        return try {
            LocalDateTime.of(d.substring(0, 4).toInt(), d.substring(4, 6).toInt(), d.substring(6, 8).toInt(),
                d.substring(8, 10).toInt(), d.substring(10, 12).toInt(), d.substring(12, 14).toInt())
                .toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (e: Exception) {
            null
        }
    }

    private fun lines(data: ByteArray): List<String> =
        Net.text(data).split("\n").map { it.removeSuffix("\r") }.filter { it.isNotEmpty() }

    /** Folders (and links) first, then by name the way people sort, so rfc2 comes before rfc10. */
    private fun sorted(entries: List<Entry>): List<Entry> = entries.sortedWith { a, b ->
        // Links go with the folders, which on the archives they nearly always are.
        val fa = a.kind != EntryKind.FILE
        val fb = b.kind != EntryKind.FILE
        if (fa != fb) (if (fa) -1 else 1) else naturalCompare(a.name, b.name)
    }

    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ie = i
                while (ie < a.length && a[ie].isDigit()) ie++
                var je = j
                while (je < b.length && b[je].isDigit()) je++
                val na = a.substring(i, ie).trimStart('0')
                val nb = b.substring(j, je).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ie
                j = je
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    // The connections

    /** One conversation with a server: logged in anonymously, in binary mode. */
    class Session private constructor(
        private val sockets: Sockets,
        private val control: Socket,
        private val host: String,
    ) {
        class Reply(val code: Int, val lines: List<String>) {
            /** The reply's text without its numbers. */
            val text: String get() = lines.joinToString("\n") { strip(it) }
            /** The lines before the last, which servers fill with a folder's .message or a welcome. */
            val note: String
                get() = if (lines.size > 1) lines.dropLast(1).joinToString("\n") { strip(it) }.trim() else ""
        }

        private val input: InputStream = control.getInputStream().buffered()
        private val output: OutputStream = control.getOutputStream()
        /** The server's greeting and login messages, its welcome. */
        var welcome = ""
            private set

        companion object {
            fun open(sockets: Sockets, u: URI): Session {
                val host = Uris.host(u) ?: throw NetFailure("That address has no server in it.")
                val user = u.userInfo
                if (user != null && user.lowercase() !in setOf("anonymous", "ftp")) {
                    throw NetFailure("PixelGopher only logs in to FTP anonymously, since FTP sends passwords unencrypted.")
                }
                val session = Session(sockets, Net.connect(sockets, host, Uris.port(u, 21)), host)
                try {
                    session.login()
                } catch (e: Exception) {
                    session.close()
                    throw e
                }
                return session
            }

            fun strip(line: String): String {
                if (line.length >= 4 && line.take(3).all { it.isDigit() } && (line[3] == '-' || line[3] == ' ')) {
                    return line.substring(4)
                }
                return line.removePrefix(" ")
            }
        }

        private fun login() {
            var hello = reply()
            while (hello.code / 100 == 1) hello = reply() // 120: ready in a moment
            if (hello.code != 220) throw NetFailure("The server isn't taking connections: ${hello.text}")
            // A lone "220 (vsFTPd 3.0.3)" says nothing.
            val greeting = if (hello.lines.size == 1) "" else hello.text
            var login = command("USER anonymous")
            // The password for anonymous FTP was once your email address; a few servers still
            // want one that looks like it, so a placeholder goes, never the user's own.
            if (login.code == 331) login = command("PASS anonymous@example.com")
            if (login.code / 100 != 2) {
                throw NetFailure(if (login.code == 530) "The server doesn't let anyone in anonymously." else login.text)
            }
            welcome = listOf(greeting, login.note).filter { it.isNotEmpty() }.joinToString("\n\n")
            val binary = command("TYPE I")
            if (binary.code / 100 != 2) throw NetFailure(binary.text)
        }

        fun close() {
            runCatching {
                output.write("QUIT\r\n".toByteArray())
                output.flush()
            }
            runCatching { control.close() }
        }

        fun command(line: String): Reply {
            output.write((line + "\r\n").toByteArray(Charsets.UTF_8))
            output.flush()
            return reply()
        }

        /** The server's size for a file, if it says. */
        fun size(path: String): Long? {
            val answer = command("SIZE $path")
            if (answer.code != 213) return null
            return strip(answer.lines.last()).trim().toLongOrNull()
        }

        /**
         * Runs a command whose answer comes over a data connection, handing it on as it arrives,
         * then waits for the server to say it's all sent.
         */
        fun transfer(line: String, sink: (ByteArray, Int) -> Unit) {
            val data = passive()
            try {
                val start = command(line)
                if (start.code != 125 && start.code != 150) throw Rejected(start.code, start.text)
                val stream = data.getInputStream()
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = try {
                        stream.read(buf)
                    } catch (e: SocketTimeoutException) {
                        throw NetFailure("The server stopped answering.")
                    }
                    if (n < 0) break
                    sink(buf, n)
                }
            } finally {
                // Some servers (ProFTPD) wait for this side to close before saying it's done.
                runCatching { data.close() }
            }
            val done = reply()
            if (done.code / 100 != 2) throw Rejected(done.code, done.text)
        }

        /** A data connection, to the port the server opens for it. */
        private fun passive(): Socket {
            val extended = command("EPSV")
            if (extended.code == 229) {
                epsvPort(extended.text)?.let { return Net.connect(sockets, host, it) }
            }
            val plain = command("PASV")
            val port = (if (plain.code == 227) pasvPort(plain.text) else null)
                ?: throw NetFailure("The server wouldn't open a connection for the data: ${plain.text}")
            // The address in the reply is often a private one behind the server's router, so
            // the data goes to the same server as the commands, as most clients do now.
            return Net.connect(sockets, host, port)
        }

        /** "229 Entering Extended Passive Mode (|||6446|)" */
        private fun epsvPort(text: String): Int? {
            val open = text.indexOf('(')
            val close = text.lastIndexOf(')')
            if (open < 0 || close <= open + 1) return null
            val inner = text.substring(open + 1, close)
            val mark = inner[0]
            return inner.split(mark).getOrNull(3)?.toIntOrNull()
        }

        /** "227 Entering Passive Mode (h1,h2,h3,h4,p1,p2)" */
        private fun pasvPort(text: String): Int? {
            val numbers = Regex("""(\d+),(\d+),(\d+),(\d+),(\d+),(\d+)""").find(text)?.groupValues ?: return null
            return numbers[5].toInt() * 256 + numbers[6].toInt()
        }

        /** One reply, of one line or several: "123-first", …, "123 last". */
        private fun reply(): Reply {
            val lines = mutableListOf<String>()
            var code: Int? = null
            while (true) {
                val line = nextLine()
                val number = if (line.length >= 3) line.take(3).toIntOrNull() else null
                val mark = if (line.length >= 4) line[3] else ' '
                if (code == null) {
                    if (number == null) throw NetFailure("The server didn't answer in FTP.")
                    code = number
                    lines += line
                    if (mark != '-') break
                } else {
                    lines += line
                    if (number == code && mark == ' ') break
                }
            }
            return Reply(code ?: 0, lines)
        }

        private fun nextLine(): String {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = try {
                    input.read()
                } catch (e: SocketTimeoutException) {
                    throw NetFailure("The server stopped answering.")
                }
                if (b < 0) {
                    if (out.size() == 0) throw IOException("The server closed the connection.")
                    break
                }
                if (b == 10) break
                out.write(b)
            }
            return Net.text(out.toByteArray()).removeSuffix("\r")
        }
    }
}
