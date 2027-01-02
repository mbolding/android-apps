package com.markbolding.mbpeople

import java.text.Normalizer
import java.time.LocalDate
import java.time.temporal.ChronoUnit

// Plain Kotlin, nothing from Android, so searching, commands and fading can be tested on any computer.

enum class Kind { PHONE, EMAIL, WORK, NICKNAME, ADDRESS, WEB, DATE, RELATION, NOTE }

/** One thing known about someone, and every account that says so. */
data class Fact(
    val kind: Kind,
    val value: String,
    val label: String,
    val sources: List<String>,
    val primary: Boolean = false,
    /** For a date, its month and day as 05-09, whatever the year. */
    val day: String? = null,
)

data class Person(
    val id: Long,
    val key: String,
    val name: String,
    val starred: Boolean,
    val facts: List<Fact>,
    /** The accounts this person is in, even those that add nothing but the name. */
    val sources: List<String>,
) {
    fun of(kind: Kind) = facts.filter { it.kind == kind }
    fun best(kind: Kind): Fact? = of(kind).let { l -> l.firstOrNull { it.primary } ?: l.firstOrNull() }

    // Worked out once, when contacts are read, so that typing has little left to do.
    val nameWords: List<String> = words(name)
    val sortName: String = fold(name)
    val details: List<Detail> = facts.filter { it.kind != Kind.PHONE }.map { Detail(it.value) }
    val numbers: List<Pair<String, String>> = of(Kind.PHONE).map { digits(it.value) to it.value }
}

/** A piece of text and the words in it, ready to search. */
class Detail(val text: String) {
    val words: List<String> = words(text)
}

/** What the app itself keeps about someone. [last] is when you last used them here, 0 for not on the page. */
data class Mark(val key: String, val id: Long, val last: Long, val pinned: Boolean, val note: String)

const val DAY = 86_400_000L

/** Unused for this long, a name drops off the page. */
const val FADE_DAYS = 180

fun onPage(m: Mark, now: Long) = m.pinned || (m.last > 0 && now - m.last <= FADE_DAYS * DAY)

/** 0 for full ink, 1 for as faint as it gets. */
fun faded(m: Mark, now: Long): Float =
    if (m.pinned) 0f else ((now - m.last).toFloat() / (FADE_DAYS * DAY)).coerceIn(0f, 1f)

fun ago(then: Long, now: Long): String {
    val d = ((now - then) / DAY).toInt()
    return when {
        d < 1 -> "today"
        d == 1 -> "yesterday"
        d < 14 -> "$d days"
        d < 60 -> "${d / 7} weeks"
        else -> "${d / 30} months"
    }
}

private val ACCENTS = Regex("\\p{M}+")
private val GAPS = Regex("[^\\p{L}\\p{N}]+")
private val SPACES = Regex("\\s+")

fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

fun words(s: String): List<String> = fold(s).split(GAPS).filter { it.isNotEmpty() }

fun digits(s: String): String = s.filter { it in '0'..'9' }

/** Two spellings of one number: compared by their last ten digits, so +1 doesn't matter. */
fun sameNumber(s: String): String = digits(s).let { if (it.length > 10) it.takeLast(10) else it }.ifEmpty { s }

/** Someone found, and the fact that matched when it wasn't the name. */
data class Hit(val person: Person, val why: String?)

enum class Verb { CALL, TEXT, MAIL, NOTE, MAP, WEB, COPY, SHARE, PIN, UNPIN, OFF, EDIT, ADD, NEW }

/**
 * Something the line can do. [to] is the number, address or text it works on, [text] the message,
 * subject, note or job. Only NEW has no [person].
 */
data class Act(val verb: Verb, val person: Person?, val to: String = "", val text: String = "", val name: String = person?.name.orEmpty()) {
    private fun saying(verb: String) = if (text.isEmpty()) "$verb $name, $to" else "$verb $name: “$text”"

