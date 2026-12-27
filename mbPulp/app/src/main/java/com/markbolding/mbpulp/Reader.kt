package com.markbolding.mbpulp

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext

/** Where to go: a section, then a block and pixels into it, or the block with an id. Not a data class, so going to the same place twice still goes. */
private class Place(val section: Int, val block: Int = 0, val offset: Int = 0, val id: String? = null)

private class Section(
    val index: Int, val blocks: List<Block>, val sizes: Map<String, Pair<Int, Int>>, val state: LazyListState,
    private val epub: Epub,
) {
    /** The chapters that start in this section, with the block each one starts at. */
    val starts: List<Pair<Chapter, Int>> = epub.chapters.filter { it.section == index }.map { it to blockOf(it.id) }.sortedBy { it.second }
    private val earlier = epub.chapters.lastOrNull { it.section < index }

    fun blockOf(id: String?): Int = if (id == null) 0 else blocks.indexOfFirst { id in it.ids }.coerceAtLeast(0)

    /** The chapter you're in. At the very end it's the last one on the screen, which may be too short to reach the top. */
    fun chapter(): Chapter? {
        val atEnd = state.canScrollBackward && !state.canScrollForward
        val at = if (atEnd) state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 else state.firstVisibleItemIndex
        return starts.lastOrNull { it.second <= at }?.first ?: earlier
    }

    private val before = IntArray(blocks.size + 1).also { a ->
        blocks.forEachIndexed { i, b -> a[i + 1] = a[i] + b.weight }
    }

    /** How far through the book the top of the screen is, by amount of text. */
    fun percent(): Int = epub.percent(index, part())

    private fun part(): Float {
        if (!state.canScrollForward) return if (state.canScrollBackward || blocks.isEmpty()) 1f else 0f
        val top = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index < blocks.size } ?: return 0f
        val into = if (top.size > 0) (-top.offset).coerceIn(0, top.size).toFloat() / top.size else 0f
        return ((before[top.index] + into * blocks[top.index].weight) / before.last()).coerceIn(0f, 1f)
    }
}

private val PAGES = listOf("auto", "paper", "sepia", "night")

