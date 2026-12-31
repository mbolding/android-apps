package com.markbolding.pixelhome

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One line of the ? list: something to type, what it does, and what a tap types for you.
 * [app] is the app it reaches into, so typing the app's name can hint at the command.
 */
class HelpLine(val example: String, val does: String, val fill: String, val app: String = "") {
    val word get() = example.substringBefore(' ')
}

/** The ? list. When you add a command, add its line here (and in DEFAULT and the README). */
object Help {
    /** ? or help, unless you've made that one of your own words. */
    fun asked(query: String): Boolean {
        val q = query.trim().lowercase()
        return (q == "?" || q == "help") && q !in Commands.rules()
    }

    private val APPS = listOf(
        HelpLine("cap buy milk", "add words to mbCapture", "cap ", "mbCapture"),
        HelpLine("soma groove", "play a SomaFM channel", "soma ", "mbRadio"),
        HelpLine("radio fip", "play a station in mbRadio", "radio ", "mbRadio"),
        HelpLine("cal fri", "a day in mbCal, also jan 12, 1/12, 12", "cal ", "mbCal"),
    )

    private val BUILT_IN = listOf(
        HelpLine("timer 5", "mbClock's timer, also 90s, 1.5h, 4:30", "timer "),
        HelpLine("alarm 6:30", "set an alarm, also 7am", "alarm "),
        HelpLine("call NAME", "the dialer, or a number", "call "),
        HelpLine("text NAME hi", "Messages, text ready", "text "),
        HelpLine("mail NAME hi", "a new email, subject ready", "mail "),
        HelpLine("g plan 9", "Google, in the browser", "g "),
        HelpLine("map coffee", "map search", "map "),
        HelpLine("torch", "flashlight, also on, off", "torch"),
        HelpLine("set wifi", "settings, or just s, also battery, display…", "set "),
        HelpLine("copy words", "to the clipboard", "copy "),
        HelpLine("share words", "to any app", "share "),
        HelpLine("2+2*3", "arithmetic, Go copies it", ""),
        HelpLine("example.com", "open a web address", ""),
    )

    /**
     * The one command to mention while you type [query]: "so" (or "mbso") brings up soma groove.
     * Nothing for a single letter, unless it is the whole command (g), or once you're past the first word.
     */
    fun hint(query: String): HelpLine? {
        val q = query.trim().lowercase()
        if (q.isEmpty() || q.contains(' ')) return null
        val mine = Commands.rules()
        if (q in mine) return null
        val lines = (APPS + BUILT_IN).filter { it.fill.isNotEmpty() && it.word !in mine }
        lines.firstOrNull { it.word == q }?.let { return it }
        if (q.length < 2) return null
        return lines.firstOrNull { l ->
            val app = l.app.lowercase()
            l.word.startsWith(q) || app.startsWith(q) || app.removePrefix("mb").startsWith(q)
        }
    }

    /** Headings and their lines. A built-in you've replaced shows only under your words. */
    fun sections(): List<Pair<String, List<HelpLine>>> {
        val mine = Commands.rules()
        fun kept(l: List<HelpLine>) = l.filter { it.word !in mine }
        val yours = mine.map { (word, target) ->
            val more = target.contains("\$*")
            HelpLine(if (more) "$word …" else word, target, if (more) "$word " else word)
        }
        return listOf("into your apps" to kept(APPS), "built in" to kept(BUILT_IN), "your words" to yours)
            .filter { it.second.isNotEmpty() }
    }
}

@Composable
fun HelpRow(l: HelpLine, onFill: (String) -> Unit) {
    val pal = LocalPal.current
    Row(
        Modifier.fillMaxWidth().clickable(enabled = l.fill.isNotEmpty()) { onFill(l.fill) }.padding(vertical = 7.dp)
    ) {
        Text(
            l.example,
            style = MaterialTheme.typography.titleMedium,
            color = pal.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.42f).padding(end = 10.dp).alignByBaseline()
        )
        Text(
            l.does,
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            color = pal.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.58f).alignByBaseline()
        )
    }
}
