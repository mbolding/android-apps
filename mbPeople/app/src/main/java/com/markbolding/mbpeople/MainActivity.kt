package com.markbolding.mbpeople

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("mbpeople", Context.MODE_PRIVATE)

data class Pal(val paper: Color, val ink: Color, val muted: Color, val hair: Color, val accent: Color)

val LightPal = Pal(
    paper = Color(0xFFFFFFF8), ink = Color(0xFF111111), muted = Color(0xFF77756C),
    hair = Color(0xFFD9D6CA), accent = Color(0xFFC21F1F),
)

val DarkPal = Pal(
    paper = Color(0xFF151515), ink = Color(0xFFE8E6DF), muted = Color(0xFF8E8C85),
    hair = Color(0xFF3A3936), accent = Color(0xFFFF6B5E),
)

val LocalPal = staticCompositionLocalOf { LightPal }

val Num = TextStyle(fontFamily = FontFamily.Serif, fontFeatureSettings = "lnum, tnum")

fun serifTypography(): Typography {
    val t = Typography()
    fun s(x: TextStyle) = x.copy(fontFamily = FontFamily.Serif)
    return Typography(
        displayLarge = s(t.displayLarge), displayMedium = s(t.displayMedium), displaySmall = s(t.displaySmall),
        headlineLarge = s(t.headlineLarge), headlineMedium = s(t.headlineMedium), headlineSmall = s(t.headlineSmall),
        titleLarge = s(t.titleLarge), titleMedium = s(t.titleMedium), titleSmall = s(t.titleSmall),
        bodyLarge = s(t.bodyLarge), bodyMedium = s(t.bodyMedium), bodySmall = s(t.bodySmall),
        labelLarge = s(t.labelLarge), labelMedium = s(t.labelMedium), labelSmall = s(t.labelSmall),
    )
}

@Composable
fun Hairline() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(LocalPal.current.hair))
}

@Composable
fun ActionText(label: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp)
    )
}

@Composable
fun Hint(text: String, color: Color = LocalPal.current.muted) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontStyle = FontStyle.Italic,
        color = color,
        modifier = Modifier.padding(vertical = 3.dp)
    )
}

// ===========================================================================
// Activity
// ===========================================================================

class MainActivity : ComponentActivity() {
    /** Counts returns to the app, so a permission given in Settings and the passing days are noticed. */
    private val resumes = mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumes.intValue++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = prefs(this)

        setContent {
            var themeMode by remember { mutableIntStateOf(prefs.getInt("theme", 0)) }
            val dark = when (themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            val pal = if (dark) DarkPal else LightPal
            val typo = remember { serifTypography() }
            val scheme = if (dark) {
                darkColorScheme(background = pal.paper, surface = pal.paper, onBackground = pal.ink, onSurface = pal.ink)
            } else {
                lightColorScheme(background = pal.paper, surface = pal.paper, onBackground = pal.ink, onSurface = pal.ink)
            }
            CompositionLocalProvider(LocalPal provides pal) {
                MaterialTheme(colorScheme = scheme, typography = typo) {
                    Surface(Modifier.fillMaxSize(), color = pal.paper, contentColor = pal.ink) {
                        PeopleScreen(themeMode, resumes.intValue) { m ->
                            themeMode = m
                            prefs.edit().putInt("theme", m).apply()
                        }
                    }
                }
            }
        }
    }
}

// ===========================================================================
// The page
// ===========================================================================

