package com.markbolding.mbrace

import android.content.Context
import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

private const val FOV_ROAD = 52f
private const val FOV_PAGE = 34f

private const val STROKE_VS = """#version 300 es
layout(location=0) in vec3 aA;
layout(location=1) in vec3 aB;
layout(location=2) in vec2 aSide;
layout(location=3) in float aWidth;
layout(location=4) in vec2 aLook;
uniform mat4 uVP, uModel;
uniform vec3 uRight;
uniform vec2 uView;
uniform float uFocal, uInk, uHair, uBias, uOnly;
uniform vec4 uPal[8];
out vec4 vColor;
out float vFar;
void main() {
  vec4 a = uVP * (uModel * vec4(aA, 1.0) + vec4(uRight * aSide.x, 0.0));
  vec4 b = uVP * (uModel * vec4(aB, 1.0) + vec4(uRight * aSide.y, 0.0));
  if (uOnly >= 0.0 && abs(aLook.x - uOnly) > 0.5) { gl_Position = vec4(2.0, 2.0, 2.0, 1.0); return; }
  const float near = 0.4;
  if (a.w < near && b.w < near) { gl_Position = vec4(2.0, 2.0, 2.0, 1.0); return; }
  if (a.w < near) a = mix(a, b, (near - a.w) / (b.w - a.w));
  else if (b.w < near) b = mix(b, a, (near - b.w) / (a.w - b.w));
  vec2 d = (b.xy / b.w - a.xy / a.w) * uView * 0.5;
  float len = length(d);
  d = len > 1e-4 ? d / len : vec2(1.0, 0.0);
  bool end = (gl_VertexID & 1) == 1;
  float side = (gl_VertexID & 2) == 2 ? 0.5 : -0.5;
  vec4 p = end ? b : a;
  float px = aWidth * uInk * uFocal / p.w;
  float w = max(px, uHair);
  vec2 off = vec2(-d.y, d.x) * side * w + d * (end ? 0.3 : -0.3) * w;
  p.xy += off / (uView * 0.5) * p.w;
  p.z -= uBias * p.w;
  gl_Position = p;
  vColor = uPal[int(aLook.x + 0.5)];
  vColor.a = aLook.y * min(1.0, px / uHair);
  vFar = p.w;
}"""

private const val STROKE_FS = """#version 300 es
precision highp float;
in vec4 vColor;
in float vFar;
uniform float uFog, uFade;
out vec4 o;
void main() {
  float f = vFar * uFog;
  o = vec4(vColor.rgb, vColor.a * exp(-f * f) * uFade);
}"""

private const val FILL_VS = """#version 300 es
layout(location=0) in vec3 aP;
layout(location=1) in float aSide;
layout(location=2) in vec2 aLook;
uniform mat4 uVP, uModel;
uniform vec3 uRight;
uniform vec4 uPal[8];
out vec4 vColor;
out float vFar;
void main() {
  gl_Position = uVP * (uModel * vec4(aP, 1.0) + vec4(uRight * aSide, 0.0));
  vColor = vec4(uPal[int(aLook.x + 0.5)].rgb, aLook.y);
  vFar = gl_Position.w;
}"""

private const val FILL_FS = """#version 300 es
precision highp float;
in vec4 vColor;
in float vFar;
uniform vec4 uPal[8];
uniform float uFog, uFade;
out vec4 o;
void main() {
  float f = vFar * uFog;
  o = vec4(mix(uPal[0].rgb, vColor.rgb, exp(-f * f)), vColor.a * uFade);
}"""

/** What the words on top of the picture need, copied out once a frame. */
class Board(
    val mode: Game.Mode, val clock: Float, val lapFrom: Float, val ready: Float, val lap: Int, val laps: Int,
    val place: Int, val speed: Float, val lapTimes: List<Float>, val best: Float, val bestIsNew: Boolean,
    val lifted: Boolean, val alone: Boolean, val order: List<Row>, val dots: FloatArray
) {
    class Row(val who: Int, val name: String, val finish: Float, val fastest: Float)
}

