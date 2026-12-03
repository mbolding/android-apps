package com.markbolding.pixelinfo

import android.app.ActivityManager
import android.app.usage.StorageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

// ===========================================================================
// Small helpers
// ===========================================================================

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)
fun gb(bytes: Long) = fmt("%.1f GB", bytes / 1e9)
fun ghz(khz: Long) = fmt("%.2f GHz", khz / 1e6)
fun yesNo(b: Boolean) = if (b) "yes" else "no"

fun readSys(path: String): String? = try {
    File(path).readText().trim()
} catch (e: Exception) {
    null
}

fun duration(ms: Long): String {
    val m = ms / 60000
    val d = m / 1440
    val h = (m % 1440) / 60
    val mm = m % 60
    return when {
        d > 0 -> "$d d $h h $mm m"
        h > 0 -> "$h h $mm m"
        else -> "$mm m"
    }
}

fun wifiStandard(s: Int): String = when (s) {
    1 -> "legacy"
    4 -> "Wi-Fi 4 (11n)"
    5 -> "Wi-Fi 5 (11ac)"
    6 -> "Wi-Fi 6 (11ax)"
    7 -> "11ad"
    8 -> "Wi-Fi 7 (11be)"
    else -> "standard unknown"
}

data class Section(val title: String, val rows: List<Pair<String, String>>)

/** Runs a section builder, turning any failure into a one-row section instead of a crash. */
fun safeSection(title: String, build: () -> List<Pair<String, String>>): Section = try {
    Section(title, build())
} catch (e: Exception) {
    Section(title, listOf("error" to (e.message ?: e.javaClass.simpleName)))
}

// ===========================================================================
// CPU clusters, from the per-core max frequency in /sys
// ===========================================================================

data class Cluster(val cores: List<Int>, val maxKhz: Long)

fun cpuClusters(): List<Cluster>? {
    val n = Runtime.getRuntime().availableProcessors()
    val maxes = (0 until n).map {
        readSys("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq")?.toLongOrNull() ?: return null
    }
    return maxes.withIndex()
        .groupBy({ it.value }, { it.index })
        .entries.sortedBy { it.key }
        .map { Cluster(it.value, it.key) }
}

fun coreRange(c: Cluster) = if (c.cores.size == 1) "core ${c.cores[0]}" else "cores ${c.cores.first()}–${c.cores.last()}"

// ===========================================================================
// Static sections
// ===========================================================================

fun identityRows(ctx: Context): List<Pair<String, String>> {
    val name = Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME)
    return listOfNotNull(
        "Model" to Build.MODEL,
        "Maker" to "${Build.MANUFACTURER} (${Build.BRAND})",
        "Codename" to "${Build.DEVICE} · product ${Build.PRODUCT}",
        name?.let { "Device name" to it },
    )
}

fun hardwareRows(ctx: Context): List<Pair<String, String>> {
    val rows = mutableListOf<Pair<String, String>>()
    val soc = listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
        .filter { it.isNotBlank() && it != Build.UNKNOWN }.joinToString(" ")
    rows += "Chip" to soc.ifBlank { "unknown" }
    rows += "Hardware" to "${Build.HARDWARE} · board ${Build.BOARD}"

    val n = Runtime.getRuntime().availableProcessors()
    val clusters = cpuClusters()
    rows += "CPU" to if (clusters != null) {
        "$n cores: " + clusters.joinToString(" + ") { "${it.cores.size} × ${ghz(it.maxKhz)}" }
    } else {
        "$n cores"
    }
    rows += "ABIs" to Build.SUPPORTED_ABIS.joinToString(", ")

    val am = ctx.getSystemService(ActivityManager::class.java)
    val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    rows += "RAM" to "${gb(mi.totalMem)} usable"

    val stat = StatFs(Environment.getDataDirectory().path)
    val total = try {
        ctx.getSystemService(StorageStatsManager::class.java).getTotalBytes(StorageManager.UUID_DEFAULT)
    } catch (e: Exception) {
        stat.totalBytes
    }
    rows += "Storage" to "${gb(total)} total, ${gb(stat.availableBytes)} free"

    rows += "OpenGL ES" to am.deviceConfigurationInfo.glEsVersion
    val vk = ctx.packageManager.systemAvailableFeatures.firstOrNull {
        it.name == "android.hardware.vulkan.version"
    }
    if (vk != null) {
        val v = vk.version
        rows += "Vulkan" to "${v shr 22}.${(v shr 12) and 0x3FF}"
    }
    val sensors = ctx.getSystemService(SensorManager::class.java).getSensorList(Sensor.TYPE_ALL)
    rows += "Sensors" to "${sensors.size}, from ${sensors.map { it.vendor }.distinct().size} vendors"
    return rows
}

