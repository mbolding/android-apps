package com.markbolding.pixelair

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

// ===========================================================================
// Wi-Fi data
// ===========================================================================

data class Ap(
    val ssid: String,
    val bssid: String,
    val level: Int,
    val freq: Int,
    val center: Int,
    val widthMhz: Int,
    val standard: Int,
    val security: String,
    val band: String,
    val channel: Int,
)

fun channelOf(f: Int): Int = when {
    f == 2484 -> 14
    f in 2412..2472 -> (f - 2407) / 5
    f in 5000..5900 -> (f - 5000) / 5
    f in 5925..7125 -> (f - 5950) / 5
    else -> 0
}

fun bandOf(f: Int): String = when {
    f < 3000 -> "2.4"
    f < 5925 -> "5"
    f < 7200 -> "6"
    else -> "60"
}

fun widthOf(w: Int): Int = when (w) {
    ScanResult.CHANNEL_WIDTH_20MHZ -> 20
    ScanResult.CHANNEL_WIDTH_40MHZ -> 40
    ScanResult.CHANNEL_WIDTH_80MHZ -> 80
    ScanResult.CHANNEL_WIDTH_160MHZ -> 160
    ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
    5 -> 320                                   // CHANNEL_WIDTH_320MHZ, Wi-Fi 7
    else -> 20
}

fun securityOf(caps: String): String = when {
    "SAE" in caps && "PSK" in caps -> "WPA2/WPA3"
    "SAE" in caps -> "WPA3"
    "EAP" in caps -> "Enterprise"
    "OWE" in caps -> "enhanced open"
    "RSN" in caps || "WPA2" in caps -> "WPA2"
    "WPA" in caps -> "WPA"
    "WEP" in caps -> "WEP"
    else -> "open"
}

fun standardOf(s: Int): String = when (s) {
    1 -> "legacy"
    4 -> "Wi-Fi 4"
    5 -> "Wi-Fi 5"
    6 -> "Wi-Fi 6"
    7 -> "11ad"
    8 -> "Wi-Fi 7"
    else -> "?"
}

@Suppress("DEPRECATION")
fun toAp(r: ScanResult): Ap {
    val w = widthOf(r.channelWidth)
    val center = if (w > 20 && r.centerFreq0 > 0) r.centerFreq0 else r.frequency
    return Ap(
        ssid = r.SSID?.takeIf { it.isNotBlank() } ?: "(hidden)",
        bssid = r.BSSID ?: "",
        level = r.level,
        freq = r.frequency,
        center = center,
        widthMhz = w,
        standard = r.wifiStandard,
        security = securityOf(r.capabilities ?: ""),
        band = bandOf(r.frequency),
        channel = channelOf(r.frequency),
    )
}

val BAND_RANGE = mapOf("2.4" to (2400f to 2495f), "5" to (5150f to 5895f), "6" to (5925f to 7125f))
val BAND_TICKS = mapOf(
    "2.4" to listOf(1, 6, 11),
    "5" to listOf(36, 52, 100, 132, 149, 165),
    "6" to listOf(1, 37, 69, 101, 133, 165, 197, 229),
)

fun freqOf(band: String, ch: Int): Int = when (band) {
    "2.4" -> if (ch == 14) 2484 else 2407 + 5 * ch
    "5" -> 5000 + 5 * ch
    else -> 5950 + 5 * ch
}

// ===========================================================================
// Wi-Fi tab
// ===========================================================================

