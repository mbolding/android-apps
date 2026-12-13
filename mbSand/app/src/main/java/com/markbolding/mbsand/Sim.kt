package com.markbolding.mbsand

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Materials, stored one byte per cell.
const val EMPTY = 0
const val SAND = 1
const val WATER = 2
const val MERCURY = 3
const val INK = 4

// The eight neighbours, by angle in screen space (y grows down): E, SE, S, SW, W, NW, N, NE.
private val DX = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)
private val DY = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)

private const val MAXP = 5000       // grains in flight at once (more falls as plain grid moves)
private const val PG = 0.06f        // particle gravity, cells per step per step at 1 g
private const val VMAX = 4f         // particle speed limit, cells per step
private const val SLOW = 0.15f      // finger speed (cells per step) below which a push shoves instead of throws

/**
 * A falling-sand grid plus a list of grains in flight.
 *
 * The grid is a cellular automaton: each step every awake cell tries to move one cell "down" along
 * gravity, then diagonally, then (liquids) sideways. Gravity can point any way: its angle falls
 * between two of the eight neighbour directions, and each cell picks one of the two at random in
 * proportion, so tilting is smooth. The grid is split into 16 x 16 chunks that sleep when nothing in
 * them moved, so settled piles cost nothing.
 *
 * Grains with somewhere to fall, and grains thrown by a finger, leave the grid and become particles
 * with a velocity, so they accelerate and fly. They rejoin the grid where they land.
 *
 * Everything here runs on the render thread only.
 */
class Sim(val w: Int, val h: Int) {
    val cell = ByteArray(w * h)
    val shade = ByteArray(w * h)
    private val stamp = IntArray(w * h)   // the step a cell last moved in, so nothing moves twice a step

    // Cells under a pushing finger: nothing flows into them.
    private val blocked = BooleanArray(w * h)
    private var bx0 = Int.MAX_VALUE
    private var by0 = Int.MAX_VALUE
    private var bx1 = -1
    private var by1 = -1

    private val cw = (w + 15) shr 4
    private val ch = (h + 15) shr 4
    private var active = BooleanArray(cw * ch)
    private var next = BooleanArray(cw * ch) { true }

    // Gravity in the plane of the screen, in g.
    private var gx = 0f
    private var gy = 1f
    private var gk = 2          // the neighbour direction just below the gravity angle
    private var gf = 0f         // how far the angle is towards the next direction, 0..1
    private var gp = 1f         // share of steps that run: lower when the phone lies flatter
    private var gpAcc = 0f
    private var wakeAngle = -999f
    private var wakeP = -1f
    private var stepCount = 0

    // Particles.
    private val px = FloatArray(MAXP)
    private val py = FloatArray(MAXP)
    private val vx = FloatArray(MAXP)
    private val vy = FloatArray(MAXP)
    private val pm = ByteArray(MAXP)
    private val psh = ByteArray(MAXP)
    private val plife = IntArray(MAXP)
    var np = 0
        private set

    private var seed = 0x2545F491

    private fun rnd(): Int {
        var x = seed
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        seed = x
        return x
    }

    private fun rf(): Float = (rnd() ushr 8) * (1f / 16777216f)
    private fun rb(): Boolean = rnd() < 0

    // -----------------------------------------------------------------------
    // Waking chunks
    // -----------------------------------------------------------------------

    var activeChunks = 0

    /** Something changed since the last draw. */
    var dirty = true

    private fun wake(x: Int, y: Int) {
        dirty = true
        val cx = x shr 4
        val cy = y shr 4
        val lx = x and 15
        val ly = y and 15
        val xa = if (lx == 0 && cx > 0) cx - 1 else cx
        val xb = if (lx == 15 && cx < cw - 1) cx + 1 else cx
        val ya = if (ly == 0 && cy > 0) cy - 1 else cy
        val yb = if (ly == 15 && cy < ch - 1) cy + 1 else cy
        for (yy in ya..yb) for (xx in xa..xb) next[yy * cw + xx] = true
    }

    private fun wakeBox(x0: Int, y0: Int, x1: Int, y1: Int) {
        dirty = true
        val ca = max(0, (x0 shr 4) - 1)
        val cb = min(cw - 1, (x1 shr 4) + 1)
        val ra = max(0, (y0 shr 4) - 1)
        val rb = min(ch - 1, (y1 shr 4) + 1)
        for (yy in ra..rb) for (xx in ca..cb) next[yy * cw + xx] = true
    }

