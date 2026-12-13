package com.markbolding.pixelnotes

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Path
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.floor
import kotlin.math.roundToInt

/** Page layout, in dp: the date header, then ruled rows. */
const val HEADER = 64f
const val ROW = 110f
const val MARGIN = 18f

/** A point of ink, in dp on the page, with the time it was drawn (ms). */
data class Pt(val x: Float, val y: Float, val t: Long)

data class Bounds(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l
    val h get() = b - t
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
    fun intersects(o: Bounds) = l <= o.r && o.l <= r && t <= o.b && o.t <= b
}

fun boxOf(pts: List<Pt>) = Bounds(pts.minOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.x }, pts.maxOf { it.y })

/** The ruled row a y position falls in (-1 in the header). */
fun rowAt(y: Float): Int = floor((y - HEADER) / ROW).toInt().coerceAtLeast(-1)

/**
 * Dropping a dragged line. The red rule marks the gap between lines nearest the finger, and the
 * line is inserted into that gap. Returns the gap (0 = above the first line) and the row the line
 * ends up on (one less when moving down, because the lines above it close up).
 */
fun dropGap(yDp: Float): Int = kotlin.math.round((yDp - HEADER) / ROW).toInt().coerceAtLeast(0)
fun dropRow(from: Int, yDp: Float): Int {
    val gap = dropGap(yDp)
    return if (gap > from) gap - 1 else gap
}

private val ids = AtomicLong(1)
fun nextId() = ids.getAndIncrement()

/** One stroke of ink. [shape] marks a cleaned-up line, box or circle (shape cleanup is off for now), never read as text. */
class Scribble(val id: Long, val pts: List<Pt>, val shape: Boolean) {
    val box = boxOf(pts)
    val row get() = rowAt(box.cy)

    /** The same stroke moved down by [dy] dp (up if negative), for moving lines. */
    fun shifted(dy: Float) = Scribble(id, pts.map { it.copy(y = it.y + dy) }, shape)

    /** The stroke as a path in dp, smoothed with quadratic curves (shapes stay straight-edged). */
    val path: Path by lazy { pathOf(pts, smooth = !shape) }
}

fun pathOf(pts: List<Pt>, smooth: Boolean): Path {
    val p = Path()
    if (pts.isEmpty()) return p
    p.moveTo(pts[0].x, pts[0].y)
    if (pts.size == 1) {
        p.lineTo(pts[0].x + 0.1f, pts[0].y + 0.1f)   // a dot
        return p
    }
    if (!smooth) {
        for (i in 1 until pts.size) p.lineTo(pts[i].x, pts[i].y)
        return p
    }
    for (i in 1 until pts.size) {
        val a = pts[i - 1]
        val b = pts[i]
        p.quadraticBezierTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2)
    }
    p.lineTo(pts.last().x, pts.last().y)
    return p
}

/** A note: typed text on some rows, plus ink anywhere. */
class Note(val id: String, val created: Long) {
    val strokes = mutableStateListOf<Scribble>()
    val rows = mutableStateMapOf<Int, String>()
    var modified by mutableLongStateOf(created)

    val isEmpty get() = strokes.isEmpty() && rows.values.all { it.isBlank() }

    fun summary(): String =
        rows.toSortedMap().values.firstOrNull { it.isNotBlank() }
            ?: if (strokes.isEmpty()) "empty" else "handwriting"

    fun text(): String = rows.toSortedMap().values.filter { it.isNotBlank() }.joinToString("\n")
}

/** Every note, newest first, each kept as a small JSON file in the app's storage. */
object Notes {
    val all = mutableStateListOf<Note>()
    private var dir: File? = null

    fun load(ctx: Context) {
        if (dir != null) return
        val d = File(ctx.filesDir, "notes").apply { mkdirs() }
        dir = d
        all.addAll(d.listFiles()?.mapNotNull { read(it) }?.sortedByDescending { it.created } ?: emptyList())
    }

    fun get(id: String) = all.firstOrNull { it.id == id }

    fun create(): Note {
        val n = Note(UUID.randomUUID().toString(), System.currentTimeMillis())
        all.add(0, n)
        save(n)
        return n
    }

    fun delete(n: Note) {
        all.remove(n)
        dir?.let { File(it, n.id + ".json").delete() }
    }

    fun save(n: Note) {
        n.modified = System.currentTimeMillis()
        val d = dir ?: return
        try {
            File(d, n.id + ".json").writeText(toJson(n).toString())
        } catch (e: Exception) {
        }
    }

    private fun r1(v: Float) = (v * 10).roundToInt() / 10.0

    private fun toJson(n: Note): JSONObject = JSONObject().apply {
        put("id", n.id)
        put("created", n.created)
        put("modified", n.modified)
        put("rows", JSONObject().apply { n.rows.forEach { (k, v) -> put(k.toString(), v) } })
        put("strokes", JSONArray().apply {
            n.strokes.forEach { s ->
                val t0 = s.pts.first().t
                put(JSONObject().apply {
                    put("shape", s.shape)
                    put("t0", t0)
                    // x, y, ms since the stroke began; repeated
                    put("p", JSONArray().apply {
                        s.pts.forEach { p ->
                            put(r1(p.x))
                            put(r1(p.y))
                            put(p.t - t0)
                        }
                    })
                })
            }
        })
    }

    private fun read(f: File): Note? = try {
        val o = JSONObject(f.readText())
        val n = Note(o.getString("id"), o.getLong("created"))
        o.optJSONObject("rows")?.let { r -> r.keys().forEach { k -> n.rows[k.toInt()] = r.getString(k) } }
        o.optJSONArray("strokes")?.let { a ->
            for (i in 0 until a.length()) {
                val s = a.getJSONObject(i)
                val p = s.getJSONArray("p")
                val t0 = s.optLong("t0")
                val pts = (0 until p.length() / 3).map { j ->
                    Pt(p.getDouble(3 * j).toFloat(), p.getDouble(3 * j + 1).toFloat(), t0 + p.getLong(3 * j + 2))
                }
                if (pts.isNotEmpty()) n.strokes.add(Scribble(nextId(), pts, s.optBoolean("shape")))
            }
        }
        n.modified = o.optLong("modified", n.created)
        n
    } catch (e: Exception) {
        null
    }
}
