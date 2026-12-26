package com.markbolding.pixelcal

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("pixelcal", Context.MODE_PRIVATE)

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

@Composable
fun TokenPicker(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val pal = LocalPal.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        options.forEachIndexed { i, label ->
            val sel = i == selected
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (sel) pal.ink else pal.muted,
                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                textDecoration = if (sel) TextDecoration.Underline else null,
                modifier = Modifier.clickable { onSelect(i) }.padding(horizontal = 8.dp, vertical = 8.dp)
            )
        }
    }
}

// ===========================================================================
// Activity: theme, permission, and a refresh tick whenever the calendar changes
// ===========================================================================

class MainActivity : ComponentActivity() {
    private val changes = mutableIntStateOf(0)

    /** A day asked for from another app, such as mbHome's "cal fri" command. */
    private var asked by mutableStateOf<LocalDate?>(null)

    private fun takeAsked(i: Intent) {
        if (i.action != ACTION_SHOW_DAY) return
        val d = try {
            LocalDate.parse(i.getStringExtra("day").orEmpty())
        } catch (e: DateTimeException) {
            return
        }
        if (d.year in 1970..2199) asked = d
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeAsked(intent)
    }

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            changes.intValue++
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = prefs(this)
        // Not when Android rebuilds the screen or reopens it from recents.
        if (savedInstanceState == null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            takeAsked(intent)
        }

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
                        App(themeMode, dark, changes.intValue, asked, onAsked = { asked = null }) { m ->
                            themeMode = m
                            prefs.edit().putInt("theme", m).apply()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        changes.intValue++
        if (hasCalendar(this)) {
            try {
                contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
            } catch (e: SecurityException) {
            }
        }
    }

    override fun onPause() {
        super.onPause()
        contentResolver.unregisterContentObserver(observer)
    }
}

fun hasCalendar(ctx: Context): Boolean =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

/** Hand an event to the Calendar app, which does the editing; mbCal only reads. */
fun openInCalendar(ctx: Context, e: Ev) {
    val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)
    val i = Intent(Intent.ACTION_VIEW, uri)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        ctx.startActivity(i)
    } catch (x: Exception) {
    }
}

// ===========================================================================
// The app
// ===========================================================================

/** Sent by mbHome's "cal fri" command, with the date in the "day" extra. */
const val ACTION_SHOW_DAY = "com.markbolding.action.SHOW_DAY"

const val DAY = 0
const val WEEK = 1
const val MONTH = 2
const val YEAR = 3