fun displayRows(ctx: Context): List<Pair<String, String>> {
    val rows = mutableListOf<Pair<String, String>>()
    val d = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    val mode = d.mode
    val modes = d.supportedModes
    val native = modes.maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight } ?: mode
    rows += "Panel" to "${native.physicalWidth} × ${native.physicalHeight}"
    rows += "Now" to "${mode.physicalWidth} × ${mode.physicalHeight} at ${mode.refreshRate.roundToInt()} Hz"
    rows += "Refresh rates" to modes.map { it.refreshRate.roundToInt() }.distinct().sorted().joinToString(", ") + " Hz"

    val dm = ctx.resources.displayMetrics
    val bounds = ctx.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
    val inches = hypot(bounds.width() / dm.xdpi, bounds.height() / dm.ydpi)
    rows += "Size" to fmt("≈ %.1f in diagonal", inches)
    rows += "Density" to fmt("%d dpi logical, %.0f × %.0f physical", dm.densityDpi, dm.xdpi, dm.ydpi)

    @Suppress("DEPRECATION")
    val hdr = d.hdrCapabilities?.supportedHdrTypes?.map {
        when (it) {
            1 -> "Dolby Vision"
            2 -> "HDR10"
            3 -> "HLG"
            4 -> "HDR10+"
            else -> "type $it"
        }
    }.orEmpty()
    rows += "HDR" to hdr.ifEmpty { listOf("none") }.joinToString(", ")
    rows += "Wide color" to yesNo(d.isWideColorGamut)
    return rows
}

fun cameraRows(ctx: Context): List<Pair<String, String>> {
    val cm = ctx.getSystemService(CameraManager::class.java)
    val rows = mutableListOf<Pair<String, String>>()
    val seen = mutableSetOf<String>()

    fun describe(id: String, partOf: String?) {
        if (!seen.add(id)) return
        val c = cm.getCameraCharacteristics(id)
        val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_BACK -> "back"
            CameraCharacteristics.LENS_FACING_FRONT -> "front"
            else -> "external"
        }
        val px = listOfNotNull(
            c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE),
            c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION),
        ).maxOfOrNull { it.width.toLong() * it.height }
        val parts = mutableListOf(facing)
        if (px != null) parts += fmt("%.0f MP", px / 1e6)
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        if (focal != null && sensor != null) {
            val diag = hypot(sensor.width, sensor.height)
            if (diag > 0f) parts += fmt("%.0f mm equiv", focal * 43.27f / diag)
        }
        c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()?.let {
            parts += fmt("f/%.2f", it)
        }
        val physical = c.physicalCameraIds
        if (physical.isNotEmpty()) parts += "combines " + physical.sorted().joinToString(", ")
        if (partOf != null) parts += "part of $partOf"
        rows += "Camera $id" to parts.joinToString(" · ")
        for (p in physical.sorted()) describe(p, id)
    }

    for (id in cm.cameraIdList) describe(id, null)
    return rows
}

