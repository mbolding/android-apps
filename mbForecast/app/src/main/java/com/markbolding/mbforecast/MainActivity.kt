package com.markbolding.mbforecast

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.sqrt

// ===========================================================================
// Shared look
// ===========================================================================

fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("mbforecast", Context.MODE_PRIVATE)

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
// Activity
// ===========================================================================

class MainActivity : ComponentActivity() {
    private val resumes = mutableIntStateOf(0)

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
                        App(themeMode, resumes.intValue) { m ->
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
        resumes.intValue++
    }
}

// ===========================================================================
// The app
// ===========================================================================

val DAY_NAME: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE MMM d")
val DAY_LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, MMMM d")
val MONTH_NAME: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy")
val WEEKDAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE")
val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a")
val BIRMINGHAM: ZoneId = ZoneId.of("America/Chicago")

val PERIODS = listOf("month" to 30L, "3 months" to 91L, "year" to 365L)

fun ahead(lead: Int) = if (lead == 1) "a day ahead" else "$lead days ahead"
fun out(lead: Int) = if (lead == 1) "1 day out" else "$lead days out"
fun inches(hundredths: Int): String = String.format(java.util.Locale.US, "%.2f", hundredths / 100.0)

@Composable
fun App(themeMode: Int, resumes: Int, onTheme: (Int) -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val prefs = remember { prefs(ctx) }

    var log by remember { mutableStateOf<Log?>(null) }
    var status by remember { mutableStateOf("") }
    var asked by remember { mutableIntStateOf(0) }
    var handled by remember { mutableIntStateOf(0) }
    LaunchedEffect(resumes, asked) {
        if (log == null) log = withContext(Dispatchers.IO) { Store.load(ctx) }
        val now = System.currentTimeMillis()
        val byHand = asked != handled
        handled = asked
        // ("checked2" since 0.2, so an update from 0.1 fetches at once and gets the sky.)
        // The forecast is only reissued every few hours, so opening the app again soon doesn't fetch.
        if (!byHand && now - prefs.getLong("checked2", 0) in 0 until 60 * 60_000L) return@LaunchedEffect
        status = "looking for new forecasts…"
        try {
            val last = prefs.getString("checkedDay", null)?.let { LocalDate.parse(it) }
            val day = standardNow().toLocalDate()
            log = withContext(Dispatchers.IO) {
                Store.update(ctx, last) { left -> status = if (left > 3) "catching up, $left days to go…" else "looking for new forecasts…" }
            }
            prefs.edit().putLong("checked2", now).putString("checkedDay", day.toString()).apply()
            status = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log = withContext(Dispatchers.IO) { Store.load(ctx) }
            status = "Couldn't reach the archive, so this is what was saved. Tap refresh to try again."
        }
    }

    var tab by remember { mutableIntStateOf(prefs.getInt("page", 0)) }
    var lead by remember { mutableIntStateOf(prefs.getInt("lead", 1)) }
    var period by remember { mutableIntStateOf(prefs.getInt("period", 2)) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Forecast v. fact", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            ActionText("refresh", pal.muted) { asked++ }
            ActionText(when (themeMode) { 1 -> "○"; 2 -> "●"; else -> "◐" }, pal.muted) { onTheme((themeMode + 1) % 3) }
        }
        Row(Modifier.offset(x = (-8).dp)) {
            TokenPicker(listOf("next", "rain", "days"), tab) { i ->
                tab = i
                prefs.edit().putInt("page", i).apply()
            }
        }
        Hairline()
        if (status.isNotEmpty()) Hint(status)
        val l = log
        if (l == null) {
            Hint("Reading the log…")
        } else {
            val since = l.actuals.lastKey().minusDays(PERIODS[period].second)
            val pickLead: (Int) -> Unit = { n ->
                lead = n
                prefs.edit().putInt("lead", n).apply()
            }
            val pickers: @Composable () -> Unit = {
                Pickers(lead, pickLead, period) { p ->
                    period = p
                    prefs.edit().putInt("period", p).apply()
                }
            }
            when (tab) {
                0 -> NextPage(l)
                1 -> RainPage(l, lead, since, pickers)
                else -> DaysPage(l)
            }
        }
    }
}

