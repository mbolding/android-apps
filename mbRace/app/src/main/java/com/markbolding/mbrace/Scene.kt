package com.markbolding.mbrace

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

// Colours by number, looked up in the palette when drawn, so light and dark share one scene.
const val PAPER = 0f
const val INK = 1f
const val MUTED = 2f
const val HAIR = 3f
const val RED = 4f
const val TINT = 5f                   // the car being drawn
const val SHADE = 6f                  // its darker sides
const val ROAD = 7f

/**
 * Strokes: ax ay az, bx by bz, sideways a and b (for things that turn to face you), width, colour, alpha.
 * Everything is in metres. A stroke never gets thinner than a hair on screen, it gets fainter instead.
 */
class Strokes {
    val f = ArrayList<Float>()
    val count get() = f.size / LINE_FLOATS
    fun add(
        ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
        w: Float, color: Float = INK, alpha: Float = 1f, la: Float = 0f, lb: Float = 0f
    ) {
        f += ax; f += ay; f += az; f += bx; f += by; f += bz
        f += la; f += lb; f += w; f += color; f += alpha
    }
}

/** Filled shapes: x y z, sideways, colour, alpha for each corner, three corners to a triangle. */
class Fills {
    val f = ArrayList<Float>()
    val count get() = f.size / FILL_FLOATS
    fun point(x: Float, y: Float, z: Float, l: Float = 0f, color: Float = PAPER, alpha: Float = 1f) {
        f += x; f += y; f += z; f += l; f += color; f += alpha
    }
    companion object { const val FILL_FLOATS = 6 }
}

/** Everything that stands still on one track. */
class Scenery(val t: Track) {
    val road = Fills()
    val grid = Strokes()              // graph paper
    val marks = Strokes()             // edges, kerbs, centre dashes, tufts of grass
    val checks = Fills()              // the start line
    val solid = Fills()               // things that stand up
    val lines = Strokes()             // and their outlines
    val ridges = Fills()              // far hills, and
    val ridgeLines = Strokes()        // theirs
    var midX = 0f; var midY = 0f; var halfW = 0f; var halfH = 0f

    private val rnd = Random(t.key.hashCode())

    init {
        val lo = t.x.min(); val hi = t.x.max(); val bo = t.y.min(); val to = t.y.max()
        midX = (lo + hi) / 2; midY = (bo + to) / 2
        halfW = (hi - lo) / 2 + HALF; halfH = (to - bo) / 2 + HALF
        paper(lo, hi, bo, to)
        course()
        banner()
        trees(lo, hi, bo, to)
        hills()
    }

    private fun side(i: Int, off: Float, out: FloatArray) {
        val j = t.wrap(i)
        out[0] = t.x[j] - t.ty[j] * off; out[1] = t.y[j] + t.tx[j] * off
    }

    private fun paper(lo: Float, hi: Float, bo: Float, to: Float) {
        val pitch = 20f; val room = 700f
        val x0 = kotlin.math.floor((lo - room) / pitch).toInt(); val x1 = ((hi + room) / pitch).toInt()
        val y0 = kotlin.math.floor((bo - room) / pitch).toInt(); val y1 = ((to + room) / pitch).toInt()
        for (i in x0..x1) grid.add(i * pitch, y0 * pitch, 0f, i * pitch, y1 * pitch, 0f, if (i % 5 == 0) 0.16f else 0.07f, HAIR, 1f)
        for (i in y0..y1) grid.add(x0 * pitch, i * pitch, 0f, x1 * pitch, i * pitch, 0f, if (i % 5 == 0) 0.16f else 0.07f, HAIR, 1f)
    }