    val describe: String
        get() = when (verb) {
            Verb.CALL -> "call $name, $to"
            Verb.TEXT -> saying("text")
            Verb.MAIL -> saying("mail")
            Verb.NOTE -> "note on $name: “$text”"
            Verb.MAP -> "map $name, ${to.replace('\n', ' ')}"
            Verb.WEB -> "open $to, for $name"
            Verb.COPY -> "copy ${to.replace('\n', ' ')}, for $name"
            Verb.SHARE -> "share $name as text"
            Verb.PIN -> "pin $name"
            Verb.UNPIN -> "unpin $name"
            Verb.OFF -> "take $name off the page"
            Verb.EDIT -> "edit $name in Contacts"
            Verb.ADD -> "add $to to $name, in Contacts"
            Verb.NEW -> "new person in Contacts: " + listOf(name, to, text).filter { it.isNotEmpty() }.joinToString(", ")
        }
}

/** A person as plain text, to share or paste. Your own note stays out of it. */
fun asText(p: Person): String = (listOf(p.name) + p.facts.filter { it.kind != Kind.NOTE }.map { it.value }).joinToString("\n")

/** What a typed line comes to: things to do, people found, or something to say. */
data class Answer(val acts: List<Act> = emptyList(), val hits: List<Hit> = emptyList(), val say: String? = null, val blank: Boolean = false)

class Finder(private val people: List<Person>, marks: Map<String, Mark>, private val now: Long) {
    private val marks = marks.toMap()
    private val notes = marks.mapValues { m -> m.value.note.lines().filter { it.isNotBlank() }.map { Detail(it) } }

    /** People you use first, then starred, then by name. */
    private val order = compareBy<Person>(
        { p -> this.marks[p.key]?.takeIf { onPage(it, now) }?.let { if (it.last > 0) -it.last else -1L } ?: 0L },
        { !it.starred },
        { it.sortName },
    )

    /** Everyone that every word of [q] fits somewhere: name, details, or your own note. */
    fun search(q: String): List<Hit> {
        val num = digits(q)
        if (num.length >= 3 && q.none { it.isLetter() }) {
            return people.mapNotNull { p -> p.numbers.firstOrNull { it.first.contains(num) }?.let { Hit(p, it.second) } }
                .sortedWith(compareBy<Hit, Person>(order) { it.person })
        }
        val ws = words(q)
        if (ws.isEmpty()) return emptyList()
        val found = ArrayList<Triple<Int, Person, String?>>()
        for (p in people) {
            val byName = ws.all { w -> p.nameWords.any { it.startsWith(w) } }
            if (byName) {
                val first = p.nameWords.firstOrNull()?.startsWith(ws[0]) == true
                found += Triple(if (first) 0 else 1, p, null)
                continue
            }
            // Each word has to start a word of the name or of one of the details.
            val mine = notes[p.key].orEmpty()
            var why: String? = null
            val all = ws.all { w ->
                p.nameWords.any { it.startsWith(w) } ||
                    (p.details.firstOrNull { it.has(w) } ?: mine.firstOrNull { it.has(w) })
                        ?.also { if (why == null) why = it.text } != null
            }
            if (all) found += Triple(2, p, why)
        }
        return found.sortedWith(compareBy<Triple<Int, Person, String?>> { it.first }.thenBy(order) { it.second })
            .map { Hit(it.second, it.third) }
    }

    private fun Detail.has(w: String) = words.any { it.startsWith(w) }

    private fun named(w: String, among: List<Person>, whole: Boolean) = among.filter { p ->
        p.nameWords.any { if (whole) it == w else it.startsWith(w) }
    }

    /** "theo marsh running late" is Theo Marsh, then "running late". Falls back to "plumber running late". */
    private fun whoThen(rest: String): Pair<List<Person>, String> {
        val parts = rest.split(SPACES)
        val found = search(parts[0]).map { it.person }
        var who = named(fold(parts[0]), found, whole = false)
        if (who.isEmpty()) return found to parts.drop(1).joinToString(" ")
        var used = 1
        while (used < parts.size) {
            // The word being typed last may be half a surname; any other has to be all of one.
            val narrower = named(fold(parts[used]), who, whole = used < parts.size - 1)
            if (narrower.isEmpty()) break
            who = narrower
            used++
        }
        return who to parts.drop(used).joinToString(" ")
    }

