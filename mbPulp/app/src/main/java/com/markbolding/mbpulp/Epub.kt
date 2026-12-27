package com.markbolding.mbpulp

import java.io.Closeable
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

// Reading an EPUB: what's in it, in what order, and each section as blocks of text and pictures.
// Pure Kotlin and java.util.zip, no Android classes and no library.

class EpubException(message: String) : Exception(message)

enum class Mark { BOLD, ITALIC, MONO, SUP, SUB, SMALL, LINK }

/** A stretch of marked text. [link] is a web address, or "path#id" inside the book. */
data class Span(val start: Int, val end: Int, val mark: Mark, val link: String? = null)

sealed class Block {
    /** The ids that links can point to here. */
    var ids: List<String> = emptyList()
    open val weight: Int get() = 1

    /** [heading] is 1 to 6, or 0 for ordinary text. [indent] counts quotes and lists around it. */
    class Words(
        val text: String, val spans: List<Span>, val heading: Int, val indent: Int, val pre: Boolean,
    ) : Block() {
        override val weight get() = text.length.coerceAtLeast(1)
    }

    class Picture(val path: String, val alt: String) : Block() {
        override val weight get() = 200
    }

    class Rule : Block()
}

/** A line of the contents: a name, the section it's in, and the id it starts at, or null for the section's top. */
class Chapter(val label: String, val section: Int, val id: String?)

class Epub(file: File) : Closeable {
    private class Item(val path: String, val type: String, val props: String)

    private val zip = try {
        ZipFile(file)
    } catch (e: Exception) {
        throw EpubException("This file doesn't look like an EPUB.")
    }
    private val byLower: Map<String, ZipEntry>
    val title: String
    val author: String

    /** The sections' paths, in reading order. */
    val spine: List<String>

    /** The book's own contents, or its numbered sections if it has none. Several chapters can share a section. */
    val chapters: List<Chapter>

    /** How much text is in the sections before each one, by file size, with the total last. */
    private val before: LongArray

    init {
        try {
            byLower = zip.entries().asSequence().filter { !it.isDirectory }.associateBy { it.name.lowercase() }
            val container = text("META-INF/container.xml") ?: throw EpubException("This file doesn't look like an EPUB.")
            val opfPath = Markup.parse(container).all("rootfile").firstOrNull()?.get("full-path")
                ?: throw EpubException("This EPUB has no table of what's in it.")
            val opf = Markup.parse(text(opfPath) ?: throw EpubException("This EPUB has no table of what's in it."))
            val items = opf.all("item").filter { it["id"] != null && it["href"] != null }.associate {
                it["id"]!! to Item(resolve(opfPath, it["href"]!!), it["media-type"] ?: "", it["properties"] ?: "")
            }
            spine = opf.all("itemref").filter { it["linear"] != "no" }.mapNotNull { items[it["idref"]] }
                .filter { "html" in it.type }.map { it.path }.distinct().toList()
            if (spine.isEmpty()) throw EpubException("This EPUB has no text in it.")
            val locked = text("META-INF/encryption.xml")?.let { x ->
                Markup.parse(x).all("cipherreference").mapNotNull { it["uri"] }.map { resolve("", it) }.toSet()
            }.orEmpty()
            if (spine.any { it in locked }) throw EpubException("This book is copy-protected, so it can't be read here.")
            title = opf.all("title").firstOrNull()?.text()?.ifBlank { null } ?: "Untitled"
            author = opf.all("creator").firstOrNull()?.text().orEmpty()
            val ncx = opf.all("spine").firstOrNull()?.get("toc")?.let { items[it] }
                ?: items.values.firstOrNull { it.type == "application/x-dtbncx+xml" }
            chapters = readContents(items.values.firstOrNull { "nav" in it.props.split(' ') }?.path, ncx?.path)
                .ifEmpty { spine.indices.map { Chapter("Section ${it + 1}", it, null) } }
            before = LongArray(spine.size + 1)
            spine.forEachIndexed { i, p -> before[i + 1] = before[i] + (entry(p)?.size ?: 0L).coerceAtLeast(1L) }
        } catch (e: Throwable) {
            zip.close()
            throw if (e is EpubException) e else EpubException("This EPUB couldn't be read.")
        }
    }

    /** Chapters from the EPUB 3 contents page, or the older NCX one. */
    private fun readContents(nav: String?, ncx: String?): List<Chapter> {
        val found = mutableListOf<Chapter>()
        val places = spine.withIndex().associate { it.value to it.index }
        fun add(from: String, href: String?, label: String?) {
            if (href == null || label.isNullOrBlank()) return
            val section = places[resolve(from, href)] ?: return
            found += Chapter(label, section, unescape(href.substringAfter('#', "")).ifEmpty { null })
        }
        if (nav != null) {
            val doc = Markup.parse(text(nav).orEmpty())
            // Other navs in the same file list pages and landmarks, so look for the contents first.
            val toc = doc.all("nav").firstOrNull { it["type"] == "toc" } ?: doc
            toc.all("a").forEach { add(nav, it["href"], it.text()) }
        }
        if (found.isEmpty() && ncx != null) {
            Markup.parse(text(ncx).orEmpty()).all("navpoint").forEach { p ->
                add(ncx, p.all("content").firstOrNull()?.get("src"), p.all("text").firstOrNull()?.text())
            }
        }
        // Contents can list things out of order, but sections only go one way.
        return found.sortedBy { it.section }
    }