    private fun course() {
        val a = FloatArray(2); val b = FloatArray(2); val c = FloatArray(2); val d = FloatArray(2)
        for (i in 0 until t.n) {
            side(i, HALF, a); side(i, -HALF, b); side(i + 1, HALF, c); side(i + 1, -HALF, d)
            for (p in arrayOf(a, b, c, c, b, d)) road.point(p[0], p[1], 0f, 0f, ROAD)
            marks.add(a[0], a[1], 0f, c[0], c[1], 0f, 0.26f)
            marks.add(b[0], b[1], 0f, d[0], d[1], 0f, 0.26f)
            if (i % 4 < 2) marks.add(t.x[i], t.y[i], 0f, t.x[t.wrap(i + 1)], t.y[t.wrap(i + 1)], 0f, 0.12f, MUTED, 0.55f)
            // Kerbs on the inside of the bends: short hatching, closer together the tighter it is.
            val k = t.bend[i]
            if (abs(k) > 0.012f) {
                val s = if (k > 0) 1f else -1f
                val per = if (abs(k) > 0.035f) 5 else 3
                for (h in 0 until per) {
                    val f = h / per.toFloat()
                    side(i, s * HALF, a); side(i + 1, s * HALF, c)
                    side(i, s * (HALF + 1.1f), b); side(i + 1, s * (HALF + 1.1f), d)
                    marks.add(
                        a[0] + (c[0] - a[0]) * f, a[1] + (c[1] - a[1]) * f, 0f,
                        b[0] + (d[0] - b[0]) * f, b[1] + (d[1] - b[1]) * f, 0f, 0.3f, INK, 0.9f
                    )
                }
                // and an arrow board's worth of warning on the outside
                if (abs(k) > 0.022f && i % 3 == 0) board(i, -s * (HALF + 5f), k > 0)
            }
        }
        // Tufts, for a sense of speed
        repeat(t.n * 5) {
            val i = rnd.nextInt(t.n)
            val off = (HALF + 1.5f + 22f * rnd.nextFloat() * rnd.nextFloat()) * (if (rnd.nextBoolean()) 1 else -1)
            side(i, off, a)
            a[0] += rnd.nextFloat() * 4 - 2; a[1] += rnd.nextFloat() * 4 - 2
            if (roadNear(a[0], a[1]) > HALF + 1f) for (q in -1..1) {
                marks.add(a[0], a[1], 0f, a[0], a[1], 0.25f + 0.3f * rnd.nextFloat(), 0.05f, MUTED, 0.9f, q * 0.1f, q * 0.28f)
            }
        }
        // Start line, three rows of checks
        val ex = t.tx[0]; val ey = t.ty[0]
        val cells = 10; val cw = 2 * HALF / cells
        for (r in 0 until 3) for (q in 0 until cells) if ((r + q) % 2 == 0) {
            val u0 = r * 0.9f; val u1 = u0 + 0.9f
            val v0 = -HALF + q * cw; val v1 = v0 + cw
            fun p(u: Float, v: Float) = checks.point(t.x[0] + ex * u - ey * v, t.y[0] + ey * u + ex * v, 0f, 0f, INK)
            p(u0, v0); p(u1, v0); p(u1, v1); p(u0, v0); p(u1, v1); p(u0, v1)
        }
    }

    /** A chevron sign standing at the outside of a sharp bend. */
    private fun board(i: Int, off: Float, left: Boolean) {
        val p = FloatArray(2); side(i, off, p)
        if (roadNear(p[0], p[1]) < HALF + 3f) return
        val (x, y) = p[0] to p[1]
        val w = 1.1f; val z0 = 0.7f; val z1 = 2.1f
        box(x, y, w, z0, z1)
        lines.add(x, y, 0f, x, y, z0, 0.1f)
        val s = if (left) -1f else 1f
        for (o in floatArrayOf(-0.45f, 0.25f)) {
            lines.add(x, y, z1 - 0.25f, x, y, (z0 + z1) / 2, 0.16f, INK, 1f, s * o, s * (o + 0.4f))
            lines.add(x, y, z0 + 0.25f, x, y, (z0 + z1) / 2, 0.16f, INK, 1f, s * o, s * (o + 0.4f))
        }
    }

    private fun box(x: Float, y: Float, w: Float, z0: Float, z1: Float) {
        solid.point(x, y, z0, -w); solid.point(x, y, z0, w); solid.point(x, y, z1, w)
        solid.point(x, y, z0, -w); solid.point(x, y, z1, w); solid.point(x, y, z1, -w)
        lines.add(x, y, z0, x, y, z0, 0.09f, INK, 1f, -w, w); lines.add(x, y, z1, x, y, z1, 0.09f, INK, 1f, -w, w)
        lines.add(x, y, z0, x, y, z1, 0.09f, INK, 1f, -w, -w); lines.add(x, y, z0, x, y, z1, 0.09f, INK, 1f, w, w)
    }

