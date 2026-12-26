package com.markbolding.phonepad

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

// ===========================================================================
// HID: what the computer sees. A keyboard (report 1) plus media keys (report 2).
// ===========================================================================

object Hid {
    const val ID_KEYBOARD: Byte = 1
    const val ID_CONSUMER: Byte = 2

    const val MOD_CTRL = 0x01
    const val MOD_SHIFT = 0x02
    const val MOD_ALT = 0x04
    const val MOD_GUI = 0x08   // the Command key on a Mac

    val DESCRIPTOR: ByteArray = intArrayOf(
        // Keyboard, report ID 1: 8 bytes = modifiers, reserved, 6 key slots
        0x05, 0x01, 0x09, 0x06, 0xA1, 0x01,
        0x85, 0x01,
        0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95, 0x08, 0x81, 0x02,             // modifier bits
        0x95, 0x01, 0x75, 0x08, 0x81, 0x01,             // reserved byte
        0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91, 0x02,   // LEDs
        0x95, 0x01, 0x75, 0x03, 0x91, 0x01,             // LED padding
        0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65,
        0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00, // 6 key slots
        0xC0,
        // Consumer control (media keys), report ID 2: one 16-bit usage
        0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01,
        0x85, 0x02,
        0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03,
        0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
        0xC0,
    ).map { it.toByte() }.toByteArray()

    val MODS = mapOf(
        "cmd" to MOD_GUI, "command" to MOD_GUI, "gui" to MOD_GUI, "win" to MOD_GUI,
        "ctrl" to MOD_CTRL, "control" to MOD_CTRL,
        "alt" to MOD_ALT, "opt" to MOD_ALT, "option" to MOD_ALT,
        "shift" to MOD_SHIFT,
    )

    val NAMED: Map<String, Int> = mapOf(
        "enter" to 0x28, "return" to 0x28, "esc" to 0x29, "escape" to 0x29,
        "backspace" to 0x2A, "delete" to 0x2A, "tab" to 0x2B, "space" to 0x2C,
        "fwddelete" to 0x4C, "right" to 0x4F, "left" to 0x50, "down" to 0x51, "up" to 0x52,
        "home" to 0x4A, "pageup" to 0x4B, "end" to 0x4D, "pagedown" to 0x4E,
    ) + (1..12).associate { "f$it" to 0x3A + it - 1 }

    val MEDIA = linkedMapOf(
        "play" to 0xCD, "next" to 0xB5, "prev" to 0xB6, "mute" to 0xE2,
        "volup" to 0xE9, "voldown" to 0xEA, "brightup" to 0x6F, "brightdown" to 0x70,
    )

    private const val PLAIN = "-=[]\\;'`,./"
    private val PLAIN_CODES = intArrayOf(0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38)
    private const val SHIFTED = "_+{}|:\"~<>?!@#\$%^&*()"
    private val SHIFTED_CODES = intArrayOf(
        0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38,
        0x1E, 0x1F, 0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27,
    )

    /** US layout: the key for a character, and whether it needs Shift. */
    fun forChar(c: Char): Pair<Int, Boolean>? = when (c) {
        in 'a'..'z' -> (0x04 + (c - 'a')) to false
        in 'A'..'Z' -> (0x04 + (c - 'A')) to true
        in '1'..'9' -> (0x1E + (c - '1')) to false
        '0' -> 0x27 to false
        '\n' -> 0x28 to false
        '\t' -> 0x2B to false
        ' ' -> 0x2C to false
        else -> {
            val i = PLAIN.indexOf(c)
            if (i >= 0) {
                PLAIN_CODES[i] to false
            } else {
                val j = SHIFTED.indexOf(c)
                if (j >= 0) SHIFTED_CODES[j] to true else null
            }
        }
    }
}

// ===========================================================================
// Actions: "keys cmd+c", "text Best,\nMark", "media play", "app Safari"
// ===========================================================================

sealed interface Action {
    data class Keys(val mod: Int, val code: Int) : Action
    data class Type(val text: String) : Action
    data class Media(val usage: Int) : Action
    data class App(val name: String) : Action
}

class ParseError(msg: String) : Exception(msg)

fun unescape(s: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '\\' && i + 1 < s.length) {
            when (val n = s[i + 1]) {
                'n' -> sb.append('\n')
                't' -> sb.append('\t')
                '\\' -> sb.append('\\')
                else -> sb.append(c).append(n)
            }
            i += 2
        } else {
            sb.append(c)
            i++
        }
    }
    return sb.toString()
}

