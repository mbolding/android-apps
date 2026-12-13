package com.markbolding.pixelair

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.UUID
import kotlin.math.roundToInt

// ===========================================================================
// What the advertisements mean
// ===========================================================================

/** Bluetooth SIG company identifiers seen often enough to name. */
val COMPANIES = mapOf(
    0x004C to "Apple",
    0x0006 to "Microsoft",
    0x00E0 to "Google",
    0x0075 to "Samsung",
    0x0087 to "Garmin",
    0x0059 to "Nordic Semiconductor",
    0x000D to "Texas Instruments",
    0x02E5 to "Espressif",
    0x0822 to "Adafruit",
    0x0499 to "Ruuvi",
    0x0171 to "Amazon",
)

/** Common 16-bit service UUIDs. */
val SERVICES = mapOf(
    0x180A to "device info",
    0x180D to "heart rate",
    0x180F to "battery",
    0x1812 to "keyboard/mouse (HID)",
    0x181A to "environmental sensing",
    0xFE2C to "Google Fast Pair",
    0xFEAA to "Eddystone beacon",
    0xFEED to "Tile",
    0xFD5A to "Samsung SmartTag",
    0xFD6F to "exposure notification",
)

/** Apple puts a message type in the first byte of its manufacturer data. */
fun appleKind(b: ByteArray?): String? {
    if (b == null || b.isEmpty()) return null
    val t = b[0].toInt() and 0xFF
    return when (t) {
        0x02 -> "iBeacon"
        0x05 -> "AirDrop"
        0x07 -> "AirPods or Beats"
        0x09 -> "AirPlay target"
        0x0C -> "Handoff"
        0x0F -> "Nearby Action"
        0x10 -> "iPhone, iPad, Mac or Watch nearby"
        0x12 -> "Find My (an AirTag, or a device away from its owner)"
        else -> fmt("Apple message 0x%02X", t)
    }
}

fun describeUuid(u: UUID): String {
    val s = u.toString().lowercase()
    if (s == "6e400001-b5a3-f393-e0a9-e50e24dcca9e") return "Nordic UART (Bluefruit, CircuitPython BLE)"
    if (s.endsWith("-0000-1000-8000-00805f9b34fb")) {
        val short = s.substring(4, 8).toInt(16)
        return SERVICES[short] ?: fmt("0x%04X", short)
    }
    return s.take(8) + "…"
}

class BleDev(val address: String, val firstSeen: Long) {
    var name: String? = null
    var rssi = -100
    var smooth = Float.NaN                 // running average of RSSI, steadier to read and sort by
    val hist = ArrayDeque<Float>()
    var lastSeen = 0L
    var maker: String? = null
    var kind: String? = null
    var connectable = false
    var tx: Int? = null
    var services: List<String> = emptyList()

    val title: String get() = name ?: kind ?: maker ?: "unnamed device"
}

const val BLE_HISTORY = 60

@SuppressLint("MissingPermission")
fun update(map: HashMap<String, BleDev>, r: ScanResult) {
    val addr = r.device.address
    val now = System.currentTimeMillis()
    val d = map.getOrPut(addr) { BleDev(addr, now) }
    d.rssi = r.rssi
    d.smooth = if (d.smooth.isNaN()) r.rssi.toFloat() else 0.85f * d.smooth + 0.15f * r.rssi
    d.hist.addLast(r.rssi.toFloat())
    if (d.hist.size > BLE_HISTORY) d.hist.removeFirst()
    d.lastSeen = now
    d.connectable = r.isConnectable
    val rec = r.scanRecord
    val nm = rec?.deviceName ?: try {
        r.device.name
    } catch (e: SecurityException) {
        null
    }
    if (!nm.isNullOrBlank()) d.name = nm
    if (rec != null) {
        val mfr = rec.manufacturerSpecificData
        if (mfr != null && mfr.size() > 0) {
            val id = mfr.keyAt(0)
            d.maker = COMPANIES[id] ?: fmt("company 0x%04X", id)
            if (id == 0x004C) d.kind = appleKind(mfr.valueAt(0))
        }
        val svc = rec.serviceUuids?.map { describeUuid(it.uuid) }.orEmpty() +
            rec.serviceData?.keys?.map { describeUuid(it.uuid) }.orEmpty()
        if (svc.isNotEmpty()) d.services = svc.distinct()
        if (rec.txPowerLevel != Int.MIN_VALUE) d.tx = rec.txPowerLevel
    }
}

// ===========================================================================
// Bluetooth tab
// ===========================================================================

