package com.markbolding.pixelhome

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** First letter for the list's section headers; digits and symbols go under #. */
private fun header(label: String): String {
    val c = label.firstOrNull()?.uppercaseChar() ?: '#'
    return if (c.isLetter()) c.toString() else "#"
}

/**
 * All apps, alphabetical with letter headers, and a search line with the keyboard already up.
 * Typing filters as you go; Go (Enter) opens the first match, which is underlined.
 */
@Composable
fun DrawerScreen(initial: String, onClose: () -> Unit, onLaunched: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    // TextFieldValue rather than String, so a prefilled command ("w ") has the cursor at its end.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    }
    val query = field.text
    var message by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    BackHandler {
        keyboard?.hide()
        onClose()
    }

    val hiddenKeys = Apps.hidden
    val visible = Apps.all.filter { it.key !in hiddenKeys }
    val hiddenApps = Apps.all.filter { it.key in hiddenKeys }
    val searching = query.isNotBlank()
    val list = matches(query, visible)
    val launched = {
        keyboard?.hide()
        onLaunched()
    }
    // Types a command for you, from the ? list or the hint.
    val type: (String) -> Unit = {
        field = TextFieldValue(it, TextRange(it.length))
        expanded = null
        message = null
        keyboard?.show()
    }
    val helping = Help.asked(query)
    val cmd = if (searching) Commands.parse(query) else null
    val runCmd: (Cmd) -> Unit = { c ->
        val msg = c.run(ctx)
        if (c.keepOpen || msg != null) message = msg else launched()
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = field,
                onValueChange = {
                    field = it
                    expanded = null
                    message = null
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.headlineSmall.copy(color = pal.ink),
                cursorBrush = SolidColor(pal.accent),
                // No autocorrect: it would turn short commands like "hn" into words on Go.
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = {
                    val first = list.firstOrNull()
                    if (cmd != null) {
                        runCmd(cmd)
                    } else if (!helping && searching && first != null && Apps.launch(ctx, first)) {
                        launched()
                    }
                }),
                modifier = Modifier.weight(1f).focusRequester(focus).padding(vertical = 14.dp),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                "search apps, or ? for commands",
                                style = MaterialTheme.typography.headlineSmall,
                                fontStyle = FontStyle.Italic,
                                color = pal.muted
                            )
                        }
                        inner()
                    }
                }
            )
            ActionText("close", pal.muted) {
                keyboard?.hide()
                onClose()
            }
        }
        Hairline()
        message?.let { Note(it, pal.accent) }

        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (cmd != null) {
                item(key = "cmd") {
                    Column {
                        Text(
                            "▸ " + cmd.describe,
                            style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
                            color = pal.accent,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier.fillMaxWidth().clickable { runCmd(cmd) }.padding(vertical = 10.dp)
                        )
                    }
                }
            }
            if (helping) {
                // Tapping a line types it, so you can finish it and press Go.
                Help.sections().forEach { (title, lines) ->
                    item(key = "help:$title") {
                        Column {
                            Text(
                                title,
                                style = MaterialTheme.typography.bodySmall,
                                fontStyle = FontStyle.Italic,
                                color = pal.muted,
                                modifier = Modifier.padding(top = 14.dp, bottom = 2.dp)
                            )
                        }
                    }
                    items(lines) { l ->
                        HelpRow(l, type)
                    }
                }
            }
            if (searching) {
                items(list, key = { it.key }) { a ->
                    Column {
                        AppRow(
                            a, big = false, expanded = expanded == a.key,
                            onExpand = { expanded = if (it) a.key else null },
                            onLaunched = launched,
                            highlight = cmd == null && !helping && a == list.first(),
                        )
                    }
                }
                if (list.isEmpty() && cmd == null && !helping) {
                    item(key = "none") { Column { Note("No app or command matches “$query”.") } }
                }
            } else {
                val rows = buildList<Any> {
                    var last = ""
                    for (a in list) {
                        val h = header(a.label)
                        if (h != last) {
                            add(h)
                            last = h
                        }
                        add(a)
                    }
                }
                items(rows, key = { if (it is AppEntry) it.key else "h:$it" }) { r ->
                    Column {
                        if (r is AppEntry) {
                            AppRow(
                                r, big = false, expanded = expanded == r.key,
                                onExpand = { expanded = if (it) r.key else null },
                                onLaunched = launched,
                            )
                        } else {
                            Text(
                                r as String,
                                style = MaterialTheme.typography.bodySmall,
                                fontStyle = FontStyle.Italic,
                                color = pal.muted,
                                modifier = Modifier.padding(top = 14.dp, bottom = 2.dp)
                            )
                        }
                    }
                }
                if (hiddenApps.isNotEmpty()) {
                    item(key = "hidden-toggle") {
                        Column(Modifier.padding(top = 18.dp)) {
                            ActionText(
                                if (showHidden) "hide the hidden apps" else "${hiddenApps.size} hidden",
                                pal.muted
                            ) { showHidden = !showHidden }
                        }
                    }
                    if (showHidden) {
                        items(hiddenApps, key = { "hidden:" + it.key }) { a ->
                            Column {
                                AppRow(
                                    a, big = false, expanded = expanded == a.key,
                                    onExpand = { expanded = if (it) a.key else null },
                                    onLaunched = launched,
                                    dim = true,
                                )
                            }
                        }
                    }
                }
            }
        }
        // One quiet line above the keyboard, clear of the apps. It never changes what Go does.
        if (cmd == null && !helping) {
            Help.hint(query)?.let { h ->
                Text(
                    "${h.example}, ${h.does}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = pal.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clickable { type(h.fill) }.padding(vertical = 10.dp)
                )
            }
        }
    }
}