fun parseKeys(arg: String): Action.Keys {
    var mod = 0
    var code = -1
    for (raw in arg.split('+')) {
        val t = raw.trim()
        if (t.isEmpty()) continue
        val lower = t.lowercase()
        val m = Hid.MODS[lower]
        if (m != null) {
            mod = mod or m
            continue
        }
        if (code != -1) throw ParseError("one key per combo, plus modifiers")
        val named = Hid.NAMED[lower]
        if (named != null) {
            code = named
            continue
        }
        if (t.length == 1) {
            val ch = if (t[0].isLetter()) t[0].lowercaseChar() else t[0]
            val hit = Hid.forChar(ch) ?: throw ParseError("unknown key '$t'")
            code = hit.first
            if (hit.second) mod = mod or Hid.MOD_SHIFT
            continue
        }
        throw ParseError("unknown key '$t'")
    }
    if (code == -1) throw ParseError("which key? e.g. keys cmd+c")
    return Action.Keys(mod, code)
}

fun parseAction(spec: String): Action {
    val s = spec.trim()
    if (s.isEmpty()) throw ParseError("no action")
    val kind = s.substringBefore(' ').lowercase()
    val arg = s.substringAfter(' ', "").trim()
    return when (kind) {
        "keys", "key" -> parseKeys(arg)
        "text" -> {
            if (arg.isEmpty()) throw ParseError("text needs something to type")
            val t = unescape(s.substringAfter(' ', ""))
            val bad = t.firstOrNull { Hid.forChar(it) == null }
            if (bad != null) throw ParseError("can't type '$bad' on a US keyboard")
            Action.Type(t)
        }
        "media" -> Action.Media(
            Hid.MEDIA[arg.lowercase()]
                ?: throw ParseError("media is one of: " + Hid.MEDIA.keys.joinToString(" "))
        )
        "app" -> if (arg.isEmpty()) throw ParseError("app needs a name") else Action.App(arg)
        else -> throw ParseError("start with keys, text, media or app")
    }
}

val KEY_GLYPHS = mapOf(
    "up" to "↑", "down" to "↓", "left" to "←", "right" to "→",
    "enter" to "↩", "return" to "↩", "tab" to "⇥", "esc" to "⎋", "escape" to "⎋",
    "backspace" to "⌫", "delete" to "⌫", "fwddelete" to "⌦", "space" to "space",
    "pageup" to "⇞", "pagedown" to "⇟", "home" to "↖", "end" to "↘",
)

/** Mac-style summary of a key combo, modifiers in Apple's order: ⌃⌥⇧⌘. */
fun keySymbols(spec: String): String {
    val canon = mapOf(
        "control" to "ctrl", "opt" to "alt", "option" to "alt",
        "command" to "cmd", "gui" to "cmd", "win" to "cmd",
    )
    val names = spec.trim().substringAfter(' ', "").split('+')
        .map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        .map { canon[it] ?: it }
    val order = listOf("ctrl" to "⌃", "alt" to "⌥", "shift" to "⇧", "cmd" to "⌘")
    val mods = order.filter { it.first in names }.joinToString("") { it.second }
    val key = names.firstOrNull { it !in listOf("ctrl", "alt", "shift", "cmd") } ?: ""
    return mods + (KEY_GLYPHS[key] ?: key.uppercase())
}

/** One-line description of what a key does, shown under its label. */
fun describe(spec: String): String {
    val action = try {
        parseAction(spec)
    } catch (e: ParseError) {
        return "⚠ " + (e.message ?: "invalid")
    }
    return when (action) {
        is Action.Keys -> keySymbols(spec)
        is Action.Type -> {
            val t = action.text.replace("\n", "↩").replace("\t", "⇥")
            "types “" + (if (t.length > 14) t.take(13) + "…" else t) + "”"
        }
        is Action.Media -> spec.trim().substringAfter(' ').trim().lowercase()
        is Action.App -> "opens ${action.name}"
    }
}

// ===========================================================================
// Bluetooth: register as a keyboard, connect to a paired computer, send keys
// ===========================================================================