    private val colon = Regex("""^([^:]+):\s*(\S.*)$""")
    private val phone = Regex("""\+?\(?\d[\d\s().-]{5,}\d""")
    private val email = Regex("""\S+@\S+\.\S+""")

    private fun people(q: String) = search(q).map { it.person }

    fun answer(line: String): Answer {
        val s = line.trim()
        if (s.isEmpty()) return Answer(blank = true)
        val rest = s.substringAfter(' ', "").trim()
        val word = s.substringBefore(' ').lowercase()
        if (rest.isEmpty()) when (word) {
            "birthdays", "dates" -> return dates()
            "starred" -> return listing(people.filter { it.starred }, "Nobody is starred in Contacts.")
            "pinned" -> return listing(people.filter { marks[it.key]?.pinned == true }, "Nobody is pinned.")
            "notes" -> return Answer(
                hits = people.filter { !notes[it.key].isNullOrEmpty() }.sortedWith(order).map { Hit(it, notes[it.key]!!.first().text) }
            ).let { if (it.hits.isEmpty()) Answer(say = "No notes yet. Type a name, a colon and a fact.") else it }
        }
        // c, t and m are short for call, text and mail. "t marsh" may be an initial, so those people are listed too.
        SHORT[word]?.takeIf { rest.isNotEmpty() }?.let { full ->
            val a = answer("$full $rest")
            return a.copy(hits = (a.hits + search(s)).distinctBy { it.person.key })
        }
        if (rest.isNotEmpty()) when (word) {
            "who", "find" -> return Answer(hits = search(rest))
            "call", "dial" -> return reach(Verb.CALL, Kind.PHONE, people(rest), "")
            "text", "sms" -> whoThen(rest).let { (who, msg) -> return reach(Verb.TEXT, Kind.PHONE, who, msg) }
            "mail", "email" -> whoThen(rest).let { (who, msg) -> return reach(Verb.MAIL, Kind.EMAIL, who, msg) }
            "map" -> return reach(Verb.MAP, Kind.ADDRESS, people(rest), "")
            "web" -> return reach(Verb.WEB, Kind.WEB, people(rest), "")
            "copy" -> {
                // Everything worth copying for the likeliest person.
                val p = people(rest).firstOrNull() ?: return Answer()
                val each = p.facts.filter { it.kind in COPIED }.map { Act(Verb.COPY, p, it.value) }
                return if (each.isEmpty()) Answer(hits = listOf(Hit(p, null)), say = "Nothing to copy for ${p.name}.") else Answer(acts = each)
            }
            "share" -> return each(people(rest)) { Act(Verb.SHARE, it) }
            "edit" -> return each(people(rest)) { Act(Verb.EDIT, it) }
            "pin" -> return eachOf(people(rest), "is already pinned", { marks[it.key]?.pinned != true }) { Act(Verb.PIN, it) }
            "unpin" -> return eachOf(people(rest), "isn't pinned", { marks[it.key]?.pinned == true }) { Act(Verb.UNPIN, it) }
            "off" -> return eachOf(people(rest), "isn't on the page", { p -> marks[p.key]?.let { onPage(it, now) } == true }) { Act(Verb.OFF, it) }
            "new", "add" -> newPerson(rest)?.let { return Answer(acts = listOf(it)) }
            "from" -> {
                val from = people.filter { p -> p.sources.any { it.contains(rest, ignoreCase = true) } }
                if (from.isNotEmpty()) return listing(from, "")
            }
        }
        colon.find(s)?.let { m ->
            val who = people(m.groupValues[1])
            if (who.isNotEmpty()) return each(who) { Act(Verb.NOTE, it, text = m.groupValues[2].trim()) }
        }
        // dana 205 555 0199, or dana dana@example.com
        contactBit(s)?.let { (name, bit, after) ->
            if (after.isEmpty() && name.isNotEmpty()) {
                val who = people(name)
                if (who.isNotEmpty()) return each(who) { Act(Verb.ADD, it, bit) }
            }
        }
        return Answer(hits = search(s))
    }

