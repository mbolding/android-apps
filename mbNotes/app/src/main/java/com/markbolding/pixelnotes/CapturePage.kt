package com.markbolding.pixelnotes

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.graphics.ImageDecoder
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/** The page's text, and the ruled lines it sits on. */
private val TEXT = 17.sp
private val LINE = 27.sp

@OptIn(ExperimentalFoundationApi::class)
/** The whole app: a ruled page to type or talk on, its pictures, and where to send it. */
@Composable
fun CapturePage(themeMode: Int, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val focus = remember { FocusRequester() }
    var message by remember { mutableStateOf<String?>(null) }
    // Where it was just sent, to ask on the way back whether it can be cleared.
    var sentTo by remember { mutableStateOf<String?>(null) }
    var targets by remember { mutableStateOf(emptyList<Target>()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { targets = Target.entries.filter { Capture.available(ctx, it) } }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        Capture.cameraDone(ctx, ok)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        Capture.addUris(ctx, uris)
    }

    // The place whose private address is being typed in, if any.
    var setup by remember { mutableStateOf<Target?>(null) }

    fun send(t: Target?) {
        if (t != null && t.pkg == null && Addresses.get(ctx, t).isEmpty()) {
            setup = t
            return
        }
        val problem = Capture.send(ctx, t)
        message = problem
        sentTo = if (problem == null) t?.label ?: "" else null
    }

    // The field starts with the saved text, cursor at the end. What's typed flows to Capture; only
    // clear and undo go the other way, so fast typing is never overwritten.
    val field = remember { TextFieldState(Capture.text) }
    val scroll = rememberScrollState()
    LaunchedEffect(Unit) {
        snapshotFlow { field.text.toString() }.collect {
            if (it != Capture.text) {
                Capture.type(ctx, it)
                sentTo = null
            }
        }
    }

    // Words shared from another app go on the page. They were added after what's typed here.
    LaunchedEffect(Capture.arrived) {
        if (field.text.toString() != Capture.text) field.setTextAndPlaceCursorAtEnd(Capture.text)
    }
    // Anything new on the page puts "did it arrive?" and old messages out of date.
    LaunchedEffect(Capture.arrived, Capture.pics.size) {
        sentTo = null
        message = null
    }

    /** Pictures from the clipboard, or its words at the cursor. */
    fun paste() {
        val clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip
        val pics = clip?.let { Capture.imagesIn(ctx, it) }.orEmpty()
        val words = if (pics.isEmpty() && clip != null && clip.itemCount > 0) clip.getItemAt(0).text else null
        message = null
        when {
            pics.isNotEmpty() -> Capture.addUris(ctx, pics)
            !words.isNullOrEmpty() -> field.edit { replace(selection.min, selection.max, words) }
            else -> message = "Nothing copied that can go here."
        }
    }

    // The same from the page's own paste menu, the keyboard's clipboard and stickers, or a drop.
    val receive = remember {
        ReceiveContentListener { c ->
            val pics = Capture.imagesIn(ctx, c.clipEntry.clipData)
            if (pics.isEmpty()) return@ReceiveContentListener c
            Capture.addUris(ctx, pics)
            c.consume { it.uri != null && it.uri in pics }
        }
    }

    fun clear() {
        Capture.type(ctx, field.text.toString())
        Capture.clear(ctx)
        field.clearText()
        sentTo = null
        message = null
        Capture.problem = null
    }

    setup?.let { t ->
        AddressPage(t) { setup = null }
        return
    }

    LaunchedEffect(Unit) { focus.requestFocus() }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Capture", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (Capture.cleared != null) {
                ActionText("undo clear") {
                    Capture.undoClear(ctx)
                    field.setTextAndPlaceCursorAtEnd(Capture.text)
                }
            } else if (!Capture.isEmpty) {
                ActionText("clear", pal.accent) { clear() }
            }
            Spacer(Modifier.width(20.dp))
            val label = when (themeMode) {
                1 -> "○"
                2 -> "●"
                else -> "◐"
            }
            ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
        }
        Hairline()

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val style = MaterialTheme.typography.titleLarge.copy(
                fontSize = TEXT, lineHeight = LINE, color = pal.ink,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            )
            BasicTextField(
                state = field,
                textStyle = style,
                cursorBrush = SolidColor(pal.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                scrollState = scroll,   // the field scrolls itself, so the cursor stays in view
                modifier = Modifier
                    .fillMaxSize()
                    .contentReceiver(receive)
                    .clipToBounds()
                    .drawBehind {
                        val step = LINE.toPx()
                        var y = step - scroll.value % step
                        while (y < size.height) {
                            drawLine(pal.hair, Offset(0f, y), Offset(size.width, y), 1f)
                            y += step
                        }
                    }
                    .focusRequester(focus),
                decorator = { inner ->
                    Box {
                        if (field.text.isEmpty()) {
                            Text("Type, or tap the mic and talk", style = style, fontStyle = FontStyle.Italic, color = pal.muted)
                        }
                        inner()
                    }
                },
            )
        }

        if (Capture.pics.isNotEmpty()) {
            Hairline()
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                Capture.pics.forEach { f ->
                    key(f.name) {
                        Row(Modifier.padding(end = 12.dp)) {
                            Thumb(f)
                            Spacer(Modifier.width(6.dp))
                            ActionText("×", pal.muted) {
                                Capture.remove(ctx, f)
                                sentTo = null
                            }
                        }
                    }
                }
            }
        }
        if (Capture.copying > 0) Hint("Adding pictures…")
        (message ?: Capture.problem)?.let { Hint(it, pal.accent) }
        sentTo?.let { to ->
            if (!Capture.isEmpty) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint(if (to.isEmpty()) "Did it send?" else "Did it reach $to?")
                    Spacer(Modifier.width(20.dp))
                    ActionText("yes, clear it", pal.accent) { clear() }
                    Spacer(Modifier.width(20.dp))
                    ActionText("keep", pal.muted) {
                        sentTo = null
                        message = null
                    }
                }
            }
        }
        Hairline()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ActionText("camera") {
                try {
                    camera.launch(Capture.cameraFile(ctx))
                } catch (e: ActivityNotFoundException) {
                    message = "No camera app found."
                }
            }
            Spacer(Modifier.width(20.dp))
            ActionText("photos") {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            Spacer(Modifier.width(20.dp))
            ActionText("paste") { paste() }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Hint("send to")
            Spacer(Modifier.weight(1f))
            val ready = !Capture.isEmpty && Capture.copying == 0
            targets.forEach { t ->
                // Hold a place that goes by email to change its address.
                Text(
                    t.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (ready) pal.accent else pal.muted,
                    modifier = Modifier
                        .combinedClickable(
                            onLongClick = if (t.pkg == null) ({ setup = t }) else null,
                            onClick = { if (ready) send(t) },
                        )
                        .padding(vertical = 8.dp),
                )
                Spacer(Modifier.width(20.dp))
            }
            ActionText("share", if (ready) pal.ink else pal.muted) { if (ready) send(null) }
        }
    }
}