@SuppressLint("MissingPermission")   // callers check BLUETOOTH_CONNECT first
class HidController(context: Context) {
    private companion object {
        const val OFF = "Bluetooth is off, turn it on to carry on"
    }

    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val prefs = appContext.getSharedPreferences("phonepad", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queue = Channel<Action>(Channel.UNLIMITED)

    var status by mutableStateOf("starting")
        private set
    var registered by mutableStateOf(false)
        private set
    var host by mutableStateOf<BluetoothDevice?>(null)
        private set
    val connected: Boolean get() = host != null

    @Volatile private var hid: BluetoothHidDevice? = null
    @Volatile private var target: BluetoothDevice? = null

    /** True once Android has been asked for the keyboard service. It hands it over again by itself after Bluetooth has been off. */
    private var asked = false

    private val bluetoothSwitch = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                // Without the permission, the screen asks for it and starts things once it has it.
                BluetoothAdapter.STATE_ON -> if (hasBtPermission(c)) {
                    start()
                    main.postDelayed(askAgain, 3_000L)
                }
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    main.removeCallbacks(askAgain)
                    hid = null
                    registered = false
                    updateHost(null)
                    status = OFF
                }
            }
        }
    }

    /** In case Android didn't hand the service over again by itself. */
    private val askAgain = Runnable {
        if (hid == null) {
            asked = false
            start()
        }
    }

    init {
        // Actions run one at a time, in order, off the main thread.
        scope.launch {
            for (a in queue) runCatching { perform(a) }
        }
        // EXPORTED because the Bluetooth part of Android isn't "the system" by the rule for
        // NOT_EXPORTED. Only Android can send this broadcast, so nobody can fake it.
        ContextCompat.registerReceiver(
            appContext, bluetoothSwitch, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED
        )
    }

    fun nameOf(d: BluetoothDevice): String =
        try { d.name ?: d.address } catch (e: SecurityException) { d.address }

    fun bonded(): List<BluetoothDevice> = try {
        adapter?.bondedDevices?.toList()?.sortedBy { nameOf(it).lowercase() } ?: emptyList()
    } catch (e: SecurityException) {
        emptyList()
    }

    private fun updateHost(d: BluetoothDevice?) {
        host = d
        target = d
    }

    private fun idleStatus() = when {
        adapter?.isEnabled != true -> OFF
        registered -> "ready, not connected"
        else -> "not registered as a keyboard"
    }

    private fun lastHost(): BluetoothDevice? {
        val addr = prefs.getString("lastHost", null) ?: return null
        return bonded().firstOrNull { it.address == addr }
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, isRegistered: Boolean) {
            main.post {
                registered = isRegistered
                if (isRegistered) {
                    status = idleStatus()
                    // Reconnect to whichever computer we used last.
                    val d = pluggedDevice ?: lastHost()
                    if (d != null && host == null) {
                        status = "connecting to ${nameOf(d)}…"
                        runCatching { hid?.connect(d) }
                    }
                } else {
                    updateHost(null)
                    status = idleStatus()
                }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            main.post {
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    updateHost(device)
                    status = "connected to ${nameOf(device)}"
                    prefs.edit().putString("lastHost", device.address).apply()
                } else if (state == BluetoothProfile.STATE_CONNECTING) {
                    status = "connecting to ${nameOf(device)}…"
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    if (host == null || host?.address == device.address) {
                        updateHost(null)
                        status = idleStatus()
                    }
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val data = if (id == Hid.ID_CONSUMER) ByteArray(2) else ByteArray(8)
            runCatching { hid?.replyReport(device, type, id, data) }
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            runCatching { hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS) }
        }

        override fun onVirtualCableUnplug(device: BluetoothDevice) {
            main.post {
                updateHost(null)
                status = idleStatus()
            }
        }
    }

    private val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            if (hid != null && registered) return
            val h = proxy as BluetoothHidDevice
            hid = h
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "mbPad", "mb macro pad", "markbolding",
                BluetoothHidDevice.SUBCLASS1_KEYBOARD, Hid.DESCRIPTOR
            )
            val ok = try {
                h.registerApp(sdp, null, null, executor, callback)
            } catch (e: SecurityException) {
                false
            }
            status = if (ok) "registering as a keyboard…" else "couldn't register as a keyboard"
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null
            registered = false
            updateHost(null)
            status = if (adapter?.isEnabled == true) "Bluetooth keyboard service stopped" else OFF
        }
    }

    /** Become a keyboard. Safe to call again: it does nothing once that's under way. */
    fun start() {
        val a = adapter
        if (a == null) {
            status = "this phone has no Bluetooth"
            return
        }
        if (!a.isEnabled) {
            status = OFF
            return
        }
        if (hid == null) {
            status = "starting…"
            if (asked) return
            asked = true
            if (!a.getProfileProxy(appContext, listener, BluetoothProfile.HID_DEVICE)) {
                asked = false
                status = "Bluetooth keyboard mode isn't available on this phone"
            }
        }
    }

    fun connect(d: BluetoothDevice) {
        val h = hid ?: return
        host?.let { if (it.address != d.address) runCatching { h.disconnect(it) } }
        status = "connecting to ${nameOf(d)}…"
        runCatching { h.connect(d) }
    }

    fun disconnect() {
        val h = hid ?: return
        host?.let { runCatching { h.disconnect(it) } }
    }

    fun stop() {
        runCatching { appContext.unregisterReceiver(bluetoothSwitch) }
        main.removeCallbacks(askAgain)
        val h = hid
        if (h != null) {
            runCatching { h.unregisterApp() }
            runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, h) }
        }
        hid = null
        registered = false
        updateHost(null)
        scope.cancel()
        executor.shutdown()
    }

    /** Queue an action for the connected computer. False if nothing is connected. */
    fun run(a: Action): Boolean {
        if (target == null) return false
        queue.trySend(a)
        return true
    }

    // ---- sending ----

    private fun send(id: Byte, data: ByteArray) {
        val h = hid ?: return
        val d = target ?: return
        runCatching { h.sendReport(d, id.toInt(), data) }
    }

    private suspend fun tap(mod: Int, code: Int) {
        if (mod != 0) {   // modifiers down first, the way a person presses them
            send(Hid.ID_KEYBOARD, byteArrayOf(mod.toByte(), 0, 0, 0, 0, 0, 0, 0))
            delay(10)
        }
        send(Hid.ID_KEYBOARD, byteArrayOf(mod.toByte(), 0, code.toByte(), 0, 0, 0, 0, 0))
        delay(15)
        send(Hid.ID_KEYBOARD, ByteArray(8))
        delay(15)
    }

    private suspend fun typeText(t: String) {
        for (c in t) {
            val (code, shift) = Hid.forChar(c) ?: continue
            tap(if (shift) Hid.MOD_SHIFT else 0, code)
        }
    }

    private suspend fun media(usage: Int) {
        send(Hid.ID_CONSUMER, byteArrayOf((usage and 0xFF).toByte(), ((usage shr 8) and 0xFF).toByte()))
        delay(30)
        send(Hid.ID_CONSUMER, ByteArray(2))
        delay(15)
    }

    private suspend fun perform(a: Action) {
        when (a) {
            is Action.Keys -> tap(a.mod, a.code)
            is Action.Type -> typeText(a.text)
            is Action.Media -> media(a.usage)
            is Action.App -> {          // Spotlight: ⌘Space, type the name, Enter
                tap(Hid.MOD_GUI, 0x2C)
                delay(400)
                typeText(a.name)
                delay(500)
                tap(0, 0x28)
            }
        }
    }
}