@Composable
fun WifiTab(active: Boolean) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val wm = remember { ctx.applicationContext.getSystemService(WifiManager::class.java) }
    var aps by remember { mutableStateOf<List<Ap>>(emptyList()) }
    var connected by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    /** When the newest result was heard, on the elapsedRealtime clock, or 0. */
    var heardAt by remember { mutableLongStateOf(0L) }
    var bandIdx by rememberSaveable { mutableIntStateOf(0) }

    @Suppress("DEPRECATION")
    fun read() {
        try {
            val results = wm.scanResults
            aps = results.map { toAp(it) }.sortedByDescending { it.level }
            connected = wm.connectionInfo?.bssid
            heardAt = (results.maxOfOrNull { it.timestamp } ?: 0L) / 1000L   // from microseconds since boot
        } catch (e: SecurityException) {
            note = "needs the location permission"
        }
    }

    // New results arrive by broadcast after each scan.
    DisposableEffect(active) {
        if (!active) return@DisposableEffect onDispose { }
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = read()
        }
        ContextCompat.registerReceiver(
            ctx, rx, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_EXPORTED
        )
        onDispose { runCatching { ctx.unregisterReceiver(rx) } }
    }

    // Ask for a scan every 30 s. Android may refuse (4 scans per 2 minutes per app).
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        read()
        while (true) {
            @Suppress("DEPRECATION")
            val ok = try {
                wm.startScan()
            } catch (e: SecurityException) {
                false
            }
            note = if (ok) {
                null
            } else {
                "Android allows 4 Wi-Fi scans per 2 minutes, so these may be a little old. " +
                    "Turning off Wi-Fi scan throttling in Developer options removes the limit."
            }
            delay(30_000)
        }
    }

    val bands = listOf("all", "2.4", "5", "6")
    val shown = if (bandIdx == 0) aps else aps.filter { it.band == bands[bandIdx] }
    val chartBands = if (bandIdx == 0) listOf("2.4", "5", "6").filter { b -> aps.any { it.band == b } } else listOf(bands[bandIdx])

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column {
                val counts = listOf("2.4", "5", "6").map { b -> aps.count { it.band == b } }
                val age = rememberAge(heardAt, active)
                Text(
                    "${aps.size} networks · ${counts[0]} on 2.4, ${counts[1]} on 5, ${counts[2]} on 6 GHz$age",
                    style = Num.copy(fontSize = 13.sp),
                    color = pal.muted,
                    modifier = Modifier.padding(top = 6.dp)
                )
                TokenPicker("band", bands, bandIdx, "GHz") { bandIdx = it }
                note?.let { Note(it) }
            }
        }
        for (b in chartBands) {
            item(key = "chart$b") { BandChart(b, aps.filter { it.band == b }, connected) }
        }
        item {
            SectionTitle("Networks, strongest first")
        }
        items(shown, key = { it.bssid + it.freq }) { ap -> ApRow(ap, ap.bssid == connected) }
    }
}

/** " · results 12 s old", counting up while [active]. Empty if there's nothing to date. */
@Composable
fun rememberAge(heardAt: Long, active: Boolean): String {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(heardAt, active) {
        now = SystemClock.elapsedRealtime()
        while (active) {
            delay(1_000)
            now = SystemClock.elapsedRealtime()
        }
    }
    if (heardAt <= 0L) return ""
    return " · results ${(now - heardAt).coerceAtLeast(0L) / 1000} s old"
}