    /** A chequered banner across the start. */
    private fun banner() {
        val a = FloatArray(2); val b = FloatArray(2)
        side(0, HALF + 1.5f, a); side(0, -HALF - 1.5f, b)
        for (p in arrayOf(a, b)) lines.add(p[0], p[1], 0f, p[0], p[1], 7.6f, 0.22f)
        fun at(f: Float, z: Float, c: Float) = solid.point(a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, z, 0f, c)
        val cols = 24
        for (r in 0..1) for (q in 0 until cols) {
            val c = if ((r + q) % 2 == 0) INK else PAPER
            val f0 = q / cols.toFloat(); val f1 = (q + 1) / cols.toFloat(); val z0 = 6.2f + r * 0.65f; val z1 = z0 + 0.65f
            at(f0, z0, c); at(f1, z0, c); at(f1, z1, c); at(f0, z0, c); at(f1, z1, c); at(f0, z1, c)
        }
        for (z in floatArrayOf(6.2f, 7.5f)) lines.add(a[0], a[1], z, b[0], b[1], z, 0.1f)
    }

    private fun roadNear(x: Float, y: Float): Float {
        var least = Float.MAX_VALUE
        for (i in 0 until t.n) least = min(least, hypot(t.x[i] - x, t.y[i] - y))
        return least
    }

    private fun trees(lo: Float, hi: Float, bo: Float, to: Float) {
        val taken = ArrayList<Pair<Float, Float>>()
        var tries = 0
        while (taken.size < 230 && tries++ < 4000) {
            // Most of them within sight of the road, a few anywhere
            val x: Float; val y: Float
            if (rnd.nextFloat() < 0.75f) {
                val p = FloatArray(2)
                side(rnd.nextInt(t.n), (HALF + VERGE + 3f + 30f * rnd.nextFloat()) * (if (rnd.nextBoolean()) 1 else -1), p)
                x = p[0]; y = p[1]
            } else {
                x = lo - 120 + rnd.nextFloat() * (hi - lo + 240); y = bo - 120 + rnd.nextFloat() * (to - bo + 240)
            }
            if (roadNear(x, y) < HALF + VERGE + 2.5f || taken.any { hypot(it.first - x, it.second - y) < 6f }) continue
            taken += x to y
            if (rnd.nextFloat() < 0.4f) cypress(x, y) else round(x, y)
        }
    }

    /** An outline from sideways and height pairs, filled with paper, so near trees hide far ones. */
    private fun shape(x: Float, y: Float, l: FloatArray, z: FloatArray, w: Float) {
        val m = l.size
        val cl = l.average().toFloat(); val cz = z.average().toFloat()
        for (i in 0 until m) {
            val j = (i + 1) % m
            solid.point(x, y, cz, cl); solid.point(x, y, z[i], l[i]); solid.point(x, y, z[j], l[j])
            lines.add(x, y, z[i], x, y, z[j], w, INK, 1f, l[i], l[j])
        }
    }

    private fun round(x: Float, y: Float) {
        val r = 1.9f + 1.7f * rnd.nextFloat()
        val cz = r + 1.6f + rnd.nextFloat()
        lines.add(x, y, 0f, x, y, cz - r * 0.8f, 0.24f)
        val m = 17; val spin = rnd.nextFloat()
        val l = FloatArray(m); val z = FloatArray(m)
        for (i in 0 until m) {
            val a = spin + i * 2 * PI.toFloat() / m
            val q = r * (0.9f + 0.2f * rnd.nextFloat())
            l[i] = cos(a) * q; z[i] = cz + sin(a) * q * 0.92f
        }
        shape(x, y, l, z, 0.11f)
        // Shade on the right with slanting strokes, as an engraver would
        for (i in 0..5) {
            val h = -0.62f + i * 0.22f
            val reach = kotlin.math.sqrt(max(0f, 0.72f - h * h))
            lines.add(x, y, cz + h * r - 0.18f * r, x, y, cz + h * r + 0.1f * r, 0.07f, INK, 0.75f, r * reach * (0.2f + 0.1f * (i % 2)), r * reach)
        }
    }