@OptIn(FlowPreview::class)
@Composable
fun Reader(id: String, page: Int, onPage: (Int) -> Unit, onClose: (problem: String?) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val prefs = remember { prefs(ctx) }
    val close by rememberUpdatedState(onClose)

    var epub by remember { mutableStateOf<Epub?>(null) }
    var section by remember { mutableStateOf<Section?>(null) }
    var going by remember {
        val b = Library.books.value.first { it.id == id }
        mutableStateOf(Place(b.section, b.block, b.offset))
    }
    var size by remember { mutableIntStateOf(prefs.getInt("size", 19)) }
    var sans by remember { mutableStateOf(prefs.getBoolean("sans", false)) }
    var settings by remember { mutableStateOf(false) }
    var contents by remember { mutableStateOf(false) }
    // The way back after following a link inside the book, such as a footnote.
    var returns by remember { mutableStateOf(listOf<Place>()) }

    LaunchedEffect(Unit) {
        try {
            epub = withContext(Dispatchers.IO) { Epub(Library.file(ctx, id)) }
        } catch (e: EpubException) {
            close(e.message)
        }
    }
    DisposableEffect(epub) {
        val e = epub
        onDispose { e?.close() }
    }

    fun keepPlace() {
        val s = section ?: return
        Library.keepPlace(
            ctx, id, s.index, s.state.firstVisibleItemIndex, s.state.firstVisibleItemScrollOffset,
            s.chapter()?.label.orEmpty(), s.percent(),
        )
    }

    LaunchedEffect(epub, going) {
        val e = epub ?: return@LaunchedEffect
        val to = going.let { Place(it.section.coerceIn(0, e.spine.size - 1), it.block, it.offset, it.id) }
        val now = section
        if (now != null && now.index == to.section) {
            val at = if (to.id != null) now.blockOf(to.id) else to.block
            now.state.scrollToItem(at, to.offset)
            return@LaunchedEffect
        }
        try {
            section = withContext(Dispatchers.IO) {
                val blocks = e.section(to.section)
                val sizes = blocks.filterIsInstance<Block.Picture>().map { it.path }.distinct().associateWith { measure(e, it) }
                val at = to.id?.let { x -> blocks.indexOfFirst { x in it.ids }.coerceAtLeast(0) } ?: to.block
                Section(to.section, blocks, sizes, LazyListState(at.coerceIn(0, maxOf(0, blocks.size - 1)), to.offset), e)
            }
        } catch (x: kotlinx.coroutines.CancellationException) {
            throw x
        } catch (x: Exception) {
            close(x.message ?: "This section couldn't be read.")
        }
    }

    val s = section
    LaunchedEffect(s) {
        if (s == null) return@LaunchedEffect
        snapshotFlow { s.state.firstVisibleItemIndex to s.state.firstVisibleItemScrollOffset }
            .debounce(400L)
            .collect { keepPlace() }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watch = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) keepPlace() }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }

    fun go(to: Place) {
        contents = false
        going = to
    }

    fun follow(link: String) {
        val e = epub ?: return
        if (link.startsWith("http", ignoreCase = true)) return browse(ctx, link)
        val at = e.spine.indexOf(link.substringBeforeLast('#'))
        if (at < 0) return
        section?.let { returns = returns + Place(it.index, it.state.firstVisibleItemIndex, it.state.firstVisibleItemScrollOffset) }
        going = Place(at, id = link.substringAfterLast('#').ifEmpty { null })
    }

    fun leave() {
        keepPlace()
        close(null)
    }

    BackHandler {
        when {
            contents -> contents = false
            settings -> settings = false
            returns.isNotEmpty() -> {
                val to = returns.last()
                returns = returns.dropLast(1)
                go(to)
            }
            else -> leave()
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionText("‹ shelf", pal.muted) { leave() }
            Text(
                epub?.title.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            ActionText("Aa", if (settings) pal.accent else pal.muted) { settings = !settings }
        }
        Hairline()
        if (settings) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                fun resize(by: Int) {
                    size = (size + by).coerceIn(14, 30)
                    prefs.edit().putInt("size", size).apply()
                }
                ActionText("smaller", if (size > 14) pal.ink else pal.hair) { resize(-1) }
                Text("$size", style = Num.copy(fontSize = 15.sp), color = pal.muted)
                ActionText("larger", if (size < 30) pal.ink else pal.hair) { resize(1) }
                Spacer(Modifier.weight(1f))
                for (f in listOf(false, true)) Choice(if (f) "sans" else "serif", sans == f) {
                    sans = f
                    prefs.edit().putBoolean("sans", f).apply()
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                PAGES.forEachIndexed { i, name -> Choice(name, page == i) { onPage(i) } }
            }
            Hairline()
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val e = epub
            if (e != null && s != null) {
                if (contents) Contents(e.chapters, s.chapter()) {
                    returns = emptyList()
                    go(Place(it.section, id = it.id))
                } else key(s) {
                    PageText(e, s, size, if (sans) FontFamily.SansSerif else FontFamily.Serif, ::follow)
                }
            }
        }

        Hairline()
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            val e = epub
            val first = s == null || (s.index == 0 && !s.state.canScrollBackward)
            val last = s == null || e == null || (s.index == e.spine.size - 1 && !s.state.canScrollForward)

            // To the start of this chapter, or of the one before if you're already there.
            fun back() {
                if (s == null || e == null || first) return
                returns = emptyList()
                val at = s.state.firstVisibleItemIndex
                val inside = s.state.firstVisibleItemScrollOffset > 0
                val here = s.starts.lastOrNull { it.second < at || it.second == at && inside }
                when {
                    here != null -> go(Place(s.index, here.second))
                    at > 0 || inside -> go(Place(s.index))
                    else -> go(Place(s.index - 1, id = e.chapters.lastOrNull { it.section == s.index - 1 }?.id))
                }
            }

            // To the next chapter in this section, or on to the next section, which may carry on the same chapter.
            fun on() {
                if (s == null || e == null || last) return
                returns = emptyList()
                val next = if (!s.state.canScrollForward) null else s.starts.firstOrNull { it.second > s.state.firstVisibleItemIndex }
                when {
                    next != null -> go(Place(s.index, next.second))
                    s.index < e.spine.size - 1 -> go(Place(s.index + 1))
                    else -> go(Place(s.index, s.blocks.size - 1))
                }
            }

            ActionText("‹ prev", if (first) pal.hair else pal.ink) { back() }
            Column(
                Modifier.weight(1f).clickable { contents = !contents }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (s != null) {
                    val chapter by remember(s) { derivedStateOf { s.chapter()?.label } }
                    val percent by remember(s) { derivedStateOf { s.percent() } }
                    Text(
                        chapter ?: "contents",
                        style = MaterialTheme.typography.bodyMedium,
                        textDecoration = TextDecoration.Underline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("$percent%", style = Num.copy(fontSize = 12.sp), color = pal.muted)
                }
            }
            ActionText("next ›", if (last) pal.hair else pal.ink) { on() }
        }
    }
}

@Composable
private fun Choice(label: String, on: Boolean, onClick: () -> Unit) {
    val pal = LocalPal.current
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge,
        color = if (on) pal.ink else pal.muted,
        textDecoration = if (on) TextDecoration.Underline else null,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
    )
}

