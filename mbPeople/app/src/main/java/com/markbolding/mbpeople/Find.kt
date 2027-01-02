package com.markbolding.mbpeople

import java.text.Normalizer

// Plain Kotlin, nothing from Android, so searching, commands and fading can be tested on any computer.

enum class Kind { PHONE, EMAIL, WORK, NICKNAME, ADDRESS, WEB, DATE, RELATION, NOTE }

/** One thing known about someone, and every account that says so. */
data class Fact(
    val kind: Kind,
    val value: String,
    val label: String,
    val sources: List<String>,
    val primary: Boolean = false,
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

    val nameWords: List<String> = words(name)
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

fun fold(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

fun words(s: String): List<String> = fold(s).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

fun digits(s: String): String = s.filter { it in '0'..'9' }

/** Two spellings of one number: compared by their last ten digits, so +1 doesn't matter. */
fun sameNumber(s: String): String = digits(s).let { if (it.length > 10) it.takeLast(10) else it }.ifEmpty { s }

/** Someone found, and the fact that matched when it wasn't the name. */
data class Hit(val person: Person, val why: String?)

enum class Verb { CALL, TEXT, MAIL, NOTE }

/** Something the line can do. [to] is the number or address, [text] the message, subject or note. */
data class Act(val verb: Verb, val person: Person, val to: String, val text: String) {
    val describe: String
        get() = when (verb) {
            Verb.CALL -> "call ${person.name}, $to"
            Verb.TEXT -> if (text.isEmpty()) "text ${person.name}, $to" else "text ${person.name}: “$text”"
            Verb.MAIL -> if (text.isEmpty()) "mail ${person.name}, $to" else "mail ${person.name}: “$text”"
            Verb.NOTE -> "note on ${person.name}: “$text”"
        }
}

/** What a typed line comes to: things to do, people found, or something to say. */
data class Answer(val acts: List<Act> = emptyList(), val hits: List<Hit> = emptyList(), val say: String? = null)

class Finder(private val people: List<Person>, marks: Map<String, Mark>, private val now: Long) {
    private val notes = marks.mapValues { it.value.note }
    private val marks = marks.toMap()

    /** People you use first, then starred, then by name. */
    private val order = compareBy<Person>(
        { p -> this.marks[p.key]?.takeIf { onPage(it, now) }?.let { if (it.last > 0) -it.last else -1L } ?: 0L },
        { !it.starred },
        { fold(it.name) },
    )

    /** Everyone that every word of [q] fits somewhere: name, details, or your own note. */
    fun search(q: String): List<Hit> {
        val num = digits(q)
        if (num.length >= 3 && q.none { it.isLetter() }) {
            return people.mapNotNull { p ->
                p.of(Kind.PHONE).firstOrNull { digits(it.value).contains(num) }?.let { Hit(p, it.value) }
            }.sortedWith(compareBy<Hit, Person>(order) { it.person })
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
            val note = notes[p.key].orEmpty()
            val texts = p.facts.filter { it.kind != Kind.PHONE }.map { it.value } +
                note.lines().filter { it.isNotBlank() }
            var why: String? = null
            val all = ws.all { w ->
                p.nameWords.any { it.startsWith(w) } ||
                    texts.firstOrNull { t -> words(t).any { it.startsWith(w) } }?.also { if (why == null) why = it } != null
            }
            if (all) found += Triple(2, p, why)
        }
        return found.sortedWith(compareBy<Triple<Int, Person, String?>> { it.first }.thenBy(order) { it.second })
            .map { Hit(it.second, it.third) }
    }

    private fun named(w: String, among: List<Person>, whole: Boolean) = among.filter { p ->
        p.nameWords.any { if (whole) it == w else it.startsWith(w) }
    }

    /** "theo marsh running late" is Theo Marsh, then "running late". Falls back to "plumber running late". */
    private fun whoThen(rest: String): Pair<List<Person>, String> {
        val parts = rest.split(Regex("\\s+"))
        var who = named(fold(parts[0]), people, whole = false)
        if (who.isEmpty()) return search(parts[0]).map { it.person } to parts.drop(1).joinToString(" ")
        who = search(parts[0]).map { it.person }.filter { it in who }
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

    fun answer(line: String): Answer {
        val s = line.trim()
        if (s.isEmpty()) return Answer()
        val rest = s.substringAfter(' ', "").trim()
        if (rest.isNotEmpty()) when (s.substringBefore(' ').lowercase()) {
            "who", "find" -> return Answer(hits = search(rest))
            "call", "dial" -> return reach(Verb.CALL, Kind.PHONE, search(rest).map { it.person }, "")
            "text", "sms" -> whoThen(rest).let { (who, msg) -> return reach(Verb.TEXT, Kind.PHONE, who, msg) }
            "mail", "email" -> whoThen(rest).let { (who, msg) -> return reach(Verb.MAIL, Kind.EMAIL, who, msg) }
        }
        colon.find(s)?.let { m ->
            val who = search(m.groupValues[1]).map { it.person }
            if (who.isNotEmpty()) return Answer(acts = who.take(MAX_ACTS).map { Act(Verb.NOTE, it, "", m.groupValues[2].trim()) })
        }
        return Answer(hits = search(s))
    }

    private fun reach(verb: Verb, kind: Kind, who: List<Person>, text: String): Answer {
        val acts = who.mapNotNull { p -> p.best(kind)?.let { Act(verb, p, it.value, text) } }.take(MAX_ACTS)
        if (acts.isNotEmpty() || who.isEmpty()) return Answer(acts = acts)
        val what = if (kind == Kind.PHONE) "phone number" else "email address"
        return Answer(hits = who.take(MAX_ACTS).map { Hit(it, null) }, say = "No $what for ${who[0].name}.")
    }

    companion object {
        const val MAX_ACTS = 4
    }
}

/** An account and how many people it holds: [only] are nowhere else. */
data class Source(val name: String, val people: Int, val only: Int)

fun sources(people: List<Person>): List<Source> =
    people.flatMap { p -> p.sources.map { it to (p.sources.size == 1) } }
        .groupBy({ it.first }, { it.second })
        .map { (n, l) -> Source(n, l.size, l.count { it }) }
        .sortedByDescending { it.people }
