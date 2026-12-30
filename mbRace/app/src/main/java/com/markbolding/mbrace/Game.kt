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

// The car, in metres and seconds. It's an arcade car: about one and a half times the grip of a road car.
const val TOP = 62f                   // m/s flat out, 223 km/h
const val GRIP = 15f                  // m/s² sideways before it slides
const val BRAKE = 15f
private const val PUSH = 10.5f        // m/s² from a standstill
private const val OVER = 1.3f         // full tilt asks for this much more than the grip
private const val TIGHT = 7f          // turning circle at walking pace, metres
private const val REACH = 1.5f        // a car, for bumping: a line this far each way from its middle,
private const val GIRTH = 1.2f        // this thick all round, so 5.4 m by 2.4 m
private const val HEFT = 1.3f         // how hard it is to turn with a knock, for a car weighing 1
private const val ALIGN = 1.7f        // how firmly a sliding car straightens itself

const val LINE_FLOATS = 11            // one drawn stroke, see Scene
const val TRAIL_MAX = 60_000

fun angle(a: Float): Float {
    var r = a
    while (r > PI) r -= (2 * PI).toFloat()
    while (r < -PI) r += (2 * PI).toFloat()
    return r
}

/** An arrow board: upright until hit, then it goes over the way it was pushed. */
class Post(val x0: Float, val y0: Float, val h: Float, val left: Boolean) {
    var x = x0; var y = y0
    var lean = 0f                     // radians from upright
    var dx = 1f; var dy = 0f          // which way it falls
    var slide = 0f                    // m/s
    var hit = false
}

class Car(val who: Int, val name: String) {
    var x = 0f; var y = 0f; var h = 0f
    var vx = 0f; var vy = 0f; var spin = 0f
    var steer = 0f                    // -1 left to 1 right
    var gas = 0f; var brake = 0f
    var at = 0                        // nearest centreline point
    var gone = 0                      // points passed since the start line, so laps are gone / n
    var off = 0f                      // metres left of the centreline
    var slip = 0f                     // 0 gripping to 1 sliding
    var daze = 0f                     // 1 just after a knock, when the wheel does little, down to 0
    var skill = 1f
    var aim = 0f                      // where across the road a rival is heading, added to its line
    var laps = ArrayList<Float>()
    var lapFrom = 0f                  // race time this lap began
    var finish = 0f                   // race time at the flag, 0 until then
    var penX = 0f; var penY = 0f; var inked = false
    var skidX = 0f; var skidY = 0f; var skidding = false
    val speed get() = hypot(vx, vy)
    val offRoad get() = abs(off) > HALF + 0.4f
}

/**
 * Everything that happens in a race, with no Android or drawing in it, so it can be run on its own.
 * Touched only from the drawing thread, apart from the fields marked Volatile.
 */
class Game {
    enum class Mode { PAGE, READY, RACE, DONE }

    var track = Track.make(0, 0)
    var cars = emptyList<Car>()
    val me get() = cars.firstOrNull { it.who == 0 }
    @Volatile var mode = Mode.PAGE
    var alone = false
    var laps = 3
    var level = 1                     // easy, fair, hard
    var clock = 0f                    // race time
    var ready = 0f                    // seconds until go

    // What the player is doing
    @Volatile var tilt = 0f           // -1 to 1, right is positive
    @Volatile var gasDown = false
    @Volatile var brakeDown = false
    @Volatile var drive = 0           // 0 the car minds its speed, 1 you brake, 2 you do both

    var demo = false                  // your car drives itself, for screenshots and testing

    // The best lap on this track, as x, y, heading every GHOST seconds
    var best = 0f
    var ghost = FloatArray(0)
    var bestIsNew = false
    private val taping = ArrayList<Float>()
    private var tapeNext = 0f
    var onBest: (Float, FloatArray) -> Unit = { _, _ -> }

    // Ink on the paper, as strokes for Scene
    val ink = FloatArray(TRAIL_MAX * LINE_FLOATS)
    var strokes = 0
    var page = 0                      // goes up each time the paper is wiped

    var posts = emptyList<Post>()
    var thuds = 0                     // knocks so far, and how hard the last was
    var thud = 0f
    var bump = 0f                     // the last knock, for sound and buzz
    var lifted = 0f                   // seconds since you were put back on the road, counting down

    fun wipe() { strokes = 0; page++; cars.forEach { it.inked = false; it.skidding = false } }