@Composable
fun PeopleScreen(themeMode: Int, resumes: Int, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val focus = LocalFocusManager.current
    val page = remember { Page(ctx) }

    var asked by remember { mutableIntStateOf(0) }
    val allowed = remember(resumes, asked) { People.allowed(ctx) }
    val now = remember(resumes) { System.currentTimeMillis() }

    // Contacts are read again whenever an account changes them.
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(allowed) {
        val watch = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                changes++
            }
        }
        if (allowed) ctx.contentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, watch)
        onDispose { ctx.contentResolver.unregisterContentObserver(watch) }
    }

    var people by remember { mutableStateOf<List<Person>?>(null) }
    var marks by remember { mutableStateOf<Map<String, Mark>>(emptyMap()) }
    var ready by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(allowed, changes) {
        if (!allowed) return@LaunchedEffect
        if (people != null) delay(1500L)   // a sync makes many small changes, wait for a pause
        try {
            if (!ready) {
                marks = withContext(Dispatchers.IO) { page.read() }
                ready = true
            }
            val all = withContext(Dispatchers.IO) { People.load(ctx) }
            val before = marks
            val after = withContext(Dispatchers.IO) { page.follow(before, all) }
            // Anything done while that ran wins; the next change will catch up.
            if (marks === before && after != before) {
                marks = after
                page.write(after)
            }
            people = all
            problem = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = "Couldn't read: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // Typing must never wait. The line is read here only through [typing] and in the field and results
    // themselves, so a key press doesn't redraw the page, and the searching is done off the main thread.
    val lineState = remember { mutableStateOf("") }
    val typing by remember { derivedStateOf { lineState.value.isNotBlank() } }
    val anything by remember { derivedStateOf { lineState.value.isNotEmpty() } }
    var open by remember { mutableStateOf<String?>(null) }
    var writing by remember { mutableStateOf(false) }
    var showing by remember { mutableStateOf("") }   // "help", "sources" or nothing
    var say by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val here = remember { FocusRequester() }
    var bringUp by remember { mutableStateOf<String?>(null) }

    fun change(p: Person, f: (Mark) -> Mark) {
        if (!ready) return
        val m = f(marks[p.key] ?: Mark(p.key, p.id, 0L, false, ""))
        marks = if (m.last == 0L && !m.pinned && m.note.isBlank()) marks - p.key else marks + (p.key to m)
        try {
            page.write(marks)
        } catch (e: Exception) {
            say = "Couldn't save that: ${e.message}"
        }
    }

    fun use(p: Person) = change(p) { it.copy(last = System.currentTimeMillis()) }

    fun start(i: Intent) {
        try {
            ctx.startActivity(i)
        } catch (e: ActivityNotFoundException) {
            say = "Nothing on the phone handles that."
        }
    }

    fun editor(p: Person) = Intent(Intent.ACTION_EDIT)
        .setDataAndType(People.uri(p), ContactsContract.Contacts.CONTENT_ITEM_TYPE)
        .putExtra("finishActivityOnSaveCompleted", true)

    /** A number or address, filled in for the phone's contact editor. */
    fun Intent.holding(bit: String): Intent = when {
        bit.isEmpty() -> this
        bit.contains('@') -> putExtra(ContactsContract.Intents.Insert.EMAIL, bit)
        else -> putExtra(ContactsContract.Intents.Insert.PHONE, bit)
    }

    /** Opens the phone's own app with everything filled in. You still press call, send or save. */
    fun reach(a: Act) {
        val p = a.person
        if (p == null) {
            if (a.verb == Verb.NEW) start(
                Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
                    .putExtra(ContactsContract.Intents.Insert.NAME, a.name)
                    .putExtra("finishActivityOnSaveCompleted", true)
                    .holding(a.to)
                    .apply { if (a.text.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.JOB_TITLE, a.text) }
            )
            return
        }
        if (a.verb == Verb.OFF) {
            change(p) { it.copy(last = 0L, pinned = false) }
            say = "${p.name} is off the page. Still in your contacts."
            return
        }
        use(p)
        when (a.verb) {
            Verb.CALL -> start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", a.to, null)))
            Verb.TEXT -> start(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", a.to, null)).putExtra("sms_body", a.text))
            Verb.MAIL -> start(
                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(a.to, "@") + if (a.text.isEmpty()) "" else "?subject=" + Uri.encode(a.text)))
            )
            Verb.NOTE -> change(p) { it.copy(note = listOf(it.note, a.text).filter { n -> n.isNotBlank() }.joinToString("\n")) }
            Verb.MAP -> start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.to.replace('\n', ' ')))))
            Verb.WEB -> start(Intent(Intent.ACTION_VIEW, Uri.parse(if (a.to.contains("://")) a.to else "https://${a.to}")))
            // Android shows its own "copied" note.
            Verb.COPY -> ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mbPeople", a.to))
            Verb.SHARE -> start(
                Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, asText(p)), null)
            )
            Verb.PIN -> change(p) { it.copy(pinned = true) }
            Verb.UNPIN -> change(p) { it.copy(pinned = false) }
            Verb.EDIT -> start(editor(p))
            Verb.ADD -> start(editor(p).holding(a.to))
            Verb.OFF, Verb.NEW -> {}
        }
    }

    /** Back to the page, with [p]'s card open if there is one. */
    fun show(p: Person?) {
        lineState.value = ""
        showing = ""
        writing = false
        open = p?.key
        bringUp = p?.key
        focus.clearFocus()
    }

    fun run(a: Act) {
        say = null
        reach(a)
        show(if (a.verb == Verb.OFF) null else a.person)
    }

    fun pick(h: Hit) {
        use(h.person)
        show(h.person)
    }

    val everyone = people.orEmpty()
    val from = remember(people) { sources(people.orEmpty()).size }
    val finder = remember(people, marks, now) { Finder(people.orEmpty(), marks, now) }
    // The last answer stays up until the next is ready. A key pressed meanwhile drops the search under way.
    val answer = remember { mutableStateOf(Answer(blank = true)) }
    LaunchedEffect(finder) {
        snapshotFlow { lineState.value }.collectLatest { l ->
            answer.value = withContext(Dispatchers.Default) { finder.answer(l) }
        }
    }
    val onIt = remember(people, marks, now) {
        people.orEmpty().mapNotNull { p -> marks[p.key]?.takeIf { onPage(it, now) }?.let { p to it } }
            .sortedWith(compareBy({ !it.second.pinned }, { -it.second.last }))
    }
    LaunchedEffect(bringUp, onIt) {
        val i = onIt.indexOfFirst { it.first.key == bringUp }
        if (i >= 0) {
            list.scrollToItem(i)
            bringUp = null
        }
    }

    BackHandler(enabled = anything || open != null || showing.isNotEmpty()) {
        when {
            anything -> lineState.value = ""
            writing -> writing = false
            showing.isNotEmpty() -> showing = ""
            else -> open = null
        }
        say = null
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("People", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (allowed) ActionText("?", pal.muted) {
                lineState.value = ""
                say = null
                showing = if (showing == "help") "" else "help"
            }
            ActionText(if (themeMode == 1) "○" else if (themeMode == 2) "●" else "◐", pal.muted) { onTheme((themeMode + 1) % 3) }
        }
        Hairline()

        if (!allowed) {
            Ask { asked++ }
            return@Column
        }

        LineField(lineState, here, onType = { say = null }) {
            // Worked out afresh, in case the answer on screen is a letter behind.
            val latest = finder.answer(lineState.value)
            val a = latest.acts.firstOrNull()
            val h = latest.hits.firstOrNull()
            if (a != null) run(a) else if (h != null) pick(h)
        }
        Hairline()
        (say ?: problem)?.let { Hint(it, pal.accent) }

        if (typing) {
            Results(answer, people == null, Modifier.weight(1f), onRun = { run(it) }, onPick = { pick(it) })
        } else if (showing == "help") {
            Help(Modifier.weight(1f)) { start ->
                lineState.value = start
                here.requestFocus()
            }
        } else if (showing == "sources") {
            SourcesPage(everyone, Modifier.weight(1f))
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
                items(onIt, key = { it.first.key }) { (p, m) ->
                    Column(Modifier.fillMaxWidth()) {
                        NameRow(p.name, lerp(pal.ink, pal.muted, faded(m, now)), if (m.pinned) "pinned" else ago(m.last, now)) {
                            open = if (open == p.key) null else p.key
                            writing = false
                            say = null
                        }
                        if (open == p.key) {
                            PersonCard(
                                p, m, writing,
                                onReach = { verb, to -> reach(Act(verb, p, to)) },
                                onPin = { change(p) { it.copy(pinned = !it.pinned, last = System.currentTimeMillis()) } },
                                onWrite = { writing = it },
                                onNote = { t ->
                                    change(p) { it.copy(note = t.trim()) }
                                    writing = false
                                },
                                onEdit = { start(editor(p)) },
                                onOff = {
                                    change(p) { it.copy(last = 0L, pinned = false) }
                                    open = null
                                    say = "${p.name} is off the page. Still in your contacts."
                                },
                            )
                        }
                    }
                }
                if (people != null && onIt.isEmpty()) item {
                    Column(Modifier.padding(top = 24.dp)) {
                        Text("Nobody here yet.", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(8.dp))
                        Hint("Find someone above, by name or by anything in their details, and they'll stay on this page.")
                        Hint("Leave them alone for six months and they fade off it. Pin the ones who shouldn't.")
                    }
                }
            }
        }

        // The foot of the page: everyone you aren't looking at.
        Hairline()
        val foot = when {
            people == null -> if (problem == null) "reading your contacts…" else ""
            showing == "sources" -> "back to the page"
            else -> "${everyone.size - onIt.size} more out of sight, from ${if (from == 1) "1 source" else "$from sources"}"
        }
        Text(
            foot,
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = pal.muted,
            modifier = Modifier.fillMaxWidth().clickable(enabled = people != null) {
                lineState.value = ""
                say = null
                focus.clearFocus()
                showing = if (showing == "sources") "" else "sources"
            }.padding(vertical = 14.dp),
        )
    }
}