/** Classic Wi-Fi analyzer view: each network is a trapezoid as wide as its channel, as tall as its signal. */
@Composable
fun BandChart(band: String, aps: List<Ap>, connected: String?) {
    val pal = LocalPal.current
    val tm = rememberTextMeasurer()
    val range = BAND_RANGE[band] ?: return
    val f0 = range.first
    val f1 = range.second
    val labelStyle = TextStyle(fontFamily = FontFamily.Serif, fontSize = 10.sp, color = pal.muted)
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text("$band GHz · ${aps.size} networks", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Canvas(Modifier.fillMaxWidth().height(140.dp).clipToBounds()) {
            val top = 26.dp.toPx()
            val bottom = size.height - 14.dp.toPx()
            fun px(f: Float) = (f - f0) / (f1 - f0) * size.width
            fun py(dbm: Int) = bottom - ((dbm + 100).coerceIn(0, 70) / 70f) * (bottom - top)

            drawLine(pal.hair, Offset(0f, bottom), Offset(size.width, bottom), 1f)
            for (ch in BAND_TICKS[band].orEmpty()) {
                val x = px(freqOf(band, ch).toFloat())
                drawLine(pal.muted, Offset(x, bottom), Offset(x, bottom + 3.dp.toPx()), 1f)
                val t = tm.measure("$ch", labelStyle)
                val tx = (x - t.size.width / 2f).coerceIn(0f, size.width - t.size.width)
                drawText(t, topLeft = Offset(tx, bottom + 2.dp.toPx()))
            }
            // Weak first, so strong networks draw on top.
            for (ap in aps.sortedBy { it.level }) {
                val x0 = px(ap.center - ap.widthMhz / 2f)
                val x1 = px(ap.center + ap.widthMhz / 2f)
                val y = py(ap.level)
                val ramp = (x1 - x0) * 0.12f
                val path = Path().apply {
                    moveTo(x0, bottom)
                    lineTo(x0 + ramp, y)
                    lineTo(x1 - ramp, y)
                    lineTo(x1, bottom)
                }
                val isMine = ap.bssid == connected
                drawPath(
                    path,
                    if (isMine) pal.accent else pal.ink.copy(alpha = 0.5f),
                    style = Stroke((if (isMine) 2.dp else 1.dp).toPx())
                )
            }
            // Name the strongest few. Networks on the same trapezoid (one access point, several
            // names) share one label. Each label sits just above its trapezoid, centred, inside
            // the chart, on a paper halo so lines never cross it, and moves sideways or up a
            // line until it clears the labels already placed.
            val groups = mutableListOf<MutableList<Ap>>()
            for (ap in aps.sortedByDescending { it.level }) {
                val g = groups.firstOrNull {
                    it[0].center == ap.center && it[0].widthMhz == ap.widthMhz && it[0].level - ap.level <= 4
                }
                if (g != null) g += ap else groups += mutableListOf(ap)
            }
            val pad = 2.dp.toPx()
            val placed = mutableListOf<Rect>()
            for (g in groups.take(4)) {
                val names = g.map { it.ssid }.filter { it.isNotEmpty() }.distinct()
                val hidden = g.size - g.count { it.ssid.isNotEmpty() }
                val shown = names.take(2).joinToString(", ") { it.take(12) }
                val more = names.size - 2.coerceAtMost(names.size) + hidden
                val text = when {
                    shown.isEmpty() -> "(hidden)"
                    more > 0 -> "$shown +$more"
                    else -> shown
                }
                val mine = g.any { it.bssid == connected }
                val t = tm.measure(text, labelStyle.copy(color = if (mine) pal.accent else pal.ink))
                val w = t.size.width.toFloat()
                val h = t.size.height.toFloat()
                val top0 = g.minOf { py(it.level) }
                val cx = px(g.first().center.toFloat())
                val want = (top0 - h - pad).coerceAtLeast(0f)
                fun fits(x: Float, y: Float) = placed.none { it.overlaps(Rect(x - pad, y, x + w + pad, y + h)) }
                val spots = (0..4).flatMap { k ->
                    val y = (want - k * h).coerceAtLeast(0f)
                    listOf(0f, -0.6f, 0.6f).map { dx -> (cx - w / 2f + dx * w).coerceIn(0f, (size.width - w).coerceAtLeast(0f)) to y }
                }
                val (lx, ly) = spots.firstOrNull { (x, y) -> fits(x, y) } ?: spots.first()
                placed += Rect(lx, ly, lx + w, ly + h)
                drawRect(pal.paper, Offset(lx - pad, ly), Size(w + 2 * pad, h))
                drawText(t, topLeft = Offset(lx, ly))
            }
        }
        Note("height = signal, −100 to −30 dBm · width = channel width · red = this phone's network")
    }
}

@Composable
fun ApRow(ap: Ap, connected: Boolean) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (connected) {
                    Box(Modifier.size(7.dp).background(pal.accent))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    ap.ssid,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (connected) FontWeight.SemiBold else FontWeight.Normal
                )
            }
            Text(
                "ch ${ap.channel} · ${ap.band} GHz · ${ap.widthMhz} MHz · ${standardOf(ap.standard)} · ${ap.security}",
                style = Num.copy(fontSize = 12.sp),
                color = pal.muted
            )
            Text(
                ap.bssid + if (connected) " · this phone is connected" else "",
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = pal.muted
            )
        }
        Column(Modifier.width(64.dp), horizontalAlignment = Alignment.End) {
            Text("${ap.level} dBm", style = Num.copy(fontSize = 13.sp), textAlign = TextAlign.End)
            SignalBar(ap.level, if (connected) pal.accent else pal.muted)
        }
    }
    Hairline()
}