    private fun standPosts() { posts = track.signs.map { Post(it.x, it.y, it.h, it.left) } }

    /** The four pens going round by themselves, behind the menu. */
    fun showPage() {
        cars = line(listOf(1, 2, 3))
        standPosts()
        mode = Mode.PAGE
        clock = 0f
        wipe()
    }

    fun startRace() {
        cars = if (alone) line(listOf(0)) else line(listOf(1, 2, 3, 0))
        me!!.skill = 1f
        standPosts()
        if (alone) place(me!!, -18, 0f)
        mode = Mode.READY
        ready = 3.6f
        clock = 0f
        bestIsNew = false
        lifted = 0f
        taping.clear()
        wipe()
    }

    private val names = listOf("you", "Quill", "Biro", "Crayon")
    private fun line(who: List<Int>) = who.mapIndexed { i, w ->
        Car(w, names[w]).also {
            place(it, -2 - 2 * i, if (i % 2 == 0) 2.6f else -2.6f)
            it.skill = floatArrayOf(0.84f, 0.90f, 0.96f)[level] + floatArrayOf(0f, 0.035f, 0.015f, -0.01f)[w]
        }
    }

    private fun place(c: Car, i: Int, off: Float) {
        val j = track.wrap(i)
        c.at = j; c.gone = i; c.off = off
        c.x = track.x[j] - track.ty[j] * off
        c.y = track.y[j] + track.tx[j] * off
        c.h = track.heading(j)
        c.vx = 0f; c.vy = 0f; c.spin = 0f; c.daze = 0f
        c.inked = false; c.skidding = false
    }

    // =======================================================================
    // Time passing
    // =======================================================================
    fun advance(seconds: Float) {
        val n = max(1, kotlin.math.ceil(seconds * 120f).toInt())
        repeat(n) { step(seconds / n) }
    }

    private fun step(dt: Float) {
        bump *= 1 - 6 * dt
        if (lifted > 0) lifted -= dt
        if (mode == Mode.READY) {
            ready -= dt
            if (ready > 0) return
            mode = Mode.RACE
        }
        clock += dt
        for (c in cars) {
            if (c.who == 0 && mode == Mode.RACE && !demo) player(c) else pilot(c, dt)
            move(c, dt)
            follow(c, dt)
        }
        knocks()
        signs(dt)
        for (c in cars) draw(c)
        me?.let { if (mode == Mode.RACE) tape(it) }
        if (mode == Mode.PAGE && (strokes > TRAIL_MAX * 3 / 4 || cars.all { it.gone > 5 * track.n })) wipe().also {
            cars.forEach { it.gone = it.gone % track.n }
        }
    }

    private fun player(c: Car) {
        c.steer = tilt
        c.brake = if (brakeDown) 1f else 0f
        c.gas = if (drive == 2) (if (gasDown) 1f else 0f) else 1f
        if (drive == 0 && !c.offRoad) {
            // Slow for the bends, a little more carefully than the best line needs.
            val want = paceAhead(c) * 0.93f
            if (c.speed > want + 1.2f) c.brake = max(c.brake, min(1f, (c.speed - want) / 4f))
            if (c.speed > want) c.gas = 0f
        }
        if (c.brake > 0) c.gas = 0f
    }

    private fun paceAhead(c: Car): Float {
        val a = track.wrap(c.at + 1); val b = track.wrap(c.at + 2)
        return min(track.pace[a], track.pace[b])
    }