    private fun cypress(x: Float, y: Float) {
        val h = 7f + 5f * rnd.nextFloat(); val w = 0.95f + 0.5f * rnd.nextFloat()
        lines.add(x, y, 0f, x, y, 1f, 0.22f)
        val zs = floatArrayOf(0.8f, 0.3f * h, 0.62f * h, h, 0.62f * h, 0.3f * h)
        val ls = floatArrayOf(0f, w, w * 0.72f, 0f, -w * 0.72f, -w)
        shape(x, y, ls, zs, 0.11f)
        for (i in 1..6) {
            val z = h * (0.14f + 0.115f * i); val e = w * (1.02f - 0.13f * i)
            lines.add(x, y, z, x, y, z + 0.5f, 0.07f, INK, 0.75f, e * 0.1f, e * 0.85f)
        }
    }

    /** Three rows of hills all the way round, far off, drawn around the camera. */
    private fun hills() {
        val m = 180
        for ((row, set) in listOf(Triple(3000f, 330f, 0.35f), Triple(2600f, 210f, 0.6f), Triple(2200f, 120f, 0.85f)).withIndex()) {
            val (far, tall, dark) = set
            val p = FloatArray(7) { rnd.nextFloat() * 6.28f }
            fun z(i: Int): Float {
                val a = i * 2 * PI.toFloat() / m
                var h = 0.45f
                for (q in 1..6) h += sin(a * (q * 3 + row * 2) + p[q]) * 0.36f / q
                return max(0.04f, h) * tall
            }
            for (i in 0 until m) {
                val a = i * 2 * PI.toFloat() / m; val b = (i + 1) * 2 * PI.toFloat() / m
                val ax = cos(a) * far; val ay = sin(a) * far; val bx = cos(b) * far; val by = sin(b) * far
                val za = z(i); val zb = z(i + 1)
                ridges.point(ax, ay, -60f); ridges.point(bx, by, -60f); ridges.point(bx, by, zb)
                ridges.point(ax, ay, -60f); ridges.point(bx, by, zb); ridges.point(ax, ay, za)
                ridgeLines.add(ax, ay, za, bx, by, zb, 3.2f, MUTED, dark)
                // Hatching down the slopes that face away from the light
                if (zb < za) ridgeLines.add(ax, ay, za * 0.96f, bx, by, za * 0.55f, 1.6f, MUTED, dark * 0.6f)
            }
        }
    }
}

/** A little Grand Prix car from the thirties, with a nib at the back. x is forwards, y left, z up. */
class CarShape {
    val solid = Fills()
    val lines = Strokes()

