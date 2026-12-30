package com.markbolding.mbrace

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

const val HALF = 6.5f                 // half the width of the road, metres
const val VERGE = 9f                  // how far past the edge you get before the pen is lifted
private const val STEP = 4f           // metres between points on the centreline

/**
 * A closed course: a smooth centreline as evenly spaced points, with the line a good driver
 * would take and how fast each part of it can be driven. No Android in here.
 * x is east, y is north, headings are in radians anticlockwise from east.
 */
class Track(val name: String, val key: String, control: List<Pair<Float, Float>>) {
    val n: Int
    val x: FloatArray
    val y: FloatArray
    val tx: FloatArray                // direction of travel, unit length
    val ty: FloatArray
    val bend: FloatArray              // curvature, positive to the left
    val gap: Float                    // metres between points
    val length: Float
    val line: FloatArray              // the racing line, metres left of centre
    val pace: FloatArray              // how fast the racing line can be driven, m/s
    val signs: List<Sign>             // arrow boards on the outside of the sharp bends

    class Sign(val x: Float, val y: Float, val h: Float, val left: Boolean)

    init {
        // Catmull-Rom through the control points, evened out, softened, evened out again.
        val m = control.size
        val fx = ArrayList<Float>(); val fy = ArrayList<Float>()
        for (i in 0 until m) {
            val a = control[(i + m - 1) % m]; val b = control[i]
            val c = control[(i + 1) % m]; val d = control[(i + 2) % m]
            for (j in 0 until 40) {
                val t = j / 40f
                fx += spline(a.first, b.first, c.first, d.first, t)
                fy += spline(a.second, b.second, c.second, d.second, t)
            }
        }
        var px = fx.toFloatArray(); var py = fy.toFloatArray()
        even(px, py).let { px = it.first; py = it.second }
        repeat(14) { px = soften(px); py = soften(py) }
        even(px, py).let { px = it.first; py = it.second }
        n = px.size

        // Start on the straightest stretch, with room behind the line for the grid.
        val k0 = curvature(px, py)
        var start = 0; var least = Float.MAX_VALUE
        for (i in 0 until n) {
            var s = 0f
            for (j in -16..12) s += abs(k0[(i + j + n) % n])
            if (s < least) { least = s; start = i }
        }
        x = FloatArray(n) { px[(it + start) % n] }
        y = FloatArray(n) { py[(it + start) % n] }
        bend = curvature(x, y)
        tx = FloatArray(n); ty = FloatArray(n)
        var total = 0f
        for (i in 0 until n) {
            val a = (i + n - 1) % n; val b = (i + 1) % n
            val dx = x[b] - x[a]; val dy = y[b] - y[a]; val d = hypot(dx, dy)
            tx[i] = dx / d; ty[i] = dy / d
            total += hypot(x[b] - x[i], y[b] - y[i])
        }
        length = total
        gap = total / n
        line = racingLine()
        pace = paceOf(line)
        signs = putSigns()
    }

    fun wrap(i: Int) = ((i % n) + n) % n
    fun heading(i: Int) = atan2(ty[wrap(i)], tx[wrap(i)])
    fun lineX(i: Int): Float { val j = wrap(i); return x[j] - ty[j] * line[j] }
    fun lineY(i: Int): Float { val j = wrap(i); return y[j] + tx[j] * line[j] }

    /** The tightest bend's radius, and the closest two separate parts of the road come. */
    fun tightest() = 1f / bend.maxOf { abs(it) }
    fun closest(): Float {
        var least = Float.MAX_VALUE
        val away = (70f / gap).toInt()
        for (i in 0 until n) for (j in i + away until n) {
            if (n - (j - i) < away) continue
            least = min(least, hypot(x[i] - x[j], y[i] - y[j]))
        }
        return least
    }
    fun good() = tightest() > 13f && closest() > 2 * HALF + 9f

    private fun putSigns(): List<Sign> {
        val out = ArrayList<Sign>()
        for (i in 0 until n step 3) {
            val k = bend[i]
            if (abs(k) < 0.022f) continue
            val off = if (k > 0) -HALF - 5f else HALF + 5f
            val sx = x[i] - ty[i] * off; val sy = y[i] + tx[i] * off
            if ((0 until n).all { hypot(x[it] - sx, y[it] - sy) > HALF + 3f }) out += Sign(sx, sy, heading(i), k > 0)
        }
        return out
    }

    /** Slide each point across the road until the whole line bends as little as it can. */
    private fun racingLine(): FloatArray {
        val o = FloatArray(n)
        val room = HALF - 1.7f
        for (hop in intArrayOf(12, 8, 5, 3, 2, 1)) {
            repeat(260) {
                for (i in 0 until n) {
                    fun qx(j: Int): Float { val k = wrap(j); return x[k] - ty[k] * o[k] }
                    fun qy(j: Int): Float { val k = wrap(j); return y[k] + tx[k] * o[k] }
                    val ex = (4 * (qx(i - hop) + qx(i + hop)) - qx(i - 2 * hop) - qx(i + 2 * hop)) / 6 - qx(i)
                    val ey = (4 * (qy(i - hop) + qy(i + hop)) - qy(i - 2 * hop) - qy(i + 2 * hop)) / 6 - qy(i)
                    o[i] = (o[i] + 0.6f * (-ty[i] * ex + tx[i] * ey)).coerceIn(-room, room)
                }
            }
        }
        return o
    }