@SuppressLint("MissingPermission")
@Composable
fun BleTab(active: Boolean) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val adapter = remember { ctx.getSystemService(BluetoothManager::class.java)?.adapter }
    val devices = remember { HashMap<String, BleDev>() }
    var note by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var orderIdx by rememberSaveable { mutableIntStateOf(0) }
    var held by remember { mutableStateOf(false) }
    var signalOrder by remember { mutableStateOf<List<String>>(emptyList()) }

    DisposableEffect(active) {
        if (!active) return@DisposableEffect onDispose { }
        val scanner = adapter?.bluetoothLeScanner
        if (adapter == null || !adapter.isEnabled || scanner == null) {
            note = "Bluetooth is off. Turn it on and come back to this tab."
            return@DisposableEffect onDispose { }
        }
        val cb = object : ScanCallback() {
            // No redraw per packet: the 1-second clock below redraws, so numbers stay readable.
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                update(devices, result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { update(devices, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                note = "scan failed (error $errorCode). Android allows 5 scan starts per 30 seconds; wait a moment."
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(null, settings, cb)
            note = null
        } catch (e: SecurityException) {
            note = "needs the Nearby devices permission"
        }
        onDispose { runCatching { scanner.stopScan(cb) } }
    }

    // Redraw once a second (not while held). In signal order, re-sort only every 10 s.
    LaunchedEffect(active, held) {
        var n = 0
        while (active && !held) {
            now = System.currentTimeMillis()
            if (n % 10 == 0) {
                signalOrder = devices.values.sortedByDescending { it.smooth }.map { it.address }
            }
            n++
            delay(1000)
        }
    }

    // Read the clock here, unconditionally. If it were only read inside the filter, an empty
    // first list would never read it, so this screen would never redraw as devices arrive.
    val t = now
    val recent = devices.values.filter { t - it.lastSeen < 120_000 }
    val list = when (orderIdx) {
        0 -> recent.sortedBy { it.firstSeen }                       // stable: new ones go to the bottom
        1 -> {
            val rank = signalOrder.withIndex().associate { it.value to it.index }
            recent.sortedWith(compareBy({ rank[it.address] ?: Int.MAX_VALUE }, { it.firstSeen }))
        }
        else -> recent.sortedWith(compareBy({ it.name == null }, { it.title.lowercase() }, { it.firstSeen }))
    }
    val apple = recent.count { it.maker == "Apple" }
    val findMy = recent.count { it.kind?.startsWith("Find My") == true }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.padding(top = 6.dp)) {
                Text(
                    "${recent.size} devices heard in the last 2 minutes · $apple Apple" +
                        if (findMy > 0) " · $findMy Find My" else "",
                    style = Num.copy(fontSize = 13.sp),
                    color = pal.muted
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TokenPicker("order", listOf("first heard", "signal", "name"), orderIdx, null) {
                        orderIdx = it
                        signalOrder = devices.values.sortedByDescending { d -> d.smooth }.map { d -> d.address }
                    }
                    Spacer(Modifier.weight(1f))
                    ActionText(if (held) "▶ live" else "‖ hold", if (held) pal.accent else pal.muted) { held = !held }
                }
                note?.let { Note(it, pal.accent) }
                Note(
                    "Signal is averaged; signal order re-sorts every 10 s. Many devices change their " +
                        "address every few minutes for privacy, so one phone or AirTag can show up more than once."
                )
            }
        }
        items(list, key = { it.address }) { d -> BleRow(d, t) }
    }
}

@Composable
fun BleRow(d: BleDev, now: Long) {
    val pal = LocalPal.current
    val stale = now - d.lastSeen > 15_000
    val ink = if (stale) pal.muted else pal.ink
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Column(Modifier.weight(1f)) {
            Text(d.title, style = MaterialTheme.typography.bodyLarge, color = ink)
            val facts = listOfNotNull(
                d.maker?.takeIf { it != d.title },
                d.kind?.takeIf { it != d.title },
                if (d.connectable) "connectable" else null,
                d.tx?.let { "tx $it dBm" },
            )
            if (facts.isNotEmpty()) {
                Text(facts.joinToString(" · "), style = Num.copy(fontSize = 12.sp), color = pal.muted)
            }
            if (d.services.isNotEmpty()) {
                Text(
                    d.services.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.muted
                )
            }
            Text(
                "${d.address} · heard ${(now - d.lastSeen).coerceAtLeast(0) / 1000} s ago",
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = pal.muted
            )
        }
        Column(Modifier.width(72.dp), horizontalAlignment = Alignment.End) {
            val shownDbm = if (d.smooth.isNaN()) d.rssi else d.smooth.roundToInt()
            Text("$shownDbm dBm", style = Num.copy(fontSize = 13.sp), color = ink, textAlign = TextAlign.End)
            Spark(d.hist.toList(), BLE_HISTORY, Modifier.width(64.dp).height(18.dp))
        }
    }
    Hairline()
}