@Composable
fun App(themeMode: Int, dark: Boolean, changes: Int, asked: LocalDate?, onAsked: () -> Unit, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val prefs = remember { prefs(ctx) }

    var granted by remember { mutableStateOf(hasCalendar(ctx)) }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        refused = !it
    }
    LaunchedEffect(changes) { granted = hasCalendar(ctx) }
    if (!granted) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
            Text("Calendar", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(16.dp))
            Text(
                "mbCal shows the calendars already synced to this phone, Google and any others. " +
                    "It only reads them; editing stays in the Calendar app.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(12.dp))
            ActionText("allow calendar access", pal.accent) { ask.launch(Manifest.permission.READ_CALENDAR) }
            if (refused) {
                // After two refusals Android stops asking, so the switch has to be flipped in Settings.
                Hint("If no question appeared, turn on Calendars in mbCal's settings: Permissions, Calendar, Allow.")
                ActionText("open mbCal settings", pal.accent) {
                    val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(android.net.Uri.fromParts("package", ctx.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        ctx.startActivity(i)
                    } catch (x: Exception) {
                    }
                }
            }
        }
        return
    }

    var view by remember { mutableIntStateOf(prefs.getInt("view", WEEK)) }
    var anchor by remember { mutableStateOf(LocalDate.now()) }
    var hidden by remember { mutableStateOf(prefs.getStringSet("hidden", emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()) }
    var picking by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Ev?>(null) }
    var trail by remember { mutableStateOf(listOf<Int>()) }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Starts over on every return to the app (changes goes up in onResume): the phone may have slept
    // through the wait, and would otherwise show the old time, or yesterday, until it ran out.
    LaunchedEffect(changes) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000L - now % 30_000L)
        }
    }
    // A new day: keep "today" honest if the app was left open overnight.
    val todayDate = msToDate(now)
    var lastToday by remember { mutableStateOf(todayDate) }
    LaunchedEffect(todayDate) {
        if (anchor == lastToday) anchor = todayDate
        lastToday = todayDate
    }

    val range: Pair<LocalDate, LocalDate> = when (view) {
        DAY -> anchor to anchor.plusDays(1)
        WEEK -> weekStart(anchor).let { it to it.plusDays(7) }
        MONTH -> gridStart(YearMonth.from(anchor)).let { it to it.plusDays(42) }
        else -> LocalDate.of(anchor.year, 1, 1).let { it to it.plusYears(1) }
    }
    var evs by remember { mutableStateOf<List<Ev>>(emptyList()) }
    LaunchedEffect(range, hidden, changes) {
        evs = withContext(Dispatchers.IO) { Cal.events(ctx, range.first.startMs(), range.second.startMs(), hidden) }
    }

    fun step(dir: Int) {
        anchor = when (view) {
            DAY -> anchor.plusDays(dir.toLong())
            WEEK -> anchor.plusWeeks(dir.toLong())
            MONTH -> anchor.plusMonths(dir.toLong())
            else -> anchor.plusYears(dir.toLong())
        }
    }
    fun setView(v: Int) {
        view = v
        prefs.edit().putInt("view", v).apply()
    }
    // Tapping into a day or month remembers where you came from, so Back returns there.
    fun drill(v: Int, d: LocalDate) {
        trail = trail + view
        anchor = d
        setView(v)
    }
    fun pick(v: Int) {
        trail = emptyList()
        setView(v)
    }

    // A day asked for from another app. Back goes to the usual view, which stays the saved one.
    LaunchedEffect(asked) {
        val d = asked ?: return@LaunchedEffect
        picking = false
        selected = null
        if (view != DAY) trail = listOf(view)
        anchor = d
        view = DAY
        onAsked()
    }

    BackHandler(enabled = selected != null || picking || trail.isNotEmpty() || view == DAY) {
        when {
            selected != null -> selected = null
            picking -> picking = false
            trail.isNotEmpty() -> {
                setView(trail.last())
                trail = trail.dropLast(1)
            }
            else -> setView(WEEK)
        }
    }

    if (picking) {
        CalendarPicker(hidden, onToggle = { id ->
            hidden = if (id in hidden) hidden - id else hidden + id
            prefs.edit().putStringSet("hidden", hidden.map { it.toString() }.toSet()).apply()
        }) { picking = false }
        return
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
            // Title row: where we are, and the way back to today.
            Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    titleFor(view, anchor),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable { anchor = todayDate },
                )
                ActionText("‹", pal.muted) { step(-1) }
                val isNow = when (view) {
                    DAY -> anchor == todayDate
                    WEEK -> weekStart(anchor) == weekStart(todayDate)
                    MONTH -> YearMonth.from(anchor) == YearMonth.from(todayDate)
                    else -> anchor.year == todayDate.year
                }
                ActionText("today", if (isNow) pal.muted else pal.accent) { anchor = todayDate }
                ActionText("›", pal.muted) { step(1) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TokenPicker(listOf("day", "week", "month", "year"), view) { pick(it) }
                Spacer(Modifier.weight(1f))
                ActionText("cals", pal.muted) { picking = true }
                val label = when (themeMode) {
                    1 -> "○"
                    2 -> "●"
                    else -> "◐"
                }
                ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
            }
            Summary(view, anchor, evs, now)
            Hairline()
            Spacer(Modifier.height(4.dp))

            val density = androidx.compose.ui.platform.LocalDensity.current.density
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(view, anchor) {
                        var total = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { total = 0f },
                            onDragEnd = {
                                if (total > 80 * density) step(-1)
                                else if (total < -80 * density) step(1)
                            },
                        ) { change, dx ->
                            total += dx
                            change.consume()
                        }
                    }
            ) {
                when (view) {
                    DAY -> key(anchor) { DayView(anchor, evs, now, dark) { selected = it } }
                    WEEK -> WeekView(weekStart(anchor), evs, now, dark, onDay = { drill(DAY, it) }) { selected = it }
                    MONTH -> MonthView(YearMonth.from(anchor), evs, now) { drill(DAY, it) }
                    else -> YearView(anchor.year, evs, now, onMonth = { drill(MONTH, it) }) { drill(DAY, it) }
                }
            }
        }

        selected?.let { e ->
            Box(
                Modifier.fillMaxSize().background(pal.ink.copy(alpha = 0.08f)).clickable { selected = null },
                contentAlignment = Alignment.BottomCenter,
            ) {
                EventCard(e, onOpen = { openInCalendar(ctx, e) }) { selected = null }
            }
        }
    }
}

fun titleFor(view: Int, d: LocalDate): String = when (view) {
    DAY -> d.format(DateTimeFormatter.ofPattern("EEEE, MMMM d"))
    WEEK -> {
        val a = weekStart(d)
        val b = a.plusDays(6)
        if (a.month == b.month) a.format(DateTimeFormatter.ofPattern("MMMM d")) + "–" + b.dayOfMonth
        else a.format(DateTimeFormatter.ofPattern("MMM d")) + " – " + b.format(DateTimeFormatter.ofPattern("MMM d"))
    }
    MONTH -> d.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
    else -> d.year.toString()
}