    private fun paceOf(o: FloatArray): FloatArray {
        val lx = FloatArray(n) { x[it] - ty[it] * o[it] }
        val ly = FloatArray(n) { y[it] + tx[it] * o[it] }
        val k = curvature(lx, ly)
        val v = FloatArray(n) { min(TOP, sqrt(GRIP * 0.92f / max(1e-4f, abs(k[it])))) }
        for (round in 0..1) for (i in n - 1 downTo 0) {
            val next = v[(i + 1) % n]
            v[i] = min(v[i], sqrt(next * next + 2 * BRAKE * 0.72f * gap))
        }
        return v
    }

    private fun spline(a: Float, b: Float, c: Float, d: Float, t: Float) =
        0.5f * (2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t * t + (3 * b - a - 3 * c + d) * t * t * t)

    private fun soften(v: FloatArray) = FloatArray(v.size) {
        0.25f * v[(it + v.size - 1) % v.size] + 0.5f * v[it] + 0.25f * v[(it + 1) % v.size]
    }

    private fun even(px: FloatArray, py: FloatArray): Pair<FloatArray, FloatArray> {
        val m = px.size
        val at = FloatArray(m + 1)
        for (i in 0 until m) at[i + 1] = at[i] + hypot(px[(i + 1) % m] - px[i], py[(i + 1) % m] - py[i])
        val count = (at[m] / STEP).toInt()
        val ox = FloatArray(count); val oy = FloatArray(count)
        var j = 0
        for (i in 0 until count) {
            val s = at[m] * i / count
            while (at[j + 1] < s) j++
            val t = (s - at[j]) / max(1e-6f, at[j + 1] - at[j])
            ox[i] = px[j] + (px[(j + 1) % m] - px[j]) * t
            oy[i] = py[j] + (py[(j + 1) % m] - py[j]) * t
        }
        return ox to oy
    }

    private fun curvature(px: FloatArray, py: FloatArray): FloatArray {
        val m = px.size
        return FloatArray(m) {
            val a = (it + m - 2) % m; val c = (it + 2) % m
            val ux = px[it] - px[a]; val uy = py[it] - py[a]
            val vx = px[c] - px[it]; val vy = py[c] - py[it]
            val wx = px[c] - px[a]; val wy = py[c] - py[a]
            2 * (ux * vy - uy * vx) / max(1e-3f, hypot(ux, uy) * hypot(vx, vy) * hypot(wx, wy))
        }
    }

    companion object {
        val NAMES = listOf("Quarto", "Octavo", "Foolscap", "today")

        fun make(which: Int, day: Long): Track = when (which) {
            0 -> Track("Quarto", "quarto", listOf(
                -250f to -90f, -80f to -130f, 120f to -125f, 260f to -80f, 270f to 30f, 160f to 70f,
                60f to 30f, -20f to 50f, -60f to 130f, -180f to 140f, -280f to 50f))
            1 -> Track("Octavo", "octavo", listOf(
                -160f to -90f, 0f to -110f, 150f to -90f, 170f to -20f, 90f to 0f, 60f to 50f, 150f to 90f,
                120f to 140f, 0f to 130f, -30f to 60f, -80f to 20f, -110f to 80f, -190f to 90f, -210f to 0f))
            2 -> Track("Foolscap", "foolscap", listOf(
                -380f to -140f, -150f to -180f, 100f to -150f, 170f to -80f, 260f to -150f, 390f to -110f,
                400f to 30f, 300f to 100f, 200f to 40f, 110f to 60f, 100f to 160f, -40f to 190f, -120f to 110f,
                -60f to 20f, -150f to -40f, -240f to 40f, -260f to 150f, -370f to 140f, -420f to 0f))
            else -> daily(day)
        }

        /** A new course for each date, the same one all day. Tries shapes until one can be driven. */
        fun daily(day: Long): Track {
            val rnd = Random(day * 7919L + 17L)
            repeat(300) {
                val m = rnd.nextInt(10, 16)
                val turn = rnd.nextFloat() * 6.28f
                val pts = List(m) { i ->
                    val a = turn + (i + 0.6f * (rnd.nextFloat() - 0.5f)) * 2 * PI.toFloat() / m
                    val r = 85f + 165f * rnd.nextFloat()
                    (cos(a) * r * 1.55f) to (sin(a) * r * 0.85f)
                }
                val t = Track("today's page", "day$day", if (rnd.nextBoolean()) pts else pts.reversed())
                if (t.good() && t.length in 850f..1700f) return t
            }
            return make(0, 0)
        }
    }
}