    /** How far through the whole book you are, [part] of the way (0 to 1) into a section. */
    fun percent(section: Int, part: Float): Int =
        (100.0 * (before[section] + part * (before[section + 1] - before[section])) / before.last()).toInt()

    private fun entry(path: String): ZipEntry? = zip.getEntry(path) ?: byLower[path.lowercase()]

    fun bytes(path: String): ByteArray? {
        val e = entry(path) ?: return null
        val out = java.io.ByteArrayOutputStream()
        zip.getInputStream(e).use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val k = s.read(buf)
                if (k < 0) break
                out.write(buf, 0, k)
                // A file that unpacks to something enormous is broken or hostile.
                if (out.size() > MAX_ENTRY) throw EpubException("Part of this book is too big to open.")
            }
        }
        return out.toByteArray()
    }

    private fun text(path: String): String? {
        val b = bytes(path) ?: return null
        fun at(i: Int) = b.getOrNull(i)?.toInt()?.and(0xFF)
        return when {
            at(0) == 0xFE && at(1) == 0xFF || at(0) == 0xFF && at(1) == 0xFE -> String(b, Charsets.UTF_16)
            else -> {
                val head = String(b, 0, minOf(b.size, 200), Charsets.ISO_8859_1)
                val named = Regex("<\\?xml[^>]*encoding=[\"']([^\"']+)").find(head)?.groupValues?.get(1)
                val cs = try {
                    if (named == null) Charsets.UTF_8 else charset(named)
                } catch (e: Exception) {
                    Charsets.UTF_8
                }
                String(b, cs).removePrefix("\uFEFF")
            }
        }
    }

    fun section(i: Int): List<Block> {
        val path = spine[i]
        val doc = Markup.parse(text(path) ?: throw EpubException("A section of this book is missing."))
        return Blocks(path).read(doc.all("body").firstOrNull() ?: doc)
    }

    override fun close() = zip.close()

    companion object {
        private const val MAX_ENTRY = 64 * 1024 * 1024

        /** [href] as written in the file [from], as a path from the top of the zip. */
        fun resolve(from: String, href: String): String {
            val parts = if (href.startsWith("/")) mutableListOf() else from.split('/').dropLast(1).toMutableList()
            for (p in unescape(href.substringBefore('#').substringBefore('?')).split('/')) when (p) {
                "", "." -> {}
                ".." -> parts.removeLastOrNull()
                else -> parts += p
            }
            return parts.joinToString("/")
        }

        /** Undo %20 and friends, leaving a plus sign alone. */
        fun unescape(s: String): String {
            if ('%' !in s) return s
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val hex = if (s[i] == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (hex != null) {
                    out.write(hex)
                    i += 3
                } else {
                    val cp = s.codePointAt(i)
                    out.write(String(Character.toChars(cp)).toByteArray())
                    i += Character.charCount(cp)
                }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }

        private fun MutableList<String>.removeLastOrNull() {
            if (isNotEmpty()) removeAt(size - 1)
        }
    }
}

/** Turns one section's markup into blocks. The book's own styling is left out, as in the web version. */
private class Blocks(private val path: String) {
    private val out = mutableListOf<Block>()
    private val sb = StringBuilder()
    private val spans = mutableListOf<Span>()
    private var ids = mutableListOf<String>()
    private var heading = 0
    private var indent = 0
    private var pre = false

    fun read(body: El): List<Block> {
        body["id"]?.let { ids += it }
        walk(body)
        flush()
        // Ids after the last words belong to the last block.
        if (ids.isNotEmpty() && out.isNotEmpty()) out.last().let { it.ids = it.ids + ids }
        return out
    }

    private fun put(b: Block) {
        b.ids = ids
        ids = mutableListOf()
        out += b
    }

    private fun flush() {
        var end = sb.length
        while (end > 0 && isSpace(sb[end - 1])) end--
        if (end > 0) {
            val marks = spans.mapNotNull { s -> s.copy(end = minOf(s.end, end)).takeIf { it.start < it.end } }
            put(Block.Words(sb.substring(0, end), marks, heading, indent, pre))
        }
        sb.setLength(0)
        spans.clear()
    }

    private fun isSpace(c: Char) = c == ' ' || c == '\n' || c == '\t' || c == '\r'

    private fun words(s: String) {
        if (pre) {
            sb.append(s.replace("\r", ""))
            return
        }
        for (c in s) {
            if (!isSpace(c)) sb.append(c)
            else if (sb.isNotEmpty() && !isSpace(sb.last())) sb.append(' ')
        }
    }

