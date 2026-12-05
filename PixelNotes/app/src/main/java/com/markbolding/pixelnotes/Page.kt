package com.markbolding.pixelnotes

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.ceil
import kotlin.math.max

/** Assist: hand a line to PixelHome's command line, which shows what it would do. */
fun assist(ctx: Context, text: String): String? = try {
    ctx.startActivity(
        Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .setPackage("com.markbolding.pixelhome")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    null
} catch (e: ActivityNotFoundException) {
    "Assist needs the latest PixelHome installed."
}

fun copyText(ctx: Context, text: String) {
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PixelNotes", text))
}

fun shareText(ctx: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * A Newton-style note page: ruled paper with the date at the top. Write with one finger;
 * scroll with two. Long-press a line for its actions. In text mode, lines turn into typed text
 * a moment after you stop writing; in ink mode they stay as handwriting until you tap recognize.
 */
@Composable
fun NoteScreen(note: Note, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val density = LocalDensity.current.density
    val p = remember { prefs(ctx) }
    // 0 type (keyboard), 1 write (handwriting becomes text), 2 ink (handwriting stays)
    var mode by remember { mutableIntStateOf(p.getInt("mode", if (p.getBoolean("textMode", true)) 1 else 2)) }

    var scrollPx by remember { mutableFloatStateOf(0f) }
    var viewH by remember { mutableIntStateOf(1) }
    val live = remember { mutableStateListOf<Pt>() }
    val history = remember { ArrayDeque<Pair<List<Scribble>, Map<Int, String>>>() }
    var canUndo by remember { mutableStateOf(false) }
    var rowMenu by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var editField by remember { mutableStateOf(TextFieldValue("")) }
    var lastInk by remember { mutableLongStateOf(0L) }
    var message by remember { mutableStateOf<String?>(null) }
    val tm = rememberTextMeasurer()
    val haptic = LocalHapticFeedback.current
    val textStyle = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, color = pal.ink)
    val dateStyle = MaterialTheme.typography.bodyMedium.copy(color = pal.muted)
    val dateText = remember(note.created) {
        val z = Instant.ofEpochMilli(note.created).atZone(ZoneId.systemDefault())
        z.format(DateTimeFormatter.ofPattern("EEEE, MMMM d")) + "  ·  " +
            z.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    }

    // Leaving an empty note throws it away.
    DisposableEffect(note.id) {
        onDispose { if (note.isEmpty) Notes.delete(note) }
    }

    fun snapshot() {
        history.addLast(note.strokes.toList() to note.rows.toMap())
        if (history.size > 40) history.removeFirst()
        canUndo = true
    }

    fun undo() {
        val s = history.removeLastOrNull() ?: return
        note.strokes.clear()
        note.strokes.addAll(s.first)
        note.rows.clear()
        note.rows.putAll(s.second)
        canUndo = history.isNotEmpty()
        Notes.save(note)
    }

    /** Turn the ink on these rows (or every row) into text, a line at a time. */
    fun recognize(only: Set<Int>? = null) {
        if (!Hand.ready) {
            message = "Handwriting recognition isn't downloaded yet."
            return
        }
        val byRow = note.strokes.filter { !it.shape && it.row >= 0 && (only == null || it.row in only) }.groupBy { it.row }
        if (byRow.isEmpty()) return
        snapshot()
        byRow.forEach { (row, ss) ->
            Hand.recognize(ss) { text ->
                if (!text.isNullOrBlank()) {
                    val done = ss.map { it.id }.toSet()
                    note.strokes.removeAll { it.id in done }
                    val before = note.rows[row]?.takeIf { it.isNotBlank() }
                    note.rows[row] = if (before == null) text else "$before $text"
                    Notes.save(note)
                }
            }
        }
    }

    /** Where a row's typed text sits, in dp, for scrubbing it out. */
    fun textBox(row: Int): Bounds? {
        val t = note.rows[row]?.takeIf { it.isNotBlank() } ?: return null
        val w = tm.measure(AnnotatedString(t), textStyle).size.width / density
        return Bounds(MARGIN, HEADER + row * ROW, MARGIN + w, HEADER + (row + 1) * ROW)
    }

    fun finish(pts: List<Pt>) {
        if (pts.isEmpty()) return
        if (pts.size >= 8 && isScrub(pts)) {
            val b = boxOf(pts)
            val hit = note.strokes.filter { it.box.intersects(b) }.map { it.id }.toSet()
            val hitRows = note.rows.keys.filter { r -> textBox(r)?.intersects(b) == true }
            if (hit.isNotEmpty() || hitRows.isNotEmpty()) {
                snapshot()
                note.strokes.removeAll { it.id in hit }
                hitRows.forEach { note.rows.remove(it) }
                Notes.save(note)
            }
            return
        }
        snapshot()
        note.strokes.add(Scribble(nextId(), pts, shape = false))
        Notes.save(note)
        lastInk = System.currentTimeMillis()
    }

    /** Move every line (its text and its ink) to mapping(row). */
    fun remap(mapping: (Int) -> Int) {
        val newRows = note.rows.entries.associate { mapping(it.key) to it.value }
        val newStrokes = note.strokes.map { s ->
            val r = s.row
            val nr = if (r >= 0) mapping(r) else r
            if (nr == r) s else s.shifted((nr - r) * ROW)
        }
        note.rows.clear()
        note.rows.putAll(newRows)
        note.strokes.clear()
        note.strokes.addAll(newStrokes)
    }

    /** Drag-to-rearrange: line [from] lands on [to], and the lines between shift to make room. */
    fun moveRow(from: Int, to: Int) {
        if (from == to || to < 0) return
        snapshot()
        remap { r ->
            when {
                r == from -> to
                from < to && r in (from + 1)..to -> r - 1
                to < from && r in to until from -> r + 1
                else -> r
            }
        }
        Notes.save(note)
    }

    /** Last line with anything on it, or -1 on an empty page. */
    fun lastUsedRow(): Int = max(note.rows.filterValues { it.isNotBlank() }.keys.maxOrNull() ?: -1, note.strokes.maxOfOrNull { it.row } ?: -1)

    /** Save what's being typed, if it changed. */
    fun commitEdit() {
        val r = editing ?: return
        val t = editField.text.trim()
        if (t != note.rows[r].orEmpty()) {
            snapshot()
            if (t.isBlank()) note.rows.remove(r) else note.rows[r] = t
            Notes.save(note)
        }
    }

    fun startEdit(r: Int) {
        commitEdit()
        val t = note.rows[r].orEmpty()
        editField = TextFieldValue(t, TextRange(t.length))
        editing = r
    }

    fun stopEdit(save: Boolean) {
        if (save) commitEdit()
        editing = null
    }

    /** Type mode: tapping a line edits it; tapping below the writing goes to the next free line. */
    fun tapRow(r: Int) {
        val next = lastUsedRow() + 1
        startEdit(if (r < 0) 0 else if (r > next) next else r)
    }

    fun rowHasContent(r: Int) = !note.rows[r].isNullOrBlank() || note.strokes.any { it.row == r }

    fun longPress(row: Int) {
        if (row < 0) return
        val hasInk = note.strokes.any { !it.shape && it.row == row }
        if (note.rows[row].isNullOrBlank() && !hasInk) return
        rowMenu = row
    }

    // (After the local functions it calls: Kotlin needs those declared first.)
    BackHandler {
        if (editing != null) {
            stopEdit(save = true)
        } else if (rowMenu != null) {
            rowMenu = null
        } else {
            onBack()
        }
    }

    // Text mode: recognize a moment after the writing stops.
    LaunchedEffect(lastInk, mode) {
        if (mode == 1 && lastInk > 0) {
            delay(1200)
            recognize()
        }
    }

    val finishCb by rememberUpdatedState(::finish)
    val longPressCb by rememberUpdatedState(::longPress)
    val tapRowCb by rememberUpdatedState(::tapRow)
    val moveRowCb by rememberUpdatedState(::moveRow)
    val hasContentCb by rememberUpdatedState(::rowHasContent)
    val modeNow by rememberUpdatedState(mode)
    val editingNow by rememberUpdatedState(editing)
    val startEditCb by rememberUpdatedState(::startEdit)
    val stopEditCb by rememberUpdatedState(::stopEdit)

    // A line being dragged: which one, and where the finger is (view pixels).
    var dragFrom by remember { mutableStateOf<Int?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }

    // Keep the line being typed on in view, above the keyboard.
    LaunchedEffect(editing) {
        val r = editing ?: return@LaunchedEffect
        val top = (HEADER + r * ROW) * density
        if (top < scrollPx || top + ROW * density > scrollPx + viewH * 0.45f) {
            scrollPx = (top - 24f * density).coerceAtLeast(0f)
        }
    }

    // How far the page can scroll: a few empty rows past the last thing written.
    val lastRow = max(note.rows.keys.maxOrNull() ?: 0, note.strokes.maxOfOrNull { rowAt(it.box.b) } ?: 0)
    val pageDp = HEADER + (lastRow + 8) * ROW
    val maxScroll = max(0f, pageDp * density - viewH)
    val maxScrollNow by rememberUpdatedState(maxScroll)

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        // Tag line, Newton-ish: the mode and the actions, as words.
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionText("‹ notes", pal.muted) {
                stopEdit(save = true)
                onBack()
            }
            Spacer(Modifier.weight(1f))
            TokenPicker("", listOf("type", "write", "ink"), mode) {
                mode = it
                p.edit().putInt("mode", it).apply()
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            val r = rowMenu
            val gap = 20.dp
            if (r == null) {
                ActionText("recognize", if (Hand.ready) pal.ink else pal.muted) { recognize() }
                Spacer(Modifier.width(gap))
                ActionText("undo", if (canUndo) pal.ink else pal.muted) { undo() }
                Spacer(Modifier.width(gap))
                ActionText("share", pal.ink) {
                    val t = note.text()
                    if (t.isBlank()) message = "Nothing typed yet. Recognize the handwriting first." else shareText(ctx, t)
                }
            } else {
                val t = note.rows[r].orEmpty()
                ActionText("edit", pal.accent) {
                    startEdit(r)
                    rowMenu = null
                }
                if (note.strokes.any { !it.shape && it.row == r }) {
                    Spacer(Modifier.width(gap))
                    ActionText("recognize") {
                        recognize(setOf(r))
                        rowMenu = null
                    }
                }
                if (t.isNotBlank()) {
                    Spacer(Modifier.width(gap))
                    ActionText("assist") {
                        message = assist(ctx, t)
                        rowMenu = null
                    }
                    Spacer(Modifier.width(gap))
                    ActionText("copy") {
                        copyText(ctx, t)
                        rowMenu = null
                    }
                }
                Spacer(Modifier.width(gap))
                ActionText("delete", pal.muted) {
                    snapshot()
                    note.rows.remove(r)
                    note.strokes.removeAll { it.row == r }
                    remap { x -> if (x > r) x - 1 else x }   // close the gap
                    Notes.save(note)
                    rowMenu = null
                }
                Spacer(Modifier.weight(1f))
                ActionText("×", pal.muted) { rowMenu = null }
            }
        }
        if (rowMenu != null) {
            Row(Modifier.padding(horizontal = 16.dp)) {
                Hint("To move this line, press and hold it, then drag up or down.")
            }
        }
        if (!Hand.ready && mode == 1) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Hint(
                    when {
                        Hand.status == "downloading" -> "Downloading handwriting recognition (about 20 MB)…"
                        Hand.status == "checking" -> "Checking handwriting recognition…"
                        Hand.status == "missing" -> "Write mode needs a one-time download of about 20 MB. It then works offline."
                        else -> Hand.status
                    },
                    pal.accent
                )
            }
            if (Hand.status == "missing" || Hand.status.startsWith("download failed")) {
                Row(Modifier.padding(horizontal = 16.dp)) {
                    ActionText("download", pal.accent) { Hand.download() }
                }
            }
        }
        message?.let {
            Row(Modifier.padding(horizontal = 16.dp)) {
                Hint(it, pal.accent)
                Spacer(Modifier.width(12.dp))
                ActionText("ok", pal.muted) { message = null }
            }
        }
        Hairline()

        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .onSizeChanged { viewH = it.height }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            rowMenu = null
                            fun toPage(o: Offset) = Pt(o.x / density, (o.y + scrollPx) / density, System.currentTimeMillis())
                            live.clear()
                            live.add(toPage(down.position))
                            val slop = viewConfiguration.touchSlop
                            // First: is this a tap (dot), a stroke, a two-finger scroll, or a long press?
                            val kind = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                var k = -1
                                while (k < 0) {
                                    val ev = awaitPointerEvent()
                                    val pressed = ev.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        k = 2
                                    } else if (pressed.isEmpty()) {
                                        k = 0
                                    } else {
                                        val c = pressed[0]
                                        live.add(toPage(c.position))
                                        c.consume()
                                        if ((c.position - down.position).getDistance() > slop) k = 1
                                    }
                                }
                                k
                            }
                            when (kind) {
                                null -> {
                                    // Long press: the line lights up and its menu shows at once (with a buzz).
                                    // Keep holding and move up or down to drag it; let go to use the menu.
                                    live.clear()
                                    val row = rowAt((down.position.y + scrollPx) / density)
                                    val canDrag = row >= 0 && hasContentCb(row)
                                    // If another line is being typed on, save it now: line numbers may change.
                                    val wasEditing = editingNow != null
                                    if (canDrag) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (wasEditing) stopEditCb(true)
                                        longPressCb(row)
                                    }
                                    val dragSlop = 20f * density   // a little wobble while holding isn't a drag
                                    var dragging = false
                                    var lastY = down.position.y
                                    do {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.pressed }
                                        if (c != null) {
                                            lastY = c.position.y
                                            if (canDrag && !dragging && kotlin.math.abs(lastY - down.position.y) > dragSlop) {
                                                dragging = true
                                                dragFrom = row
                                                rowMenu = null
                                            }
                                            if (dragging) {
                                                // Near the top or bottom edge, scroll along.
                                                val edge = 48f * density
                                                if (lastY < edge) scrollPx = (scrollPx - 12f * density).coerceAtLeast(0f)
                                                if (lastY > size.height - edge) scrollPx = (scrollPx + 12f * density).coerceAtMost(maxScrollNow + ROW * density)
                                                dragY = lastY
                                            }
                                        }
                                        ev.changes.forEach { it.consume() }
                                    } while (ev.changes.any { it.pressed })
                                    var landed = row
                                    if (dragging) {
                                        val to = dropRow(row, (lastY + scrollPx) / density)
                                        dragFrom = null
                                        if (to != row) {
                                            moveRowCb(row, to)
                                            landed = to
                                        } else {
                                            longPressCb(row)
                                        }
                                    }
                                    // Typing carries on, on the line just held (wherever it went).
                                    if (canDrag && wasEditing) {
                                        rowMenu = null
                                        startEditCb(landed)
                                    }
                                }
                                0 -> {
                                    if (modeNow == 0) {
                                        tapRowCb(rowAt((down.position.y + scrollPx) / density))
                                    } else {
                                        finishCb(live.toList())
                                    }
                                    live.clear()
                                }
                                else -> {
                                    // In type mode one finger scrolls, since there's no ink to draw.
                                    var scrolling = kind == 2 || modeNow == 0
                                    if (scrolling) live.clear()
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val pressed = ev.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) break
                                        if (scrolling || pressed.size >= 2) {
                                            if (!scrolling) live.clear()
                                            scrolling = true
                                            val dy = pressed.map { it.positionChange().y }.average().toFloat()
                                            scrollPx = (scrollPx - dy).coerceIn(0f, maxScrollNow)
                                            ev.changes.forEach { it.consume() }
                                        } else {
                                            val c = pressed[0]
                                            live.add(toPage(c.position))
                                            c.consume()
                                        }
                                    }
                                    if (!scrolling) finishCb(live.toList())
                                    live.clear()
                                }
                            }
                        }
                    }
            ) {
                val d = density
                val sy = scrollPx
                val first = max(0, rowAt(sy / d))
                val last = ceil(((sy + size.height) / d - HEADER) / ROW).toInt()

                for (r in first..last) {
                    val y = (HEADER + (r + 1) * ROW) * d - sy
                    drawLine(pal.hair, Offset(0f, y), Offset(size.width, y), 1f)
                }
                val dateLay = tm.measure(AnnotatedString(dateText), dateStyle)
                drawText(dateLay, topLeft = Offset(MARGIN * d, 22f * d - sy))

                val maxW = (size.width - 2 * MARGIN * d).toInt().coerceAtLeast(1)
                note.rows.forEach { (r, t) ->
                    if (r in first..last && t.isNotBlank()) {
                        val lay = tm.measure(
                            AnnotatedString(t), textStyle,
                            overflow = TextOverflow.Ellipsis, maxLines = 1,
                            constraints = Constraints(maxWidth = maxW),
                        )
                        val base = (HEADER + (r + 1) * ROW - 9f) * d - sy
                        drawText(lay, topLeft = Offset(MARGIN * d, base - lay.firstBaseline))
                    }
                }
                (rowMenu ?: editing)?.let { r ->
                    val top = (HEADER + r * ROW) * d - sy
                    drawRect(pal.accent.copy(alpha = 0.08f), Offset(0f, top), Size(size.width, ROW * d))
                    drawLine(pal.accent, Offset(0f, top + ROW * d), Offset(size.width, top + ROW * d), 2f * d)
                }
                dragFrom?.let { from ->
                    val fromTop = (HEADER + from * ROW) * d - sy
                    drawRect(pal.hair.copy(alpha = 0.5f), Offset(0f, fromTop), Size(size.width, ROW * d))
                    // The gap it will drop into (none if that's where it already is), and the line
                    // itself following the finger.
                    val gap = dropGap((dragY + sy) / d)
                    if (gap != from && gap != from + 1) {
                        val ty = (HEADER + gap * ROW) * d - sy
                        drawLine(pal.accent, Offset(0f, ty), Offset(size.width, ty), 3f * d)
                    }
                    val t = note.rows[from]
                    if (!t.isNullOrBlank()) {
                        val lay = tm.measure(
                            AnnotatedString(t), textStyle.copy(color = pal.accent),
                            overflow = TextOverflow.Ellipsis, maxLines = 1,
                            constraints = Constraints(maxWidth = maxW),
                        )
                        drawText(lay, topLeft = Offset(MARGIN * d, dragY - lay.size.height / 2f))
                    }
                }

                val pen = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                withTransform({
                    translate(0f, -sy)
                    scale(d, d, pivot = Offset.Zero)
                }) {
                    val from = dragFrom
                    note.strokes.forEach { s ->
                        if (from != null && s.row == from) {
                            val dy = (dragY + sy) / d - (HEADER + (from + 0.5f) * ROW)
                            translate(0f, dy) { drawPath(s.path, pal.accent, style = pen) }
                        } else {
                            drawPath(s.path, pal.ink, style = pen)
                        }
                    }
                    if (live.isNotEmpty()) drawPath(pathOf(live.toList(), smooth = true), pal.ink, style = pen)
                }
            }

            editing?.let { r ->
                RowEditor(
                    field = editField,
                    onField = { editField = it },
                    nextLine = mode == 0,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    onDone = { next ->
                        val typed = editField.text.isNotBlank()
                        stopEdit(save = true)
                        if (next && typed) {
                            // Like a text editor: Enter makes room for a new line below.
                            if (lastUsedRow() > r) {
                                remap { x -> if (x > r) x + 1 else x }
                                Notes.save(note)
                            }
                            startEdit(r + 1)
                        }
                    },
                    onCancel = { stopEdit(save = false) },
                )
            }
        }
    }
}

/** Type or fix a line's text. */
@Composable
fun RowEditor(
    field: TextFieldValue,
    onField: (TextFieldValue) -> Unit,
    nextLine: Boolean,
    modifier: Modifier,
    onDone: (Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val pal = LocalPal.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(modifier.fillMaxWidth().background(pal.paper).padding(horizontal = 16.dp)) {
        Hairline()
        BasicTextField(
            value = field,
            onValueChange = onField,
            singleLine = true,
            textStyle = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, color = pal.ink),
            cursorBrush = SolidColor(pal.accent),
            // In type mode the keyboard's Enter goes on to the next line; an empty line finishes.
            keyboardOptions = KeyboardOptions(imeAction = if (nextLine) ImeAction.Next else ImeAction.Done),
            keyboardActions = KeyboardActions(
                onNext = { onDone(true) },
                onDone = { onDone(false) },
            ),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).padding(vertical = 12.dp)
        )
        Row {
            ActionText("done", pal.accent) { onDone(false) }
            Spacer(Modifier.width(24.dp))
            ActionText("cancel", pal.muted) { onCancel() }
        }
    }
}