@Composable
private fun Contents(chapters: List<Chapter>, current: Chapter?, onGo: (Chapter) -> Unit) {
    val pal = LocalPal.current
    val at = chapters.indexOf(current)
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        state = rememberLazyListState((at - 3).coerceAtLeast(0)),
    ) {
        itemsIndexed(chapters) { i, c ->
            Column(Modifier.clickable { onGo(c) }) {
                Text(
                    c.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (i == at) pal.accent else pal.ink,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp),
                )
                Hairline()
            }
        }
    }
}

// ===========================================================================
// The page
// ===========================================================================

@Composable
private fun PageText(epub: Epub, s: Section, size: Int, font: FontFamily, onLink: (String) -> Unit) {
    val pal = LocalPal.current
    val follow by rememberUpdatedState(onLink)
    SelectionContainer {
        LazyColumn(
            Modifier.fillMaxHeight().widthIn(max = 640.dp).fillMaxWidth(),
            state = s.state,
            contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 72.dp),
        ) {
            // The space above the text is part of the first block. As padding, it would show the end of the
            // last chapter above the heading of the next.
            itemsIndexed(s.blocks) { i, b ->
                Column(if (i == 0) Modifier.padding(top = 20.dp) else Modifier) { when (b) {
                    is Block.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 18.dp)) { Hairline() }
                    is Block.Picture -> Picture(epub, b, s.sizes[b.path])
                    is Block.Words -> {
                        val text = remember(b, pal) { styled(b, pal.muted) { follow(it) } }
                        val scale = when (b.heading) {
                            0 -> 1f
                            1 -> 1.6f
                            2 -> 1.35f
                            3 -> 1.15f
                            else -> 1f
                        }
                        Text(
                            text,
                            style = TextStyle(
                                fontFamily = if (b.pre) FontFamily.Monospace else font,
                                fontSize = (size * scale * if (b.pre) 0.85f else 1f).sp,
                                lineHeight = if (b.heading > 0) 1.2.em else 1.55.em,
                                fontWeight = if (b.heading > 0) FontWeight.SemiBold else FontWeight.Normal,
                                color = pal.ink,
                            ),
                            modifier = Modifier.fillMaxWidth().padding(
                                start = (18 * b.indent.coerceAtMost(4)).dp,
                                top = if (b.heading > 0 && i > 0) (size * 1.2f).dp else 0.dp,
                                bottom = (size * if (b.heading > 0) 0.6f else 0.9f).dp,
                            ),
                        )
                    }
                } }
            }
        }
    }
}

private fun styled(b: Block.Words, linkColor: Color, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    append(b.text)
    for (m in b.spans) {
        val style = when (m.mark) {
            Mark.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
            Mark.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
            Mark.MONO -> SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.9.em)
            Mark.SUP -> SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = 0.7.em)
            Mark.SUB -> SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = 0.7.em)
            Mark.SMALL -> SpanStyle(fontSize = 0.85.em)
            Mark.LINK -> null
        }
        if (style != null) addStyle(style, m.start, m.end)
        val to = m.link
        if (to != null) addLink(
            LinkAnnotation.Clickable(
                to,
                TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
            ) { onLink(to) },
            m.start, m.end,
        )
    }
}

/** A picture's width and height in its own pixels, or 0 by 0 if it can't be drawn (an SVG, say). */
private fun measure(epub: Epub, path: String): Pair<Int, Int> {
    val bytes = try {
        epub.bytes(path)
    } catch (e: Exception) {
        null
    } ?: return 0 to 0
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else 0 to 0
}

@Composable
private fun Picture(epub: Epub, b: Block.Picture, dims: Pair<Int, Int>?) {
    val (w, h) = dims ?: (0 to 0)
    if (w == 0 || h == 0) {
        if (b.alt.isNotBlank()) Hint(b.alt)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        // Book pictures are sized for a screen of about 160 dots an inch, so one of their pixels is one dp.
        val width = minOf(w.dp, maxWidth)
        val pixels = with(LocalDensity.current) { width.roundToPx() }
        val bitmap by produceState<ImageBitmap?>(null, b.path, pixels) {
            value = withContext(Dispatchers.IO) {
                try {
                    val bytes = epub.bytes(b.path)!!
                    // Load no more than twice what's needed.
                    var sample = 1
                    while (w / (sample * 2) >= pixels) sample *= 2
                    val o = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)?.asImageBitmap()
                } catch (e: Exception) {
                    null
                }
            }
        }
        // The space is kept from the start, so nothing jumps when the picture arrives.
        Box(Modifier.width(width).aspectRatio(w.toFloat() / h)) {
            bitmap?.let { Image(it, b.alt.ifBlank { null }, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
    }
}