    private fun walk(el: El) {
        for (c in el.children) if (c is El) element(c) else words(c as String)
    }

    private inline fun marked(mark: Mark, link: String? = null, inside: () -> Unit) {
        val from = sb.length
        val blocks = out.size
        inside()
        // If a new block started inside, only its part of the mark is left to make.
        val start = if (out.size == blocks) from else 0
        if (sb.length > start) spans += Span(start, sb.length, mark, link)
    }

    private inline fun block(inside: () -> Unit) {
        flush()
        inside()
        flush()
    }

    private fun picture(src: String?, alt: String) {
        if (src.isNullOrBlank() || Regex("^[a-z]+:", RegexOption.IGNORE_CASE).containsMatchIn(src)) return
        flush()
        put(Block.Picture(Epub.resolve(path, src), alt))
    }

    private fun element(el: El) {
        if (el.name in DROP) return
        // An id belongs to the block its words land in, so finish the last block before noting a new block's id.
        if (el.name in BLOCKS) flush()
        el["id"]?.let { ids += it }
        if (el.name == "a") el["name"]?.let { ids += it }
        // Gutenberg's page numbers sit in the middle of sentences. Keep the place, not the number.
        if (el.name == "span" && el["class"].orEmpty().split(' ').any { it == "pagenum" || it == "pageno" }) return

        when (el.name) {
            "br" -> {
                while (!pre && sb.isNotEmpty() && sb.last() == ' ') sb.setLength(sb.length - 1)
                if (sb.isNotEmpty()) sb.append('\n')
                // Marks can't reach past the end, so trailing spaces going away is fine.
                for (i in spans.indices) if (spans[i].end > sb.length) spans[i] = spans[i].copy(end = sb.length)
            }
            "hr" -> put(Block.Rule())
            "img" -> picture(el["src"], el["alt"].orEmpty())
            "image" -> picture(el["href"], "")
            "svg" -> el.all("image").forEach { picture(it["href"], el["aria-label"].orEmpty()) }
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                val was = heading
                block {
                    heading = el.name[1] - '0'
                    walk(el)
                    flush()
                    heading = was
                }
            }
            "pre" -> {
                val was = pre
                block {
                    pre = true
                    walk(el)
                    flush()
                    pre = was
                }
            }
            "blockquote", "dd" -> block {
                indent++
                walk(el)
                flush()
                indent--
            }
            "ul", "ol" -> block {
                indent++
                var n = el["start"]?.toIntOrNull() ?: 1
                for (c in el.children) if (c is El && c.name == "li") block {
                    c["id"]?.let { ids += it }
                    words(if (el.name == "ol") "${n++}. " else "\u2022 ")
                    walk(c)
                    // A picture or an empty item can leave a bullet by itself.
                    if (sb.toString().trim() == "\u2022") sb.setLength(0)
                } else if (c is El) element(c)
                flush()
                indent--
            }
            "tr" -> block {
                for (c in el.children) if (c is El && (c.name == "td" || c.name == "th")) {
                    c["id"]?.let { ids += it }
                    if (sb.isNotBlank()) sb.append("\u2003")
                    if (c.name == "th") marked(Mark.BOLD) { walk(c) } else walk(c)
                }
            }
            "em", "i", "cite", "dfn", "var" -> marked(Mark.ITALIC) { walk(el) }
            "b", "strong" -> marked(Mark.BOLD) { walk(el) }
            "code", "tt", "kbd", "samp" -> marked(Mark.MONO) { walk(el) }
            "sup" -> marked(Mark.SUP) { walk(el) }
            "sub" -> marked(Mark.SUB) { walk(el) }
            "small" -> marked(Mark.SMALL) { walk(el) }
            "a" -> {
                val to = target(el["href"])
                if (to == null) walk(el) else marked(Mark.LINK, to) { walk(el) }
            }
            in BLOCKS -> block { walk(el) }
            else -> walk(el)
        }
    }

    private fun target(href: String?): String? = when {
        href.isNullOrBlank() -> null
        Regex("^https?:", RegexOption.IGNORE_CASE).containsMatchIn(href) -> href
        Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE).containsMatchIn(href) -> null
        else -> {
            val file = href.substringBefore('#')
            (if (file.isEmpty()) path else Epub.resolve(path, file)) + "#" + Epub.unescape(href.substringAfter('#', ""))
        }
    }

    private companion object {
        val DROP = setOf(
            "script", "style", "link", "meta", "iframe", "object", "embed", "form", "input", "button", "noscript",
            "base", "head", "audio", "video", "template",
        )
        val BLOCKS = setOf(
            "p", "div", "section", "article", "header", "footer", "aside", "main", "nav", "figure", "figcaption",
            "blockquote", "ul", "ol", "li", "dl", "dt", "dd", "table", "caption", "thead", "tbody", "tfoot", "tr",
            "pre", "address", "center", "details", "summary", "hgroup", "h1", "h2", "h3", "h4", "h5", "h6", "hr", "body",
        )
    }
}
