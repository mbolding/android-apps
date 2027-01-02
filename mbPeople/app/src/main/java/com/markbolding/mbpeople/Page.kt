package com.markbolding.mbpeople

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Who's on the page, who's pinned, and your notes. Kept in this app only, in files/page.json. */
class Page(private val ctx: Context) {
    private val file = AtomicFile(File(ctx.filesDir, "page.json"))

    fun read(): Map<String, Mark> = try {
        val a = JSONArray(String(file.readFully()))
        (0 until a.length()).map { a.getJSONObject(it) }.associate { o ->
            val key = o.getString("key")
            key to Mark(key, o.optLong("id"), o.optLong("last"), o.optBoolean("pinned"), o.optString("note"))
        }
    } catch (e: java.io.FileNotFoundException) {
        emptyMap()
    }

    fun write(marks: Map<String, Mark>) {
        val a = JSONArray()
        marks.values.forEach { m ->
            a.put(JSONObject().put("key", m.key).put("id", m.id).put("last", m.last).put("pinned", m.pinned).put("note", m.note))
        }
        val out = file.startWrite()
        try {
            out.write(a.toString(1).toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    /**
     * Point marks at where their people are now. One whose person can't be found is kept as it is,
     * unseen, in case an account is only halfway through syncing: it may hold a note.
     */
    fun follow(marks: Map<String, Mark>, people: List<Person>): Map<String, Mark> {
        val byKey = people.associateBy { it.key }
        val byId = people.associateBy { it.id }
        val out = LinkedHashMap<String, Mark>()
        for (m in marks.values) {
            val p = byKey[m.key] ?: People.refind(ctx, m)?.let { byId[it] }
            val here = if (p == null) m else m.copy(key = p.key, id = p.id)
            // Two entries Android has since merged become one.
            val other = out[here.key]
            out[here.key] = if (other == null) here else here.copy(
                last = maxOf(here.last, other.last),
                pinned = here.pinned || other.pinned,
                note = listOf(other.note, here.note).filter { it.isNotBlank() }.distinct().joinToString("\n"),
            )
        }
        return out
    }
}