    fun wakeAll() {
        next.fill(true)
        dirty = true
    }

    // -----------------------------------------------------------------------
    // Gravity
    // -----------------------------------------------------------------------

    /** Gravity in the plane of the screen, in g, x to the right and y down. */
    fun setGravity(ax: Float, ay: Float) {
        gx = ax
        gy = ay
        val mag = hypot(ax, ay)
        gp = ((mag - 0.08f) * 1.6f).coerceIn(0f, 1f)
        if (mag > 0.02f) {
            var a = Math.toDegrees(atan2(ay, ax).toDouble()).toFloat()
            if (a < 0f) a += 360f
            val t = a / 45f
            val k = floor(t)
            gk = k.toInt() and 7
            gf = t - k
            var diff = abs(a - wakeAngle)
            if (diff > 180f) diff = 360f - diff
            if (diff > 4f) {
                wakeAll()
                wakeAngle = a
            }
        }
        if (abs(gp - wakeP) > 0.05f) {
            wakeAll()
            wakeP = gp
        }
    }

    private fun upX(): Float {
        val m = hypot(gx, gy)
        return if (m > 0.05f) -gx / m else 0f
    }

    private fun upY(): Float {
        val m = hypot(gx, gy)
        return if (m > 0.05f) -gy / m else -1f
    }

    // -----------------------------------------------------------------------
    // The grid step
    // -----------------------------------------------------------------------

    fun step() {
        stepCount++
        val t = active
        active = next
        next = t
        next.fill(false)
        // The flatter the phone, the fewer steps actually run, so things slide more slowly.
        gpAcc += gp
        if (gpAcc < 1f) {
            // Skipped: keep everything that was awake awake for the next step.
            System.arraycopy(active, 0, next, 0, active.size)
            return
        }
        gpAcc -= 1f
        var a = 0
        for (b in active) if (b) a++
        activeChunks = a
        val yDown = gy >= 0f
        val xRight = if (abs(gx) > 0.12f) gx > 0f else (stepCount and 1) == 0
        // Visit the cells furthest along gravity first, so a falling column moves together.
        if (abs(gy) >= abs(gx)) {
            for (yy in 0 until h) {
                val y = if (yDown) h - 1 - yy else yy
                val row = (y shr 4) * cw
                for (cc in 0 until cw) {
                    val cx = if (xRight) cw - 1 - cc else cc
                    if (!active[row + cx]) continue
                    val x0 = cx shl 4
                    val x1 = min(x0 + 16, w)
                    if (xRight) {
                        var x = x1 - 1
                        while (x >= x0) { update(x, y); x-- }
                    } else {
                        var x = x0
                        while (x < x1) { update(x, y); x++ }
                    }
                }
            }
        } else {
            for (xx in 0 until w) {
                val x = if (xRight) w - 1 - xx else xx
                val cx = x shr 4
                for (cc in 0 until ch) {
                    val cy = if (yDown) ch - 1 - cc else cc
                    if (!active[cy * cw + cx]) continue
                    val y0 = cy shl 4
                    val y1 = min(y0 + 16, h)
                    if (yDown) {
                        var y = y1 - 1
                        while (y >= y0) { update(x, y); y-- }
                    } else {
                        var y = y0
                        while (y < y1) { update(x, y); y++ }
                    }
                }
            }
        }
    }

    private fun update(x: Int, y: Int) {
        val i = y * w + x
        val m = cell[i].toInt()
        if (m == EMPTY || m == INK) return
        if (stamp[i] == stepCount) return   // already moved this step
        val d = if (rf() < gf) (gk + 1) and 7 else gk
        if (freefall(x, y, i, d, m)) return
        when (m) {
            SAND -> sand(x, y, i, d)
            WATER -> water(x, y, i, d)
            MERCURY -> mercury(x, y, i, d)
        }
    }

    private fun free(x: Int, y: Int): Boolean {
        if (x < 0 || y < 0 || x >= w || y >= h) return false
        val j = y * w + x
        return cell[j].toInt() == EMPTY && !blocked[j]
    }