// ===========================================================================
// Keys and their storage
// ===========================================================================

data class PadKey(val label: String, val action: String, val color: Int)

val KEY_COLORS: List<Int> = listOf(
    0xFFB06A2C, 0xFF4F7D4B, 0xFF3D628F, 0xFF8A4F7D,
    0xFFA33B3B, 0xFF2F7F7A, 0xFF8C7A3A, 0xFF6E6E68,
).map { it.toInt() }

val DEFAULT_KEYS = listOf(
    PadKey("Copy", "keys cmd+c", KEY_COLORS[2]),
    PadKey("Paste", "keys cmd+v", KEY_COLORS[2]),
    PadKey("Undo", "keys cmd+z", KEY_COLORS[4]),
    PadKey("Find", "keys cmd+f", KEY_COLORS[1]),
    PadKey("Save", "keys cmd+s", KEY_COLORS[1]),
    PadKey("Screenshot", "keys cmd+shift+4", KEY_COLORS[0]),
    PadKey("Spotlight", "keys cmd+space", KEY_COLORS[3]),
    PadKey("Mission", "keys ctrl+up", KEY_COLORS[3]),
    PadKey("Lock", "keys ctrl+cmd+q", KEY_COLORS[4]),
    PadKey("Signature", "text Best,\\nMark", KEY_COLORS[5]),
    PadKey("Safari", "app Safari", KEY_COLORS[6]),
    PadKey("Terminal", "app Terminal", KEY_COLORS[6]),
)

const val KEY_COUNT = 12