fun radioRows(ctx: Context): List<Pair<String, String>> {
    val rows = mutableListOf<Pair<String, String>>()
    val wm = ctx.getSystemService(WifiManager::class.java)
    val bands = mutableListOf("2.4")
    if (wm.is5GHzBandSupported) bands += "5"
    if (wm.is6GHzBandSupported) bands += "6"
    if (wm.is60GHzBandSupported) bands += "60"
    rows += "Wi-Fi bands" to bands.joinToString(", ") + " GHz"
    val stds = listOf(4 to "4", 5 to "5", 6 to "6", 8 to "7")
        .filter { wm.isWifiStandardSupported(it.first) }.map { it.second }
    rows += "Wi-Fi standards" to if (stds.isEmpty()) "unknown" else "Wi-Fi " + stds.joinToString(", ")

    val pm = ctx.packageManager
    val features = listOf(
        "Bluetooth LE" to "android.hardware.bluetooth_le",
        "Ultra-wideband" to "android.hardware.uwb",
        "NFC" to "android.hardware.nfc",
        "Cellular" to "android.hardware.telephony",
        "Wi-Fi Aware" to "android.hardware.wifi.aware",
        "Wi-Fi RTT" to "android.hardware.wifi.rtt",
        "Fingerprint" to "android.hardware.fingerprint",
        "Face unlock" to "android.hardware.biometrics.face",
        "StrongBox" to "android.hardware.strongbox_keystore",
        "USB host" to "android.hardware.usb.host",
        "Barometer" to "android.hardware.sensor.barometer",
    )
    for ((label, feature) in features) rows += label to yesNo(pm.hasSystemFeature(feature))
    return rows
}

fun softwareRows(ctx: Context): List<Pair<String, String>> {
    val cr = ctx.contentResolver
    val patch = Build.VERSION.SECURITY_PATCH
    val age = try {
        ChronoUnit.DAYS.between(LocalDate.parse(patch), LocalDate.now())
    } catch (e: Exception) {
        null
    }
    val boots = Settings.Global.getInt(cr, Settings.Global.BOOT_COUNT, -1)
    return listOf(
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "Security patch" to patch + (age?.let { " · $it days old" } ?: ""),
        "Build" to "${Build.ID} · ${Build.TYPE}",
        "Fingerprint" to Build.FINGERPRINT,
        "Kernel" to (System.getProperty("os.version") ?: "unknown"),
        "Bootloader" to Build.BOOTLOADER,
        "Baseband" to (Build.getRadioVersion() ?: "none"),
        "Runtime" to "ART " + (System.getProperty("java.vm.version") ?: ""),
        "Boot count" to if (boots < 0) "unknown" else "$boots",
        // Developer options and USB debugging aren't shown: Android 17 reports "off" to apps
        // even while USB debugging is in use.
    )
}

fun staticSections(ctx: Context): List<Section> = listOf(
    safeSection("Identity") { identityRows(ctx) },
    safeSection("Hardware") { hardwareRows(ctx) },
    safeSection("Display") { displayRows(ctx) },
    safeSection("Cameras") { cameraRows(ctx) },
    safeSection("Radios and features") { radioRows(ctx) },
    safeSection("Software") { softwareRows(ctx) },
)

// ===========================================================================
// Live readings, refreshed every second, with two minutes of history
// ===========================================================================

class History(private val cap: Int = HISTORY) {
    private val buf = ArrayDeque<Float>()
    fun add(v: Float) {
        buf.addLast(v)
        if (buf.size > cap) buf.removeFirst()
    }
    fun snapshot(): List<Float> = buf.toList()
}

const val HISTORY = 120

data class LiveRow(val label: String, val value: String, val spark: List<Float>? = null)

class Live(ctx: Context) {
    private val app = ctx.applicationContext
    private val bm = app.getSystemService(BatteryManager::class.java)
    private val pm = app.getSystemService(PowerManager::class.java)
    private val am = app.getSystemService(ActivityManager::class.java)
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val clusters = cpuClusters()

    private val hCurrent = History()
    private val hTemp = History()
    private val hRam = History()
    private val hCpu = History()
    private var headroom: Float? = null

    var rows by mutableStateOf<List<LiveRow>>(emptyList())
        private set

    private fun batteryIntent(): Intent? {
        val f = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        return if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(null, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(null, f)
        }
    }

    fun refresh() {
        val out = mutableListOf<LiveRow>()

        // ---- battery ----
        val bi = batteryIntent()
        val level = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val statusCode = bi?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val status = when (statusCode) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "discharging"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "not charging"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            else -> "status unknown"
        }
        val plugged = when (bi?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) {
            BatteryManager.BATTERY_PLUGGED_AC -> "on AC power"
            BatteryManager.BATTERY_PLUGGED_USB -> "on USB power"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "on a wireless charger"
            BatteryManager.BATTERY_PLUGGED_DOCK -> "docked"
            else -> "unplugged"
        }
        out += LiveRow("Battery", if (pct >= 0) "$pct %, $status, $plugged" else "$status, $plugged")