    /** With two empty cells below, a grain leaves the grid and falls as a particle. */
    private fun freefall(x: Int, y: Int, i: Int, d: Int, m: Int): Boolean {
        if (np >= MAXP) return false
        val x1 = x + DX[d]
        val y1 = y + DY[d]
        if (!free(x1, y1) || !free(x1 + DX[d], y1 + DY[d])) return false
        val mag = max(0.05f, hypot(gx, gy))
        spawn(x + 0.5f, y + 0.5f, gx / mag, gy / mag, m, shade[i])
        cell[i] = 0
        wake(x, y)
        return true
    }

    /** How likely material m sinks into a cell holding t (1 for an empty cell). */
    private fun sinkChance(m: Int, t: Int): Float = when (t) {
        EMPTY -> 1f
        WATER -> if (m == MERCURY) 0.9f else if (m == SAND) 0.35f else 0f
        // Mercury rests on packed sand (it doesn't soak in), and sand floats on mercury.
        else -> 0f
    }

    private fun swap(i: Int, j: Int) {
        val c = cell[i]; cell[i] = cell[j]; cell[j] = c
        val s = shade[i]; shade[i] = shade[j]; shade[j] = s
        stamp[i] = stepCount
        stamp[j] = stepCount
    }

    /** Move the material at (x, y) one cell in direction dir if it can. Returns the new index or -1. */
    private fun tryMove(x: Int, y: Int, i: Int, dir: Int, m: Int): Int {
        val nx = x + DX[dir]
        val ny = y + DY[dir]
        if (nx < 0 || ny < 0 || nx >= w || ny >= h) return -1
        val j = ny * w + nx
        if (blocked[j]) return -1
        val t = cell[j].toInt()
        if (t != EMPTY) {
            val p = sinkChance(m, t)
            if (p == 0f) return -1
            if (rf() >= p) {
                wake(x, y)
                return -1
            }
        }
        swap(i, j)
        wake(x, y)
        wake(nx, ny)
        return j
    }

    private fun diagonals(x: Int, y: Int, i: Int, d: Int, m: Int): Int {
        val a = if (rb()) 1 else 7
        val j = tryMove(x, y, i, (d + a) and 7, m)
        if (j >= 0) return j
        return tryMove(x, y, i, (d + 8 - a) and 7, m)
    }

    private fun sand(x: Int, y: Int, i: Int, d: Int) {
        if (tryMove(x, y, i, d, SAND) >= 0) return
        diagonals(x, y, i, d, SAND)
    }

    private fun water(x: Int, y: Int, i: Int, d: Int) {
        if (tryMove(x, y, i, d, WATER) >= 0) return
        if (diagonals(x, y, i, d, WATER) >= 0) return
        val s = if (rb()) 2 else 6
        if (flow(x, y, i, (d + s) and 7, d, 5, 0)) return
        flow(x, y, i, (d + 8 - s) and 7, d, 5, 0)
    }

    private fun mercury(x: Int, y: Int, i: Int, d: Int) {
        // Heavy: it falls two cells a step.
        val j = tryMove(x, y, i, d, MERCURY)
        if (j >= 0) {
            tryMove(j % w, j / w, j, d, MERCURY)
            return
        }
        if (diagonals(x, y, i, d, MERCURY) >= 0) return
        // Surface tension: it only spreads sideways where it stays touching other mercury,
        // so it gathers into beads and puddles instead of a thin film.
        val s = if (rb()) 2 else 6
        if (flow(x, y, i, (d + s) and 7, d, 4, 1)) return
        flow(x, y, i, (d + 8 - s) and 7, d, 4, 1)
    }

    private fun isMerc(x: Int, y: Int): Int =
        if (x < 0 || y < 0 || x >= w || y >= h) 0 else if (cell[y * w + x].toInt() == MERCURY) 1 else 0

    private fun mercNeighbours(x: Int, y: Int): Int {
        var n = 0
        for (k in 0 until 8) n += isMerc(x + DX[k], y + DY[k])
        return n
    }

    /** Can material m flow into (x, y): an empty cell, or water for mercury (it goes under). */
    private fun open(m: Int, x: Int, y: Int): Boolean {
        if (x < 0 || y < 0 || x >= w || y >= h) return false
        val j = y * w + x
        if (blocked[j]) return false
        val t = cell[j].toInt()
        return t == EMPTY || (m == MERCURY && t == WATER)
    }

