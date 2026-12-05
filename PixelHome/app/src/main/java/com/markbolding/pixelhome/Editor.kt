package com.markbolding.pixelhome

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The commands file, edited acme style: a tag line of Put (save), Get (back to the saved copy)
 * and Del (close; twice if there are unsaved changes). Back and the Home button save and close.
 */
@Composable
fun EditorScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    var field by remember { mutableStateOf(TextFieldValue(Commands.text)) }
    var status by remember { mutableStateOf("") }
    var armedDel by remember { mutableStateOf(false) }
    // A plain holder, not state: Del sets it and closes in the same moment, before any recomposition.
    val discarded = remember { booleanArrayOf(false) }
    val dirty = field.text != Commands.text

    fun put() {
        Commands.save(ctx, field.text)
        if (field.text.isBlank()) field = TextFieldValue(Commands.text)
        status = "saved"
        armedDel = false
    }

    // Leaving any other way (Back, the Home button) keeps your changes.
    val latestText by rememberUpdatedState(field.text)
    DisposableEffect(Unit) {
        onDispose {
            if (!discarded[0] && latestText != Commands.text) Commands.save(ctx, latestText)
        }
    }
    BackHandler { onClose() }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "commands",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(end = 18.dp)
            )
            ActionText("Put", if (dirty) pal.accent else pal.muted) { put() }
            Spacer(Modifier.width(18.dp))
            ActionText("Get", pal.muted) {
                field = TextFieldValue(Commands.text)
                status = "back to the saved copy"
                armedDel = false
            }
            Spacer(Modifier.width(18.dp))
            ActionText("Del", pal.muted) {
                if (dirty && !armedDel) {
                    armedDel = true
                    status = "unsaved changes · Del again to throw them away"
                } else {
                    discarded[0] = true
                    onClose()
                }
            }
        }
        Text(
            when {
                status.isNotEmpty() -> status
                dirty -> "modified"
                else -> " "
            },
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = if (armedDel) pal.accent else pal.muted,
        )
        Hairline()
        BasicTextField(
            value = field,
            onValueChange = {
                field = it
                status = ""
                armedDel = false
            },
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = pal.ink),
            cursorBrush = SolidColor(pal.accent),
            modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)
        )
    }
}