/** One line of plain numbers under the title: how full the period is. */
@Composable
fun Summary(view: Int, anchor: LocalDate, evs: List<Ev>, now: Long) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val days = when (view) {
        DAY -> listOf(anchor)
        WEEK -> (0 until 7).map { weekStart(anchor).plusDays(it.toLong()) }
        MONTH -> YearMonth.from(anchor).let { m -> (1..m.lengthOfMonth()).map { m.atDay(it) } }
        else -> LocalDate.of(anchor.year, 1, 1).let { a -> (0 until a.lengthOfYear()).map { a.plusDays(it.toLong()) } }
    }
    val (count, busyMs) = remember(evs, days.first(), days.size) {
        val byDay = bucket(evs, days.first(), days.size)
        val n = byDay.values.flatten().distinctBy { it.id to it.begin }.size
        n to days.sumOf { d -> busySpans(byDay[d] ?: emptyList(), d).sumOf { it.second - it.first } }
    }
    val text = buildString {
        append(if (count == 1) "1 event" else "$count events")
        if (busyMs > 0) append("  ·  ${durText(busyMs)} booked")
        if (view == DAY && anchor == msToDate(now)) {
            val next = evs.filter { !it.allDay && !it.declined && it.begin > now }.minByOrNull { it.begin }
            val current = evs.firstOrNull { !it.allDay && !it.declined && it.begin <= now && it.end > now }
            when {
                current != null -> append("  ·  now: ${current.title}, until ${clockText(ctx, current.end)}")
                next != null && msToDate(next.begin) == anchor -> append("  ·  next in ${durText(next.begin - now)}")
            }
        }
    }
    Text(
        text,
        style = Num.copy(fontSize = 13.sp),
        color = pal.muted,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
    )
}

/** An event's particulars, from the bottom of the screen. */
@Composable
fun EventCard(e: Ev, onOpen: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val whenText = remember(e) {
        val d0 = msToDate(e.begin)
        val dayFmt = DateTimeFormatter.ofPattern("EEE, MMM d")
        if (e.allDay) {
            val last = msToDate(e.end - 1)
            if (last == d0) d0.format(dayFmt) + "  ·  all day"
            else d0.format(dayFmt) + " – " + last.format(dayFmt) + "  ·  all day"
        } else {
            val d1 = msToDate(e.end - 1)
            val a = d0.format(dayFmt) + "  ·  " + clockText(ctx, e.begin)
            val b = if (d1 == d0) clockText(ctx, e.end) else d1.format(dayFmt) + " " + clockText(ctx, e.end)
            "$a – $b  (${durText(e.end - e.begin)})"
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(pal.paper)
            .pointerInput(Unit) { detectTapGestures { } }
            .navigationBarsPadding()
            .heightIn(max = 460.dp)
    ) {
        Hairline()
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(Color(e.color)))
                Spacer(Modifier.width(10.dp))
                Text(
                    e.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    textDecoration = if (e.declined) TextDecoration.LineThrough else null,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(whenText, style = Num.copy(fontSize = 15.sp))
            if (e.location.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(e.location, style = MaterialTheme.typography.bodyLarge)
            }
            Hint(e.calName + if (e.declined) "  ·  declined" else "")
            if (e.description.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(e.description.trim(), style = MaterialTheme.typography.bodyMedium, color = pal.ink, maxLines = 12, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            Row {
                ActionText("open in Calendar", pal.accent, onOpen)
                Spacer(Modifier.width(16.dp))
                ActionText("close", pal.muted, onClose)
            }
        }
    }
}

/** Which calendars to show, and switching sync on for ones the phone isn't downloading. */
@Composable
fun CalendarPicker(hidden: Set<Long>, onToggle: (Long) -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    var cals by remember { mutableStateOf<List<CalInfo>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<CalInfo?>(null) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(reload) { cals = withContext(Dispatchers.IO) { Cal.calendars(ctx) } }

    fun syncNow(c: CalInfo) {
        note = if (turnOnSync(ctx, c)) "Syncing ${c.name}. Its events appear once the phone has downloaded them."
        else "Couldn't switch on ${c.name}. Try the Calendar app's settings."
        reload++
    }
    val askWrite = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val c = pending
        pending = null
        if (!ok) {
            note = "Needs permission to switch sync on. mbCal still never changes events."
        } else if (c != null) {
            syncNow(c)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Calendars", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            ActionText("done", pal.accent, onDone)
        }
        Hint("Tap to show or hide. Tap one marked not synced to have the phone download it.")
        if (note.isNotEmpty()) Hint(note, pal.accent)
        Spacer(Modifier.height(8.dp))
        LazyColumn {
            var lastAccount = ""
            cals.forEach { c ->
                if (c.account != lastAccount) {
                    lastAccount = c.account
                    item(key = "a:" + c.account) {
                        Column {
                            Spacer(Modifier.height(12.dp))
                            Hint(c.account)
                            Hairline()
                        }
                    }
                }
                item(key = c.id) {
                    val on = c.synced && c.id !in hidden
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                when {
                                    c.synced -> onToggle(c.id)
                                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_CALENDAR) ==
                                        PackageManager.PERMISSION_GRANTED -> syncNow(c)
                                    else -> {
                                        pending = c
                                        askWrite.launch(Manifest.permission.WRITE_CALENDAR)
                                    }
                                }
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(12.dp).background(if (on) Color(c.color) else pal.hair))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            c.name, style = MaterialTheme.typography.bodyLarge,
                            color = if (on) pal.ink else pal.muted,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            when {
                                !c.synced -> "not synced"
                                on -> "shown"
                                else -> "hidden"
                            },
                            style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic,
                            color = if (c.synced) pal.muted else pal.accent,
                        )
                    }
                }
            }
        }
    }
}