    /**
     * Slide sideways (direction ld, across gravity d) up to disp cells, stopping early over a drop.
     * With minNb > 0 (mercury), only into cells with at least that many mercury neighbours besides
     * this one, so it holds together.
     */
    private fun flow(x: Int, y: Int, i: Int, ld: Int, d: Int, disp: Int, minNb: Int): Boolean {
        val m = cell[i].toInt()
        var best = -1
        var bx = 0
        var by = 0
        var cx = x
        var cy = y
        for (k in 1..disp) {
            cx += DX[ld]
            cy += DY[ld]
            if (!open(m, cx, cy)) break
            if (minNb > 0) {
                val n = mercNeighbours(cx, cy) - (if (k == 1) 1 else 0)
                if (n < minNb) break
            }
            best = cy * w + cx
            bx = cx
            by = cy
            if (open(m, cx + DX[d], cy + DY[d])) break
        }
        if (best < 0) return false
        swap(i, best)
        wake(x, y)
        wake(bx, by)
        return true
    }

    // -----------------------------------------------------------------------
    // Particles
    // -----------------------------------------------------------------------

    private fun spawn(x: Float, y: Float, svx: Float, svy: Float, m: Int, sh: Byte) {
        if (np >= MAXP) {
            relocate(x, y, m.toByte(), sh)
            return
        }
        px[np] = x.coerceIn(0f, w - 0.01f)
        py[np] = y.coerceIn(0f, h - 0.01f)
        vx[np] = svx
        vy[np] = svy
        pm[np] = m.toByte()
        psh[np] = sh
        plife[np] = 0
        np++
    }

    private fun removeP(k: Int) {
        np--
        if (k != np) {
            px[k] = px[np]; py[k] = py[np]; vx[k] = vx[np]; vy[k] = vy[np]
            pm[k] = pm[np]; psh[k] = psh[np]; plife[k] = plife[np]
        }
    }

    /** Put material back in the grid at or right next to (fx, fy). */
    private fun place(fx: Float, fy: Float, m: Byte, sh: Byte): Boolean {
        val ix = fx.toInt().coerceIn(0, w - 1)
        val iy = fy.toInt().coerceIn(0, h - 1)
        if (free(ix, iy)) {
            set(ix, iy, m, sh)
            return true
        }
        val start = rnd() and 7
        for (k in 0 until 8) {
            val dd = (start + k) and 7
            val nx = ix + DX[dd]
            val ny = iy + DY[dd]
            if (free(nx, ny)) {
                set(nx, ny, m, sh)
                return true
            }
        }
        return false
    }

    /**
     * Find room for material that has none: right here, else up the column to the surface, else
     * the nearest empty cell anywhere. Only fails when the box is completely full.
     */
    private fun relocate(fx: Float, fy: Float, m: Byte, sh: Byte): Boolean {
        if (place(fx, fy, m, sh)) return true
        if (placeAlong(fx, fy, upX(), upY(), m.toInt(), sh, w + h)) return true
        val ix = fx.toInt().coerceIn(0, w - 1)
        val iy = fy.toInt().coerceIn(0, h - 1)
        for (r in 2..max(w, h)) {
            for (dx in -r..r) {
                if (free(ix + dx, iy - r)) { set(ix + dx, iy - r, m, sh); return true }
                if (free(ix + dx, iy + r)) { set(ix + dx, iy + r, m, sh); return true }
            }
            for (dy in -r + 1 until r) {
                if (free(ix - r, iy + dy)) { set(ix - r, iy + dy, m, sh); return true }
                if (free(ix + r, iy + dy)) { set(ix + r, iy + dy, m, sh); return true }
            }
        }
        return false
    }

    private fun set(x: Int, y: Int, m: Byte, sh: Byte) {
        val j = y * w + x
        cell[j] = m
        shade[j] = sh
        wake(x, y)
    }