        val raw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (raw != Int.MIN_VALUE) {
            val ma = abs(raw) / 1000f                     // Android reports microamps
            hCurrent.add(ma)
            val dir = when (statusCode) {
                BatteryManager.BATTERY_STATUS_CHARGING -> " into the battery"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> " from the battery"
                else -> ""
            }
            out += LiveRow("Current", fmt(if (ma < 10f) "%.1f mA%s" else "%.0f mA%s", ma, dir), hCurrent.snapshot())
        }
        val tenths = bi?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        if (tenths != Int.MIN_VALUE) {
            val c = tenths / 10f
            hTemp.add(c)
            out += LiveRow("Battery temp", fmt("%.1f °C", c), hTemp.snapshot())
        }
        val mv = bi?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        if (mv > 0) out += LiveRow("Voltage", fmt("%.2f V", mv / 1000f))
        val counter = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        if (counter > 0 && pct > 0) {
            val nowMah = counter / 1000f
            out += LiveRow(
                "Capacity",
                if (pct >= 100) fmt("≈ %,.0f mAh at full charge", nowMah)
                else fmt("≈ %,.0f mAh when full (%,.0f mAh now)", nowMah * 100f / pct, nowMah)
            )
        }
        val cycles = bi?.getIntExtra("android.os.extra.CYCLE_COUNT", -1) ?: -1
        if (cycles >= 0) out += LiveRow("Charge cycles", "$cycles")
        val health = when (bi?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheating"
            BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "cold"
            else -> "unknown"
        }
        val tech = bi?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY) ?: ""
        out += LiveRow("Health", if (tech.isBlank()) health else "$health · $tech")

        // ---- thermal ----
        val thermal = listOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown")
            .getOrElse(pm.currentThermalStatus) { "unknown" }
        val h = pm.getThermalHeadroom(10)
        if (!h.isNaN()) headroom = h
        out += LiveRow(
            "Thermal",
            thermal + (headroom?.let { fmt(" · headroom %.2f (1.0 = throttling)", it) } ?: "")
        )

        // ---- memory ----
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        hRam.add(mi.availMem / 1e9f)
        out += LiveRow(
            "Memory",
            "${gb(mi.availMem)} free of ${gb(mi.totalMem)}" + if (mi.lowMemory) " · low" else "",
            hRam.snapshot()
        )

        // ---- CPU ----
        if (clusters == null) {
            out += LiveRow("CPU", "speeds not readable on this Android version")
        } else {
            var sum = 0L
            var count = 0
            for (c in clusters) {
                val now = c.cores.map {
                    readSys("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq")?.toLongOrNull()
                }
                now.filterNotNull().forEach {
                    sum += it
                    count++
                }
                val shown = now.joinToString(" ") { k -> k?.let { fmt("%.2f", it / 1e6) } ?: "?" }
                out += LiveRow("CPU ${coreRange(c).removePrefix("cores ").removePrefix("core ")}", "$shown GHz (max ${ghz(c.maxKhz)})")
            }
            if (count > 0) {
                hCpu.add(sum / count / 1e6f)
                out += LiveRow("CPU average", fmt("%.2f GHz", sum / count / 1e6), hCpu.snapshot())
            }
        }

        // ---- network ----
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        // With a VPN (e.g. Tailscale) active, the Wi-Fi details live on the network underneath it.
        val link = if (vpn) {
            @Suppress("DEPRECATION")
            cm.allNetworks.mapNotNull { cm.getNetworkCapabilities(it) }
                .filter { !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }
                .firstOrNull { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
                ?: caps
        } else {
            caps
        }
        val net = when {
            link == null -> "offline"
            link.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val wi = link.transportInfo as? WifiInfo
                if (wi == null || wi.frequency <= 0) {
                    "Wi-Fi"
                } else {
                    fmt("Wi-Fi · %.1f GHz · %d Mbps · %s", wi.frequency / 1000f, wi.linkSpeed, wifiStandard(wi.wifiStandard))
                }
            }
            link.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            link.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "other"
        }
        val down = link?.linkDownstreamBandwidthKbps ?: 0
        out += LiveRow(
            "Network",
            net + (if (vpn) " · VPN" else "") + (if (down > 0) fmt(" · ≈ %.0f Mbps down", down / 1000f) else "")
        )

        out += LiveRow("Uptime", duration(SystemClock.elapsedRealtime()))
        rows = out
    }
}