/** The line you type on. It alone redraws as you type. Its cursor is kept at the end when something else fills it in. */
@Composable
fun LineField(line: MutableState<String>, here: FocusRequester, onType: () -> Unit, onGo: () -> Unit) {
    val pal = LocalPal.current
    val big = MaterialTheme.typography.titleLarge
    var field by remember { mutableStateOf(TextFieldValue(line.value)) }
    if (field.text != line.value) field = TextFieldValue(line.value, TextRange(line.value.length))
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        if (line.value.isEmpty()) Text("find anyone", style = big, fontStyle = FontStyle.Italic, color = pal.muted)
        BasicTextField(
            value = field,
            onValueChange = {
                val typed = it.text != field.text
                field = it
                line.value = it.text
                if (typed) onType()
            },
            singleLine = true,
            textStyle = big.copy(color = pal.ink),
            cursorBrush = SolidColor(pal.accent),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Go
            ),
            keyboardActions = KeyboardActions(onGo = { onGo() }),
            modifier = Modifier.fillMaxWidth().focusRequester(here),
        )
    }
}

/** What the typed line comes to: things to do first, then people. */
@Composable
fun Results(answer: State<Answer>, reading: Boolean, modifier: Modifier, onRun: (Act) -> Unit, onPick: (Hit) -> Unit) {
    val pal = LocalPal.current
    val now = answer.value
    LazyColumn(modifier.fillMaxWidth()) {
        itemsIndexed(now.acts) { i, a ->
            Column(Modifier.fillMaxWidth().clickable { onRun(a) }) {
                Text(
                    a.describe,
                    style = MaterialTheme.typography.titleMedium.copy(textDecoration = TextDecoration.Underline),
                    color = if (i == 0) pal.accent else pal.ink,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                Hairline()
            }
        }
        if (now.say != null) item { Hint(now.say) }
        items(now.hits.take(40)) { h ->
            NameRow(h.person.name, pal.ink, h.why ?: h.person.best(Kind.WORK)?.value ?: "") { onPick(h) }
        }
        item {
            when {
                reading -> Hint("Reading your contacts…")
                now.hits.size > 40 -> Hint("and ${now.hits.size - 40} more")
                now.hits.isEmpty() && now.acts.isEmpty() && now.say == null && !now.blank -> Hint("Nobody by that name, or with that in their details.")
            }
        }
    }
}

/** Before contacts are allowed: what the app wants and why. */
@Composable
fun Ask(onAnswer: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refused = !ok
        onAnswer()
    }
    Column(Modifier.padding(top = 24.dp)) {
        Text("This page starts empty. Look someone up and they stay on it.", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(8.dp))
        Text("To find anyone, it needs to read your contacts. It can't change them, and nothing leaves the phone.", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(12.dp))
        ActionText("allow contacts", pal.accent) { ask.launch(Manifest.permission.READ_CONTACTS) }
        if (refused) {
            Hint("Android won't ask again after two refusals. You can still allow it under Permissions in the app's settings.")
            ActionText("open settings", pal.ink) {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
            }
        }
    }
}