    fun stepParticles() {
        val ax = gx * PG
        val ay = gy * PG
        var k = 0
        while (k < np) {
            var nvx = (vx[k] + ax) * 0.998f
            var nvy = (vy[k] + ay) * 0.998f
            val sp = max(abs(nvx), abs(nvy))
            if (sp > VMAX) {
                nvx *= VMAX / sp
                nvy *= VMAX / sp
            }
            val sx = px[k]
            val sy = py[k]
            val n = max(1, ceil(max(abs(nvx), abs(nvy))).toInt())
            var lx = sx
            var ly = sy
            var hit = false
            for (s in 1..n) {
                val tx = sx + nvx * s / n
                val ty = sy + nvy * s / n
                if (tx < 0f || ty < 0f || tx >= w || ty >= h) { hit = true; break }
                val j = ty.toInt() * w + tx.toInt()
                if (cell[j].toInt() != EMPTY || blocked[j]) { hit = true; break }
                lx = tx
                ly = ty
            }
            if (!hit) {
                px[k] = lx; py[k] = ly; vx[k] = nvx; vy[k] = nvy
                k++
                continue
            }
            if (place(lx, ly, pm[k], psh[k])) {
                removeP(k)
                continue
            }
            // Nowhere to land yet (it came down on something busy): wait a moment, then look wider.
            // Never thrown away, so nothing is lost.
            px[k] = lx; py[k] = ly; vx[k] = 0f; vy[k] = 0f
            plife[k]++
            if (plife[k] > 20) {
                if (relocate(lx, ly, pm[k], psh[k])) {
                    removeP(k)
                    continue
                }
                plife[k] = 0
            }
            k++
        }
    }

    // -----------------------------------------------------------------------
    // Fingers
    // -----------------------------------------------------------------------

    fun clearBlocked() {
        if (bx1 < 0) return
        for (y in by0..by1) for (x in bx0..bx1) blocked[y * w + x] = false
        wakeBox(bx0, by0, bx1, by1)
        bx0 = Int.MAX_VALUE; by0 = Int.MAX_VALUE; bx1 = -1; by1 = -1
    }

    /** The finger as a solid disc: nothing flows into it while it's down. */
    fun block(cx: Float, cy: Float, r: Float) {
        val x0 = max(0, (cx - r).toInt()); val x1 = min(w - 1, (cx + r).toInt())
        val y0 = max(0, (cy - r).toInt()); val y1 = min(h - 1, (cy + r).toInt())
        if (x0 > x1 || y0 > y1) return
        val r2 = r * r
        for (y in y0..y1) for (x in x0..x1) {
            val dx = x + 0.5f - cx
            val dy = y + 0.5f - cy
            if (dx * dx + dy * dy <= r2) blocked[y * w + x] = true
        }
        bx0 = min(bx0, x0); by0 = min(by0, y0); bx1 = max(bx1, x1); by1 = max(by1, y1)
        wakeBox(x0, y0, x1, y1)
    }

    /** Walk from (sx, sy) along (ux, uy) and put the material in the first empty cell. */
    private fun placeAlong(sx: Float, sy: Float, ux: Float, uy: Float, m: Int, sh: Byte, maxD: Int): Boolean {
        for (s in 0..maxD) {
            val x = (sx + ux * s).toInt()
            val y = (sy + uy * s).toInt()
            if (sx + ux * s < 0f || sy + uy * s < 0f || x >= w || y >= h) return false
            val j = y * w + x
            val c = cell[j].toInt()
            if (c == INK) return false
            if (c == EMPTY && !blocked[j]) {
                set(x, y, m.toByte(), sh)
                return true
            }
        }
        return false
    }