@Composable
fun LeadPicker(lead: Int, onLead: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("days ahead", style = MaterialTheme.typography.bodyMedium, color = LocalPal.current.muted, modifier = Modifier.width(84.dp))
        TokenPicker((1..7).map { it.toString() }, lead - 1) { onLead(it + 1) }
    }
}

@Composable
fun Pickers(lead: Int, onLead: (Int) -> Unit, period: Int, onPeriod: (Int) -> Unit) {
    Column {
        LeadPicker(lead, onLead)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("the past", style = MaterialTheme.typography.bodyMedium, color = LocalPal.current.muted, modifier = Modifier.width(84.dp))
            TokenPicker(PERIODS.map { it.first }, period, onPeriod)
        }
    }
}

@Composable
fun Head(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
}

@Composable
fun Say(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 3.dp))
}

@Composable
fun RowScope.IconCell(icon: Icon?, night: Boolean, text: String, weight: Float, color: Color = Color.Unspecified, bold: Boolean = false) {
    Row(Modifier.weight(weight).padding(vertical = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        WeatherIcon(icon, night)
        Text(text, style = Num, fontSize = 15.sp, color = color, fontWeight = if (bold) FontWeight.SemiBold else null, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 4.dp))
    }
}

/** A forecast's icon and chance of rain, the chance padded so the icons line up. */
@Composable
fun RowScope.ChanceCell(sky: Sky?, chance: Int?, night: Boolean, weight: Float) =
    IconCell(forecastIcon(sky, chance), night, (chance?.let { "$it%" } ?: "–").padStart(4, '\u2007'), weight)

@Composable
fun RowScope.Cell(text: String, weight: Float, color: Color = Color.Unspecified, bold: Boolean = false, end: Boolean = true) {
    Text(
        text, style = Num, fontSize = 15.sp, color = color, fontWeight = if (bold) FontWeight.SemiBold else null,
        textAlign = if (end) TextAlign.End else TextAlign.Start, modifier = Modifier.weight(weight).padding(vertical = 5.dp),
    )
}

// ===========================================================================
// Next: the forecast out now, with its own record beside it
// ===========================================================================

/** The days still ahead in a forecast. Today counts until this evening's forecast is out. */
fun comingDays(evening: LocalDate, e: Evening, today: LocalDate): List<Pair<LocalDate, Vals>> =
    e.days.toSortedMap().filterKeys { it > today || (it == today && evening < today) }.toList()

@Composable
fun NextPage(log: Log) {
    val pal = LocalPal.current
    val (evening, e) = log.forecasts.lastEntry()!!.let { it.key to it.value }
    val today = standardNow().toLocalDate()
    val since = log.actuals.lastKey().minusDays(365)
    val rows = remember(log, today) {
        comingDays(evening, e, today).map { (d, v) ->
            val ps = pairs(log, (d.toEpochDay() - evening.toEpochDay()).toInt(), since)
            Triple(d, v, usualMiss(ps) { it.high } to usualMiss(ps) { it.low })
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Hint("The forecast from ${e.issued.atOffset(ZoneOffset.UTC).atZoneSameInstant(BIRMINGHAM).format(CLOCK)}.")
        if (rows.isEmpty()) {
            Hint("This forecast has run out. Tap refresh when you're online.")
            return@Column
        }
        Row(Modifier.fillMaxWidth()) {
            Cell("", 1.35f)
            Cell("low", 1f, pal.muted)
            Cell("high", 1f, pal.muted)
            Cell("night", 1.2f, pal.muted)
            Cell("day", 1.2f, pal.muted)
        }
        Hairline()
        rows.forEach { (d, v, usual) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Cell(d.format(DAY_NAME), 1.35f, end = false)
                Cell(v.low?.let { "$it ±${usual.second ?: "?"}" } ?: "–", 1f)
                Cell(v.high?.let { "$it ±${usual.first ?: "?"}" } ?: "–", 1f)
                ChanceCell(v.nightSky, v.night, true, 1.2f)
                ChanceCell(v.daySky, v.day, false, 1.2f)
            }
            Hairline()
        }
        Hint("The percent is the chance of rain. A rain, storm or snow icon means $WET_FROM% or more, otherwise it's just the sky.")
        Hint("± is how close forecasts that far ahead came, 8 times in 10 over the past year. Night is the night before, ending that morning.")
        Credits()
    }
}

