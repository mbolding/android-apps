package com.markbolding.pixelair

import android.app.Activity
import android.content.Intent
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import android.nfc.tech.NfcB
import android.nfc.tech.NfcF
import android.nfc.tech.NfcV
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ===========================================================================
// Reading a tag
// ===========================================================================

data class TagRead(
    val time: String,
    val title: String,
    val uid: String,
    val techs: String,
    val details: List<Pair<String, String>>,
)

fun hex(b: ByteArray?): String = b?.joinToString(":") { String.format(Locale.US, "%02X", it) } ?: "none"

fun decodeRecord(r: NdefRecord): String {
    val type = String(r.type, Charsets.US_ASCII)
    return try {
        when {
            r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_URI) -> "link: ${r.toUri()}"
            r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_TEXT) -> {
                val p = r.payload
                val langLen = p[0].toInt() and 0x3F
                val utf16 = (p[0].toInt() and 0x80) != 0
                "text: " + String(p, 1 + langLen, p.size - 1 - langLen, if (utf16) Charsets.UTF_16 else Charsets.UTF_8)
            }
            r.tnf == NdefRecord.TNF_MIME_MEDIA -> "$type, ${r.payload.size} bytes"
            r.tnf == NdefRecord.TNF_ABSOLUTE_URI -> "link: $type"
            r.tnf == NdefRecord.TNF_EXTERNAL_TYPE && type == "android.com:pkg" ->
                "opens the app ${String(r.payload, Charsets.US_ASCII)}"
            r.tnf == NdefRecord.TNF_EXTERNAL_TYPE -> "$type, ${r.payload.size} bytes"
            else -> "${r.payload.size} bytes"
        }
    } catch (e: Exception) {
        "unreadable record"
    }
}

/**
 * Everything Android tells us about a tag without sending it commands.
 * For bank and transit cards that is only the chip type and the ID it announces (often random).
 */
fun describeTag(tag: Tag): TagRead {
    val techs = tag.techList.map { it.substringAfterLast('.') }
    val d = mutableListOf<Pair<String, String>>()
    NfcA.get(tag)?.let { d += "NFC-A" to "ATQA ${hex(it.atqa)} · SAK ${String.format(Locale.US, "0x%02X", it.sak)}" }
    NfcB.get(tag)?.let { d += "NFC-B" to "app data ${hex(it.applicationData)} · protocol ${hex(it.protocolInfo)}" }
    NfcF.get(tag)?.let { d += "NFC-F (FeliCa)" to "maker ${hex(it.manufacturer)} · system ${hex(it.systemCode)}" }
    NfcV.get(tag)?.let { d += "NFC-V (ISO 15693)" to String.format(Locale.US, "DSFID 0x%02X", it.dsfId) }
    IsoDep.get(tag)?.let {
        d += "ISO-DEP (ISO 14443-4)" to "historical bytes ${hex(it.historicalBytes)} · up to ${it.maxTransceiveLength} bytes per command"
    }
    val classic = MifareClassic.get(tag)
    classic?.let {
        val kind = when (it.type) {
            MifareClassic.TYPE_CLASSIC -> "Classic"
            MifareClassic.TYPE_PLUS -> "Plus"
            MifareClassic.TYPE_PRO -> "Pro"
            else -> "unknown"
        }
        val idNote = if (tag.id.size == 4) " · 4-byte ID, the same on every tap" else ""
        d += "MIFARE Classic" to "$kind · ${it.size} bytes · ${it.sectorCount} sectors$idNote"
    }
    val ultra = MifareUltralight.get(tag)
    ultra?.let {
        d += "MIFARE Ultralight" to when (it.type) {
            MifareUltralight.TYPE_ULTRALIGHT -> "Ultralight or NTAG"
            MifareUltralight.TYPE_ULTRALIGHT_C -> "Ultralight C"
            else -> "unknown type"
        }
    }
    Ndef.get(tag)?.let { n ->
        d += "NDEF" to "${n.type} · ${n.maxSize} bytes · " + if (n.isWritable) "writable" else "read-only"
        n.cachedNdefMessage?.records?.forEachIndexed { i, r -> d += "record ${i + 1}" to decodeRecord(r) }
    }
    if (NdefFormatable.get(tag) != null) {
        d += "NDEF" to if (classic != null) {
            // Android flags any MIFARE Classic without NDEF as formattable, but access systems keep
            // their data in key-protected sectors that apps can't see. Formatting could overwrite it.
            "none found; other data may sit in key-protected sectors (don't format a badge)"
        } else {
            "blank, can be formatted to hold data"
        }
    }

    val title = when {
        classic != null -> "MIFARE Classic card (access badges, hotel keys)"
        ultra != null -> "NTAG / Ultralight tag (stickers, key fobs)"
        "IsoDep" in techs -> "Smart card or phone (bank, transit, ID cards)"
        "NfcV" in techs -> "ISO 15693 tag (library books, ski passes, medical)"
        "NfcF" in techs -> "FeliCa card"
        else -> "NFC tag"
    }
    val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
    return TagRead(time, title, hex(tag.id), techs.joinToString(", "), d)
}

// ===========================================================================
// NFC tab: reader mode while visible, so tags come here instead of other apps
// ===========================================================================

@Composable
fun NfcTab(active: Boolean) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val activity = ctx as? Activity
    val nfc = remember { NfcAdapter.getDefaultAdapter(ctx) }
    var reads by remember { mutableStateOf<List<TagRead>>(emptyList()) }
    val enabled = nfc?.isEnabled == true

    DisposableEffect(active, enabled) {
        if (!active || activity == null || nfc == null || !enabled) return@DisposableEffect onDispose { }
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V
        nfc.enableReaderMode(activity, { tag ->
            val r = describeTag(tag)
            activity.runOnUiThread {
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                reads = (listOf(r) + reads).take(20)
            }
        }, flags, null)
        onDispose { runCatching { nfc.disableReaderMode(activity) } }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.padding(top = 8.dp)) {
                when {
                    nfc == null -> Note("This phone has no NFC.", pal.accent)
                    !enabled -> {
                        Note("NFC is turned off.", pal.accent)
                        ActionText("NFC settings", pal.accent) { ctx.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
                    }
                    else -> Text(
                        "Hold a tag, sticker or card against the back of the phone.",
                        style = MaterialTheme.typography.bodyLarge,
                        fontStyle = FontStyle.Italic
                    )
                }
                Note(
                    "Only what a tag announces is shown. Bank and transit cards give their chip type and an " +
                        "ID (often random, changing each tap); no card numbers are read."
                )
            }
        }
        items(reads.size) { i -> TagBlock(reads[i]) }
    }
}

@Composable
fun TagBlock(t: TagRead) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row {
            Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(t.time, style = Num.copy(fontSize = 13.sp), color = pal.muted)
        }
        InfoLine("ID", t.uid)
        InfoLine("technologies", t.techs)
        for ((k, v) in t.details) InfoLine(k, v)
    }
    Hairline()
}

@Composable
fun InfoLine(label: String, value: String) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            label,
            modifier = Modifier.width(120.dp),
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = pal.muted
        )
        Text(value, modifier = Modifier.weight(1f), style = Num.copy(fontSize = 13.sp))
    }
}
