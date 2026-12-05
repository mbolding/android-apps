package com.markbolding.pixelhome

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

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
fun DrawerScreen(onClose: () -> Unit, onLaunched: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    var query by rememberSaveable { mutableStateOf("") }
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

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = query,
                onValueChange = {
                    query = it
                    expanded = null
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.headlineSmall.copy(color = pal.ink),
                cursorBrush = SolidColor(pal.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    val first = list.firstOrNull()
                    if (searching && first != null && Apps.launch(ctx, first)) launched()
                }),
                modifier = Modifier.weight(1f).focusRequester(focus).padding(vertical = 14.dp),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                "search apps",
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

        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (searching) {
                items(list, key = { it.key }) { a ->
                    Column {
                        AppRow(
                            a, big = false, expanded = expanded == a.key,
                            onExpand = { expanded = if (it) a.key else null },
                            onLaunched = launched,
                            highlight = a == list.first(),
                        )
                    }
                }
                if (list.isEmpty()) {
                    item(key = "none") { Column { Note("No app matches “$query”.") } }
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
    }
}