@Composable
fun Credits() {
    Hint("Forecasts and readings: National Weather Service, Birmingham. Archive: Iowa Environmental Mesonet, Iowa State University.")
    Spacer(Modifier.height(24.dp))
}

// ===========================================================================
// Rain: what's coming, the last few days, and whether their chances can be trusted
// ===========================================================================

@Composable
fun RainPage(log: Log, lead: Int, since: LocalDate, pickers: @Composable () -> Unit) {
    val pal = LocalPal.current
    val today = standardNow().toLocalDate()
    val (evening, e) = log.forecasts.lastEntry()!!.let { it.key to it.value }
    val coming = comingDays(evening, e, today)
    val all = remember(log, lead, since) { chances(pairs(log, lead, since)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Head("Coming up")
        if (coming.isEmpty()) Hint("The saved forecast has run out. Tap refresh when you're online.")
        else {
            RainHeader()
            coming.forEach { (d, v) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Cell(d.format(DAY_NAME), 1.2f, end = false)
                    ChanceBar(v.nightSky, v.night, true, 1f)
                    ChanceBar(v.daySky, v.day, false, 1f)
                }
                Hairline()
            }
            Hint("Night is the night before, ending that morning.")
        }

        Head("The last few days")
        RainHeader()
        for (n in 0L..4L) {
            val d = today.minusDays(n)
            val said = log.forecasts[d.minusDays(1)]?.days?.get(d)
            val was = log.actuals[d]
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Cell(if (n == 0L) "Today" else d.format(DAY_NAME), 1.2f, end = false)
                SaidWas(said?.night, was?.night, was?.nightSky, true, n == 0L, 1f)
                SaidWas(said?.day, was?.day, was?.daySky, false, n == 0L, 1f)
            }
            Hairline()
        }
        Hint("The chance they gave the evening before, then what fell at the airport, with its sky.")

        Head("Can you trust their chances?")
        pickers()
        val c = all.filter { it.said in 20..60 && it.n >= ENOUGH }.maxByOrNull { if (it.said == 30) Int.MAX_VALUE else it.n }
        if (c != null) Say("When they said ${c.said}%, ${ahead(lead)}, it rained ${c.wet} of ${c.n} times, or ${Math.round(c.share * 100)} in 100.")
        else Say("No chance of rain came up often enough here to judge by itself. Pick a longer stretch for a fairer picture.")
        if (all.isNotEmpty()) {
            RainChart(all)
            Hint(
                "Across: the chance they gave. Up: how often it rained. Dots on the diagonal are a perfect record. " +
                    "The thin line is how far luck alone could move a dot, and red is probably more than luck."
            )
        }
        Hint("Rain means 0.01 inch or more at the airport, which is what the forecast is for. A summer storm can miss it and hit your yard, or the other way round.")
        Credits()
    }
}

@Composable
fun RainHeader() {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth()) {
        Cell("", 1.2f)
        Cell("night", 1f, pal.muted)
        Cell("day", 1f, pal.muted)
    }
    Hairline()
}