    private fun pilot(c: Car, dt: Float) {
        // Keep the race close: rivals ease off when ahead of you and try harder when behind.
        val m = me
        var skill = c.skill
        if (mode == Mode.RACE && m != null) skill += ((m.gone - c.gone) * track.gap / 60f).coerceIn(-1f, 1f) * 0.035f
        val u = c.speed
        // Move over for someone just ahead.
        var want = 0f
        for (o in cars) if (o !== c) {
            val lead = (o.gone - c.gone) * track.gap
            if (lead in 0.5f..16f && o.speed < u + 2f && abs(o.off - c.off) < 3f) {
                want = if (o.off > 0) -4f else 4f
            }
        }
        var clear = TOP                          // and don't drive into the back of them
        for (o in cars) if (o !== c) {
            val lead = (o.x - c.x) * cos(c.h) + (o.y - c.y) * sin(c.h)
            val side = abs((o.y - c.y) * cos(c.h) - (o.x - c.x) * sin(c.h))
            if (lead in 3f..14f && side < 2.3f) clear = min(clear, max(4f, o.speed + (lead - 6.5f) * 1.4f))
        }
        c.aim += (want - c.aim) * dt * 1.6f
        val ahead = 7f + 0.32f * u
        val j = track.wrap(c.at + (ahead / track.gap).toInt() + 1)
        val o = (track.line[j] + c.aim).coerceIn(-HALF + 1.5f, HALF - 1.5f)
        val gx = track.x[j] - track.ty[j] * o - c.x
        val gy = track.y[j] + track.tx[j] * o - c.y
        val turn = angle(atan2(gy, gx) - c.h)
        val rate = 2 * max(u, 3f) * sin(turn) / hypot(gx, gy)
        c.steer = (-rate / mostTurn(max(u, 3f))).coerceIn(-1f, 1f)
        val pace = min(clear, paceAhead(c) * skill)
        c.brake = ((u - pace) / 3f).coerceIn(0f, 1f)
        c.gas = if (u < pace) 1f else 0f
        if (mode == Mode.DONE && c.who == 0) { c.gas *= 0.5f }
    }

    private fun mostTurn(u: Float) = min(u / TIGHT, OVER * GRIP / u)

    private fun move(c: Car, dt: Float) {
        val fx = cos(c.h); val fy = sin(c.h)
        var u = c.vx * fx + c.vy * fy            // forwards
        var v = -c.vx * fy + c.vy * fx           // to the left
        val rough = ((abs(c.off) - HALF) / 1.5f).coerceIn(0f, 1f)
        val grip = GRIP * (1f - 0.5f * rough)

        // Turning. Full tilt asks for a bit more than the tyres have, at any speed.
        val want = if (u > 0.2f) -c.steer * mostTurn(max(u, 1f)) * (1f - 0.35f * rough) else 0f
        val lean = if (u > 3f) atan2(v, u) else 0f
        c.spin += (want + ALIGN * lean - c.spin) * min(1f, dt * 10f * (1f - 0.93f * c.daze))
        c.daze = max(0f, c.daze - dt * 1.1f)
        c.h = angle(c.h + c.spin * dt)

        // Along the car
        var push = c.gas * PUSH * (1f - 0.45f * rough) * (1f - (u / TOP) * (u / TOP))
        push -= 0.35f + (1f - c.gas) * 1.2f * min(1f, u / 5f) + rough * u * 0.32f
        val stop = c.brake * BRAKE * (1f - 0.4f * rough)
        u += (push - stop) * dt
        if (u < 0f) u = 0f

        // Across the car: braking and turning share the same grip, and sliding has a little less.
        val share = sqrt(max(0.25f, 1f - (0.75f * c.brake) * (0.75f * c.brake)))
        val hold = grip * share * (if (c.slip > 0.5f) 0.88f else 1f)
        val need = -v * 14f
        val got = need.coerceIn(-hold, hold)
        v += got * dt
        if (abs(need) > hold) u -= min(u, abs(v) * 0.35f * dt * 2f)
        val sliding = ((abs(v) - 1.6f) / 2.5f).coerceIn(0f, 1f)
        c.slip += (sliding - c.slip) * min(1f, dt * 14f)

        val nx = cos(c.h); val ny = sin(c.h)
        // The speed belongs to the world, not the car, so use the old heading to go back.
        c.vx = u * fx - v * fy
        c.vy = u * fy + v * fx
        if (c.speed < 0.3f && c.gas > 0f) { c.vx = nx * 0.4f; c.vy = ny * 0.4f }
        c.x += c.vx * dt
        c.y += c.vy * dt
    }

    /** Where the car is along the road, its laps, and the lift back when it's too far off. */
    private fun follow(c: Car, dt: Float) {
        val t = track
        var bestJ = 0; var least = Float.MAX_VALUE
        for (d in -4..6) {
            val j = t.wrap(c.at + d)
            val q = hypot(c.x - t.x[j], c.y - t.y[j])
            if (q < least) { least = q; bestJ = d }
        }
        val before = c.gone
        c.at = t.wrap(c.at + bestJ)
        c.gone += bestJ
        val j = c.at
        c.off = -(c.x - t.x[j]) * t.ty[j] + (c.y - t.y[j]) * t.tx[j]

        if (abs(c.off) > HALF + VERGE) {
            place(c, c.gone, 0f)
            c.vx = cos(c.h) * 8f; c.vy = sin(c.h) * 8f
            if (c.who == 0) { lifted = 1.6f; bump = 0.6f }
        }

        if (mode == Mode.PAGE) return
        val done = c.laps.size
        if (before < (done + 1) * t.n && c.gone >= (done + 1) * t.n && c.finish == 0f) {
            c.laps += clock - c.lapFrom
            if (c.who == 0) lapDone(clock - c.lapFrom)
            c.lapFrom = clock
            if (c.laps.size >= laps) {
                c.finish = clock
                if (c.who == 0) mode = Mode.DONE
            }
        } else if (c.who == 0 && alone && done == 0 && before < 0 && c.gone >= 0) {
            c.lapFrom = clock                    // alone, the clock starts as you cross the line
            taping.clear(); tapeNext = clock
        }
    }