@Composable
fun NameRow(name: String, ink: Color, aside: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 11.dp)) {
            Text(name, style = MaterialTheme.typography.titleLarge, color = ink, modifier = Modifier.weight(1f).alignByBaseline())
            if (aside.isNotEmpty()) Text(
                aside.replace('\n', ' '),
                style = Num.copy(fontSize = 14.sp),
                color = LocalPal.current.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp).widthIn(max = 170.dp).alignByBaseline(),
            )
        }
        Hairline()
    }
}

/** Everything known about someone, each line with the accounts it came from. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PersonCard(
    p: Person, m: Mark, writing: Boolean,
    onReach: (Verb, String) -> Unit, onPin: () -> Unit,
    onWrite: (Boolean) -> Unit, onNote: (String) -> Unit, onEdit: () -> Unit, onOff: () -> Unit,
) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 4.dp)) {
        p.facts.forEach { f ->
            val from = f.sources.joinToString(" and ")
            FactRow(f.value, if (f.label.isEmpty()) from else "${f.label}, $from") {
                when (f.kind) {
                    Kind.PHONE -> {
                        ActionText("call", pal.accent) { onReach(Verb.CALL, f.value) }
                        ActionText("text", pal.accent) { onReach(Verb.TEXT, f.value) }
                    }
                    Kind.EMAIL -> ActionText("mail", pal.accent) { onReach(Verb.MAIL, f.value) }
                    Kind.ADDRESS -> ActionText("map", pal.accent) { onReach(Verb.MAP, f.value) }
                    Kind.WEB -> ActionText("open", pal.accent) { onReach(Verb.WEB, f.value) }
                    else -> {}
                }
            }
        }
        if (p.facts.isEmpty()) Hint("Only a name, from ${p.sources.joinToString(" and ")}.")
        if (writing) {
            // The cursor starts at the end, ready to add to the note.
            var text by remember { mutableStateOf(TextFieldValue(m.note, TextRange(m.note.length))) }
            val here = remember { FocusRequester() }
            LaunchedEffect(Unit) { here.requestFocus() }
            // Keep save and cancel above the keyboard, as it opens and as the note grows.
            val whole = remember { BringIntoViewRequester() }
            val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
            LaunchedEffect(keyboard, text.text) { whole.bringIntoView() }
            Column(Modifier.fillMaxWidth().bringIntoViewRequester(whole).padding(vertical = 8.dp)) {
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = pal.ink),
                    cursorBrush = SolidColor(pal.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().focusRequester(here),
                )
                Hairline()
                Row {
                    ActionText("save", pal.accent) { onNote(text.text) }
                    ActionText("cancel", pal.muted) { onWrite(false) }
                }
            }
        } else if (m.note.isNotBlank()) {
            FactRow(m.note, "your note, kept in this app") {}
        }
        FlowActions {
            ActionText(if (m.pinned) "unpin" else "pin", pal.ink, onPin)
            if (!writing) ActionText(if (m.note.isBlank()) "add a note" else "edit note", pal.ink) { onWrite(true) }
            ActionText("edit in Contacts", pal.ink, onEdit)
            ActionText("off the page", pal.muted, onOff)
        }
    }
    Hairline()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlowActions(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().offset(x = (-6).dp)) { content() }
}

/** A value, what it is and where it's from, and what you can do with it. Hold it to copy. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FactRow(value: String, about: String, actions: @Composable RowScope.() -> Unit) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).combinedClickable(
                onLongClickLabel = "copy",
                onLongClick = {
                    // Android shows its own "copied" note.
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mbPeople", value))
                },
                onClick = {},
            )
        ) {
            Text(value, style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "lnum, tnum"))
            Hint(about)
        }
        actions()
    }
}

/** Where contacts come from: one line for each account. */
@Composable
fun SourcesPage(people: List<Person>, modifier: Modifier) {
    val pal = LocalPal.current
    val all = remember(people) { sources(people) }
    val most = all.maxOfOrNull { it.people } ?: 1
    val shared = people.count { it.sources.size > 1 }
    LazyColumn(modifier.fillMaxWidth()) {
        item {
            Column(Modifier.padding(top = 18.dp, bottom = 6.dp)) {
                Text("Where your ${people.size} contacts come from", style = MaterialTheme.typography.bodyLarge)
                Hint(if (shared == 1) "1 person is in more than one place, shown here as one." else "$shared people are in more than one place, each shown here as one.")
            }
        }
        items(all) { s ->
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(s.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).alignByBaseline())
                    Text("${s.people}", style = Num.copy(fontSize = 18.sp), modifier = Modifier.alignByBaseline())
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth(s.people.toFloat() / most).height(2.dp).background(pal.ink))
                Hint("${s.only} nowhere else")
            }
        }
    }
}