/** A chance of rain as a number with a bar of that length under it. */
@Composable
fun RowScope.ChanceBar(sky: Sky?, chance: Int?, night: Boolean, weight: Float) {
    val pal = LocalPal.current
    Column(Modifier.weight(weight).padding(start = 20.dp, top = 5.dp, bottom = 7.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            WeatherIcon(forecastIcon(sky, chance), night)
            Text(
                (chance?.let { "$it%" } ?: "–").padStart(4, '\u2007'), style = Num, fontSize = 15.sp,
                color = if ((chance ?: 0) == 0) pal.muted else pal.ink, modifier = Modifier.padding(start = 4.dp),
            )
        }
        Spacer(Modifier.height(3.dp))
        Box(Modifier.fillMaxWidth().height(3.dp), contentAlignment = Alignment.CenterEnd) {
            if (chance != null && chance > 0) Box(Modifier.fillMaxWidth(chance / 100f).height(3.dp).background(pal.ink))
        }
    }
}

@Composable
fun RowScope.SaidWas(said: Int?, was: Int?, sky: Sky?, night: Boolean, today: Boolean, weight: Float) {
    val pal = LocalPal.current
    Column(Modifier.weight(weight).padding(vertical = 5.dp)) {
        Text("said ${said?.let { "$it%" } ?: "–"}", style = Num, fontSize = 13.sp, color = pal.muted, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            WeatherIcon(actualIcon(sky, was), night)
            Text(
                fell(was, today), style = Num, fontSize = 15.sp, textAlign = TextAlign.End, modifier = Modifier.width(58.dp),
                color = if (was == null) pal.muted else pal.ink, fontWeight = if ((was ?: 0) > 0) FontWeight.SemiBold else null,
            )
        }
    }
}

fun fell(was: Int?, notYet: Boolean) = when {
    was == null -> if (notYet) "later" else "no data"
    was == 0 -> "dry"
    else -> "${inches(was)} in"
}