    private fun tape(c: Car) {
        if (c.gone < 0 && alone) return
        while (clock >= tapeNext) {
            taping += c.x; taping += c.y; taping += c.h
            tapeNext += GHOST
        }
    }

    private fun lapDone(time: Float) {
        // The first lap of a race starts from a standstill, so its tape begins on the grid. That's fine.
        if (best == 0f || time < best) {
            best = time
            ghost = taping.toFloatArray()
            bestIsNew = true
            onBest(best, ghost)
        }
        taping.clear()
        tapeNext = clock
    }

    /** The ghost's x, y and heading now, or null. Only when you race alone. */
    fun ghostNow(out: FloatArray): Boolean {
        val c = me ?: return false
        if (!alone || mode != Mode.RACE || c.gone < 0 || ghost.size < 6) return false
        val f = (clock - c.lapFrom) / GHOST
        val i = f.toInt()
        if (i * 3 + 5 >= ghost.size) return false
        val t = f - i
        for (k in 0..1) out[k] = ghost[i * 3 + k] + (ghost[i * 3 + 3 + k] - ghost[i * 3 + k]) * t
        out[2] = ghost[i * 3 + 2] + angle(ghost[i * 3 + 5] - ghost[i * 3 + 2]) * t
        return true
    }

    /** Cars knock each other where they touch, so a tap on a back corner turns a car round. */
    private fun knocks() {
        for (i in cars.indices) for (j in i + 1 until cars.size) {
            val a = cars[i]; val b = cars[j]
            if (hypot(b.x - a.x, b.y - a.y) > 2 * (REACH + GIRTH)) continue
            // The nearest points of the two cars' middle lines, by going back and forth a few times
            val ax = cos(a.h); val ay = sin(a.h); val bx = cos(b.h); val by = sin(b.h)
            var s = ((b.x - a.x) * ax + (b.y - a.y) * ay).coerceIn(-REACH, REACH)
            var t = 0f
            repeat(6) {
                t = ((a.x + ax * s - b.x) * bx + (a.y + ay * s - b.y) * by).coerceIn(-REACH, REACH)
                s = ((b.x + bx * t - a.x) * ax + (b.y + by * t - a.y) * ay).coerceIn(-REACH, REACH)
            }
            val dx = b.x + bx * t - a.x - ax * s; val dy = b.y + by * t - a.y - ay * s
            val d = hypot(dx, dy)
            if (d >= 2 * GIRTH) continue
            var nx = b.x - a.x; var ny = b.y - a.y
            if (d > 0.05f) { nx = dx / d; ny = dy / d } else { val q = max(0.01f, hypot(nx, ny)); nx /= q; ny /= q }
            val push = (2 * GIRTH - d) * 0.5f
            a.x -= nx * push; a.y -= ny * push
            b.x += nx * push; b.y += ny * push

            // Where they touch, from each middle, and how fast they close there, turning included
            val rax = ax * s + nx * GIRTH; val ray = ay * s + ny * GIRTH
            val rbx = bx * t - nx * GIRTH; val rby = by * t - ny * GIRTH
            val closing = (a.vx - a.spin * ray - b.vx + b.spin * rby) * nx + (a.vy + a.spin * rax - b.vy - b.spin * rbx) * ny
            if (closing <= 0) continue
            val ta = rax * ny - ray * nx; val tb = rbx * ny - rby * nx
            val k = 1.3f * closing / (2f + ta * ta / HEFT + tb * tb / HEFT)
            a.vx -= nx * k; a.vy -= ny * k; a.spin = (a.spin - ta * k / HEFT).coerceIn(-5f, 5f)
            b.vx += nx * k; b.vy += ny * k; b.spin = (b.spin + tb * k / HEFT).coerceIn(-5f, 5f)
            val hard = min(1f, closing / 8f)
            // The more it turned you, the longer until the wheel bites again
            a.daze = max(a.daze, min(1f, hard * 0.3f + abs(ta * k / HEFT) / 2.5f))
            b.daze = max(b.daze, min(1f, hard * 0.3f + abs(tb * k / HEFT) / 2.5f))
            if (a.who == 0 || b.who == 0) knocked(hard)
        }
    }

