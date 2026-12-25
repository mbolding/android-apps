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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
val DAY_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE MMM d, yyyy")
val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a")
val BIRMINGHAM: ZoneId = ZoneId.of("America/Chicago")

val PERIODS = listOf("month" to 30L, "3 months" to 91L, "year" to 365L)

fun ahead(lead: Int) = if (lead == 1) "a day ahead" else "$lead days ahead"
fun out(lead: Int) = if (lead == 1) "1 day out" else "$lead days out"
fun one(x: Double): String = String.format(java.util.Locale.US, "%.1f", x)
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
        // The forecast is only reissued every few hours, so opening the app again soon doesn't fetch.
        if (!byHand && now - prefs.getLong("checked", 0) in 0 until 60 * 60_000L) return@LaunchedEffect
        status = "looking for new forecasts…"
        try {
            val last = prefs.getString("checkedDay", null)?.let { LocalDate.parse(it) }
            val day = standardNow().toLocalDate()
            log = withContext(Dispatchers.IO) {
                Store.update(ctx, last) { left -> status = if (left > 3) "catching up, $left days to go…" else "looking for new forecasts…" }
            }
            prefs.edit().putLong("checked", now).putString("checkedDay", day.toString()).apply()
            status = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log = withContext(Dispatchers.IO) { Store.load(ctx) }
            status = "Couldn't reach the archive, so this is what was saved. Tap refresh to try again."
        }
    }

    var tab by remember { mutableIntStateOf(prefs.getInt("tab", 0)) }
    var lead by remember { mutableIntStateOf(prefs.getInt("lead", 1)) }
    var period by remember { mutableIntStateOf(prefs.getInt("period", 2)) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Forecast v. fact", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            ActionText("refresh", pal.muted) { asked++ }
            ActionText(when (themeMode) { 1 -> "○"; 2 -> "●"; else -> "◐" }, pal.muted) { onTheme((themeMode + 1) % 3) }
        }
        Row(Modifier.offset(x = (-8).dp)) {
            TokenPicker(listOf("score", "rain", "days", "next"), tab) { i ->
                tab = i
                prefs.edit().putInt("tab", i).apply()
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
                0 -> ScorePage(l, lead, since, pickers)
                1 -> RainPage(l, lead, since, pickers)
                2 -> DaysPage(l, lead, pickLead)
                else -> NextPage(l)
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
fun RowScope.Cell(text: String, weight: Float, color: Color = Color.Unspecified, bold: Boolean = false, end: Boolean = true) {
    Text(
        text, style = Num, fontSize = 15.sp, color = color, fontWeight = if (bold) FontWeight.SemiBold else null,
        textAlign = if (end) TextAlign.End else TextAlign.Start, modifier = Modifier.weight(weight).padding(vertical = 5.dp),
    )
}

// ===========================================================================
// Score: how far off the temperatures were
// ===========================================================================

@Composable
fun ScorePage(log: Log, lead: Int, since: LocalDate, pickers: @Composable () -> Unit) {
    val pal = LocalPal.current
    val by = remember(log, since) {
        (1..7).map { n -> pairs(log, n, since).let { Triple(temp(it) { v -> v.high }, temp(it) { v -> v.low }, it) } }
    }
    val (hi, lo, ps) = by[lead - 1]
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        pickers()
        if (hi == null || lo == null) {
            Hint("No finished days to compare here yet.")
            return@Column
        }
        Say("${if (lead == 1) "Tomorrow's high" else "The high $lead days ahead"} was off by ${one(hi.miss)}° on average, and the low by ${one(lo.miss)}°.")
        Say("The high was within 3° on ${hi.within3} days in 100, and the low on ${lo.within3}.")
        val better = (hi.guess ?: 0.0) - hi.miss
        Say(
            if (better > 0.05) "Guessing the high would be the same as the day the forecast came out was off by ${one(hi.guess!!)}°, so the forecast did better."
            else "Guessing the high would be the same as the day the forecast came out was off by ${one(hi.guess!!)}°, so the forecast did no better."
        )

        Head("Average miss, by days ahead")
        MissChart(by.map { it.first }, by.map { it.second }, lead)
        Row(Modifier.fillMaxWidth()) {
            Cell("days ahead", 1.3f, pal.muted, end = false)
            Cell("high", 1f, pal.muted)
            Cell("low", 1f, pal.muted)
            Cell("same as\nthat day", 1.2f, pal.muted)
        }
        Hairline()
        by.forEachIndexed { i, (h, l, _) ->
            val on = i + 1 == lead
            Row(Modifier.fillMaxWidth()) {
                Cell("${i + 1}", 1.3f, bold = on, end = false)
                Cell(h?.let { one(it.miss) + "°" } ?: "–", 1f, bold = on)
                Cell(l?.let { one(it.miss) + "°" } ?: "–", 1f, bold = on)
                Cell(h?.guess?.let { one(it) + "°" } ?: "–", 1.2f, pal.muted, bold = on)
            }
        }
        Hint("The last column guesses the high would be the same as on the day the forecast came out.")

        Head("Which way it missed")
        Say("Highs ${lean(hi.bias)}. Lows ${lean(lo.bias)}.")

        Head("Biggest misses, ${ahead(lead)}")
        val worst = ps.flatMap { p ->
            listOfNotNull(
                if (p.said.high != null && p.was.high != null) Miss(p.day, "high", p.said.high, p.was.high) else null,
                if (p.said.low != null && p.was.low != null) Miss(p.day, "low", p.said.low, p.was.low) else null,
            )
        }.sortedByDescending { abs(it.said - it.was) }.take(5)
        worst.forEach { m ->
            Row(Modifier.fillMaxWidth()) {
                Cell(m.day.format(DAY_NAME), 1.5f, end = false)
                Cell(m.what, 0.8f, pal.muted, end = false)
                Cell("said ${m.said}°", 1.2f)
                Cell("was ${m.was}°", 1.2f, pal.accent)
            }
        }
        Hint(
            "${hi.n} highs and ${lo.n} lows at Birmingham's airport, each against the forecast the Weather Service had out that evening. " +
                "The day's high is from 7 AM to 7 PM and its low from 7 PM the night before to 8 AM, Standard Time, the hours the forecast is for."
        )
        Hint("An airport isn't your yard, so your own readings may differ.")
        Credits()
    }
}

class Miss(val day: LocalDate, val what: String, val said: Int, val was: Int)

fun lean(bias: Double) = when {
    abs(bias) < 0.25 -> "were forecast about right on average"
    bias > 0 -> "were forecast ${one(bias)}° too warm on average"
    else -> "were forecast ${one(-bias)}° too cool on average"
}

@Composable
fun Credits() {
    Hint("Forecasts and readings: National Weather Service, Birmingham. Archive: Iowa Environmental Mesonet, Iowa State University.")
    Spacer(Modifier.height(24.dp))
}

/** High in ink, low in grey, and the "same as that day" guess dashed. The chosen lead is the red dot. */
@Composable
fun MissChart(high: List<Temp?>, low: List<Temp?>, lead: Int) {
    val pal = LocalPal.current
    val measure = rememberTextMeasurer()
    val label = Num.copy(fontSize = 12.sp, color = pal.muted)
    Canvas(
        Modifier.fillMaxWidth().height(150.dp).semantics {
            contentDescription = "Chart of the average miss for one to seven days ahead. The numbers are in the table below."
        }
    ) {
        val guess = high.map { it?.guess }
        val top = (high.map { it?.miss } + low.map { it?.miss } + guess).filterNotNull().maxOrNull() ?: return@Canvas
        val left = 24.dp.toPx()
        val right = size.width - 74.dp.toPx()
        val base = size.height - 20.dp.toPx()
        val head = 10.dp.toPx()
        fun x(i: Int) = left + (right - left) * i / 6f
        fun y(v: Double) = base - ((base - head) * v / top).toFloat()
        drawLine(pal.hair, Offset(left, base), Offset(right, base), 1.dp.toPx())
        for (i in 0..6) {
            val t = measure.measure("${i + 1}", label)
            drawText(t, topLeft = Offset(x(i) - t.size.width / 2, base + 3.dp.toPx()))
        }
        for (v in listOf(0, 5, 10).filter { it <= top }) {
            val t = measure.measure("$v°", label)
            drawText(t, topLeft = Offset(0f, y(v.toDouble()) - t.size.height / 2))
        }
        fun line(vs: List<Double?>, color: Color, dashed: Boolean) {
            val path = Path()
            var pen = false
            vs.forEachIndexed { i, v ->
                if (v == null) pen = false
                else if (pen) path.lineTo(x(i), y(v))
                else {
                    path.moveTo(x(i), y(v))
                    pen = true
                }
            }
            val dash = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null
            drawPath(path, color, style = Stroke(1.6.dp.toPx(), pathEffect = dash))
        }
        line(guess, pal.muted, true)
        line(low.map { it?.miss }, pal.muted, false)
        line(high.map { it?.miss }, pal.ink, false)
        high[lead - 1]?.let { drawCircle(pal.accent, 3.5.dp.toPx(), Offset(x(lead - 1), y(it.miss))) }

        // Names at the ends of the lines, pushed apart where high and low nearly touch.
        val h = high.last()?.miss?.let { y(it) }
        val l = low.last()?.miss?.let { y(it) }
        val gap = 15.dp.toPx()
        val highOnTop = h != null && l != null && h <= l
        val push = if (h != null && l != null && abs(h - l) < gap) (gap - abs(h - l)) / 2 else 0f
        fun name(s: String, at: Float?, color: Color) {
            if (at == null) return
            val t = measure.measure(s, label.copy(color = color))
            drawText(t, topLeft = Offset(right + 6.dp.toPx(), at - t.size.height / 2))
        }
        name("high", h?.let { if (highOnTop) it - push else it + push }, pal.ink)
        name("low", l?.let { if (highOnTop) it + push else it - push }, pal.muted)
        name("same as\nthat day", guess.last()?.let { y(it) + 6.dp.toPx() }, pal.muted)
    }
}

// ===========================================================================
// Rain: when they said 30%, did it rain 3 times in 10?
// ===========================================================================

@Composable
fun RainPage(log: Log, lead: Int, since: LocalDate, pickers: @Composable () -> Unit) {
    val pal = LocalPal.current
    val r = remember(log, lead, since) { rain(pairs(log, lead, since)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        pickers()
        if (r == null) {
            Hint("No finished days to compare here yet.")
            return@Column
        }
        val c = r.chances.filter { it.said in 20..60 && it.n >= ENOUGH }.maxByOrNull { if (it.said == 30) Int.MAX_VALUE else it.n }
        if (c != null) Say("When they said ${c.said}%, ${ahead(lead)}, it rained ${c.wet} of ${c.n} times, or ${Math.round(c.share * 100)} in 100.")
        else Say("No chance of rain came up often enough here to judge by itself. Pick a longer stretch for a fairer picture.")
        Say("One dry day after a 70% isn't a miss. A fair forecast of 70% should be dry 3 times in 10.")

        Head("Chance they gave, and how often it rained")
        RainChart(r.chances)
        Hint("On the diagonal is a perfect record. Above it, it rained more often than they said. The thin line shows how far luck alone could move a dot, so a long one means too few times to judge.")

        Row(Modifier.fillMaxWidth()) {
            Cell("they said", 1f, pal.muted, end = false)
            Cell("times", 1f, pal.muted)
            Cell("it rained", 1f, pal.muted)
            Cell("how often", 1f, pal.muted)
        }
        Hairline()
        r.chances.forEach { k ->
            Row(Modifier.fillMaxWidth()) {
                Cell("${k.said}%", 1f, end = false)
                Cell("${k.n}", 1f)
                Cell("${k.wet}", 1f)
                Cell("${Math.round(k.share * 100)}%", 1f, if (k.off) pal.accent else Color.Unspecified)
            }
        }
        Hint("Red means the difference is probably more than luck or rounding. It needs at least $ENOUGH times.")

        Head("As a plain yes or no")
        Say("Calling it rain at 50% or more would have been right ${r.right} times in 100.")
        Say("Guessing the same as the day the forecast came out: ${r.guessRight}. Always saying dry: ${r.dryRight}.")

        Hint(
            "${r.n} half days, nights and days counted separately, and it rained in ${r.wet} of them. Rain means 0.01 inch or more at the airport, " +
                "which is what the forecast is for. A summer storm can miss the airport and hit your yard, or the other way round."
        )
        Credits()
    }
}

@Composable
fun RainChart(chances: List<Chance>) {
    val pal = LocalPal.current
    val measure = rememberTextMeasurer()
    val label = Num.copy(fontSize = 12.sp, color = pal.muted)
    Canvas(
        Modifier.fillMaxWidth().widthIn(max = 420.dp).height(270.dp).semantics {
            contentDescription = "Chart of the chance of rain given against how often it rained. The numbers are in the table below."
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
// Days: the log itself
// ===========================================================================

@Composable
fun DaysPage(log: Log, lead: Int, onLead: (Int) -> Unit) {
    val pal = LocalPal.current
    val today = standardNow().toLocalDate()
    // Every day that was forecast this far ahead, back to the start, with or without a reading.
    val days = remember(log, lead, today) {
        log.forecasts.descendingMap().mapNotNull { (evening, e) ->
            val d = evening.plusDays(lead.toLong())
            if (d > today) null else e.days[d]?.let { d to it }
        }
    }
    var open by remember { mutableStateOf<LocalDate?>(null) }
    LeadPicker(lead, onLead)
    Hint("Tap a day to see how its forecast changed as it got closer. Red is a miss of more than 5°.")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Cell("", 1.5f)
        Cell("high", 1.1f, pal.muted)
        Cell("low", 1.1f, pal.muted)
        Cell("night\nrain", 1.25f, pal.muted)
        Cell("day\nrain", 1.2f, pal.muted)
    }
    Hairline()
    LazyColumn(Modifier.fillMaxSize()) {
        items(days, key = { it.first.toEpochDay() }) { (d, said) ->
            Column(Modifier.fillMaxWidth().clickable { open = if (open == d) null else d }) {
                val was = log.actuals[d]
                Text(
                    d.format(if (d.year == today.year) DAY_NAME else DAY_YEAR), style = Num, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 6.dp),
                )
                SaidRow(out(lead), said)
                WasRow(said, was, d == today)
                if (open == d) {
                    for (n in 7 downTo 1) if (n != lead) {
                        log.forecasts[d.minusDays(n.toLong())]?.days?.get(d)?.let { SaidRow(out(n), it) }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Hairline()
            }
        }
        item { Hint("That is the whole log.") }
    }
}

@Composable
fun SaidRow(label: String, v: Vals) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth()) {
        Cell(label, 1.5f, pal.muted, end = false)
        Cell(v.high?.let { "$it°" } ?: "–", 1.1f, pal.muted)
        Cell(v.low?.let { "$it°" } ?: "–", 1.1f, pal.muted)
        Cell(v.night?.let { "$it%" } ?: "–", 1.25f, pal.muted)
        Cell(v.day?.let { "$it%" } ?: "–", 1.2f, pal.muted)
    }
}

@Composable
fun WasRow(said: Vals, was: Vals?, today: Boolean) {
    val pal = LocalPal.current
    val none = if (today) "later" else "no data"
    Row(Modifier.fillMaxWidth()) {
        @Composable
        fun t(a: Int?, f: Int?, w: Float) =
            if (a == null) Cell(none, w, pal.muted)
            else Cell("$a°", w, if (f != null && abs(f - a) > 5) pal.accent else Color.Unspecified, bold = true)

        @Composable
        fun r(a: Int?, w: Float) =
            if (a == null) Cell(none, w, pal.muted) else Cell(if (a == 0) "dry" else "${inches(a)} in", w, bold = a > 0)
        Cell("was", 1.5f, end = false)
        t(was?.high, said.high, 1.1f)
        t(was?.low, said.low, 1.1f)
        r(was?.night, 1.25f)
        r(was?.day, 1.2f)
    }
}

// ===========================================================================
// Next: the forecast out now, with its own record beside it
// ===========================================================================

@Composable
fun NextPage(log: Log) {
    val pal = LocalPal.current
    val (evening, e) = log.forecasts.lastEntry()!!.let { it.key to it.value }
    val today = standardNow().toLocalDate()
    val since = log.actuals.lastKey().minusDays(365)
    val rows = remember(log, today) {
        e.days.toSortedMap().filterKeys { it > today || (it == today && evening < today) }.map { (d, v) ->
            val ps = pairs(log, (d.toEpochDay() - evening.toEpochDay()).toInt(), since)
            Triple(d, v, temp(ps) { it.high }?.eightInTen to temp(ps) { it.low }?.eightInTen)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Hint("The forecast from ${e.issued.atOffset(ZoneOffset.UTC).atZoneSameInstant(BIRMINGHAM).format(CLOCK)}.")
        if (rows.isEmpty()) {
            Hint("This forecast has run out. Tap refresh when you're online.")
            return@Column
        }
        Row(Modifier.fillMaxWidth()) {
            Cell("", 1.5f)
            Cell("low", 1.2f, pal.muted)
            Cell("high", 1.2f, pal.muted)
            Cell("night\nrain", 1.2f, pal.muted)
            Cell("day\nrain", 1.1f, pal.muted)
        }
        Hairline()
        rows.forEach { (d, v, usual) ->
            Row(Modifier.fillMaxWidth()) {
                Cell(d.format(DAY_NAME), 1.5f, end = false)
                Cell(v.low?.let { "$it ±${usual.second ?: "?"}" } ?: "–", 1.2f)
                Cell(v.high?.let { "$it ±${usual.first ?: "?"}" } ?: "–", 1.2f)
                Cell(v.night?.let { "$it%" } ?: "–", 1.2f)
                Cell(v.day?.let { "$it%" } ?: "–", 1.1f)
            }
            Hairline()
        }
        Hint("± is how close forecasts that far ahead came, 8 times in 10 over the past year. Night is the night before, ending that morning.")
        Credits()
    }
}