/** Draws the race and keeps it running. The game itself only ever moves on this view's drawing thread. */
class RaceView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    val game = Game()
    @Volatile var board: Board? = null
    @Volatile var dark = false
    @Volatile var paused = false
    @Volatile var level = true        // keep the horizon level as the phone tilts
    @Volatile var roll = 0f           // how far the phone is turned, radians clockwise
    @Volatile var sound: Scratch? = null
    @Volatile var course = game.track // for the little map
    @Volatile var onBest: ((String, Float, FloatArray) -> Unit)? = null

    private class Batch(var vbo: Int, var vao: Int, var count: Int)
    private var strokeProg = 0
    private var fillProg = 0
    private val at = HashMap<Pair<Int, String>, Int>()

    private var scenery = Scenery(game.track)
    private val carShape = CarShape()
    private lateinit var road: Batch
    private lateinit var checks: Batch
    private lateinit var solid: Batch
    private lateinit var ridges: Batch
    private lateinit var grid: Batch
    private lateinit var marks: Batch
    private lateinit var lines: Batch
    private lateinit var ridgeLines: Batch
    private lateinit var carSolid: Batch
    private lateinit var carLines: Batch
    private lateinit var ink: Batch
    private lateinit var signSolid: List<Batch>          // pointing left, then right
    private lateinit var signLines: List<Batch>
    private var thuds = 0
    private lateinit var ghostInk: Batch
    private var inkSent = 0
    private var inkPage = -1
    private var ghostStale = true
    private val copy: FloatBuffer =
        ByteBuffer.allocateDirect(4000 * LINE_FLOATS * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private var wide = 1; private var high = 1
    private var last = 0L
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val model = FloatArray(16)
    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val right = FloatArray(3)
    private val pal = FloatArray(32)

    // The camera: 0 looking down on the page, 1 on the road behind you
    private var dive = 0f
    private var camH = 0f
    private var rollShown = 0f
    private var fovMore = 0f

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser { egl, display ->
            val n = IntArray(1); val c = arrayOfNulls<EGLConfig>(1)
            var chosen: EGLConfig? = null
            for (samples in intArrayOf(4, 2, 0)) {
                val want = intArrayOf(
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 24,
                    EGL10.EGL_RENDERABLE_TYPE, 0x40, EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0,
                    EGL10.EGL_SAMPLES, samples, EGL10.EGL_NONE
                )
                if (egl.eglChooseConfig(display, want, c, 1, n) && n[0] > 0) { chosen = c[0]; break }
            }
            chosen ?: error("No OpenGL ES 3 screen format")
        }
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    // =======================================================================
    // Asked for by the menu
    // =======================================================================
    fun setTrack(t: Track, best: Float, ghost: FloatArray) = queueEvent {
        val changed = t.key != game.track.key
        game.track = t; game.best = best; game.ghost = ghost
        game.onBest = { time, tape -> ghostStale = true; onBest?.invoke(t.key, time, tape) }
        course = t
        if (changed || game.cars.isEmpty()) {
            scenery = Scenery(t)
            dropScenery(); sendScenery()
        }
        ghostStale = true
        game.showPage()
    }

    fun race(alone: Boolean, laps: Int, rivals: Int) = queueEvent {
        game.alone = alone; game.laps = laps; game.level = rivals
        ghostStale = true
        game.startRace()
        camH = game.me!!.h
    }

    fun toPage() = queueEvent { game.showPage() }

    // =======================================================================
    // Drawing
    // =======================================================================
    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        at.clear()
        strokeProg = program(STROKE_VS, STROKE_FS)
        fillProg = program(FILL_VS, FILL_FS)
        carSolid = fills(carShape.solid); carLines = strokes(carShape.lines)
        listOf(SignShape(true), SignShape(false)).let { two ->
            signSolid = two.map { fills(it.solid) }; signLines = two.map { strokes(it.lines) }
        }
        ink = strokeBatch(TRAIL_MAX * LINE_FLOATS * 4)
        ghostInk = strokeBatch(4)
        inkPage = -1; ghostStale = true
        sendScenery()
        if (game.cars.isEmpty()) game.showPage()
        last = 0L
    }

    private fun sendScenery() {
        val s = scenery
        road = fills(s.road); checks = fills(s.checks); solid = fills(s.solid); ridges = fills(s.ridges)
        grid = strokes(s.grid); marks = strokes(s.marks); lines = strokes(s.lines); ridgeLines = strokes(s.ridgeLines)
    }

    private fun dropScenery() {
        for (b in arrayOf(road, checks, solid, ridges, grid, marks, lines, ridgeLines)) drop(b)
    }

    private fun drop(b: Batch) {
        glDeleteBuffers(1, intArrayOf(b.vbo), 0); glDeleteVertexArrays(1, intArrayOf(b.vao), 0)
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { wide = w; high = max(1, h) }

    private var frames = 0; private var since = 0L; private var slowest = 0f

    override fun onDrawFrame(gl: GL10?) {
        val now = SystemClock.elapsedRealtimeNanos()
        val real = if (last == 0L) 0.016f else (now - last) / 1e9f
        last = now
        val dt = min(real, 0.05f)
        if (!paused) game.advance(dt)
        report(now, real)

        palette()
        camera(dt)
        sendInk()
        glViewport(0, 0, wide, high)
        glClearColor(pal[0], pal[1], pal[2], 1f)
        glClearDepthf(1f)
        glDepthMask(true)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)

        // Flat things first, one on top of another, like ink on paper
        glDisable(GL_DEPTH_TEST)
        val e = ease(dive)
        val fog = 1f / 330f * e
        val thick = 1f + (1f - e) * 5f
        if (e > 0.02f) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, eye[0], eye[1], 0f)
            fill(ridges, model, 0f, e); stroke(ridgeLines, model, 0f, 1f, 0f, e)
        }
        stroke(grid, identity, fog, thick)
        fill(road, identity, fog)
        fill(checks, identity, fog)
        if (game.alone && ghostInk.count > 0 && game.mode != Game.Mode.PAGE) stroke(ghostInk, identity, fog, thick * 0.7f)
        stroke(ink, identity, fog, thick)
        stroke(ink, identity, fog, thick, only = RED)     // yours again, over the lines of those behind you
        stroke(marks, identity, fog, thick)

        // Then what stands up
        glEnable(GL_DEPTH_TEST)
        glDepthFunc(GL_LEQUAL)
        val stand = ((e - 0.12f) / 0.4f).coerceIn(0f, 1f)
        if (stand > 0f) {
            fill(solid, identity, fog, stand)
            glDepthMask(false)
            stroke(lines, identity, fog, 1f, 0.0006f, stand)
            glDepthMask(true)
            for (p in game.posts) sign(p, fog, stand)
        }
        val big = 1.15f + (1f - e) * 3.5f        // from above, the cars are drawn large enough to see
        for (c in game.cars) car(c.x, c.y, c.h, c.who, big, fog, c.spin, c.slip, c.speed)
        if (game.ghostNow(spot)) car(spot[0], spot[1], spot[2], -1, big, fog, 0f, 0f, 0f)

        publish()
    }

    private val spot = FloatArray(3)

    private fun sign(p: Post, fog: Float, stand: Float) {
        if (kotlin.math.hypot(p.x - eye[0], p.y - eye[1]) > 600f) return
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, p.x, p.y, 0.05f)
        // Over it goes, away from whoever hit it
        if (p.lean > 0f) Matrix.rotateM(model, 0, p.lean * 180f / PI.toFloat(), -p.dy, p.dx, 0f)
        Matrix.rotateM(model, 0, p.h * 180f / PI.toFloat(), 0f, 0f, 1f)
        val i = if (p.left) 0 else 1
        fill(signSolid[i], model, fog, stand)
        stroke(signLines[i], model, fog, 1f, 0.0008f, stand)
    }

    private fun car(x: Float, y: Float, h: Float, who: Int, size: Float, fog: Float, spin: Float, slip: Float, speed: Float) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, x, y, 0f)
        Matrix.rotateM(model, 0, h * 180f / PI.toFloat(), 0f, 0f, 1f)
        // Lean out of the bend a little
        Matrix.rotateM(model, 0, (spin * speed / GRIP).coerceIn(-1.2f, 1.2f) * 2.2f, 1f, 0f, 0f)
        Matrix.scaleM(model, 0, size, size, size)
        fun tint(slot: Int, from: Int, mix: Float) {
            for (k in 0..2) pal[slot * 4 + k] = pal[from * 4 + k] * mix + pal[k] * (1 - mix)
        }
        when (who) {
            0 -> { tint(5, 4, 1f); for (k in 0..2) pal[24 + k] = pal[16 + k] * 0.78f }
            1 -> { tint(5, 1, 0.78f); tint(6, 1, 0.62f) }
            2 -> { tint(5, 2, 0.75f); tint(6, 2, 0.55f) }
            else -> { tint(5, 3, 0.55f); tint(6, 3, 1f) }
        }
        if (who >= 0) {
            fill(carSolid, model, fog)
            stroke(carLines, model, fog, 1f, 0.0008f)
        } else {
            stroke(carLines, model, fog, 0.8f, 0.0008f, 0.45f)   // the ghost is only an outline
        }
    }

    private fun palette() {
        fun set(i: Int, c: Int) {
            pal[i * 4] = (c shr 16 and 255) / 255f; pal[i * 4 + 1] = (c shr 8 and 255) / 255f
            pal[i * 4 + 2] = (c and 255) / 255f; pal[i * 4 + 3] = 1f
        }
        if (dark) {
            set(0, 0x151515); set(1, 0xE8E6DF); set(2, 0x8E8C85); set(3, 0x3A3936); set(4, 0xFF6B5E); set(7, 0x1E1E1D)
        } else {
            set(0, 0xFFFFF8); set(1, 0x111111); set(2, 0x77756C); set(3, 0xD9D6CA); set(4, 0xC21F1F); set(7, 0xF3F1E7)
        }
    }

    // =======================================================================
    // Camera
    // =======================================================================
    private val eye = FloatArray(3)
    private fun ease(t: Float) = t * t * (3 - 2 * t)

    private fun camera(dt: Float) {
        val g = game
        val low = g.mode == Game.Mode.READY || g.mode == Game.Mode.RACE
        dive = (dive + dt * (if (low) 0.55f else -0.42f)).coerceIn(0f, 1f)
        val e = ease(dive)
        val aspect = wide.toFloat() / high
        val c = g.me ?: g.cars.firstOrNull()

        // On the road: behind and above, looking where the car is going more than where it points
        var ex = scenery.midX; var ey = scenery.midY; var ez = 100f
        var lx = 0f; var ly = 0f; var lz = -1f
        if (c != null) {
            val going = if (c.speed > 4f) angle(kotlin.math.atan2(c.vy, c.vx) - c.h) else 0f
            val want = c.h + going.coerceIn(-0.7f, 0.7f) * 0.55f
            camH = angle(camH + angle(want - camH) * (1 - exp(-dt * 7.5f)))
            fovMore += ((c.speed / TOP) * 13f - fovMore) * min(1f, dt * 3f)
            val back = 9.6f
            ex = c.x - cos(camH) * back; ey = c.y - sin(camH) * back; ez = 4.3f
            lx = cos(camH); ly = sin(camH); lz = -0.21f
        }

        // Above the page: high enough to see all of it, with the words down the left side
        val half = tan(FOV_PAGE / 2 * PI.toFloat() / 180f)
        val height = max(scenery.halfH / (half * 0.86f), scenery.halfW / (half * aspect * 0.60f))
        val wd = lerp(0f, lx, e); val we = lerp(0f, ly, e); val wf = lerp(-1f, lz, e)
        // Height by powers, so the dive looks steady rather than a rush at the end
        val h = ez * Math.pow((height / ez).toDouble(), (1 - e).toDouble()).toFloat()
        val slide = ((h - ez) / (height - ez)).coerceIn(0f, 1f)
        eye[0] = lerp(ex, scenery.midX, slide); eye[1] = lerp(ey, scenery.midY, slide); eye[2] = h
        val f0 = tan((lerp(FOV_PAGE, FOV_ROAD + fovMore, e)) / 2 * PI.toFloat() / 180f)
        val near = lerp(20f, 0.5f, min(1f, e * 1.4f)).coerceAtMost(h * 0.4f)
        Matrix.frustumM(proj, 0, -near * f0 * aspect, near * f0 * aspect, -near * f0, near * f0, near, 7000f)
        proj[8] = -0.38f * slide
        // Up is north on the page and the sky on the road
        val ux = lerp(0f, lx * 0.2f, e); val uy = lerp(1f, ly * 0.2f, e); val uz = e
        Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], eye[0] + wd, eye[1] + we, eye[2] + wf, ux, uy, uz)

        rollShown = if (level) roll else 0f
        Matrix.setRotateM(model, 0, rollShown * e * 180f / PI.toFloat(), 0f, 0f, 1f)
        val rolled = FloatArray(16)
        Matrix.multiplyMM(rolled, 0, model, 0, view, 0)
        Matrix.multiplyMM(vp, 0, proj, 0, rolled, 0)
        // Things that face you turn about the upright only, and stay upright in the world
        val r = kotlin.math.hypot(view[0], view[4]).coerceAtLeast(1e-4f)
        right[0] = view[0] / r; right[1] = view[4] / r; right[2] = 0f
        focal = high / 2f / f0
    }
    private var focal = 1f
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    // =======================================================================
    // Ink that grows as the cars go
    // =======================================================================
    private fun sendInk() {
        val g = game
        if (g.page != inkPage || g.strokes < inkSent) { inkPage = g.page; inkSent = 0 }
        glBindBuffer(GL_ARRAY_BUFFER, ink.vbo)
        while (inkSent < g.strokes) {
            val n = min(4000, g.strokes - inkSent)
            copy.clear(); copy.put(g.ink, inkSent * LINE_FLOATS, n * LINE_FLOATS); copy.flip()
            glBufferSubData(GL_ARRAY_BUFFER, inkSent * LINE_FLOATS * 4, n * LINE_FLOATS * 4, copy)
            inkSent += n
        }
        ink.count = inkSent
        if (ghostStale) {
            ghostStale = false
            val s = Strokes()
            val p = g.ghost
            // Dashes in pencil: two on, one off
            for (i in 0 until p.size / 3 - 1) if (i % 3 != 2) {
                s.add(p[i * 3], p[i * 3 + 1], 0f, p[i * 3 + 3], p[i * 3 + 4], 0f, 0.22f, MUTED, 0.7f)
            }
            drop(ghostInk)
            ghostInk = strokes(s)
        }
        glBindBuffer(GL_ARRAY_BUFFER, 0)
    }

    // =======================================================================
    // For the words, the sound and the log
    // =======================================================================
    private fun publish() {
        val g = game
        val c = g.me
        val order = g.order()
        val dots = FloatArray(g.cars.size * 3)
        g.cars.forEachIndexed { i, q -> dots[i * 3] = q.x; dots[i * 3 + 1] = q.y; dots[i * 3 + 2] = q.who.toFloat() }
        board = Board(
            g.mode, g.clock, c?.lapFrom ?: 0f, g.ready, min(g.laps, (c?.laps?.size ?: 0) + 1), g.laps,
            order.indexOfFirst { it.who == 0 } + 1, c?.speed ?: 0f, c?.laps?.toList() ?: emptyList(),
            g.best, g.bestIsNew, g.lifted > 0f, g.alone,
            order.map { Board.Row(it.who, it.name, it.finish, it.laps.minOrNull() ?: 0f) }, dots
        )
        sound?.let {
            if (g.thuds != thuds) { thuds = g.thuds; it.knock(g.thud) }
            val live = c != null && !paused && (g.mode == Game.Mode.RACE || g.mode == Game.Mode.READY || dive > 0.3f)
            it.speed = if (live) c!!.speed else 0f
            it.gas = if (live) c!!.gas else 0f
            it.slip = if (live) c!!.slip else 0f
            it.rough = if (live && c!!.offRoad) 1f else 0f
            it.near = if (live) ease(dive) else 0f
        }
    }

    private fun report(now: Long, dt: Float) {
        frames++; slowest = max(slowest, dt)
        if (since == 0L) since = now
        if (now - since > 5_000_000_000L) {
            val c = game.me
            Log.i(
                "mbRace", "%.0f fps, slowest %.0f ms, %s, %d strokes, tilt %.2f, %s".format(
                    frames * 1e9 / (now - since), slowest * 1000, game.mode, game.strokes, game.tilt,
                    if (c == null) "" else "%.0f m/s off %.1f".format(c.speed, c.off)
                )
            )
            frames = 0; since = now; slowest = 0f
        }
    }

    // =======================================================================
    // OpenGL
    // =======================================================================
    private fun loc(p: Int, name: String) = at.getOrPut(p to name) { glGetUniformLocation(p, name) }

    private fun common(p: Int, m: FloatArray, fog: Float, fade: Float) {
        glUseProgram(p)
        glUniformMatrix4fv(loc(p, "uVP"), 1, false, vp, 0)
        glUniformMatrix4fv(loc(p, "uModel"), 1, false, m, 0)
        glUniform3fv(loc(p, "uRight"), 1, right, 0)
        glUniform4fv(loc(p, "uPal"), 8, pal, 0)
        glUniform1f(loc(p, "uFog"), fog)
        glUniform1f(loc(p, "uFade"), fade)
    }

    private fun fill(b: Batch, m: FloatArray, fog: Float, fade: Float = 1f) {
        if (b.count == 0) return
        common(fillProg, m, fog, fade)
        glBindVertexArray(b.vao)
        glDrawArrays(GL_TRIANGLES, 0, b.count)
        glBindVertexArray(0)
    }

    private fun stroke(b: Batch, m: FloatArray, fog: Float, thick: Float, bias: Float = 0f, fade: Float = 1f, only: Float = -1f) {
        if (b.count == 0) return
        common(strokeProg, m, fog, fade)
        glUniform2f(loc(strokeProg, "uView"), wide.toFloat(), high.toFloat())
        glUniform1f(loc(strokeProg, "uFocal"), focal)
        glUniform1f(loc(strokeProg, "uInk"), thick)
        glUniform1f(loc(strokeProg, "uHair"), max(1.2f, high / 900f))
        glUniform1f(loc(strokeProg, "uBias"), bias)
        glUniform1f(loc(strokeProg, "uOnly"), only)
        glBindVertexArray(b.vao)
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, b.count)
        glBindVertexArray(0)
    }

    private fun batch(bytes: Int, data: FloatArray?, sizes: IntArray, each: Int): Batch {
        val id = IntArray(1)
        glGenBuffers(1, id, 0); val vbo = id[0]
        glGenVertexArrays(1, id, 0); val vao = id[0]
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        val buf = data?.let {
            ByteBuffer.allocateDirect(max(4, it.size * 4)).order(ByteOrder.nativeOrder()).asFloatBuffer().put(it).apply { flip() }
        }
        glBufferData(GL_ARRAY_BUFFER, bytes, buf, if (data == null) GL_DYNAMIC_DRAW else GL_STATIC_DRAW)
        var offset = 0
        for ((i, n) in sizes.withIndex()) {
            glEnableVertexAttribArray(i)
            glVertexAttribPointer(i, n, GL_FLOAT, false, sizes.sum() * 4, offset * 4)
            glVertexAttribDivisor(i, each)
            offset += n
        }
        glBindVertexArray(0)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        return Batch(vbo, vao, if (data == null) 0 else data.size / sizes.sum())
    }

    private val strokeSizes = intArrayOf(3, 3, 2, 1, 2)
    private val fillSizes = intArrayOf(3, 1, 2)
    private fun strokes(s: Strokes) = s.f.toFloatArray().let { batch(it.size * 4, it, strokeSizes, 1) }
    private fun strokeBatch(bytes: Int) = batch(bytes, null, strokeSizes, 1)
    private fun fills(s: Fills) = s.f.toFloatArray().let { batch(it.size * 4, it, fillSizes, 0) }

    private fun program(vs: String, fs: String): Int {
        fun shader(kind: Int, src: String): Int {
            val s = glCreateShader(kind)
            glShaderSource(s, src); glCompileShader(s)
            val ok = IntArray(1); glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) error("Shader: " + glGetShaderInfoLog(s))
            return s
        }
        val p = glCreateProgram()
        glAttachShader(p, shader(GL_VERTEX_SHADER, vs)); glAttachShader(p, shader(GL_FRAGMENT_SHADER, fs))
        glLinkProgram(p)
        val ok = IntArray(1); glGetProgramiv(p, GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) error("Program: " + glGetProgramInfoLog(p))
        return p
    }
}