    /**
     * A finger disc at (cx, cy), radius r, moving at (fvx, fvy) cells per step. Material inside it
     * is shoved out of the way when the finger is slow, and thrown when it's fast.
     */
    fun push(cx: Float, cy: Float, r: Float, fvx: Float, fvy: Float) {
        val speed = hypot(fvx, fvy)
        val x0 = max(0, (cx - r).toInt()); val x1 = min(w - 1, (cx + r).toInt())
        val y0 = max(0, (cy - r).toInt()); val y1 = min(h - 1, (cy + r).toInt())
        val r2 = r * r
        val upx = upX()
        val upy = upY()
        for (y in y0..y1) for (x in x0..x1) {
            val dx = x + 0.5f - cx
            val dy = y + 0.5f - cy
            val d2 = dx * dx + dy * dy
            if (d2 > r2) continue
            val j = y * w + x
            val m = cell[j].toInt()
            if (m == EMPTY || m == INK) continue
            val d = sqrt(d2)
            var ux: Float
            var uy: Float
            if (d < 0.75f) {
                if (speed > 0.01f) { ux = fvx / speed; uy = fvy / speed } else { ux = upx; uy = upy }
            } else {
                ux = dx / d; uy = dy / d
            }
            // A moving finger sweeps things ahead of it more than to the sides.
            if (speed > 0.01f) {
                ux += 0.6f * fvx / speed
                uy += 0.6f * fvy / speed
                val l = hypot(ux, uy)
                if (l > 0.01f) { ux /= l; uy /= l }
            }
            val sh = shade[j]
            cell[j] = 0
            wake(x, y)
            val bx = cx + ux * (r + 0.7f)
            val by = cy + uy * (r + 0.7f)
            if (speed < SLOW) {
                if (placeAlong(bx, by, ux, uy, m, sh, (2 * r).toInt())) continue
                // Buried: the material it displaces rises to the surface above.
                if (placeAlong(x + 0.5f, y + 0.5f, upx, upy, m, sh, h + w)) continue
            }
            val jx = (rf() - 0.5f) * 0.3f
            val jy = (rf() - 0.5f) * 0.3f
            spawn(bx, by, fvx * 1.1f + ux * 0.3f + jx, fvy * 1.1f + uy * 0.3f + jy, m, sh)
        }
        for (k in 0 until np) {
            val dx = px[k] - cx
            val dy = py[k] - cy
            val d2 = dx * dx + dy * dy
            if (d2 >= r2) continue
            val d = sqrt(d2)
            val ux = if (d > 0.01f) dx / d else upx
            val uy = if (d > 0.01f) dy / d else upy
            px[k] = (cx + ux * (r + 0.7f)).coerceIn(0f, w - 0.01f)
            py[k] = (cy + uy * (r + 0.7f)).coerceIn(0f, h - 0.01f)
            vx[k] = fvx + ux * 0.2f
            vy[k] = fvy + uy * 0.2f
        }
    }

    /** Pour n grains of material m from a disc, carried along by the finger's motion. */
    fun pour(cx: Float, cy: Float, r: Float, m: Int, fvx: Float, fvy: Float, n: Int) {
        val mag = max(0.05f, hypot(gx, gy))
        repeat(n) {
            val a = rf() * 2f * PI.toFloat()
            val rr = sqrt(rf()) * r
            val x = cx + cos(a) * rr
            val y = cy + sin(a) * rr
            if (free(x.toInt(), y.toInt()) && x >= 0f && y >= 0f) {
                spawn(x, y, fvx * 0.5f + gx / mag * 0.5f, fvy * 0.5f + gy / mag * 0.5f, m, (rnd() and 3).toByte())
            }
        }
    }

    private val displaced = IntArray(1024)
    private val displacedM = ByteArray(1024)
    private val displacedS = ByteArray(1024)

    /** Draw ink walls (m = INK) or rub out everything (m = EMPTY) in a disc. */
    fun paint(cx: Float, cy: Float, r: Float, m: Int) {
        val x0 = max(0, (cx - r).toInt()); val x1 = min(w - 1, (cx + r).toInt())
        val y0 = max(0, (cy - r).toInt()); val y1 = min(h - 1, (cy + r).toInt())
        if (x0 > x1 || y0 > y1) return
        val r2 = r * r
        var moved = 0
        for (y in y0..y1) for (x in x0..x1) {
            val dx = x + 0.5f - cx
            val dy = y + 0.5f - cy
            if (dx * dx + dy * dy > r2) continue
            val j = y * w + x
            val old = cell[j].toInt()
            // Ink pushes material out of the way rather than wiping it out.
            if (m == INK && old != EMPTY && old != INK && moved < displaced.size) {
                displaced[moved] = j
                displacedM[moved] = cell[j]
                displacedS[moved] = shade[j]
                moved++
            }
            cell[j] = m.toByte()
            shade[j] = (rnd() and 3).toByte()
        }
        wakeBox(x0, y0, x1, y1)
        for (k in 0 until moved) {
            val j = displaced[k]
            relocate((j % w) + 0.5f, (j / w) + 0.5f, displacedM[k], displacedS[k])
        }
        if (m == EMPTY) {
            var k = 0
            while (k < np) {
                val dx = px[k] - cx
                val dy = py[k] - cy
                if (dx * dx + dy * dy < r2) removeP(k) else k++
            }
        }
    }