    /** Splits a line around its first email address or phone number. */
    private fun contactBit(s: String): Triple<String, String, String>? {
        val m = email.find(s) ?: phone.find(s)?.takeIf { digits(it.value).length >= 7 } ?: return null
        return Triple(s.substring(0, m.range.first).trim(), m.value.trim(), s.substring(m.range.last + 1).trim())
    }

    /** new sam ortiz 205 555 0111 roofer: a name, then a number or address, then a job. */
    private fun newPerson(rest: String): Act? {
        val (name, bit, job) = contactBit(rest) ?: Triple(rest, "", "")
        if (name.isEmpty()) return null
        // Typed in lower case, as everything here is, but a name wants capitals.
        val shown = if (name.any { it.isUpperCase() }) name else name.split(SPACES).joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        return Act(Verb.NEW, null, bit, job, shown)
    }

    private fun each(who: List<Person>, act: (Person) -> Act) = Answer(acts = who.take(MAX_ACTS).map(act))

    /** As [each], for the people it applies to. When it applies to nobody, say why. */
    private fun eachOf(who: List<Person>, why: String, fits: (Person) -> Boolean, act: (Person) -> Act): Answer {
        val able = who.filter(fits)
        if (able.isNotEmpty() || who.isEmpty()) return each(able, act)
        return Answer(hits = who.take(MAX_ACTS).map { Hit(it, null) }, say = "${who[0].name} $why.")
    }

    private fun listing(who: List<Person>, none: String) =
        if (who.isEmpty()) Answer(say = none) else Answer(hits = who.sortedWith(order).map { Hit(it, null) })

    /** Birthdays and other dates, soonest first. */
    private fun dates(): Answer {
        val today = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val l = people.flatMap { p -> p.of(Kind.DATE).mapNotNull { f -> f.day?.let { d -> daysTo(d, today) }?.let { Triple(it, p, f) } } }
            .sortedWith(compareBy({ it.first }, { it.second.sortName }))
        if (l.isEmpty()) return Answer(say = "No birthdays in your contacts.")
        return Answer(hits = l.map { (n, p, f) ->
            val what = if (f.label == "birthday" || f.label.isEmpty()) "" else f.label + ", "
            Hit(p, what + when (n) { 0 -> "today"; 1 -> "tomorrow"; else -> "in $n days" } + ", " + f.value.substringBefore(','))
        })
    }

    private fun reach(verb: Verb, kind: Kind, who: List<Person>, text: String): Answer {
        val acts = who.mapNotNull { p -> p.best(kind)?.let { Act(verb, p, it.value, text) } }.take(MAX_ACTS)
        if (acts.isNotEmpty() || who.isEmpty()) return Answer(acts = acts)
        val what = when (kind) {
            Kind.PHONE -> "phone number"
            Kind.EMAIL -> "email address"
            Kind.ADDRESS -> "address"
            else -> "web page"
        }
        return Answer(hits = who.take(MAX_ACTS).map { Hit(it, null) }, say = "No $what for ${who[0].name}.")
    }

    companion object {
        const val MAX_ACTS = 4
        private val SHORT = mapOf("c" to "call", "t" to "text", "m" to "mail")
        private val COPIED = setOf(Kind.PHONE, Kind.EMAIL, Kind.ADDRESS, Kind.WEB)

        /** Days from [today] to the next 05-09. February 29 counts as the 28th in other years. */
        fun daysTo(day: String, today: LocalDate): Int? = try {
            val (m, d) = day.split('-').map { it.toInt() }
            fun on(year: Int) = LocalDate.of(year, m, 1).let { it.withDayOfMonth(minOf(d, it.lengthOfMonth())) }
            val next = on(today.year).takeIf { !it.isBefore(today) } ?: on(today.year + 1)
            ChronoUnit.DAYS.between(today, next).toInt()
        } catch (e: RuntimeException) {
            null
        }
    }
}

/** An account and how many people it holds: [only] are nowhere else. */
data class Source(val name: String, val people: Int, val only: Int)

fun sources(people: List<Person>): List<Source> =
    people.flatMap { p -> p.sources.map { it to (p.sources.size == 1) } }
        .groupBy({ it.first }, { it.second })
        .map { (n, l) -> Source(n, l.size, l.count { it }) }
        .sortedByDescending { it.people }