fun loadKeys(prefs: SharedPreferences): List<PadKey> {
    val s = prefs.getString("keys", null) ?: return DEFAULT_KEYS
    return try {
        val arr = JSONArray(s)
        List(KEY_COUNT) { i ->
            if (i < arr.length()) {
                val o = arr.getJSONObject(i)
                PadKey(o.optString("label"), o.optString("action"), o.optInt("color", KEY_COLORS[i % KEY_COLORS.size]))
            } else {
                DEFAULT_KEYS[i]
            }
        }
    } catch (e: Exception) {
        DEFAULT_KEYS
    }
}

fun saveKeys(prefs: SharedPreferences, keys: List<PadKey>) {
    val arr = JSONArray()
    for (k in keys) {
        arr.put(JSONObject().put("label", k.label).put("action", k.action).put("color", k.color))
    }
    prefs.edit().putString("keys", arr.toString()).apply()
}

// ===========================================================================
// Look: same paper-and-ink style as mbGauss
// ===========================================================================

data class Pal(
    val paper: Color, val ink: Color, val muted: Color, val hair: Color, val accent: Color,
)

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

val BT_PERMS = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)

fun hasBtPermission(ctx: Context) = BT_PERMS.all {
    ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
}

class MainActivity : ComponentActivity() {
    private lateinit var hid: HidController

    /** Goes up on every return to the app, to look at the permission again. */
    private var returns by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        returns++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hid = HidController(this)
        val prefs = getSharedPreferences("phonepad", MODE_PRIVATE)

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
                darkColorScheme(
                    background = pal.paper, surface = pal.paper, onBackground = pal.ink,
                    onSurface = pal.ink, primary = pal.ink, surfaceContainerHigh = pal.paper,
                )
            } else {
                lightColorScheme(
                    background = pal.paper, surface = pal.paper, onBackground = pal.ink,
                    onSurface = pal.ink, primary = pal.ink, surfaceContainerHigh = pal.paper,
                )
            }
            CompositionLocalProvider(LocalPal provides pal) {
                MaterialTheme(colorScheme = scheme, typography = typo) {
                    Surface(Modifier.fillMaxSize(), color = pal.paper, contentColor = pal.ink) {
                        App(hid, prefs, returns, themeMode) { m ->
                            themeMode = m
                            prefs.edit().putInt("theme", m).apply()
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        hid.stop()
        super.onDestroy()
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
fun ActionText(label: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 8.dp)
    )
}

@Composable
fun App(hid: HidController, prefs: SharedPreferences, returns: Int, themeMode: Int, onTheme: (Int) -> Unit) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val view = LocalView.current

    var granted by remember { mutableStateOf(hasBtPermission(ctx)) }
    val askPerms = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { res -> granted = res.values.all { it } }
    LaunchedEffect(Unit) { if (!granted) askPerms.launch(BT_PERMS) }
    // The permission may have been given in Settings while mbPad was away.
    LaunchedEffect(returns) { granted = hasBtPermission(ctx) }
    LaunchedEffect(granted) { if (granted) hid.start() }
    LaunchedEffect(hid.connected) { view.keepScreenOn = hid.connected }

    val discoverable = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { }

    var keys by remember { mutableStateOf(loadKeys(prefs)) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var editIdx by rememberSaveable { mutableIntStateOf(-1) }
    var flash by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(flash) {
        if (flash != null) {
            delay(1800)
            flash = null
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("mbPad", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            ActionText(if (editing) "done" else "edit", if (editing) pal.accent else pal.muted) {
                editing = !editing
            }
            Spacer(Modifier.width(18.dp))
            val label = when (themeMode) {
                1 -> "○ light"
                2 -> "● dark"
                else -> "◐ auto"
            }
            ActionText(label, pal.muted) { onTheme((themeMode + 1) % 3) }
        }
        Hairline()

        if (!granted) {
            Text(
                "mbPad needs the Nearby devices permission to act as a Bluetooth keyboard.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 10.dp)
            )
            ActionText("allow", pal.accent) { askPerms.launch(BT_PERMS) }
        } else {
            ConnectionBar(hid) {
                discoverable.launch(
                    Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                        .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                )
            }
        }
        Hairline()
        Spacer(Modifier.height(12.dp))

        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in 0 until KEY_COUNT / 3) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (c in 0 until 3) {
                        val i = r * 3 + c
                        KeyCell(keys[i], hid.connected, editing, Modifier.weight(1f).fillMaxHeight()) {
                            if (editing) {
                                editIdx = i
                            } else {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                val a = try { parseAction(keys[i].action) } catch (e: ParseError) { null }
                                if (a == null) {
                                    flash = "key ${i + 1} has no job yet, tap edit to give it one"
                                } else if (!hid.run(a)) {
                                    flash = "not connected to a computer"
                                }
                            }
                        }
                    }
                }
            }
        }

        Text(
            flash ?: if (editing) "tap a key to change it" else "tap a key to send it",
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = if (flash != null) pal.accent else pal.muted,
            modifier = Modifier.padding(vertical = 10.dp)
        )
    }

    if (editIdx >= 0) {
        val idx = editIdx
        EditDialog(idx, keys[idx], onDismiss = { editIdx = -1 }) { k ->
            keys = keys.toMutableList().also { it[idx] = k }
            saveKeys(prefs, keys)
            editIdx = -1
        }
    }
}

