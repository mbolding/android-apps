package com.markbolding.pixeldrawer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.text.format.DateUtils
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Cards: the text put in the drawer, newest first, with when it came and from which app.
 * Twenty are kept, plus any you pin, in a small file on the phone. Like the Mac's Text
 * Drawer, the clipboard is never watched: text only comes in when you send it here, so a
 * password copied elsewhere never lands in the drawer by itself.
 */
data class Card(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val date: Long,
    val app: String?,
    val pinned: Boolean = false,
)

object Cards {
    const val LIMIT = 20

    private var file: File? = null
    private var list: List<Card> = emptyList()

    /** Bumped on every change, so the screen redraws. */
    val tick = mutableIntStateOf(0)

    val all: List<Card> get() = list

    fun load(ctx: Context) {
        if (file != null) return
        val f = File(ctx.applicationContext.filesDir, "cards.json")
        file = f
        list = try {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Card(
                    id = o.getString("id"),
                    text = o.getString("text"),
                    date = o.getLong("date"),
                    app = if (o.has("app")) o.getString("app") else null,
                    pinned = o.optBoolean("pinned"),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Keep [raw] as the newest card. The same text again moves up to the top, keeping its pin. */
    fun add(ctx: Context, raw: String, app: String?): Boolean {
        load(ctx)
        val text = raw.trim()
        if (text.isEmpty()) return false
        val old = list.firstOrNull { it.text == text }
        val card = Card(text = text, date = System.currentTimeMillis(), app = app ?: old?.app, pinned = old?.pinned ?: false)
        var unpinned = 0
        list = (listOf(card) + list.filter { it.text != text }).filter { c ->
            if (c.pinned) true else ++unpinned <= LIMIT
        }
        save(ctx)
        return true
    }

    fun remove(ctx: Context, id: String) {
        list = list.filter { it.id != id }
        save(ctx)
    }

    fun togglePin(ctx: Context, id: String) {
        list = list.map { if (it.id == id) it.copy(pinned = !it.pinned) else it }
        save(ctx)
    }

    fun edit(ctx: Context, id: String, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return remove(ctx, id)
        list = list.map { if (it.id == id) it.copy(text = t) else it }
        save(ctx)
    }

    fun clearUnpinned(ctx: Context) {
        list = list.filter { it.pinned }
        save(ctx)
    }

    fun get(ctx: Context, id: String): Card? {
        load(ctx)
        return list.firstOrNull { it.id == id }
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        list.forEach { c ->
            a.put(JSONObject().apply {
                put("id", c.id)
                put("text", c.text)
                put("date", c.date)
                if (c.app != null) put("app", c.app)
                if (c.pinned) put("pinned", true)
            })
        }
        try {
            val f = file ?: File(ctx.applicationContext.filesDir, "cards.json")
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(a.toString())
            tmp.renameTo(f)
        } catch (e: Exception) {
        }
        tick.intValue++
        DrawerWidget.update(ctx)
    }
}

/** Put a card's text on the clipboard. Android shows its own small note that it was copied. */
fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText("Drawer", text))
}

/** The clipboard's text, if any. Only works while one of our windows has focus. */
fun clipboardText(ctx: Context): String? {
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    val item = clip.getItemAt(0)
    val t = item.text?.toString() ?: item.uri?.toString() ?: item.coerceToText(ctx)?.toString()
    return t?.takeIf { it.isNotBlank() }
}

/** An app's name from its package, or null for the system and ourselves. */
fun appName(ctx: Context, pkg: String?): String? {
    if (pkg.isNullOrEmpty() || pkg == "android" || pkg == ctx.packageName || pkg.startsWith("com.android.intentresolver")) return null
    return try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))).toString()
    } catch (e: Exception) {
        null
    }
}

/** For the widget, which isn't redrawn as time passes: "11:20 · Chrome" today, "Dec 4" before. */
fun stamp(ctx: Context, card: Card): String {
    val flags = if (DateUtils.isToday(card.date)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    return listOfNotNull(DateUtils.formatDateTime(ctx, card.date, flags), card.app).joinToString("  ·  ")
}

/** "just now · Chrome", "5 min. ago", "yesterday", … */
fun caption(card: Card, now: Long): String {
    val age = now - card.date
    val whenText = if (age < 45_000L) "just now" else
        DateUtils.getRelativeTimeSpanString(card.date, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
    return listOfNotNull(whenText, card.app).joinToString("  ·  ")
}