    // -----------------------------------------------------------------------
    // Scenes
    // -----------------------------------------------------------------------

    /** How much of each material there is, in the grid and in flight. For checking nothing is lost. */
    fun totals(): IntArray {
        val t = IntArray(5)
        for (c in cell) t[c.toInt()]++
        for (k in 0 until np) t[pm[k].toInt()]++
        return t
    }

    fun clear() {
        cell.fill(0)
        np = 0
        wakeAll()
    }

    /** A block of material near the top, to watch it fall. */
    fun drop(m: Int) {
        val x0 = (w * 0.3f).toInt()
        val x1 = (w * 0.7f).toInt()
        val y0 = (h * 0.04f).toInt()
        val y1 = y0 + (w * 0.22f).toInt()
        for (y in y0 until min(y1, h)) for (x in x0 until x1) {
            val j = y * w + x
            if (cell[j].toInt() == EMPTY) {
                cell[j] = m.toByte()
                shade[j] = (rnd() and 3).toByte()
            }
        }
        wakeAll()
    }

    /** First launch: a dune, a pool and a bead of mercury about to fall. */
    fun seedScene() {
        for (x in 0 until w) {
            val top = h - (h * 0.16f + h * 0.07f * sin(x.toFloat() / w * PI.toFloat() * 1.2f)).toInt()
            if (x < w * 0.66f) for (y in top until h) {
                cell[y * w + x] = SAND.toByte()
                shade[y * w + x] = (rnd() and 3).toByte()
            }
        }
        for (y in (h * 0.86f).toInt() until h) for (x in (w * 0.5f).toInt() until w) {
            val j = y * w + x
            if (cell[j].toInt() == EMPTY) { cell[j] = WATER.toByte(); shade[j] = (rnd() and 3).toByte() }
        }
        val mx = w * 0.32f
        val my = h * 0.3f
        val mr = w * 0.08f
        for (y in (my - mr).toInt()..(my + mr).toInt()) for (x in (mx - mr).toInt()..(mx + mr).toInt()) {
            val dx = x - mx
            val dy = y - my
            if (dx * dx + dy * dy <= mr * mr) cell[y * w + x] = MERCURY.toByte()
        }
        wakeAll()
    }

    // -----------------------------------------------------------------------
    // Drawing
    // -----------------------------------------------------------------------

    private val lut = IntArray(32)

    fun render(out: IntArray, paper: Int, ink: Int) {
        dirty = np > 0
        // Plain colours by material and shade; water and mercury are worked out per cell.
        for (k in 0 until 4) {
            lut[EMPTY * 4 + k] = paper
            lut[SAND * 4 + k] = SAND_COLORS[k]
            lut[WATER * 4 + k] = WATER_COLORS[k]
            lut[INK * 4 + k] = ink
        }
        // The neighbour straight "up", against gravity, for water's bright surface line.
        val down = (gk + (if (gf >= 0.5f) 1 else 0)) and 7
        val up = (down + 4) and 7
        val ux = DX[up]
        val uy = DY[up]
        val uoff = uy * w + ux
        val c = cell
        val sh = shade
        var i = 0
        for (y in 0 until h) {
            val yIn = y + uy in 0 until h
            val inner = y >= 2 && y < h - 2
            for (x in 0 until w) {
                val m = c[i].toInt()
                if (m == WATER) {
                    out[i] = if (yIn && x + ux in 0 until w && c[i + uoff].toInt() == EMPTY) WATER_TOP
                    else WATER_COLORS[sh[i].toInt() and 3]
                } else if (m == MERCURY) {
                    out[i] = if (inner && x >= 2 && x < w - 2 &&
                        c[i - 1].toInt() == MERCURY && c[i + 1].toInt() == MERCURY &&
                        c[i - w].toInt() == MERCURY && c[i + w].toInt() == MERCURY &&
                        c[i - 2].toInt() == MERCURY && c[i + 2].toInt() == MERCURY &&
                        c[i - 2 * w].toInt() == MERCURY && c[i + 2 * w].toInt() == MERCURY
                    ) MERCURY_BODY[sh[i].toInt() and 3] else mercuryColor(x, y)
                } else {
                    out[i] = lut[(m shl 2) or (sh[i].toInt() and 3)]
                }
                i++
            }
        }
        for (k in 0 until np) {
            val x = px[k].toInt()
            val y = py[k].toInt()
            if (x < 0 || y < 0 || x >= w || y >= h) continue
            out[y * w + x] = when (pm[k].toInt()) {
                SAND -> SAND_COLORS[psh[k].toInt() and 3]
                WATER -> WATER_COLORS[psh[k].toInt() and 3]
                MERCURY -> MERCURY_DROP
                else -> ink
            }
        }
    }