/** Asks for the private email address of [t]. It stays on this phone. */
@Composable
private fun AddressPage(t: Target, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val focus = remember { FocusRequester() }
    val field = remember { TextFieldState(Addresses.get(ctx, t)) }
    val typed = field.text.toString()
    val ok = typed.isBlank() || Addresses.valid(typed)
    BackHandler { onDone() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Text(
            "${t.label} by email", Modifier.padding(vertical = 8.dp),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
        )
        Hairline()
        Spacer(Modifier.height(8.dp))
        Hint("${t.label} gives you a private email address. Paste it here once. ${t.where}")
        Hint("Anyone who has the address can post with it, so mbNotes keeps it on this phone and out of backups.")
        BasicTextField(
            state = field,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = pal.ink),
            cursorBrush = SolidColor(pal.accent),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).padding(vertical = 14.dp),
            decorator = { inner ->
                Box {
                    if (typed.isEmpty()) Text("the private address", fontStyle = FontStyle.Italic, color = pal.muted)
                    inner()
                }
            },
        )
        Hairline()
        Row {
            ActionText("save", if (ok) pal.accent else pal.muted) {
                if (ok) {
                    Addresses.set(ctx, t, typed)
                    onDone()
                }
            }
            Spacer(Modifier.width(24.dp))
            ActionText("cancel", pal.muted) { onDone() }
        }
        Hint(if (ok) "To change it later, hold ${t.label} on the capture page." else "That isn't a whole email address yet.")
    }
}

/** A small, right-way-up view of a picture. */
@Composable
private fun Thumb(f: File) {
    val bitmap by produceState<ImageBitmap?>(null, f) {
        value = withContext(Dispatchers.IO) {
            try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
                    val s = 240f / max(1, minOf(info.size.width, info.size.height))
                    if (s < 1f) d.setTargetSize(max(1, (info.size.width * s).toInt()), max(1, (info.size.height * s).toInt()))
                }.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
    val m = Modifier.size(72.dp)
    val b = bitmap
    if (b != null) Image(b, "picture", m, contentScale = ContentScale.Crop) else Box(m.background(LocalPal.current.hair))
}