@Composable
fun RainChart(chances: List<Chance>) {
    val pal = LocalPal.current
    val measure = rememberTextMeasurer()
    val label = Num.copy(fontSize = 12.sp, color = pal.muted)
    Canvas(
        Modifier.fillMaxWidth().widthIn(max = 420.dp).height(270.dp).semantics {
            contentDescription = "How often it rained for each chance they gave: " +
                chances.joinToString { "${it.said}%, ${it.wet} of ${it.n}" }
        }
    ) {
        val left = 40.dp.toPx()
        val right = size.width - 12.dp.toPx()
        val base = size.height - 22.dp.toPx()
        val head = 10.dp.toPx()
        fun x(v: Double) = left + ((right - left) * v).toFloat()
        fun y(v: Double) = base - ((base - head) * v).toFloat()
        drawLine(pal.hair, Offset(left, base), Offset(right, base), 1.dp.toPx())
        drawLine(pal.hair, Offset(left, base), Offset(left, head), 1.dp.toPx())
        drawLine(pal.muted, Offset(x(0.0), y(0.0)), Offset(x(1.0), y(1.0)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        for (v in listOf(0, 50, 100)) {
            val t = measure.measure("$v%", label)
            drawText(t, topLeft = Offset((x(v / 100.0) - t.size.width / 2).coerceAtMost(size.width - t.size.width), base + 4.dp.toPx()))
            drawText(t, topLeft = Offset(left - 6.dp.toPx() - t.size.width, y(v / 100.0) - t.size.height / 2))
        }
        val most = chances.maxOf { it.n }
        for (c in chances) {
            val at = x(c.said / 100.0)
            drawLine(pal.muted, Offset(at, y(c.range.start)), Offset(at, y(c.range.endInclusive)), 1.dp.toPx())
            // Area in step with how many times it was said, so the well-tested chances stand out.
            val radius = 2.5.dp.toPx() + 5.dp.toPx() * sqrt(c.n.toFloat() / most)
            drawCircle(if (c.off) pal.accent else pal.ink, radius, Offset(at, y(c.share)))
        }
    }
}

// ===========================================================================
// Days: pick one, and see everything that was said about it
// ===========================================================================

@Composable
fun DaysPage(log: Log) {
    val pal = LocalPal.current
    val today = standardNow().toLocalDate()
    val first = log.forecasts.firstKey().plusDays(1)
    val last = log.forecasts.lastEntry()!!.value.days.keys.max()
    // Start on the latest day that's finished, so there's something to compare.
    var day by remember { mutableStateOf(log.actuals.entries.lastOrNull { it.value.high != null }?.key ?: today) }
    fun go(d: LocalDate) {
        day = d.coerceIn(first, last)
    }
    val month = YearMonth.from(day)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(month.format(MONTH_NAME), style = MaterialTheme.typography.bodyLarge, color = pal.muted, modifier = Modifier.weight(1f))
            Step("‹", "the month before", month > YearMonth.from(first)) { go(day.minusMonths(1)) }
            Step("›", "the month after", month < YearMonth.from(last)) { go(day.plusMonths(1)) }
        }
        val from = maxOf(month.atDay(1), first)
        val count = (minOf(month.atEndOfMonth(), last).toEpochDay() - from.toEpochDay()).toInt() + 1
        val strip = rememberLazyListState()
        LaunchedEffect(day) { strip.animateScrollToItem((day.toEpochDay() - from.toEpochDay() - 3).toInt().coerceAtLeast(0)) }
        LazyRow(state = strip, modifier = Modifier.fillMaxWidth()) {
            items(count, key = { from.plusDays(it.toLong()).toEpochDay() }) { i ->
                val d = from.plusDays(i.toLong())
                val on = d == day
                Column(
                    Modifier.width(48.dp).clickable { go(d) }.padding(vertical = 6.dp).semantics(mergeDescendants = true) { selected = on },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(d.format(WEEKDAY), style = Num, fontSize = 12.sp, color = pal.muted)
                    Text(
                        "${d.dayOfMonth}", style = Num, fontSize = 18.sp,
                        color = if (on) pal.ink else if (d == today) pal.accent else pal.muted,
                        fontWeight = if (on) FontWeight.SemiBold else null,
                        textDecoration = if (on) TextDecoration.Underline else null,
                    )
                }
            }
        }
        Hairline()

        val was = log.actuals[day]
        val said = (7 downTo 1).map { it to log.forecasts[day.minusDays(it.toLong())]?.days?.get(day) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(day.format(DAY_LONG), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Step("‹", "the day before", day > first) { go(day.minusDays(1)) }
            Step("›", "the day after", day < last) { go(day.plusDays(1)) }
        }
        DayChart(said.map { it.second }, was)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Cell("they said", 1.25f, pal.muted, end = false)
            Cell("high", 0.8f, pal.muted)
            Cell("low", 0.8f, pal.muted)
            Cell("night", 1.35f, pal.muted)
            Cell("day", 1.35f, pal.muted)
        }
        Hairline()
        said.forEach { (n, v) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Cell(out(n), 1.25f, end = false)
                Cell(v?.high?.let { "$it°" } ?: "–", 0.8f, missColor(v?.high, was?.high))
                Cell(v?.low?.let { "$it°" } ?: "–", 0.8f, missColor(v?.low, was?.low))
                ChanceCell(v?.nightSky, v?.night, true, 1.35f)
                ChanceCell(v?.daySky, v?.day, false, 1.35f)
            }
        }
        Hairline()
        val notYet = day >= today
        val none = if (notYet) "later" else "no data"
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Cell("it was", 1.25f, bold = true, end = false)
            Cell(was?.high?.let { "$it°" } ?: none, 0.8f, if (was?.high == null) pal.muted else Color.Unspecified, bold = was?.high != null)
            Cell(was?.low?.let { "$it°" } ?: none, 0.8f, if (was?.low == null) pal.muted else Color.Unspecified, bold = was?.low != null)
            IconCell(actualIcon(was?.nightSky, was?.night), true, fell(was?.night, notYet), 1.35f, if (was?.night == null) pal.muted else Color.Unspecified, bold = was?.night != null)
            IconCell(actualIcon(was?.daySky, was?.day), false, fell(was?.day, notYet), 1.35f, if (was?.day == null) pal.muted else Color.Unspecified, bold = was?.day != null)
        }
        Hairline()
        Hint(
            "Red is a miss of more than 5°. Each row is the forecast out that evening. The percent is the chance of rain, and a rain icon means $WET_FROM% or more. " +
                "Night is the night before, ending that morning." +
                if (day > today.plusDays(1)) " A dash is a forecast still to come." else ""
        )
        Credits()
    }
}

