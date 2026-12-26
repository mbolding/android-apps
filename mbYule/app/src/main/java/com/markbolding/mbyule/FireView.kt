package com.markbolding.mbyule

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// ---------------------------------------------------------------------------
// Tuning. World units: the short side of the screen is 1, y up from the hearth floor.
// ---------------------------------------------------------------------------
private const val MAX_SHORT = 900         // pixels drawn along the short side; the screen scales it up
private const val VEL_N = 128             // air grid cells along the short side
private const val DYE_N = 300             // flame grid cells along the short side
private const val NEAR_N = 96             // blurred light
private const val WIDE_N = 32
private const val JACOBI = 10             // pressure passes, two steps in each
private const val BUOY = 6f
private const val DRAG = 3f
private const val DRAFT = 1.3f
private const val PULL = 4f
private const val SWIRL = 5f
private const val FLICK = 9f
private const val COOL = 2.6f
private const val STRIPS = 48             // the still life is drawn in this many strips, a few a frame
private const val STEADY = 0.35f          // how burnt the logs look when the fire keeps going
private const val LOG_TOP = 0.42f         // touches below this poke the logs
private const val MAX_SPARKS = 220
private val FUEL = floatArrayOf(0.45f, 0.70f, 0.92f)

private fun smooth(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * The fire. A small gas simulation in fragment shaders (OpenGL ES 3.0) makes the flames, and the
 * logs, coals and bricks are ray marched once into textures and lit by the simulated flames.
 * Draws 30 times a second at most, less when the phone gets warm.
 */
class FireView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer, Choreographer.FrameCallback {
    @Volatile var level = 1               // 0 low, 1 medium, 2 high
    @Volatile var minutes = 0             // how long the logs last, 0 for ever
    @Volatile var burnt = 0f              // 0 fresh to 1 embers, moves only when minutes > 0
    @Volatile var thermal = 0             // PowerManager's thermal status
    var sound: Crackle? = null
    var onTap: () -> Unit = {}

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 0, 0, 0)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    // =======================================================================
    // Pace
    // =======================================================================
    private var running = false
    private var lastDraw = 0L

    private fun fps() = when {
        thermal >= 3 -> 15
        thermal >= 2 -> 20
        else -> 30
    }

    override fun onResume() {
        super.onResume()
        if (!running) {
            running = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onPause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        super.onPause()
    }

    override fun doFrame(t: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)
        if (t - lastDraw > 1_000_000_000L / fps() - 4_000_000L) {
            lastDraw = t
            requestRender()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == 0 || h == 0) return
        val k = min(1f, MAX_SHORT.toFloat() / min(w, h))
        holder.setFixedSize((w * k).roundToInt(), (h * k).roundToInt())
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        super.surfaceChanged(holder, format, w, h)
        // Tell the screen it needn't refresh faster than the fire moves.
        if (Build.VERSION.SDK_INT >= 31) {
            holder.surface.setFrameRate(30f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
        }
    }

    // =======================================================================
    // Touch, in world units, handed to the GL thread
    // =======================================================================
    private val lock = Any()
    private var tx = 0f
    private var ty = 0f
    private var tvx = 0f
    private var tvy = 0f
    private var pokes = 0f
    private var downT = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastT = 0L
    private var moved = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = min(width, height).toFloat().coerceAtLeast(1f)
        val x = (e.x - width / 2f) / s
        val y = (height - e.y) / s - baseFor(width, height)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downT = e.eventTime; downX = x; downY = y; moved = false
                lastX = x; lastY = y; lastT = e.eventTime
                if (onLogs(x, y)) synchronized(lock) { tx = x; ty = y; pokes += 1f }
            }
            MotionEvent.ACTION_MOVE -> {
                val dt = (e.eventTime - lastT) / 1000f
                if (dt > 0.004f) {
                    val d = hypot(x - lastX, y - lastY)
                    if (hypot(x - downX, y - downY) > 0.03f) moved = true
                    synchronized(lock) {
                        tvx = ((x - lastX) / dt).coerceIn(-4f, 4f)
                        tvy = ((y - lastY) / dt).coerceIn(-4f, 4f)
                        tx = x; ty = y
                        if (onLogs(x, y)) pokes += min(0.5f, d * 5f)
                    }
                    lastX = x; lastY = y; lastT = e.eventTime
                }
            }
            MotionEvent.ACTION_UP -> if (!moved && e.eventTime - downT < 400 && !onLogs(x, y)) onTap()
        }
        return true
    }

    private fun onLogs(x: Float, y: Float) = y < LOG_TOP && y > -0.03f && abs(x) < 0.5f

    // The hearth sits higher up on a tall screen.
    private fun baseFor(w: Int, h: Int) = if (h > w) 0.40f * min(1f, (h.toFloat() / w - 1f) / 0.8f) + 0.05f else 0.05f

    /** Fresh logs on the fire. */
    fun addLog() {
        burnt = 0f
        dip = 1f
        synchronized(lock) { tx = 0f; ty = 0.25f; pokes += 2.5f }
    }

    // =======================================================================
    // GL-thread state
    // =======================================================================
    private class Target(val fb: Int, val tex: IntArray, val w: Int, val h: Int)

    private var surfW = 1
    private var surfH = 1
    private var sx = 1f
    private var sy = 1f
    private var base = 0f
    private var ready = false
    private val targets = ArrayList<Target>()
    private lateinit var vel: Array<Target>
    private lateinit var pres: Array<Target>
    private lateinit var div: Target
    private lateinit var dye: Array<Target>
    private lateinit var near: Array<Target>
    private lateinit var wide: Array<Target>
    private lateinit var still: Array<Target>

    private var pStill = 0
    private var pVel = 0
    private var pDiv = 0
    private var pPres = 0
    private var pGrad = 0
    private var pDye = 0
    private var pLight = 0
    private var pBlur = 0
    private var pCompose = 0
    private var pSpark = 0
    private var vaoQuad = 0
    private var vaoSpark = 0
    private var bufSpark = 0
    private val uni = HashMap<Int, HashMap<String, Int>>()

    // Which still life is showing, and the next one being drawn behind it.
    private var shown = 0
    private var strip = -1
    private var drawnFor = -1f
    private var makingFor = -1f
    private var fade = 0f                 // from still[shown] to the other one
    private var fading = false
    private var haveStill = false
    private var fadeIn = 0f

    private var time = 0f
    private var lastNs = 0L
    private var acc = 0f
    private var heat = 0f                 // the fire's strength now, eased
    @Volatile private var dip = 0f
    private var stirX = 0f
    private var stirY = 0f
    private var stir = 0f
    private var nextPop = 3f

    private var statT = 0L
    private var statN = 0
    private var statWork = 0L

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        ready = false
        targets.clear()
        uni.clear()
        pStill = program(QUAD_VS, STILL_FS)
        pVel = program(QUAD_VS, VEL_FS)
        pDiv = program(QUAD_VS, DIV_FS)
        pPres = program(QUAD_VS, PRES_FS)
        pGrad = program(QUAD_VS, GRAD_FS)
        pDye = program(QUAD_VS, DYE_FS)
        pLight = program(QUAD_VS, LIGHT_FS)
        pBlur = program(QUAD_VS, BLUR_FS)
        pCompose = program(COMPOSE_VS, COMPOSE_FS)
        pSpark = program(SPARK_VS, SPARK_FS)
        val v = IntArray(2)
        GLES30.glGenVertexArrays(2, v, 0)
        vaoQuad = v[0]; vaoSpark = v[1]
        val b = IntArray(1)
        GLES30.glGenBuffers(1, b, 0)
        bufSpark = b[0]
        GLES30.glBindVertexArray(vaoSpark)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, bufSpark)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, sparkData.capacity() * 4, null, GLES30.GL_STREAM_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 4, GLES30.GL_FLOAT, false, 20, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 1, GLES30.GL_FLOAT, false, 20, 16)
        GLES30.glBindVertexArray(0)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_DITHER)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        if (ready && width == surfW && height == surfH) return
        targets.forEach {
            GLES30.glDeleteFramebuffers(1, intArrayOf(it.fb), 0)
            GLES30.glDeleteTextures(it.tex.size, it.tex, 0)
        }
        targets.clear()
        surfW = width
        surfH = height
        val s = min(width, height).toFloat()
        sx = width / s
        sy = height / s
        base = baseFor(width, height)
        fun half(n: Int) = Array(2) { target((sx * n).roundToInt(), (sy * n).roundToInt(), 1, true) }
        vel = half(VEL_N)
        pres = half(VEL_N)
        div = target((sx * VEL_N).roundToInt(), (sy * VEL_N).roundToInt(), 1, true)
        dye = half(DYE_N)
        near = half(NEAR_N)
        wide = half(WIDE_N)
        still = Array(2) { target(width, height, 2, false) }
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) Log.e("mbYule", "framebuffer $status")
        shown = 0; strip = -1; drawnFor = -1f; fade = 0f; fading = false; haveStill = false; fadeIn = 0f
        heat = 0f
        lastNs = 0L
        ready = true
    }

    // =======================================================================
    // Frames
    // =======================================================================

    override fun onDrawFrame(gl: GL10?) {
        if (!ready) return
        val now = SystemClock.elapsedRealtimeNanos()
        val dt = if (lastNs == 0L) 1f / 30f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 0.1f)
        lastNs = now
        time += dt
        if (time > 3600f) time -= 3600f   // keeps the shader noise sharp after hours

        // The logs burn down.
        if (minutes > 0) burnt = min(1.2f, burnt + dt / (minutes * 60f))
        val b = min(1f, if (minutes > 0) burnt else STEADY)
        dip = max(0f, dip - dt / 9f)
        val life = (0.55f + 0.45f * smooth(0f, 0.12f, b)) * (1f - smooth(0.55f, 0.90f, b)) * (1f - 0.55f * dip)
        val target = FUEL[level.coerceIn(0, 2)] * life
        heat += (target - heat) * (1f - exp(-dt / 1.6f))
        val ember = (0.92f + 0.08f * sin(time * 0.9f)) * (1f - 0.65f * smooth(0.92f, 1.2f, if (minutes > 0) burnt else 0f))
        sound?.fire = heat

        GLES30.glBindVertexArray(vaoQuad)
        GLES30.glDisable(GLES30.GL_BLEND)
        stillLife(b, dt)

        // A touch: push the air, flare the embers, throw sparks.
        var px = 0f; var py = 0f; var vx = 0f; var vy = 0f; var hit = 0f
        synchronized(lock) {
            px = tx; py = ty; vx = tvx * 0.30f; vy = tvy * 0.30f; hit = pokes
            tvx = 0f; tvy = 0f; pokes = 0f
        }
        stir *= exp(-dt / 1.8f)
        if (hit > 0f && haveStill) {
            stirX = px; stirY = py
            stir = min(1f, stir + hit * 0.8f)
            vy += min(1.6f, hit * 1.1f)
            sparks(px, py, (hit * 16f).toInt(), 1.1f)
            if (hit > 0.4f) sound?.poke(min(1f, hit * 0.6f))
        }

        if (haveStill) {
            fadeIn = min(1f, fadeIn + dt / 1.5f)
            // Steps of a sixtieth, or a fortieth when the phone is warm.
            val h = if (thermal >= 2) 1f / 40f else 1f / 60f
            acc = min(acc + dt, 3.2f * h)
            var first = true
            while (acc >= h) {
                acc -= h
                step(h, px, py, if (first) vx else 0f, if (first) vy else 0f)
                first = false
            }
            nextPop -= dt * (0.25f + heat)
            if (nextPop < 0f) {
                // A pocket of sap goes off: a pop you hear, and sparks.
                nextPop = -kotlin.math.ln(max(1e-3f, Random.nextFloat())) * 2.2f + 0.15f
                val k = Random.nextFloat()
                val x = (Random.nextFloat() - 0.5f) * 0.6f
                sparks(x, 0.12f + 0.24f * Random.nextFloat(), 2 + (k * k * 16f).toInt(), 0.7f + 0.6f * k)
                sound?.pop(0.25f + 0.75f * k * k, x)
            }
            draw(ember)
            moveSparks(dt)
            drawSparks()
        } else {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glClearColor(0f, 0f, 0f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        }

        statWork += SystemClock.elapsedRealtimeNanos() - now
        statN++
        if (now - statT > 5_000_000_000L) {
            if (statT != 0L) Log.d("mbYule", "%.1f fps, %.1f ms CPU a frame, %d x %d, heat %.2f, burnt %.3f, thermal %d, gl %d".format(
                statN * 1e9 / (now - statT), statWork / 1e6 / statN, surfW, surfH, heat, b, thermal, GLES30.glGetError()))
            statT = now; statN = 0; statWork = 0L
        }
    }

    /** Redraws the logs behind the scenes when they've burnt a little further, then fades them in. */
    private fun stillLife(b: Float, dt: Float) {
        if (fading) {
            fade += dt / 1.5f
            if (fade >= 1f) { shown = 1 - shown; fade = 0f; fading = false }
            return
        }
        if (strip < 0) {
            if (haveStill && abs(b - drawnFor) < 0.02f) return
            strip = 0
            makingFor = b
        }
        val dst = still[if (haveStill) 1 - shown else shown]
        GLES30.glUseProgram(pStill)
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        repeat(if (haveStill) 1 else 3) {
            if (strip < STRIPS) {
                val y0 = dst.h * strip / STRIPS
                val y1 = dst.h * (strip + 1) / STRIPS
                GLES30.glScissor(0, y0, dst.w, y1 - y0)
                pass(pStill, dst) { GLES30.glUniform1f(u(pStill, "uBurn"), makingFor) }
                strip++
            }
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        if (strip >= STRIPS) {
            strip = -1
            drawnFor = makingFor
            if (haveStill) { fading = true; fade = 0f } else haveStill = true
        }
    }

    private fun step(h: Float, px: Float, py: Float, vx: Float, vy: Float) {
        val cell = 1f / VEL_N
        val solid = still[if (fade > 0.5f) 1 - shown else shown].tex[1]
        pass(pVel, vel[1], "uVel" to vel[0].tex[0], "uDye" to dye[0].tex[0]) {
            texel(pVel, vel[0])
            f(pVel, "uDt", h); f(pVel, "uBuoy", BUOY); f(pVel, "uSwirl", SWIRL); f(pVel, "uFlick", FLICK)
            f(pVel, "uDrag", DRAG); f(pVel, "uDraft", DRAFT); f(pVel, "uPull", PULL)
            GLES30.glUniform4f(u(pVel, "uPoke"), px, py, vx, vy)
            f(pVel, "uPokeR", 0.06f)
        }
        vel.reverse()
        pass(pDiv, div, "uVel" to vel[0].tex[0], "uDye" to dye[0].tex[0]) {
            texel(pDiv, div); f(pDiv, "uCell", cell); f(pDiv, "uSwell", 0f)
        }
        pass(pPres, pres[1], "uDiv" to div.tex[0], "uPres" to pres[0].tex[0]) {
            texel(pPres, div); f(pPres, "uCell", cell); f(pPres, "uKeep", 0.9f)
        }
        pres.reverse()
        f(pPres, "uKeep", 1f)
        // Only the target and the source change here, so set nothing else.
        for (i in 1 until JACOBI) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pres[1].fb)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pres[0].tex[0])
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            pres.reverse()
        }
        pass(pGrad, vel[1], "uVel" to vel[0].tex[0], "uPres" to pres[0].tex[0]) {
            texel(pGrad, div); f(pGrad, "uCell", cell); f(pGrad, "uSolid", 1f)
        }
        vel.reverse()
        pass(pDye, dye[1], "uVel" to vel[0].tex[0], "uDye" to dye[0].tex[0], "uMat" to solid) {
            texel(pDye, dye[0])
            f(pDye, "uDt", h); f(pDye, "uFuel", heat); f(pDye, "uCool", COOL)
            f(pDye, "uTall", if (sy > 1.2f) 0.75f else 0.56f)
        }
        dye.reverse()
    }

    private fun draw(ember: Float) {
        pass(pLight, near[0], "uDye" to dye[0].tex[0]) {}
        blur(near[0], near[1], 0.04f / sx, 0f)
        blur(near[1], near[0], 0f, 0.04f / sy)
        blur(near[0], wide[1], 0.16f / sx, 0f)
        blur(wide[1], wide[0], 0f, 0.16f / sy)
        val a = still[shown]
        val b = still[1 - shown]
        pass(
            pCompose, null,
            "uDye" to dye[0].tex[0], "uNear" to near[0].tex[0], "uWide" to wide[0].tex[0],
            "uCol0" to a.tex[0], "uMat0" to a.tex[1], "uCol1" to b.tex[0], "uMat1" to b.tex[1]
        ) {
            f(pCompose, "uFade", fade); f(pCompose, "uFade0", fadeIn); f(pCompose, "uEmber", ember)
            GLES30.glUniform4f(u(pCompose, "uStir"), stirX, stirY, stir, 0.13f)
            GLES30.glUniform2f(u(pCompose, "uShift"), shiftX() / sx, shiftY() / sy)
        }
    }

    // The whole picture wanders by a few pixels over minutes, so nothing burns into the screen.
    private fun shiftX() = 0.007f * sin(time * 2f * PI.toFloat() / 400f)
    private fun shiftY() = 0.005f * cos(time * 2f * PI.toFloat() / 600f)

    private fun blur(src: Target, dst: Target, dx: Float, dy: Float) =
        pass(pBlur, dst, "uTex" to src.tex[0]) { GLES30.glUniform2f(u(pBlur, "uDir"), dx, dy) }

    // =======================================================================
    // Sparks: x, y, vx, vy, age, life, size, phase
    // =======================================================================
    private val sp = FloatArray(MAX_SPARKS * 8)
    private var nSparks = 0
    private val sparkData: FloatBuffer =
        ByteBuffer.allocateDirect(MAX_SPARKS * 6 * 5 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun sparks(x: Float, y: Float, n: Int, power: Float) {
        repeat(n) {
            if (nSparks >= MAX_SPARKS) return
            val o = nSparks++ * 8
            val a = (Random.nextFloat() - 0.5f) * 2.2f
            val v = power * (0.35f + 0.9f * Random.nextFloat())
            sp[o] = x + (Random.nextFloat() - 0.5f) * 0.05f
            sp[o + 1] = y + (Random.nextFloat() - 0.5f) * 0.03f
            sp[o + 2] = sin(a) * v * 0.7f
            sp[o + 3] = cos(a) * v
            sp[o + 4] = 0f
            val r = Random.nextFloat()
            sp[o + 5] = 0.5f + 2.2f * r * r
            sp[o + 6] = 0.0016f + 0.0016f * Random.nextFloat()
            sp[o + 7] = Random.nextFloat() * 100f
        }
    }

    private fun moveSparks(dt: Float) {
        var i = 0
        while (i < nSparks) {
            val o = i * 8
            sp[o + 4] += dt
            if (sp[o + 4] > sp[o + 5]) {
                nSparks--
                System.arraycopy(sp, nSparks * 8, sp, o, 8)
                continue
            }
            // Carried by the draught, with a wander of its own.
            val ph = sp[o + 7]
            val t = sp[o + 4]
            val rise = 0.55f + 0.5f * exp(-abs(sp[o]) * 3f)
            val drag = 1f - exp(-1.6f * dt)
            sp[o + 2] += (0.38f * sin(ph + t * (3f + ph % 3f)) + 0.2f * sin(ph * 1.7f + t * 9f) - sp[o + 2]) * drag
            sp[o + 3] += (rise + 0.25f * sin(ph * 2.3f + t * 5f) - sp[o + 3]) * drag
            sp[o] += sp[o + 2] * dt
            sp[o + 1] += sp[o + 3] * dt
            i++
        }
    }

    private fun drawSparks() {
        if (nSparks == 0) return
        sparkData.clear()
        for (i in 0 until nSparks) {
            val o = i * 8
            val v = max(0.01f, hypot(sp[o + 2], sp[o + 3]))
            val dx = sp[o + 2] / v
            val dy = sp[o + 3] / v
            val w = sp[o + 6]
            val l = w + v * 0.011f
            val hot = (1f - sp[o + 4] / sp[o + 5]) * (0.75f + 0.25f * sin(sp[o + 7] + sp[o + 4] * 31f)) * fadeIn
            fun corner(a: Float, b: Float) {
                sparkData.put(sp[o] - shiftX() - dy * w * a * 1.6f + dx * l * b)
                sparkData.put(sp[o + 1] - shiftY() + dx * w * a * 1.6f + dy * l * b)
                sparkData.put(a).put(b).put(hot)
            }
            corner(-1f, -1f); corner(1f, -1f); corner(1f, 1f)
            corner(-1f, -1f); corner(1f, 1f); corner(-1f, 1f)
        }
        sparkData.flip()
        GLES30.glUseProgram(pSpark)
        GLES30.glUniform2f(u(pSpark, "uSize"), sx, sy)
        f(pSpark, "uBase", base)
        GLES30.glBindVertexArray(vaoSpark)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, bufSpark)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, sparkData.limit() * 4, sparkData)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, nSparks * 6)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindVertexArray(vaoQuad)
    }

    // =======================================================================
    // GL helpers
    // =======================================================================

    private inline fun pass(p: Int, dst: Target?, vararg tex: Pair<String, Int>, set: () -> Unit) {
        GLES30.glUseProgram(p)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, dst?.fb ?: 0)
        GLES30.glViewport(0, 0, dst?.w ?: surfW, dst?.h ?: surfH)
        tex.forEachIndexed { i, (name, id) ->
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + i)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
            GLES30.glUniform1i(u(p, name), i)
        }
        GLES30.glUniform2f(u(p, "uSize"), sx, sy)
        f(p, "uBase", base)
        f(p, "uTime", time)
        set()
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    private fun u(p: Int, name: String) =
        uni.getOrPut(p) { HashMap() }.getOrPut(name) { GLES30.glGetUniformLocation(p, name) }

    private fun f(p: Int, name: String, v: Float) = GLES30.glUniform1f(u(p, name), v)

    private fun texel(p: Int, t: Target) = GLES30.glUniform2f(u(p, "uTexel"), 1f / t.w, 1f / t.h)

    private fun target(w: Int, h: Int, n: Int, half: Boolean): Target {
        val fb = IntArray(1)
        GLES30.glGenFramebuffers(1, fb, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb[0])
        val t = IntArray(n)
        GLES30.glGenTextures(n, t, 0)
        for (i in 0 until n) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[i])
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, if (half) GLES30.GL_RGBA16F else GLES30.GL_RGBA8, w, h, 0,
                GLES30.GL_RGBA, if (half) GLES30.GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE, null
            )
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0 + i, GLES30.GL_TEXTURE_2D, t[i], 0)
        }
        GLES30.glDrawBuffers(n, IntArray(n) { GLES30.GL_COLOR_ATTACHMENT0 + it }, 0)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        return Target(fb[0], t, w, h).also { targets.add(it) }
    }

    private fun program(vs: String, fs: String): Int {
        fun shader(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, src)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) Log.e("mbYule", "shader: " + GLES30.glGetShaderInfoLog(s))
            return s
        }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, shader(GLES30.GL_VERTEX_SHADER, vs))
        GLES30.glAttachShader(p, shader(GLES30.GL_FRAGMENT_SHADER, fs))
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) Log.e("mbYule", "link: " + GLES30.glGetProgramInfoLog(p))
        return p
    }
}
