package com.markbolding.pixelair

import android.annotation.SuppressLint
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

// ===========================================================================
// Cells
// ===========================================================================

data class CellRow(
    val title: String,
    val serving: Boolean,
    val ids: String,
    val signal: String,
    val dbm: Int?,
)

/** Android marks unknown values with Int.MAX_VALUE (CellInfo.UNAVAILABLE). */
fun v(x: Int): String = if (x == CellInfo.UNAVAILABLE) "–" else "$x"

fun bandsText(prefix: String, bands: IntArray): String =
    if (bands.isEmpty()) "" else " · band " + bands.joinToString(", ") { "$prefix$it" }

fun describeCell(c: CellInfo): CellRow = when (c) {
    is CellInfoLte -> {
        val id = c.cellIdentity
        val s = c.cellSignalStrength
        CellRow(
            "4G LTE" + bandsText("B", id.bands),
            c.isRegistered,
            "${id.mccString ?: "–"}-${id.mncString ?: "–"} · TAC ${v(id.tac)} · cell ${v(id.ci)} · PCI ${v(id.pci)} · EARFCN ${v(id.earfcn)}",
            "RSRP ${v(s.rsrp)} dBm · RSRQ ${v(s.rsrq)} dB · SNR ${v(s.rssnr)} dB · level ${s.level} of 4",
            s.rsrp.takeIf { it != CellInfo.UNAVAILABLE },
        )
    }
    is CellInfoNr -> {
        val id = c.cellIdentity as CellIdentityNr
        val s = c.cellSignalStrength as CellSignalStrengthNr
        val nci = if (id.nci == CellInfo.UNAVAILABLE_LONG) "–" else "${id.nci}"
        CellRow(
            "5G NR" + bandsText("n", id.bands),
            c.isRegistered,
            "${id.mccString ?: "–"}-${id.mncString ?: "–"} · TAC ${v(id.tac)} · cell $nci · PCI ${v(id.pci)} · NR-ARFCN ${v(id.nrarfcn)}",
            "SS-RSRP ${v(s.ssRsrp)} dBm · SS-RSRQ ${v(s.ssRsrq)} dB · SS-SINR ${v(s.ssSinr)} dB · level ${s.level} of 4",
            s.ssRsrp.takeIf { it != CellInfo.UNAVAILABLE },
        )
    }
    is CellInfoWcdma -> {
        val id = c.cellIdentity
        val s = c.cellSignalStrength
        CellRow(
            "3G WCDMA",
            c.isRegistered,
            "${id.mccString ?: "–"}-${id.mncString ?: "–"} · LAC ${v(id.lac)} · cell ${v(id.cid)} · PSC ${v(id.psc)} · UARFCN ${v(id.uarfcn)}",
            "${v(s.dbm)} dBm · level ${s.level} of 4",
            s.dbm.takeIf { it != CellInfo.UNAVAILABLE },
        )
    }
    is CellInfoGsm -> {
        val id = c.cellIdentity
        val s = c.cellSignalStrength
        CellRow(
            "2G GSM",
            c.isRegistered,
            "${id.mccString ?: "–"}-${id.mncString ?: "–"} · LAC ${v(id.lac)} · cell ${v(id.cid)} · BSIC ${v(id.bsic)} · ARFCN ${v(id.arfcn)}",
            "${v(s.dbm)} dBm · level ${s.level} of 4",
            s.dbm.takeIf { it != CellInfo.UNAVAILABLE },
        )
    }
    else -> CellRow(c.javaClass.simpleName.removePrefix("CellInfo"), c.isRegistered, "", "", null)
}

// ===========================================================================
// Cell tab
// ===========================================================================

const val CELL_HISTORY = 60

@SuppressLint("MissingPermission")
@Composable
fun CellTab(active: Boolean) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val tm = remember { ctx.getSystemService(TelephonyManager::class.java) }
    var rows by remember { mutableStateOf<List<CellRow>>(emptyList()) }
    val hist = remember { ArrayDeque<Float>() }
    var tick by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(active) {
        if (!active || tm == null) return@LaunchedEffect
        while (true) {
            try {
                tm.requestCellInfoUpdate(
                    ContextCompat.getMainExecutor(ctx),
                    object : TelephonyManager.CellInfoCallback() {
                        override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                            rows = cellInfo.map { describeCell(it) }.sortedByDescending { it.serving }
                            rows.firstOrNull { it.serving && it.dbm != null }?.dbm?.let {
                                hist.addLast(it.toFloat())
                                if (hist.size > CELL_HISTORY) hist.removeFirst()
                            }
                            note = if (rows.isEmpty()) "No cells reported. Is there a SIM, and is airplane mode off?" else null
                            tick++
                        }
                    }
                )
            } catch (e: SecurityException) {
                note = "needs the location permission"
            }
            delay(5_000)
        }
    }

    @Suppress("UNUSED_VARIABLE")
    val redraw = tick
    val operator = tm?.networkOperatorName.orEmpty().ifBlank { "no network" }
    val sim = tm?.simOperatorName.orEmpty().ifBlank { "no SIM" }
    val serving = rows.firstOrNull { it.serving }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.padding(top = 6.dp)) {
                Text("$operator · SIM: $sim", style = MaterialTheme.typography.titleMedium)
                if (serving?.dbm != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        Text(
                            "serving cell",
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.muted,
                            modifier = Modifier.width(96.dp)
                        )
                        Spark(hist.toList(), CELL_HISTORY, Modifier.weight(1f).height(22.dp))
                        Text(
                            "${serving.dbm} dBm",
                            style = Num.copy(fontSize = 14.sp),
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(72.dp)
                        )
                    }
                    Note("signal of the cell you're registered to, every 5 s for the last 5 minutes")
                }
                note?.let { Note(it, pal.accent) }
                SectionTitle("${rows.size} cells, serving first")
            }
        }
        items(rows.size) { i -> CellBlock(rows[i]) }
    }
}

@Composable
fun CellBlock(c: CellRow) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (c.serving) {
                Box(Modifier.size(7.dp).background(pal.accent))
                Spacer(Modifier.width(6.dp))
            }
            Text(
                c.title + if (c.serving) " · serving" else "",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (c.serving) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
            c.dbm?.let { Text("$it dBm", style = Num.copy(fontSize = 13.sp)) }
        }
        if (c.ids.isNotBlank()) Text(c.ids, style = Num.copy(fontSize = 12.sp), color = pal.muted)
        if (c.signal.isNotBlank()) Text(c.signal, style = Num.copy(fontSize = 12.sp), color = pal.muted)
        c.dbm?.let { SignalBar(it + 20, if (c.serving) pal.accent else pal.muted) }
    }
    Hairline()
}