@Composable
fun ConnectionBar(hid: HidController, onPairNew: () -> Unit) {
    val pal = LocalPal.current
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(8.dp).clip(CircleShape)
                    .background(if (hid.connected) pal.accent else pal.hair)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                hid.status,
                style = MaterialTheme.typography.bodyMedium,
                color = if (hid.connected) pal.ink else pal.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row {
            Box {
                ActionText(if (hid.connected) "switch computer" else "connect to…") { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    val devices = hid.bonded()
                    if (devices.isEmpty()) {
                        DropdownMenuItem(text = { Text("nothing paired yet") }, onClick = { menu = false })
                    }
                    for (d in devices) {
                        DropdownMenuItem(
                            text = { Text(hid.nameOf(d)) },
                            onClick = {
                                menu = false
                                hid.connect(d)
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.width(22.dp))
            if (hid.connected) {
                ActionText("disconnect", pal.muted) { hid.disconnect() }
            } else {
                ActionText("pair new", pal.muted) { onPairNew() }
            }
        }
    }
}

@Composable
fun KeyCell(key: PadKey, live: Boolean, editing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val pal = LocalPal.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val keyColor = Color(key.color)
    val empty = key.action.isBlank()
    Box(
        modifier
            .border(0.5.dp, if (editing) pal.muted else pal.hair)
            .background(if (pressed) keyColor.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(8.dp)
    ) {
        Box(
            Modifier.align(Alignment.TopStart).size(7.dp).clip(CircleShape)
                .background(if (empty) pal.hair else keyColor)
        )
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (empty) "–" else key.label.ifBlank { "key" },
                style = MaterialTheme.typography.titleLarge,
                color = if (live || editing) pal.ink else pal.muted,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!empty) {
                Text(
                    describe(key.action),
                    style = Num.copy(fontSize = 12.sp),
                    color = pal.muted,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

const val HELP = "keys cmd+shift+4    (cmd ctrl opt shift)\n" +
    "text Best,\\nMark    (\\n Enter, \\t Tab)\n" +
    "media play | next | prev | mute\n" +
    "app Safari    (opens it with Spotlight)\n" +
    "Leave the action blank for no job."

@Composable
fun EditDialog(index: Int, key: PadKey, onDismiss: () -> Unit, onSave: (PadKey) -> Unit) {
    val pal = LocalPal.current
    var name by remember(index) { mutableStateOf(key.label) }
    var spec by remember(index) { mutableStateOf(key.action) }
    var color by remember(index) { mutableIntStateOf(key.color) }
    val error: String? = if (spec.isBlank()) {
        null
    } else {
        try {
            parseAction(spec)
            null
        } catch (e: ParseError) {
            e.message ?: "invalid"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.paper,
        title = { Text("Key ${index + 1}", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(14) },
                    label = { Text("label") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = spec,
                    onValueChange = { spec = it },
                    label = { Text("action") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = {
                        Text(error ?: if (spec.isBlank()) "no job" else describe(spec))
                    }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (c in KEY_COLORS) {
                        Box(
                            Modifier.size(24.dp).clip(CircleShape).background(Color(c))
                                .then(if (c == color) Modifier.border(2.dp, pal.ink, CircleShape) else Modifier)
                                .clickable { color = c }
                        )
                    }
                }
                Text(HELP, style = MaterialTheme.typography.bodySmall, color = pal.muted)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(PadKey(name.trim(), spec.trim(), color)) }, enabled = error == null) {
                Text("save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("cancel") }
        },
    )
}