@Composable
fun missColor(said: Int?, was: Int?): Color =
    if (said != null && was != null && abs(said - was) > 5) LocalPal.current.accent else Color.Unspecified

@Composable
fun Step(label: String, says: String, on: Boolean, onClick: () -> Unit) {
    val pal = LocalPal.current
    Text(
        label, fontSize = 24.sp, fontFamily = FontFamily.Serif, color = if (on) pal.ink else pal.hair,
        modifier = Modifier.clickable(enabled = on, onClick = onClick).semantics { contentDescription = says }.padding(horizontal = 18.dp, vertical = 6.dp),
    )
}

/** The high and low as they were forecast, seven days out to one, closing in on what happened (the dots). */
@Composable
fun DayChart(said: List<Vals?>, was: Vals?) {
    val pal = LocalPal.current
    val measure = rememberTextMeasurer()
    val label = Num.copy(fontSize = 12.sp, color = pal.muted)
    Canvas(
        Modifier.fillMaxWidth().height(130.dp).semantics {
            contentDescription = "Chart of how the forecast high and low changed as the day got closer. The numbers are in the table below."
        }
    ) {
        val all = said.flatMap { listOf(it?.high, it?.low) }.plus(listOf(was?.high, was?.low)).filterNotNull()
        if (all.isEmpty()) return@Canvas
        val lo = all.min()
        val span = (all.max() - lo).coerceAtLeast(10)
        val left = 36.dp.toPx()
        val right = size.width - 74.dp.toPx()
        val base = size.height - 14.dp.toPx()
        val head = 14.dp.toPx()
        fun x(i: Int) = left + (right - left) * i / 7f      // 0 is seven days out, 7 is the day itself
        fun y(v: Int) = base - (base - head) * (v - lo) / span
        fun line(name: String, vs: List<Int?>, actual: Int?, color: Color) {
            // What happened, drawn back across the week, so the miss is the gap.
            if (actual != null) drawLine(
                pal.accent, Offset(left, y(actual)), Offset(x(7), y(actual)), 0.8.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())),
            )
            val path = Path()
            var pen = false
            vs.forEachIndexed { i, v ->
                if (v == null) pen = false
                else {
                    if (pen) path.lineTo(x(i), y(v)) else path.moveTo(x(i), y(v))
                    pen = true
                    drawCircle(color, 2.dp.toPx(), Offset(x(i), y(v)))
                }
            }
            drawPath(path, color, style = Stroke(1.6.dp.toPx()))
            vs.indexOfFirst { it != null }.takeIf { it >= 0 }?.let { i ->
                val t = measure.measure("${vs[i]}°", label)
                drawText(t, topLeft = Offset(x(i) - t.size.width - 6.dp.toPx(), y(vs[i]!!) - t.size.height / 2))
            }
            if (actual != null) drawCircle(pal.accent, 3.5.dp.toPx(), Offset(x(7), y(actual)))
            (actual ?: vs.lastOrNull { it != null })?.let { v ->
                val t = measure.measure(if (actual != null) "$name $v°" else name, label.copy(color = pal.ink))
                drawText(t, topLeft = Offset(x(7) + 8.dp.toPx(), y(v) - t.size.height / 2))
            }
        }
        line("low", said.map { it?.low }, was?.low, pal.muted)
        line("high", said.map { it?.high }, was?.high, pal.ink)
    }
}