    /**
     * Mercury looks shiny from a fake surface normal: the direction its neighbours thin out, over a
     * 5 x 5 patch, lit from the upper left. Edges facing the light go bright with a specular kick,
     * edges facing away go dark, and the inside stays mid grey.
     */
    private fun mercuryColor(x: Int, y: Int): Int {
        var sx = 0
        var sy = 0
        for (oy in -2..2) for (ox in -2..2) {
            if (isMerc(x + ox, y + oy) == 1) {
                sx += ox
                sy += oy
            }
        }
        // Outward normal, roughly unit length at a straight edge.
        val nx = -sx / 15f
        val ny = -sy / 15f
        val s = (nx * -0.55f + ny * -0.83f).coerceIn(-1f, 1f)
        var b = 150f + 85f * s
        if (s > 0.5f) b += (s - 0.5f) * 320f
        val v = b.toInt().coerceIn(40, 255)
        val r = (v * 0.92f).toInt()
        val g = (v * 0.95f).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or v
    }

    // -----------------------------------------------------------------------
    // Saving
    // -----------------------------------------------------------------------

    /** Grains in flight land where they are, so nothing is lost when the app goes away. */
    fun settle() {
        for (k in 0 until np) {
            relocate(px[k], py[k], pm[k], psh[k])
        }
        np = 0
    }

    fun save(f: File) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use {
            it.writeInt(1)
            it.writeInt(w)
            it.writeInt(h)
            it.write(cell)
            it.write(shade)
        }
        tmp.renameTo(f)
    }

    /** Copy another grid in, lined up on the bottom edge, so piles stay on the floor if the size changed. */
    fun copyFrom(ow: Int, oh: Int, oc: ByteArray, os: ByteArray) {
        val dy = h - oh
        for (y in 0 until oh) {
            val ny = y + dy
            if (ny < 0 || ny >= h) continue
            for (x in 0 until min(ow, w)) {
                cell[ny * w + x] = oc[y * ow + x]
                shade[ny * w + x] = os[y * ow + x]
            }
        }
        wakeAll()
    }

    fun copyFrom(o: Sim) = copyFrom(o.w, o.h, o.cell, o.shade)

    companion object {
        val SAND_COLORS = intArrayOf(0xFFD9B77E.toInt(), 0xFFCDA86C.toInt(), 0xFFE3C793.toInt(), 0xFFC29A5B.toInt())
        val WATER_COLORS = intArrayOf(0xFF3E7DC8.toInt(), 0xFF3A76BF.toInt(), 0xFF4383CD.toInt(), 0xFF3878C2.toInt())
        val WATER_TOP = 0xFF9CC4EE.toInt()
        val MERCURY_BODY = intArrayOf(0xFF8A8F96.toInt(), 0xFF8E939A.toInt(), 0xFF878C93.toInt(), 0xFF91969D.toInt())
        val MERCURY_DROP = 0xFFC9CED6.toInt()

        fun load(f: File, w: Int, h: Int): Sim? = try {
            DataInputStream(BufferedInputStream(FileInputStream(f))).use {
                if (it.readInt() != 1) return null
                val ow = it.readInt()
                val oh = it.readInt()
                if (ow <= 0 || oh <= 0 || ow > 4000 || oh > 8000) return null
                val oc = ByteArray(ow * oh)
                val os = ByteArray(ow * oh)
                it.readFully(oc)
                it.readFully(os)
                Sim(w, h).also { s -> s.copyFrom(ow, oh, oc, os) }
            }
        } catch (e: Exception) {
            null
        }
    }
}