// ===========================================================================
// Look: same paper-and-ink style as the other apps
// ===========================================================================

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

// ===========================================================================
// Activity
// ===========================================================================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("pixelinfo", MODE_PRIVATE)
        val live = Live(this)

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
                        InfoScreen(live, themeMode) { m ->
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
// UI
// ===========================================================================

@Composable
fun Hairline() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(LocalPal.current.hair))
}

@Composable
fun SectionTitle(title: String) {
    Column(Modifier.padding(top = 22.dp, bottom = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Hairline()
    }
}

/** Range-frame sparkline: history fills from the right, the latest sample is the red dot. */
@Composable
fun Spark(values: List<Float>, modifier: Modifier) {
    val pal = LocalPal.current
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        var lo = values.min()
        var hi = values.max()
        if (hi - lo < 1e-6f) {
            lo -= 0.5f
            hi += 0.5f
        }
        val start = HISTORY - values.size
        fun px(i: Int) = size.width * (start + i) / (HISTORY - 1)
        fun py(v: Float) = size.height * (0.05f + 0.9f * (1f - (v - lo) / (hi - lo)))
        val path = Path()
        values.forEachIndexed { i, v ->
            if (i == 0) path.moveTo(px(i), py(v)) else path.lineTo(px(i), py(v))
        }
        drawPath(path, pal.ink, style = Stroke(1.dp.toPx()))
        drawCircle(pal.accent, 2.dp.toPx(), Offset(px(values.size - 1), py(values.last())))
    }
}

@Composable
fun InfoRow(label: String, value: String, spark: List<Float>? = null) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            label,
            modifier = Modifier.width(116.dp),
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            color = pal.muted
        )
        if (spark != null) {
            Spark(spark, Modifier.width(64.dp).height(18.dp).align(Alignment.CenterVertically))
            Spacer(Modifier.width(10.dp))
        }
        Text(value, modifier = Modifier.weight(1f), style = Num.copy(fontSize = 15.sp))
    }
}

@Composable
fun ActionText(label: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 8.dp)
    )
}

fun report(live: List<LiveRow>, sections: List<Section>): String = buildString {
    appendLine("${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), PixelInfo report ${LocalDate.now()}")
    appendLine()
    appendLine("Now")
    for (r in live) appendLine("  ${r.label}: ${r.value}")
    for (s in sections) {
        appendLine()
        appendLine(s.title)
        for ((k, v) in s.rows) appendLine("  $k: $v")
    }
}

@Composable
fun InfoScreen(live: Live, themeMode: Int, onTheme: (Int) -> Unit) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val sections = remember { staticSections(ctx) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            live.refresh()
            delay(1000)
        }
    }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)
    ) {
        item {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("PixelInfo", style = MaterialTheme.typography.titleMedium, color = pal.muted)
                    Spacer(Modifier.weight(1f))
                    ActionText(if (copied) "copied" else "copy", if (copied) pal.accent else pal.muted) {
                        ctx.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("PixelInfo report", report(live.rows, sections)))
                        copied = true
                    }
                    Spacer(Modifier.width(18.dp))
                    val label = when (themeMode) {
                        1 -> "○ light"
                        2 -> "● dark"
                        else -> "◐ auto"
                    }
                    ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
                }
                Text(Build.MODEL, style = Num.copy(fontSize = 40.sp), modifier = Modifier.padding(top = 6.dp))
                Text(
                    "${Build.MANUFACTURER} · ${Build.DEVICE} · Android ${Build.VERSION.RELEASE} · patch ${Build.VERSION.SECURITY_PATCH}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = pal.muted
                )
            }
        }
        item {
            Column {
                SectionTitle("Now")
                for (r in live.rows) InfoRow(r.label, r.value, r.spark)
                Text(
                    "updates every second; sparklines show the last two minutes, red dot = now",
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = pal.muted,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        for (s in sections) {
            item {
                Column {
                    SectionTitle(s.title)
                    for ((k, v) in s.rows) InfoRow(k, v)
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
