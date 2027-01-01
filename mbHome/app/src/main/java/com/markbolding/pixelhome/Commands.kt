package com.markbolding.pixelhome

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale
import kotlin.math.E
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Something the search line understands. [describe] is what it will do, shown before you run it.
 * [run] does it and returns a message to show (an error, or "copied"), or null if there's nothing
 * to say. [keepOpen] keeps the search screen up afterwards (the calculator, asking permission).
 */
class Cmd(val describe: String, val keepOpen: Boolean = false, val run: (Context) -> String?)

/**
 * Acme-style commands: words typed in search (or tapped on the home screen's tag line) that do
 * things. Built-in verbs, plus your own words from a plain-text file you edit on the phone.
 */
object Commands {
    /** The commands file, as text. */
    var text by mutableStateOf("")
        private set

    private var loaded = false
    private var torchOn = false
    private var appCtx: Context? = null

    /** Bumped when the app comes back on screen, so a permission just granted is noticed. */
    var resumeTick by mutableIntStateOf(0)

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        appCtx = ctx.applicationContext
        val f = file(ctx)
        text = if (f.exists()) f.readText() else DEFAULT
        // Track the flashlight, so "torch" toggles correctly even after the quick setting changed it.
        try {
            ctx.getSystemService(CameraManager::class.java).registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    torchOn = enabled
                }
            }, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
        }
    }

    /** Save the file. Saving it empty brings back the original. */
    fun save(ctx: Context, t: String) {
        val v = if (t.isBlank()) DEFAULT else t
        file(ctx).writeText(v)
        text = v
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "commands.txt")

    /** Your words: "word = what it does" lines. */
    fun rules(): Map<String, String> = text.lines().mapNotNull { line ->
        val l = line.trim()
        if (l.startsWith("#") || !l.contains('=')) return@mapNotNull null
        val k = l.substringBefore('=').trim().lowercase()
        val v = l.substringAfter('=').trim()
        if (k.isEmpty() || k.contains(' ') || k == "tag" || v.isEmpty()) null else k to v
    }.toMap()

    /** The tag line's words, from the "tag = a · b · c" line. */
    fun tag(): List<String> {
        val line = text.lines().map { it.trim() }
            .firstOrNull { !it.startsWith("#") && it.contains('=') && it.substringBefore('=').trim() == "tag" }
            ?: return emptyList()
        return line.substringAfter('=').split('·', '|', ',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** What [input] would do, or null if it isn't a (complete) command. */
    fun parse(input: String, depth: Int = 0): Cmd? {
        val s = input.trim()
        if (s.isEmpty() || depth > 3) return null
        @Suppress("UNUSED_VARIABLE") val tick = resumeTick   // re-check after a permission change
        val word = s.substringBefore(' ').lowercase()
        val rest = s.substringAfter(' ', "").trim()

        // Your own words come first, so they can replace a built-in.
        rules()[word]?.let { target -> return expand(target, rest, depth) }

        when (word) {
            "timer" -> return timer(rest)
            "alarm" -> return alarm(rest)
            "call", "dial" -> return call(rest)
            "text", "sms" -> return sms(rest)
            "mail", "email" -> return mail(rest)
            "map", "maps" -> if (rest.isNotEmpty()) return view("map “$rest”", "geo:0,0?q=" + Uri.encode(rest))
            "web", "search", "g" -> if (rest.isNotEmpty()) return webSearch(rest)
            "torch", "flashlight", "light" -> return torch(rest)
            "set", "s", "settings" -> return settings(rest)
            "copy" -> if (rest.isNotEmpty()) return Cmd("copy “$rest”") { copy(it, rest); null }
            "share" -> if (rest.isNotEmpty()) return share(rest)
        }
        MbApps.parse(word, rest)?.let { return it }
        calc(s)?.let { v -> return Cmd("= $v", keepOpen = true) { copy(it, v); "copied" } }
        url(s)?.let { u -> return view("open ${u.removePrefix("https://")}", u) }
        return null
    }

    // ---- your words -------------------------------------------------------------

    private val SCHEME = Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE)

    /** A word's target: a URI opens; anything else runs as a command. $* is the rest of the line. */
    private fun expand(target: String, rest: String, depth: Int): Cmd? {
        if (target.contains("\$*") && rest.isEmpty()) return null
        val isUri = SCHEME.containsMatchIn(target) && !target.contains(' ')
        return if (isUri) {
            val uri = target.replace("\$*", Uri.encode(rest))
            view(describeUri(uri), uri)
        } else {
            parse(target.replace("\$*", rest), depth + 1)
        }
    }

    private fun describeUri(uri: String): String {
        val u = Uri.parse(uri)
        val body = uri.substringAfter(':')
        val d = when (u.scheme?.lowercase()) {
            "tel" -> "dial $body"
            "sms", "smsto" -> "text ${body.substringBefore('?')}"
            "mailto" -> "mail ${body.substringBefore('?')}"
            "geo" -> "map ${Uri.decode(body.substringAfter("q=", body))}"
            "http", "https" -> "open ${uri.substringAfter("://")}"
            else -> "open $uri"
        }
        return if (d.length > 70) d.take(69) + "…" else d
    }

    // ---- built-in verbs ---------------------------------------------------------

    private fun start(ctx: Context, i: Intent): String? = try {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        null
    } catch (e: ActivityNotFoundException) {
        "Nothing on the phone handles that."
    } catch (e: SecurityException) {
        "Android didn't allow that."
    }

    private fun view(describe: String, uri: String) = Cmd(describe) { ctx ->
        val u = Uri.parse(uri)
        val action = when (u.scheme?.lowercase()) {
            "tel" -> Intent.ACTION_DIAL
            "sms", "smsto", "mailto" -> Intent.ACTION_SENDTO
            else -> Intent.ACTION_VIEW
        }
        start(ctx, Intent(action, u))
    }

    private fun human(secs: Int): String = when {
        secs < 60 -> "$secs second"
        secs % 3600 == 0 -> "${secs / 3600} hour"
        secs % 60 == 0 -> "${secs / 60} minute"
        else -> fmt("%d:%02d", secs / 60, secs % 60)
    }

    private val TIMER = Regex("""^(\d+(?:\.\d+)?)\s*(s|sec|secs|seconds?|m|min|mins|minutes?|h|hr|hrs|hours?)?$""", RegexOption.IGNORE_CASE)
    private val TIMER_MS = Regex("""^(\d+):(\d{1,2})$""")

    /** timer 5, timer 90s, timer 1.5h, timer 4:30 (minutes:seconds). Plain numbers are minutes. */
    private fun timer(rest: String): Cmd? {
        val secs: Int = TIMER_MS.matchEntire(rest)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
            ?: TIMER.matchEntire(rest)?.let { m ->
                val n = m.groupValues[1].toDouble()
                val u = m.groupValues[2].lowercase()
                val mult = when {
                    u.startsWith("s") -> 1.0
                    u.startsWith("h") -> 3600.0
                    else -> 60.0
                }
                (n * mult).roundToInt()
            }
            ?: return null
        if (secs !in 1..86_400) return null
        return Cmd("start a ${human(secs)} timer") { ctx ->
            // mbClock's dial if it's here, otherwise the phone's own clock app.
            if (MbApps.timer(ctx, secs)) null else start(
                ctx, Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, secs)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, "mbHome")
            )
        }
    }

    private val ALARM = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(am|pm|a|p)?$""", RegexOption.IGNORE_CASE)

    /** alarm 6:30, alarm 7am, alarm 18:45 */
    private fun alarm(rest: String): Cmd? {
        val m = ALARM.matchEntire(rest) ?: return null
        val h0 = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        val ap = m.groupValues[3].lowercase()
        val hour = when {
            ap.startsWith("p") && h0 < 12 -> h0 + 12
            ap.startsWith("a") && h0 == 12 -> 0
            else -> h0
        }
        if (hour > 23 || min > 59) return null
        return Cmd("set an alarm for ${fmt("%d:%02d", hour, min)}") { ctx ->
            start(
                ctx, Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, min)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            )
        }
    }

    private val PHONE = Regex("""^\+?[\d\-().]{3,}$""")
    private val NAMEISH = Regex("""^\p{L}[\p{L}' .-]*$""")

    /** Who someone is, for the description, and the number or address to use. */
    private class Who(val label: String, val value: String)

    /** Null: no answer. NEEDS_PERMISSION: it looks like a name, but contacts aren't allowed yet. */
    private val NEEDS_PERMISSION = Who("", "")

    private fun contactsAllowed(): Boolean = appCtx?.let {
        ContextCompat.checkSelfPermission(it, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    } ?: false

    /**
     * The best contact whose name starts with [name] (or has a word starting with it), preferring
     * the number or address marked as default. Columns: display_name, data1 (the number or
     * address), is_super_primary (the default one).
     */
    private fun contact(name: String, email: Boolean): Who? {
        val ctx = appCtx ?: return null
        if (!NAMEISH.matches(name)) return null
        if (!contactsAllowed()) return NEEDS_PERMISSION
        val uri = if (email) ContactsContract.CommonDataKinds.Email.CONTENT_URI else ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        return try {
            ctx.contentResolver.query(
                uri, arrayOf("display_name", "data1"),
                "display_name LIKE ? OR display_name LIKE ?", arrayOf("$name%", "% $name%"),
                "is_super_primary DESC, display_name ASC"
            )?.use { c ->
                if (c.moveToFirst()) Who("${c.getString(0)}, ${c.getString(1)}", c.getString(1)) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** A phone number, one of your words defined as tel:…, or a contact. */
    private fun number(who: String): Who? {
        rules()[who.lowercase()]?.let { t -> if (t.startsWith("tel:", true)) return Who(t.substring(4), t.substring(4)) }
        val compact = who.replace(" ", "")
        if (PHONE.matches(compact)) return Who(compact, compact)
        return contact(who, email = false)
    }

    /** An email address, one of your words defined as mailto:…, or a contact. */
    private fun address(who: String): Who? {
        rules()[who.lowercase()]?.let { t ->
            if (t.startsWith("mailto:", true)) t.substring(7).substringBefore('?').let { return Who(it, it) }
        }
        if (who.contains('@') && !who.contains(' ')) return Who(who, who)
        return contact(who, email = true)
    }

    private fun askContacts() = Cmd("allow contacts, to find people by name", keepOpen = true) { ctx ->
        val act = ctx as? Activity
        if (act == null) "Open mbHome and try again." else {
            ActivityCompat.requestPermissions(act, arrayOf(Manifest.permission.READ_CONTACTS), 7)
            null
        }
    }

    /** call 2055551234, call NAME (your word or a contact). Opens the dialer, number ready; you press call. */
    private fun call(rest: String): Cmd? {
        val w = number(rest) ?: return null
        if (w === NEEDS_PERMISSION) return askContacts()
        return Cmd("dial ${w.label}") { start(it, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(w.value)))) }
    }

    /** text NAME the message. Opens Messages with it ready; you press send. */
    private fun sms(rest: String): Cmd? {
        val who = rest.substringBefore(' ')
        val msg = rest.substringAfter(' ', "").trim()
        val w = number(who) ?: return null
        if (w === NEEDS_PERMISSION) return askContacts()
        return Cmd(if (msg.isEmpty()) "text ${w.label}" else "text ${w.label}: “$msg”") { ctx ->
            start(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(w.value))).putExtra("sms_body", msg))
        }
    }

    /** mail NAME the subject. Opens a new email; you write and send it. */
    private fun mail(rest: String): Cmd? {
        val who = rest.substringBefore(' ')
        val subject = rest.substringAfter(' ', "").trim()
        val w = address(who) ?: return null
        if (w === NEEDS_PERMISSION) return askContacts()
        val uri = "mailto:" + w.value + if (subject.isEmpty()) "" else "?subject=" + Uri.encode(subject)
        return Cmd(if (subject.isEmpty()) "mail ${w.label}" else "mail ${w.label}: “$subject”") { ctx ->
            start(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse(uri)))
        }
    }

    /** Google results in your browser (not the Google app). */
    private fun webSearch(q: String) = Cmd("google “$q”") { ctx ->
        start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
    }

    /** torch, torch on, torch off */
    private fun torch(rest: String): Cmd? {
        val want: Boolean? = when (rest.lowercase()) {
            "" -> null
            "on" -> true
            "off" -> false
            else -> return null
        }
        val d = when (want) {
            null -> "flashlight " + if (torchOn) "off" else "on"
            true -> "flashlight on"
            false -> "flashlight off"
        }
        return Cmd(d) run@{ ctx ->
            val cm = ctx.getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return@run "This phone has no flashlight."
            val on = want ?: !torchOn
            try {
                cm.setTorchMode(id, on)
                torchOn = on
                null
            } catch (e: Exception) {
                "The flashlight is busy (is the camera open?)."
            }
        }
    }

    private val SETTINGS = mapOf(
        "" to Settings.ACTION_SETTINGS,
        "wifi" to Settings.ACTION_WIFI_SETTINGS,
        "wi-fi" to Settings.ACTION_WIFI_SETTINGS,
        "internet" to Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
        "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "battery" to Intent.ACTION_POWER_USAGE_SUMMARY,
        "display" to Settings.ACTION_DISPLAY_SETTINGS,
        "sound" to Settings.ACTION_SOUND_SETTINGS,
        "apps" to Settings.ACTION_APPLICATION_SETTINGS,
        "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        "nfc" to Settings.ACTION_NFC_SETTINGS,
        "date" to Settings.ACTION_DATE_SETTINGS,
        "home" to Settings.ACTION_HOME_SETTINGS,
        "developer" to Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
    )

    /** set, set wifi, s battery, ... */
    private fun settings(rest: String): Cmd? {
        val a = SETTINGS[rest.lowercase()] ?: return null
        return Cmd(if (rest.isEmpty()) "open settings" else "open $rest settings") { start(it, Intent(a)) }
    }

    private fun copy(ctx: Context, t: String) {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mbHome", t))
    }

    private fun share(t: String) = Cmd("share “$t”") { ctx ->
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t)
        start(ctx, Intent.createChooser(send, null))
    }

    private val URL = Regex("""^(https?://)?([a-z0-9-]+\.)+[a-z]{2,}(:\d+)?(/\S*)?$""", RegexOption.IGNORE_CASE)

    /** example.com or https://… opens in the browser. */
    private fun url(s: String): String? {
        if (s.contains(' ') || !URL.matches(s)) return null
        return if (s.startsWith("http", ignoreCase = true)) s else "https://$s"
    }

    // ---- calculator -------------------------------------------------------------

    private val CALC = Regex("""^[0-9a-zA-Z.+\-*/^%() ]+$""")
    private val DASHED_PHONE = Regex("""^\d{3}-\d{3}-\d{4}$""")

    /** 2+2*3, (1+2)^10, sqrt(2), 2*pi, 17%5. Null if it isn't arithmetic. */
    fun calc(s: String): String? {
        val t = s.trim()
        if (t.length < 2 || !CALC.matches(t) || DASHED_PHONE.matches(t)) return null
        if (t.none { it in "+-*/^%(" }) return null
        return try {
            val p = Parser(t)
            val v = p.expr()
            if (p.peek() != null || v.isNaN()) null else num(v)
        } catch (e: Exception) {
            null
        }
    }

    private fun num(v: Double): String = when {
        v.isInfinite() -> if (v > 0) "∞" else "−∞"
        v % 1.0 == 0.0 && abs(v) < 1e15 -> v.toLong().toString()
        else -> {
            val s = String.format(Locale.US, "%.10g", v)
            if (s.contains('e')) s else s.trimEnd('0').trimEnd('.')
        }
    }

    /** Recursive descent: + - lowest, then * / %, then unary minus, then ^ (right to left). */
    private class Parser(val s: String) {
        var i = 0

        fun peek(): Char? {
            while (i < s.length && s[i] == ' ') i++
            return if (i < s.length) s[i] else null
        }

        fun expr(): Double {
            var v = term()
            while (true) {
                when (peek()) {
                    '+' -> { i++; v += term() }
                    '-' -> { i++; v -= term() }
                    else -> return v
                }
            }
        }

        fun term(): Double {
            var v = unary()
            while (true) {
                when (peek()) {
                    '*' -> { i++; v *= unary() }
                    '/' -> { i++; v /= unary() }
                    '%' -> { i++; v %= unary() }
                    else -> return v
                }
            }
        }

        fun unary(): Double = when (peek()) {
            '-' -> { i++; -unary() }
            '+' -> { i++; unary() }
            else -> power()
        }

        fun power(): Double {
            val b = atom()
            return if (peek() == '^') {
                i++
                b.pow(unary())
            } else {
                b
            }
        }

        fun atom(): Double {
            val c = peek() ?: throw IllegalArgumentException("end")
            if (c == '(') {
                i++
                val v = expr()
                if (peek() != ')') throw IllegalArgumentException(")")
                i++
                return v
            }
            if (c.isDigit() || c == '.') {
                val st = i
                while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                return s.substring(st, i).toDouble()
            }
            if (c.isLetter()) {
                val st = i
                while (i < s.length && s[i].isLetter()) i++
                return when (val name = s.substring(st, i).lowercase()) {
                    "pi" -> PI
                    "e" -> E
                    "sqrt", "sin", "cos", "tan", "ln", "log", "abs" -> {
                        val a = atom()
                        when (name) {
                            "sqrt" -> sqrt(a)
                            "sin" -> sin(a)
                            "cos" -> cos(a)
                            "tan" -> tan(a)
                            "ln" -> ln(a)
                            "log" -> log10(a)
                            else -> abs(a)
                        }
                    }
                    else -> throw IllegalArgumentException(name)
                }
            }
            throw IllegalArgumentException(c.toString())
        }
    }

    // ---- the file as shipped ----------------------------------------------------

    val DEFAULT = """
# mbHome commands, in the spirit of Plan 9's acme: type them in search
# (the top result shows what will happen, and Go does it), or tap the tag
# words on the home screen. Edit this file with Put to save, Get to go back
# to the saved copy, Del to close. Save it empty to get the original back.
#
# Built in:
#   timer 5   timer 90s   timer 1.5h   timer 4:30     start a timer in mbClock
#   alarm 6:30   alarm 7am                            set an alarm
#   call 2055551234, or call NAME                     the dialer, number ready
#   text NAME see you at 6                            Messages, text ready
#   mail NAME subject words                           a new email
#     (NAME is a contact, after you allow contacts, or one of your words)
#   map coffee near me                                map search
#   g plan 9 from bell labs (or web ...)              Google, in the browser
#   torch   torch on   torch off                      flashlight
#   set   (or just s)                                 the phone's settings
#   set wifi  (or bluetooth, battery, display, sound, apps, location,
#             nfc, internet, date, home, developer)
#   copy some text      share some text
#   cap buy milk                                      mbCapture, words added
#   soma groove         radio fip                     plays that station
#   cal fri   cal jan 12   cal 1/12   cal tomorrow    that day in mbCal
#   2+2*3   sqrt(2)   2^10   17%5   2*pi              arithmetic; Go copies it
#   example.com                                       opens a web address
#   ?   (or help)                                     lists every command
#
# Your own words, one per line:  word = what it does
# A URI (https:, tel:, smsto:, mailto:, geo:) opens; anything else runs as
# a command. ${'$'}* stands for everything typed after the word.
#   NAME = tel:+12055551234       then: call NAME, text NAME hi
#   NAME = mailto:someone@example.com

w = https://en.wikipedia.org/wiki/Special:Search?search=${'$'}*
hn = https://news.ycombinator.com
tea = timer 4

# The tag line on the home screen. Tap a word to run it; a word that needs
# more (like w, which needs ${'$'}*) opens search with it typed in.
tag = g · w · timer 5 · torch · set
""".trimStart()
}
