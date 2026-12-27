package com.markbolding.mbpulp

// A small, forgiving parser for the XML and XHTML inside an EPUB. Pure Kotlin, no Android classes.

/** An element. Names and attribute names are lower case with any prefix dropped. Children are El or String. */
class El(val name: String, val attrs: Map<String, String>) {
    val children = mutableListOf<Any>()

    operator fun get(attr: String): String? = attrs[attr]

    /** Every element below this one, in reading order. */
    fun all(name: String? = null): Sequence<El> = sequence {
        for (c in children) if (c is El) {
            if (name == null || c.name == name) yield(c)
            yieldAll(c.all(name))
        }
    }

    fun text(): String = buildString { addText(this) }.replace(Regex("\\s+"), " ").trim()

    private fun addText(sb: StringBuilder) {
        for (c in children) if (c is El) c.addText(sb) else sb.append(c as String)
    }
}

object Markup {
    private const val MAX_DEPTH = 150
    private val VOID = setOf("br", "hr", "img", "meta", "link", "input", "col", "area", "base", "wbr", "source")
    private val RAW = setOf("script", "style")

    /** Opening one of these ends an open one from its set, for HTML that leaves out closing tags. */
    private val CLOSES = mapOf(
        "p" to setOf("p"), "li" to setOf("li", "p"), "tr" to setOf("tr", "td", "th", "p"),
        "td" to setOf("td", "th", "p"), "th" to setOf("td", "th", "p"),
        "dt" to setOf("dt", "dd", "p"), "dd" to setOf("dt", "dd", "p"),
    )

    fun parse(src: String): El {
        val root = El("#root", emptyMap())
        val stack = ArrayList<El>().apply { add(root) }
        var skipped = 0   // open tags past MAX_DEPTH, kept flat
        var i = 0
        val n = src.length
        fun until(s: String, from: Int): Int = src.indexOf(s, from).let { if (it < 0) n else it }

        while (i < n) {
            if (src[i] != '<') {
                val e = until("<", i)
                stack.last().children += decode(src.substring(i, e))
                i = e
                continue
            }
            when {
                src.startsWith("<!--", i) -> i = until("-->", i + 4) + 3
                src.startsWith("<![CDATA[", i) -> {
                    val e = until("]]>", i + 9)
                    stack.last().children += src.substring(i + 9, e)
                    i = e + 3
                }
                src.startsWith("<?", i) -> i = until("?>", i + 2) + 2
                src.startsWith("<!", i) -> {
                    val gt = until(">", i)
                    val sq = src.indexOf('[', i)
                    i = if (sq in 0 until gt) until(">", until("]", sq)) + 1 else gt + 1
                }
                src.startsWith("</", i) -> {
                    val e = until(">", i)
                    val name = local(src.substring(i + 2, e).trim())
                    if (skipped > 0) skipped--
                    else {
                        val at = stack.indexOfLast { it.name == name }
                        if (at > 0) while (stack.size > at) stack.removeAt(stack.size - 1)
                    }
                    i = e + 1
                }
                i + 1 < n && (src[i + 1].isLetter() || src[i + 1] == '_') -> {
                    var j = i + 1
                    while (j < n && !src[j].isWhitespace() && src[j] != '>' && src[j] != '/') j++
                    val name = local(src.substring(i + 1, j))
                    val attrs = LinkedHashMap<String, String>()
                    var closed = false
                    while (j < n && src[j] != '>') {
                        if (src[j] == '/') {
                            closed = j + 1 < n && src[j + 1] == '>'
                            j++
                            continue
                        }
                        if (src[j].isWhitespace()) {
                            j++
                            continue
                        }
                        val a = j
                        while (j < n && src[j] != '=' && src[j] != '>' && src[j] != '/' && !src[j].isWhitespace()) j++
                        val key = src.substring(a, j)
                        while (j < n && src[j].isWhitespace()) j++
                        var value = ""
                        if (j < n && src[j] == '=') {
                            j++
                            while (j < n && src[j].isWhitespace()) j++
                            if (j < n && (src[j] == '"' || src[j] == '\'')) {
                                val e = src.indexOf(src[j], j + 1).let { if (it < 0) n else it }
                                value = src.substring(j + 1, e)
                                j = minOf(n, e + 1)
                            } else {
                                val b = j
                                while (j < n && src[j] != '>' && !src[j].isWhitespace()) j++
                                value = src.substring(b, j)
                            }
                        }
                        // A plain attribute wins over a prefixed one (type over epub:type).
                        if (':' in key) attrs.putIfAbsent(local(key), decode(value))
                        else attrs[key.lowercase()] = decode(value)
                    }
                    i = minOf(n, j + 1)

                    val ends = CLOSES[name]
                    if (ends != null) while (stack.size > 1 && stack.last().name in ends) stack.removeAt(stack.size - 1)
                    val el = El(name, attrs)
                    stack.last().children += el
                    if (closed || name in VOID) continue
                    if (name in RAW) {
                        val e = src.indexOf("</$name", i, ignoreCase = true).let { if (it < 0) n else it }
                        i = minOf(n, until(">", e) + 1)
                        continue
                    }
                    if (stack.size < MAX_DEPTH) stack += el else skipped++
                }
                else -> {
                    stack.last().children += "<"
                    i++
                }
            }
        }
        return root
    }

    private fun local(name: String) = name.substringAfterLast(':').lowercase()

    // ---- entities ----

    private val LATIN1 = ("nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn " +
        "sup2 sup3 acute micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc " +
        "Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute " +
        "Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig agrave aacute acirc atilde auml " +
        "aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde " +
        "ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml").split(' ')
        .mapIndexed { i, s -> s to (0xA0 + i) }.toMap()

    private val OTHER = mapOf(
        "amp" to 0x26, "lt" to 0x3C, "gt" to 0x3E, "quot" to 0x22, "apos" to 0x27,
        "ensp" to 0x2002, "emsp" to 0x2003, "thinsp" to 0x2009, "zwnj" to 0x200C, "zwj" to 0x200D,
        "ndash" to 0x2013, "mdash" to 0x2014, "lsquo" to 0x2018, "rsquo" to 0x2019, "sbquo" to 0x201A,
        "ldquo" to 0x201C, "rdquo" to 0x201D, "bdquo" to 0x201E, "dagger" to 0x2020, "Dagger" to 0x2021,
        "bull" to 0x2022, "hellip" to 0x2026, "permil" to 0x2030, "prime" to 0x2032, "Prime" to 0x2033,
        "lsaquo" to 0x2039, "rsaquo" to 0x203A, "euro" to 0x20AC, "trade" to 0x2122, "larr" to 0x2190,
        "rarr" to 0x2192, "minus" to 0x2212, "OElig" to 0x152, "oelig" to 0x153, "Scaron" to 0x160,
        "scaron" to 0x161, "Yuml" to 0x178, "fnof" to 0x192, "circ" to 0x2C6, "tilde" to 0x2DC,
        "alpha" to 0x3B1, "beta" to 0x3B2, "gamma" to 0x3B3, "delta" to 0x3B4, "pi" to 0x3C0, "omega" to 0x3C9,
    )

    private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,9});")

    fun decode(s: String): String {
        if ('&' !in s) return s
        return ENTITY.replace(s) { m ->
            val e = m.groupValues[1]
            val code = when {
                e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toInt(16)
                e.startsWith("#") -> e.drop(1).toInt()
                else -> OTHER[e] ?: LATIN1[e]
            }
            if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
        }
    }
}