    private fun knocked(hard: Float) {
        if (hard > 0.06f && bump < hard) { thuds++; thud = hard }
        bump = max(bump, hard)
    }

    private fun signs(dt: Float) {
        for (p in posts) {
            if (p.hit) {
                p.lean = min(1.5f, p.lean + dt * (2f + 7f * p.lean))
                p.x += p.dx * p.slide * dt; p.y += p.dy * p.slide * dt
                p.slide *= 1 - 3f * dt
                continue
            }
            for (c in cars) {
                if (abs(p.x - c.x) > 5f || abs(p.y - c.y) > 5f || c.speed < 0.5f) continue
                val s = ((p.x - c.x) * cos(c.h) + (p.y - c.y) * sin(c.h)).coerceIn(-REACH, REACH)
                if (hypot(p.x - c.x - cos(c.h) * s, p.y - c.y - sin(c.h) * s) > GIRTH + 0.7f) continue
                val v = c.speed
                p.hit = true; p.dx = c.vx / v; p.dy = c.vy / v; p.slide = v * 0.6f
                c.vx *= 0.85f; c.vy *= 0.85f
                if (c.who == 0) knocked((v / 25f).coerceIn(0.3f, 0.8f))
                break
            }
        }
    }

    // =======================================================================
    // Order
    // =======================================================================
    fun order(): List<Car> = cars.sortedWith(
        compareBy<Car> { if (it.finish > 0) it.finish else Float.MAX_VALUE }.thenByDescending { it.gone }
            .thenByDescending {
                (it.x - track.x[it.at]) * track.tx[it.at] + (it.y - track.y[it.at]) * track.ty[it.at]
            }
    )
    fun place(): Int = order().indexOfFirst { it.who == 0 } + 1

    // =======================================================================
    // Ink
    // =======================================================================
    private fun draw(c: Car) {
        // The nib is behind the car. Slow is thick, fast is thin, like a real pen.
        val nx = c.x - cos(c.h) * 3.35f; val ny = c.y - sin(c.h) * 3.35f
        if (!c.inked) { c.penX = nx; c.penY = ny; c.inked = true }
        val d = hypot(nx - c.penX, ny - c.penY)
        if (d > 1.6f) {
            if (d < 12f) {
                val w = 0.42f - 0.26f * min(1f, c.speed / 50f)
                stroke(c.penX, c.penY, nx, ny, w, if (c.who == 0) 4f else if (c.who == 1) 1f else 2f, 1f)
            }
            c.penX = nx; c.penY = ny
        }
        // Skids, from the back wheels
        val bx = c.x - cos(c.h) * 1.3f; val by = c.y - sin(c.h) * 1.3f
        if (c.slip > 0.3f && c.speed > 6f) {
            if (!c.skidding) { c.skidX = bx; c.skidY = by; c.skidding = true }
            if (hypot(bx - c.skidX, by - c.skidY) > 1.4f) {
                val sx = -sin(c.h) * 0.85f; val sy = cos(c.h) * 0.85f
                val a = 0.25f + 0.4f * c.slip
                stroke(c.skidX + sx, c.skidY + sy, bx + sx, by + sy, 0.24f, 2f, a)
                stroke(c.skidX - sx, c.skidY - sy, bx - sx, by - sy, 0.24f, 2f, a)
                c.skidX = bx; c.skidY = by
            }
        } else c.skidding = false
    }

    private fun stroke(ax: Float, ay: Float, bx: Float, by: Float, w: Float, color: Float, alpha: Float) {
        if (strokes >= TRAIL_MAX) return
        var i = strokes * LINE_FLOATS
        ink[i++] = ax; ink[i++] = ay; ink[i++] = 0f
        ink[i++] = bx; ink[i++] = by; ink[i++] = 0f
        ink[i++] = 0f; ink[i++] = 0f; ink[i++] = w; ink[i++] = color; ink[i] = alpha
        strokes++
    }

    companion object { const val GHOST = 0.05f }
}