/** An example to show, what it does, and what tapping it types. */
private class Tip(val example: String, val does: String, val types: String)

private val HELP = listOf(
    "Find" to listOf(
        Tip("dana", "by name, or plumber, or 555 0142: anything in their details or your notes", ""),
        Tip("birthdays", "whose is next", "birthdays"),
        Tip("starred", "people starred in Contacts", "starred"),
        Tip("pinned", "people pinned here", "pinned"),
        Tip("notes", "people you've kept a note on", "notes"),
        Tip("from google", "everyone from one account", "from "),
    ),
    "Reach" to listOf(
        Tip("call dana", "the phone app, number ready, or just c dana", "call "),
        Tip("text dana running late", "a text, ready to send, or t dana", "text "),
        Tip("mail dana lunch friday", "an email with that subject, or m dana", "mail "),
        Tip("map dana", "where they live or work", "map "),
        Tip("web dana", "their web page", "web "),
        Tip("copy dana", "a number, email or address", "copy "),
        Tip("share dana", "their details as plain text", "share "),
    ),
    "Keep" to listOf(
        Tip("dana: likes walnuts", "a note, kept in this app", ""),
        Tip("pin dana", "always on the page, unpin to undo", "pin "),
        Tip("off dana", "off the page, still in your contacts", "off "),
    ),
    "Change, in the phone's own Contacts" to listOf(
        Tip("dana 205 555 0199", "add a number or an email, you press save", ""),
        Tip("new sam ortiz 205 555 0111 roofer", "a new person, you press save", "new "),
        Tip("edit dana", "everything else", "edit "),
    ),
)

/** Everything you can type. Tap one to start it. */
@Composable
fun Help(modifier: Modifier, onStart: (String) -> Unit) {
    LazyColumn(modifier.fillMaxWidth()) {
        HELP.forEach { (title, tips) ->
            item { Hint(title, LocalPal.current.accent) }
            items(tips) { t ->
                Column(Modifier.fillMaxWidth().clickable(enabled = t.types.isNotEmpty()) { onStart(t.types) }.padding(vertical = 5.dp)) {
                    Text(t.example, style = MaterialTheme.typography.titleMedium)
                    Hint(t.does)
                }
            }
        }
        item { Hint("Tap one to start it. The line in red is what Go does. You always press call, send or save yourself. Hold a number or address on a card to copy it.") }
    }
}