    init {
        // Nose to tail: x, half width, bottom, top
        val s = arrayOf(
            floatArrayOf(2.25f, 0.24f, 0.36f, 0.62f), floatArrayOf(1.9f, 0.40f, 0.27f, 0.84f),
            floatArrayOf(0.5f, 0.50f, 0.22f, 0.96f), floatArrayOf(-0.35f, 0.52f, 0.22f, 0.98f),
            floatArrayOf(-1.2f, 0.44f, 0.24f, 0.98f), floatArrayOf(-2.35f, 0.08f, 0.40f, 0.60f)
        )
        fun corner(q: FloatArray, k: Int): FloatArray = when (k) {
            0 -> floatArrayOf(q[0], q[1], q[2]); 1 -> floatArrayOf(q[0], q[1] * 0.98f, (q[2] + q[3]) / 2 + 0.08f)
            2 -> floatArrayOf(q[0], q[1] * 0.55f, q[3]); 3 -> floatArrayOf(q[0], -q[1] * 0.55f, q[3])
            4 -> floatArrayOf(q[0], -q[1] * 0.98f, (q[2] + q[3]) / 2 + 0.08f); else -> floatArrayOf(q[0], -q[1], q[2])
        }
        for (i in 0 until s.size - 1) for (k in 0..4) {
            quad(corner(s[i], k), corner(s[i + 1], k), corner(s[i + 1], k + 1), corner(s[i], k + 1), if (k == 0 || k == 4) SHADE else TINT)
        }
        for (e in intArrayOf(0, s.size - 1)) for (k in 1..4) {
            tri(corner(s[e], 0), corner(s[e], k), corner(s[e], k + 1), SHADE)
            edge(corner(s[e], k), corner(s[e], k + 1))
        }
        for (i in 0 until s.size - 1) for (k in intArrayOf(0, 2, 3, 5)) edge(corner(s[i], k), corner(s[i + 1], k))
        for (k in 1..3) edge(corner(s[2], k), corner(s[2], k + 1), 0.045f)

        // The driver, a round helmet, and a screen
        ball(-0.62f, 0f, 1.16f, 0.25f)
        edge(floatArrayOf(0.1f, 0.3f, 0.96f), floatArrayOf(-0.05f, 0.24f, 1.18f))
        edge(floatArrayOf(-0.05f, 0.24f, 1.18f), floatArrayOf(-0.05f, -0.24f, 1.18f))
        edge(floatArrayOf(-0.05f, -0.24f, 1.18f), floatArrayOf(0.1f, -0.3f, 0.96f))

        for (x in floatArrayOf(1.45f, -1.3f)) {
            edge(floatArrayOf(x, 0.9f, 0.42f), floatArrayOf(x, -0.9f, 0.42f), 0.09f)
            wheel(x, 0.92f); wheel(x, -0.92f)
        }
        // The nib, touching the paper
        tri(floatArrayOf(-2.3f, 0.16f, 0.5f), floatArrayOf(-2.3f, -0.16f, 0.5f), floatArrayOf(-2.95f, 0f, 0.02f), INK)
        tri(floatArrayOf(-2.2f, 0f, 0.66f), floatArrayOf(-2.3f, 0.16f, 0.5f), floatArrayOf(-2.95f, 0f, 0.02f), INK)
        tri(floatArrayOf(-2.2f, 0f, 0.66f), floatArrayOf(-2.3f, -0.16f, 0.5f), floatArrayOf(-2.95f, 0f, 0.02f), INK)
    }

    private fun tri(a: FloatArray, b: FloatArray, c: FloatArray, color: Float) {
        for (p in arrayOf(a, b, c)) solid.point(p[0], p[1], p[2], 0f, color)
    }
    private fun quad(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, color: Float) { tri(a, b, c, color); tri(a, c, d, color) }
    private fun edge(a: FloatArray, b: FloatArray, w: Float = 0.06f) = lines.add(a[0], a[1], a[2], b[0], b[1], b[2], w)

    private fun ball(x: Float, y: Float, z: Float, r: Float) {
        val m = 10
        for (i in 0 until m) for (j in 0 until 4) {
            fun p(i: Int, j: Int): FloatArray {
                val a = i * 2 * PI.toFloat() / m; val b = -PI.toFloat() / 2 + j * PI.toFloat() / 4
                return floatArrayOf(x + r * cos(b) * cos(a), y + r * cos(b) * sin(a), z + r * sin(b))
            }
            quad(p(i, j), p(i + 1, j), p(i + 1, j + 1), p(i, j + 1), if (j >= 2) PAPER else INK)
            if (j == 2) { val a = p(i, 2); val b = p(i + 1, 2); edge(a, b, 0.04f) }
            if (j == 3 && i % 5 == 0) edge(p(i, 3), p(i, 4), 0.03f)
        }
    }

    private fun wheel(x: Float, y: Float) {
        val m = 14; val r = 0.43f; val w = 0.13f
        for (i in 0 until m) {
            val a = i * 2 * PI.toFloat() / m; val b = (i + 1) * 2 * PI.toFloat() / m
            fun p(q: Float, side: Float, rr: Float = r) = floatArrayOf(x + rr * cos(q), y + side * w, r + rr * sin(q))
            quad(p(a, -1f), p(b, -1f), p(b, 1f), p(a, 1f), INK)
            for (s in floatArrayOf(-1f, 1f)) {
                tri(floatArrayOf(x, y + s * w, r), p(a, s), p(b, s), INK)
                // A paper hub, just proud of the tyre
                tri(floatArrayOf(x, y + s * (w + 0.01f), r), p(a, s * 1.08f, 0.2f), p(b, s * 1.08f, 0.2f), PAPER)
            }
        }
    }
}
