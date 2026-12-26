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
 * Cards: the text and pictures put in the drawer, newest first, with when it came and from which app.
 * Twenty are kept, plus any you pin, in a small file on the phone. Like the Mac's Text
 * Drawer, the clipboard is never watched: things only come in when you send them here, so a
 * password copied elsewhere never lands in the drawer by itself.
 */
data class Card(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val date: Long,
    val app: String?,
    val pinned: Boolean = false,
    /** For a picture: its file's name (see [Pictures]). [text] is empty then. */
    val picture: String? = null,
)

object Cards {
    const val LIMIT = 20

    private var file: File? = null
    private var list: List<Card> = emptyList()

    /** Bumped on every change, so the screen redraws. */
    val tick = mutableIntStateOf(0)

    val all: List<Card> get() = list

    /** The cards last deleted or cleared, for undo. Only in memory, and only until something new comes in. */
    var gone: List<Card> = emptyList()
        private set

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
                    picture = if (o.has("picture")) o.getString("picture") else null,
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
        Pictures.tidy(ctx, list.mapNotNull { it.picture }.toSet())
    }

    /** Keep [raw] as the newest card. The same text again moves up to the top, keeping its pin. */
    fun add(ctx: Context, raw: String, app: String?): Boolean {
        load(ctx)
        val text = raw.trim()
        if (text.isEmpty()) return false
        put(ctx, Card(text = text, date = System.currentTimeMillis(), app = app))
        return true
    }

    /** Keep a picture (a name from [Pictures.keep]) as the newest card. */
    fun addPicture(ctx: Context, name: String, app: String?) {
        load(ctx)
        put(ctx, Card(text = "", date = System.currentTimeMillis(), app = app, picture = name))
    }

    private fun put(ctx: Context, new: Card) {
        fun same(c: Card) = c.text == new.text && c.picture == new.picture
        val old = list.firstOrNull { same(it) }
        val card = new.copy(app = new.app ?: old?.app, pinned = old?.pinned ?: false)
        gone = emptyList()
        var unpinned = 0
        change(ctx, (listOf(card) + list.filter { !same(it) }).filter { c ->
            if (c.pinned) true else ++unpinned <= LIMIT
        })
    }

    private fun change(ctx: Context, new: List<Card>) {
        val kept = new.mapNotNull { it.picture }.toSet()
        list.mapNotNull { it.picture }.filter { it !in kept }.forEach { Pictures.letGo(ctx, it) }
        list = new
        save(ctx)
    }

    fun remove(ctx: Context, id: String) {
        takeOut(ctx) { it.id == id }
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
        takeOut(ctx) { !it.pinned }
    }

    private fun takeOut(ctx: Context, which: (Card) -> Boolean) {
        val (out, kept) = list.partition(which)
        if (out.isEmpty()) return
        gone = out
        change(ctx, kept)
    }

    /** Put back what was last deleted or cleared, where it was: the list is in order of date. A picture's file is still there, see [Pictures.letGo]. */
    fun undo(ctx: Context) {
        val back = gone
        gone = emptyList()
        change(ctx, (list + back).sortedByDescending { it.date })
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
                if (c.picture != null) put("picture", c.picture)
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

/** Put a card's text or picture on the clipboard. Android shows its own small note that it was copied. */
fun copyCard(ctx: Context, card: Card) {
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(
        if (card.picture == null) ClipData.newPlainText("Drawer", card.text)
        else ClipData.newUri(ctx.contentResolver, "Drawer", Pictures.uri(ctx, card.picture))
    )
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
