package com.markbolding.mbsand

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.opengl.GLES30
import android.opengl.GLES31
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

const val EMPTY = 0
const val SAND = 1
const val WATER = 2
const val MERCURY = 3
const val INK = 4

const val PUSH = 0
const val POUR = 1
const val ERASE = 2

// ---------------------------------------------------------------------------
// Tuning. Box units: the box is 1 wide and hd tall, y down.
// ---------------------------------------------------------------------------
private const val GW = 72                 // grid cells across
private const val MAXP = 40000            // particles
private const val DT_MAX = 4.0e-4f        // longest substep, seconds
private const val MAX_SUB = 40            // substeps a frame at most
private const val G = 3.2f                // gravity at 1 g, box widths per s^2
private const val KW = 70f                // water stiffness (bulk modulus)
private const val RHO_M = 3f              // mercury is heavy
private const val RHO_S = 1.6f
private const val E_S = 90f               // sand Young's modulus
private const val NU_S = 0.3f
private const val FRICTION_DEG = 50f      // sand friction angle; MPM piles come out lower, about 30 degrees
private const val J_MAX_M = 1.05f         // how far mercury may stretch
private const val COH_M = 0.12f           // mercury surface tension
private const val FINGER_R = 0.045f       // push radius, box units (about 6 mm)
private const val POUR_R = 0.025f
private const val INK_R = 0.012f
private const val ERASE_R = 0.04f
private const val MAX_FINGERS = 5
private const val INK_RES = 4             // ink mask texels per grid cell

/**
 * The sand box, simulated with MLS-MPM (the moving least squares material point method) in
 * OpenGL ES 3.1 compute shaders, and drawn by splatting the particles into a density texture.
 * Runs on GLSurfaceView's own thread; the UI thread only records touches.
 */
class SandView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    @Volatile var material = SAND
    @Volatile var tool = PUSH
    @Volatile var tilt = true
    @Volatile var gravX = 0f
    @Volatile var gravY = 1f
    @Volatile var paper = 0xFFFFFFF8.toInt()
    @Volatile var ink = 0xFF111111.toInt()

    private val file = File(context.filesDir, "mpm.bin")

    // Touches, written on the UI thread.
    private val lock = Any()
    private val tDown = BooleanArray(MAX_FINGERS)
    private val tNew = BooleanArray(MAX_FINGERS)
    private val tX = FloatArray(MAX_FINGERS)
    private val tY = FloatArray(MAX_FINGERS)

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    // =======================================================================
    // GL-thread state
    // =======================================================================
    private var gh = 0
    private var hd = 1f
    private var dx = 1f / GW
    private var surfW = 1
    private var surfH = 1
    private var ready = false

    private var progP2G = 0
    private var progGrid = 0
    private var progG2P = 0
    private var progCoh = 0
    private var table = 0f
    private var progKill = 0
    private var progSplat = 0
    private var progCompose = 0
    private var bufParts = 0
    private var bufGrid = 0
    private var bufGridV = 0
    private var bufSolid = 0
    private var bufCount = 0
    private var vaoSplat = 0
    private var vaoQuad = 0
    private var fbo = 0
    private var texDen = 0
    private var texInk = 0
    private var denW = 1
    private var denH = 1

    private var n = 0
    private val counts = IntArray(4)
    private var dead = 0
    private val uni = HashMap<String, Int>()

    private var inkW = 0
    private var inkH = 0
    private var inkMask = ByteArray(0)
    private var solid = IntArray(0)
    private var inkDirty = false

    private val sDown = BooleanArray(MAX_FINGERS)
    private val sX = FloatArray(MAX_FINGERS)
    private val sY = FloatArray(MAX_FINGERS)
    private val prevX = FloatArray(MAX_FINGERS)
    private val prevY = FloatArray(MAX_FINGERS)
    private val hadPrev = BooleanArray(MAX_FINGERS)
    private val fing = FloatArray(4 * MAX_FINGERS)
    private val fingR = FloatArray(MAX_FINGERS)
    private val fingAge = FloatArray(MAX_FINGERS)
    private var nf = 0

    private var lastNs = 0L
    private var seed = 12345
    private var statT = 0L
    private var statFrames = 0
    private var statSub = 0
    private var statWork = 0L

    private fun rf(): Float {
        seed = seed * 1103515245 + 12345
        return ((seed ushr 8) and 0xFFFFFF) / 16777216f
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        ready = false
        uni.clear()
        progP2G = compute(P2G_SHADER)
        progGrid = compute(GRID_SHADER)
        progG2P = compute(G2P_SHADER)
        progCoh = compute(COH_SHADER)
        progKill = compute(KILL_SHADER)
        progSplat = program(SPLAT_VS, SPLAT_FS)
        progCompose = program(QUAD_VS, COMPOSE_FS)
        val ids = IntArray(5)
        GLES31.glGenBuffers(5, ids, 0)
        bufParts = ids[0]; bufGrid = ids[1]; bufGridV = ids[2]; bufSolid = ids[3]; bufCount = ids[4]
        GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufParts)
        GLES31.glBufferData(GLES31.GL_SHADER_STORAGE_BUFFER, MAXP * 64, null, GLES31.GL_DYNAMIC_DRAW)
        GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufCount)
        GLES31.glBufferData(GLES31.GL_SHADER_STORAGE_BUFFER, 16, IntBuffer.wrap(IntArray(4)), GLES31.GL_DYNAMIC_READ)
        val v = IntArray(2)
        GLES31.glGenVertexArrays(2, v, 0)
        vaoSplat = v[0]; vaoQuad = v[1]
        GLES31.glBindVertexArray(vaoSplat)
        GLES31.glBindBuffer(GLES31.GL_ARRAY_BUFFER, bufParts)
        GLES31.glEnableVertexAttribArray(0)
        GLES31.glVertexAttribPointer(0, 4, GLES31.GL_FLOAT, false, 64, 0)
        GLES31.glEnableVertexAttribArray(1)
        GLES31.glVertexAttribPointer(1, 4, GLES31.GL_FLOAT, false, 64, 48)
        GLES31.glBindVertexArray(0)
        GLES31.glBindBuffer(GLES31.GL_ARRAY_BUFFER, 0)
        val t = IntArray(2)
        GLES31.glGenTextures(2, t, 0)
        texDen = t[0]; texInk = t[1]
        val f = IntArray(1)
        GLES31.glGenFramebuffers(1, f, 0)
        fbo = f[0]
        n = 0
        counts.fill(0)
        dead = 0
        gh = 0
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfW = width
        surfH = height
        val newGh = max(8, (height.toFloat() / width * GW).toInt())
        // Density texture at half the screen's resolution.
        denW = max(1, width / 2)
        denH = max(1, height / 2)
        GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texDen)
        GLES31.glTexImage2D(GLES31.GL_TEXTURE_2D, 0, GLES31.GL_RGBA8, denW, denH, 0, GLES31.GL_RGBA, GLES31.GL_UNSIGNED_BYTE, null)
        texParams()
        GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, fbo)
        GLES31.glFramebufferTexture2D(GLES31.GL_FRAMEBUFFER, GLES31.GL_COLOR_ATTACHMENT0, GLES31.GL_TEXTURE_2D, texDen, 0)
        GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, 0)
        if (newGh != gh) {
            val saved = if (gh > 0) readParticles() else null
            val oldHd = hd
            gh = newGh
            hd = gh.toFloat() / GW
            dx = 1f / GW
            GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufGrid)
            GLES31.glBufferData(GLES31.GL_SHADER_STORAGE_BUFFER, GW * gh * 32, IntBuffer.wrap(IntArray(GW * gh * 8)), GLES31.GL_DYNAMIC_COPY)
            GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufGridV)
            GLES31.glBufferData(GLES31.GL_SHADER_STORAGE_BUFFER, GW * gh * 16, null, GLES31.GL_DYNAMIC_COPY)
            solid = IntArray(GW * gh)
            GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufSolid)
            GLES31.glBufferData(GLES31.GL_SHADER_STORAGE_BUFFER, GW * gh * 4, IntBuffer.wrap(solid), GLES31.GL_DYNAMIC_DRAW)
            inkW = GW * INK_RES
            inkH = gh * INK_RES
            inkMask = ByteArray(inkW * inkH)
            GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texInk)
            GLES31.glPixelStorei(GLES31.GL_UNPACK_ALIGNMENT, 1)
            GLES31.glTexImage2D(GLES31.GL_TEXTURE_2D, 0, GLES30.GL_R8, inkW, inkH, 0, GLES30.GL_RED, GLES31.GL_UNSIGNED_BYTE, ByteBuffer.wrap(inkMask))
            texParams()
            n = 0
            counts.fill(0)
            if (saved != null) {
                shiftY(saved, saved.size / 16, hd - oldHd)
                upload(saved)
            } else if (!load()) {
                seedScene()
            }
        }
        ready = true
        lastNs = 0L
    }

    private fun texParams() {
        GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MIN_FILTER, GLES31.GL_LINEAR)
        GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MAG_FILTER, GLES31.GL_LINEAR)
        GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_WRAP_S, GLES31.GL_CLAMP_TO_EDGE)
        GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_WRAP_T, GLES31.GL_CLAMP_TO_EDGE)
    }

    // =======================================================================
    // Frames
    // =======================================================================

    override fun onDrawFrame(gl: GL10?) {
        if (!ready) return
        val now = SystemClock.elapsedRealtimeNanos()
        val frameDt = if (lastNs == 0L) 1f / 60f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 1f / 30f)
        lastNs = now

        val gx: Float
        val gy: Float
        // The share of gravity pressing everything against the glass, for friction with it.
        table = if (tilt) sqrt(max(0f, 1f - gravX * gravX - gravY * gravY)) * G else 0f
        if (tilt) {
            // A small dead zone, so a phone lying on a table doesn't slowly drift everything.
            val m = hypot(gravX, gravY)
            val k = ((m - 0.06f) / 0.1f).coerceIn(0f, 1f)
            gx = gravX * k
            gy = gravY * k
        } else {
            gx = 0f
            gy = 1f
        }

        fingers(frameDt)
        if (inkDirty) uploadInk()

        val sub = min(MAX_SUB, max(1, ceil(frameDt / DT_MAX).toInt()))
        val dt = frameDt / sub
        if (n > 0) simulate(sub, dt, gx * G, gy * G)
        draw()
        statWork += SystemClock.elapsedRealtimeNanos() - now
        stats(now, sub)
    }

    private fun simulate(sub: Int, dt: Float, gx: Float, gy: Float) {
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 0, bufParts)
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 1, bufGrid)
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 2, bufGridV)
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 3, bufSolid)
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 4, bufCount)
        val pGroups = (n + 127) / 128
        val gGroups = (GW * gh + 127) / 128
        val mu = E_S / (2f * (1f + NU_S))
        val lam = E_S * NU_S / ((1f + NU_S) * (1f - 2f * NU_S))
        val sinPhi = sin(FRICTION_DEG * PI.toFloat() / 180f)
        val alpha = sqrt(2f / 3f) * 2f * sinPhi / (3f - sinPhi)
        val vmax = 0.9f * dx / dt
        val gm = hypot(gx, gy)
        val upx = if (gm > 0.05f) -gx / gm else 0f
        val upy = if (gm > 0.05f) -gy / gm else -1f

        // Uniforms that don't change between substeps.
        GLES31.glUseProgram(progP2G)
        common(progP2G, dt)
        GLES31.glUniform1f(u(progP2G, "uKw"), KW)
        GLES31.glUniform1f(u(progP2G, "uKm"), KW * RHO_M)
        GLES31.glUniform1f(u(progP2G, "uRhoM"), RHO_M)
        GLES31.glUniform1f(u(progP2G, "uRhoS"), RHO_S)
        GLES31.glUniform1f(u(progP2G, "uMu"), mu)
        GLES31.glUniform1f(u(progP2G, "uLam"), lam)
        GLES31.glUseProgram(progGrid)
        common(progGrid, dt)
        GLES31.glUniform2f(u(progGrid, "uGrav"), gx, gy)
        GLES31.glUniform4fv(u(progGrid, "uFing"), MAX_FINGERS, fing, 0)
        GLES31.glUniform1i(u(progGrid, "uNF"), nf)
        GLES31.glUniform1fv(u(progGrid, "uFR"), MAX_FINGERS, fingR, 0)
        GLES31.glUniform1f(u(progGrid, "uVMax"), vmax)
        GLES31.glUniform1f(u(progGrid, "uTable"), table)
        GLES31.glUseProgram(progG2P)
        common(progG2P, dt)
        GLES31.glUniform1f(u(progG2P, "uAlpha"), alpha)
        GLES31.glUniform1f(u(progG2P, "uMu"), mu)
        GLES31.glUniform1f(u(progG2P, "uLam"), lam)
        GLES31.glUniform2f(u(progG2P, "uUp"), upx, upy)
        GLES31.glUniform1f(u(progG2P, "uHd"), hd)
        GLES31.glUniform1f(u(progG2P, "uJMaxM"), J_MAX_M)
        GLES31.glUseProgram(progCoh)
        common(progCoh, dt)
        GLES31.glUniform1f(u(progCoh, "uCoh"), COH_M)

        for (s in 0 until sub) {
            GLES31.glUseProgram(progP2G)
            GLES31.glDispatchCompute(pGroups, 1, 1)
            GLES31.glMemoryBarrier(GLES31.GL_SHADER_STORAGE_BARRIER_BIT)
            GLES31.glUseProgram(progGrid)
            GLES31.glDispatchCompute(gGroups, 1, 1)
            GLES31.glMemoryBarrier(GLES31.GL_SHADER_STORAGE_BARRIER_BIT)
            GLES31.glUseProgram(progCoh)
            GLES31.glDispatchCompute(gGroups, 1, 1)
            GLES31.glMemoryBarrier(GLES31.GL_SHADER_STORAGE_BARRIER_BIT)
            GLES31.glUseProgram(progG2P)
            GLES31.glDispatchCompute(pGroups, 1, 1)
            GLES31.glMemoryBarrier(GLES31.GL_SHADER_STORAGE_BARRIER_BIT)
        }
        GLES31.glMemoryBarrier(GLES31.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT or GLES31.GL_BUFFER_UPDATE_BARRIER_BIT)
    }

    private fun common(p: Int, dt: Float) {
        GLES31.glUniform1i(u(p, "uN"), n)
        GLES31.glUniform1i(u(p, "uGW"), GW)
        GLES31.glUniform1i(u(p, "uGH"), gh)
        GLES31.glUniform1f(u(p, "uDt"), dt)
        GLES31.glUniform1f(u(p, "uDx"), dx)
        GLES31.glUniform1f(u(p, "uInvDx"), 1f / dx)
    }

    private fun u(p: Int, name: String): Int =
        uni.getOrPut("$p/$name") { GLES31.glGetUniformLocation(p, name) }

    private inline fun rgb(c: Int, f: (Float, Float, Float) -> Unit) =
        f(((c shr 16) and 255) / 255f, ((c shr 8) and 255) / 255f, (c and 255) / 255f)

    private fun draw() {
        // Pass 1: particles into the density texture.
        GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, fbo)
        GLES31.glViewport(0, 0, denW, denH)
        GLES31.glClearColor(0f, 0f, 0f, 0f)
        GLES31.glClear(GLES31.GL_COLOR_BUFFER_BIT)
        if (n > 0) {
            GLES31.glEnable(GLES31.GL_BLEND)
            GLES31.glBlendFunc(GLES31.GL_ONE, GLES31.GL_ONE)
            GLES31.glUseProgram(progSplat)
            GLES31.glUniform1f(u(progSplat, "uHd"), hd)
            // About four particle spacings across.
            GLES31.glUniform1f(u(progSplat, "uPoint"), denW * dx * 0.5f * 5f)
            GLES31.glUniform1f(u(progSplat, "uGain"), 0.5f)
            GLES31.glBindVertexArray(vaoSplat)
            GLES31.glDrawArrays(GLES31.GL_POINTS, 0, n)
            GLES31.glBindVertexArray(0)
            GLES31.glDisable(GLES31.GL_BLEND)
        }
        // Pass 2: surfaces onto the screen.
        GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, 0)
        GLES31.glViewport(0, 0, surfW, surfH)
        GLES31.glUseProgram(progCompose)
        GLES31.glActiveTexture(GLES31.GL_TEXTURE0)
        GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texDen)
        GLES31.glUniform1i(u(progCompose, "uDen"), 0)
        GLES31.glActiveTexture(GLES31.GL_TEXTURE1)
        GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texInk)
        GLES31.glUniform1i(u(progCompose, "uInk"), 1)
        GLES31.glActiveTexture(GLES31.GL_TEXTURE0)
        GLES31.glUniform2f(u(progCompose, "uTexel"), 1f / denW, 1f / denH)
        GLES31.glUniform2f(u(progCompose, "uPx"), surfW.toFloat(), surfH.toFloat())
        rgb(paper) { r, g, b -> GLES31.glUniform3f(u(progCompose, "uPaper"), r, g, b) }
        rgb(ink) { r, g, b -> GLES31.glUniform3f(u(progCompose, "uInkCol"), r, g, b) }
        GLES31.glBindVertexArray(vaoQuad)
        GLES31.glDrawArrays(GLES31.GL_TRIANGLE_STRIP, 0, 4)
        GLES31.glBindVertexArray(0)
    }

    private fun stats(now: Long, sub: Int) {
        statFrames++
        statSub += sub
        if (statT == 0L) statT = now
        if (now - statT > 3_000_000_000L) {
            val fps = statFrames * 1e9 / (now - statT)
            Log.d("mbSand", "%.0f fps, %.1f substeps, %.2f ms CPU a frame, %d particles, sand %d water %d mercury %d".format(
                fps, statSub.toFloat() / statFrames, statWork / 1e6 / statFrames, n - dead, counts[SAND], counts[WATER], counts[MERCURY]))
            statT = now
            statFrames = 0
            statSub = 0
            statWork = 0L
        }
    }

    // =======================================================================
    // Fingers
    // =======================================================================

    private fun fingers(frameDt: Float) {
        synchronized(lock) {
            for (k in 0 until MAX_FINGERS) {
                sDown[k] = tDown[k] || tNew[k]
                sX[k] = tX[k]
                sY[k] = tY[k]
                tNew[k] = false
            }
        }
        val scale = 1f / surfW
        val tool = tool
        val mat = material
        nf = 0
        fing.fill(0f)
        for (k in 0 until MAX_FINGERS) {
            if (!sDown[k]) {
                hadPrev[k] = false
                fingAge[k] = 0f
                continue
            }
            val x1 = sX[k] * scale
            val y1 = sY[k] * scale
            val x0 = if (hadPrev[k]) prevX[k] else x1
            val y0 = if (hadPrev[k]) prevY[k] else y1
            var vx = (x1 - x0) / frameDt
            var vy = (y1 - y0) / frameDt
            val sp = hypot(vx, vy)
            if (sp > 4f) { vx *= 4f / sp; vy *= 4f / sp }
            when {
                tool == PUSH -> {
                    fing[4 * nf] = x1; fing[4 * nf + 1] = y1
                    fing[4 * nf + 2] = vx; fing[4 * nf + 3] = vy
                    // A finger landing in the middle of something grows to full size over a
                    // moment, so it parts it instead of squashing it and setting off a splash.
                    fingAge[k] += frameDt
                    fingR[nf] = FINGER_R * min(1f, fingAge[k] / 0.25f)
                    nf++
                }
                tool == ERASE -> {
                    along(x0, y0, x1, y1, ERASE_R * 0.5f) { x, y -> paintInk(x, y, ERASE_R, false) }
                    kill(x1, y1, ERASE_R)
                }
                mat == INK -> along(x0, y0, x1, y1, INK_R * 0.5f) { x, y -> paintInk(x, y, INK_R, true) }
                else -> pour(x1, y1, vx, vy, mat)
            }
            prevX[k] = x1
            prevY[k] = y1
            hadPrev[k] = true
        }
    }

    private inline fun along(x0: Float, y0: Float, x1: Float, y1: Float, gap: Float, f: (Float, Float) -> Unit) {
        val steps = max(1, ceil(hypot(x1 - x0, y1 - y0) / gap).toInt())
        for (k in 1..steps) {
            val t = k.toFloat() / steps
            f(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t)
        }
    }

    // =======================================================================
    // Particles from the CPU side
    // =======================================================================

    private val staging: FloatBuffer =
        ByteBuffer.allocateDirect(4096 * 64).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun pour(x: Float, y: Float, vx: Float, vy: Float, mat: Int) {
        staging.clear()
        var added = 0
        for (i in 0 until 8) {
            val a = rf() * 2f * PI.toFloat()
            val r = sqrt(rf()) * POUR_R
            val px = x + cos(a) * r
            val py = y + sin(a) * r
            if (px < 2 * dx || py < 2 * dx || px > 1f - 2.5f * dx || py > hd - 2.5f * dx) continue
            putParticle(px, py, vx * 0.4f, vy * 0.4f, mat)
            added++
        }
        flush(added)
    }

    private fun putParticle(x: Float, y: Float, vx: Float, vy: Float, mat: Int) {
        staging.put(x); staging.put(y); staging.put(vx); staging.put(vy)
        staging.put(0f); staging.put(0f); staging.put(0f); staging.put(0f)
        staging.put(1f); staging.put(0f); staging.put(0f); staging.put(1f)
        staging.put(1f); staging.put(mat.toFloat()); staging.put(rf()); staging.put(0f)
    }

    /** Send the particles in staging to the end of the GPU list. */
    private fun flush(added: Int) {
        if (added == 0) return
        if (n + added > MAXP && dead > 0) compact()
        val room = min(added, MAXP - n)
        if (room <= 0) return
        staging.flip()
        GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufParts)
        GLES31.glBufferSubData(GLES31.GL_SHADER_STORAGE_BUFFER, n * 64, room * 64, staging)
        for (i in 0 until room) counts[staging.get(i * 16 + 13).toInt()]++
        n += room
    }

    private fun kill(x: Float, y: Float, r: Float) {
        if (n == 0) return
        GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufCount)
        GLES31.glBufferSubData(GLES31.GL_SHADER_STORAGE_BUFFER, 0, 16, IntBuffer.wrap(IntArray(4)))
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 0, bufParts)
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 1, bufGrid)
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 2, bufGridV)
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 3, bufSolid)
        GLES31.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, 4, bufCount)
        GLES31.glUseProgram(progKill)
        common(progKill, 0f)
        GLES31.glUniform3f(u(progKill, "uDisc"), x, y, r)
        GLES31.glDispatchCompute((n + 127) / 128, 1, 1)
        GLES31.glMemoryBarrier(GLES31.GL_SHADER_STORAGE_BARRIER_BIT or GLES31.GL_BUFFER_UPDATE_BARRIER_BIT)
        GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufCount)
        val bb = GLES31.glMapBufferRange(GLES31.GL_SHADER_STORAGE_BUFFER, 0, 16, GLES31.GL_MAP_READ_BIT) as ByteBuffer?
        if (bb != null) {
            val ib = bb.order(ByteOrder.nativeOrder()).asIntBuffer()
            for (m in 1..3) {
                counts[m] -= ib.get(m)
                dead += ib.get(m)
            }
            GLES31.glUnmapBuffer(GLES31.GL_SHADER_STORAGE_BUFFER)
        }
    }

    private fun readParticles(): FloatArray {
        if (n == 0) return FloatArray(0)
        GLES31.glMemoryBarrier(GLES31.GL_BUFFER_UPDATE_BARRIER_BIT)
        GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufParts)
        val bb = GLES31.glMapBufferRange(GLES31.GL_SHADER_STORAGE_BUFFER, 0, n * 64, GLES31.GL_MAP_READ_BIT) as ByteBuffer?
            ?: return FloatArray(0)
        val fb = bb.order(ByteOrder.nativeOrder()).asFloatBuffer()
        val all = FloatArray(n * 16)
        fb.get(all)
        GLES31.glUnmapBuffer(GLES31.GL_SHADER_STORAGE_BUFFER)
        // Keep only live particles.
        var live = 0
        for (i in 0 until n) if (all[i * 16 + 13] > 0.5f) live++
        val out = FloatArray(live * 16)
        var o = 0
        for (i in 0 until n) if (all[i * 16 + 13] > 0.5f) {
            System.arraycopy(all, i * 16, out, o * 16, 16)
            o++
        }
        return out
    }

    /** Replace the GPU list with these particles (16 floats each). */
    private fun upload(data: FloatArray) {
        n = 0
        counts.fill(0)
        dead = 0
        val count = min(data.size / 16, MAXP)
        if (count == 0) return
        val fb = ByteBuffer.allocateDirect(count * 64).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(data, 0, count * 16)
        fb.flip()
        GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufParts)
        GLES31.glBufferSubData(GLES31.GL_SHADER_STORAGE_BUFFER, 0, count * 64, fb)
        for (i in 0 until count) {
            val m = data[i * 16 + 13].toInt()
            if (m in 1..3) counts[m]++
        }
        n = count
    }

    private fun compact() = upload(readParticles())

    /** A taller or shorter box than before: move everything to keep it on the floor. */
    private fun shiftY(data: FloatArray, count: Int, shift: Float) {
        val top = 2f * dx
        val bottom = hd - 2.5f * dx
        for (k in 0 until count) data[k * 16 + 1] = (data[k * 16 + 1] + shift).coerceIn(top, bottom)
    }

    // =======================================================================
    // Ink
    // =======================================================================

    private fun paintInk(x: Float, y: Float, r: Float, on: Boolean) {
        val s = INK_RES / dx
        val cx = x * s
        val cy = y * s
        val rr = r * s
        val x0 = max(0, (cx - rr).toInt()); val x1 = min(inkW - 1, (cx + rr).toInt())
        val y0 = max(0, (cy - rr).toInt()); val y1 = min(inkH - 1, (cy + rr).toInt())
        val v: Byte = if (on) -1 else 0
        for (yy in y0..y1) for (xx in x0..x1) {
            val ddx = xx + 0.5f - cx
            val ddy = yy + 0.5f - cy
            if (ddx * ddx + ddy * ddy <= rr * rr) inkMask[yy * inkW + xx] = v
        }
        inkDirty = true
    }

    private fun uploadInk() {
        inkDirty = false
        GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texInk)
        GLES31.glPixelStorei(GLES31.GL_UNPACK_ALIGNMENT, 1)
        GLES31.glTexSubImage2D(GLES31.GL_TEXTURE_2D, 0, 0, 0, inkW, inkH, GLES30.GL_RED, GLES31.GL_UNSIGNED_BYTE, ByteBuffer.wrap(inkMask))
        // A grid node is solid if ink covers the spot around it.
        for (j in 0 until gh) for (i in 0 until GW) {
            var any = 0
            val cx = i * INK_RES
            val cy = j * INK_RES
            loop@ for (yy in cy - 2..cy + 2) for (xx in cx - 2..cx + 2) {
                if (xx in 0 until inkW && yy in 0 until inkH && inkMask[yy * inkW + xx].toInt() != 0) { any = 1; break@loop }
            }
            solid[j * GW + i] = any
        }
        GLES31.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, bufSolid)
        GLES31.glBufferSubData(GLES31.GL_SHADER_STORAGE_BUFFER, 0, GW * gh * 4, IntBuffer.wrap(solid))
    }

    // =======================================================================
    // Scenes
    // =======================================================================

    /** Fill a region with particles about half a cell apart. */
    private inline fun fill(mat: Int, x0: Float, y0: Float, x1: Float, y1: Float, inside: (Float, Float) -> Boolean) {
        val sp = dx * 0.5f
        var y = max(y0, 2.2f * dx)
        val ymax = min(y1, hd - 2.2f * dx)
        val xmax = min(x1, 1f - 2.2f * dx)
        staging.clear()
        var added = 0
        while (y < ymax) {
            var x = max(x0, 2.2f * dx)
            while (x < xmax) {
                val px = x + (rf() - 0.5f) * sp * 0.5f
                val py = y + (rf() - 0.5f) * sp * 0.5f
                if (inside(px, py)) {
                    putParticle(px, py, 0f, 0f, mat)
                    added++
                    if (added == 4096) { flush(added); staging.clear(); added = 0 }
                }
                x += sp
            }
            y += sp
        }
        flush(added)
    }

    private fun seedScene() {
        fill(SAND, 0f, hd * 0.6f, 0.66f, hd) { x, y -> y > hd - (hd * 0.15f + hd * 0.08f * sin(x * PI.toFloat() * 1.2f)) }
        fill(WATER, 0.55f, hd * 0.82f, 1f, hd) { _, _ -> true }
        val mx = 0.32f
        val my = hd * 0.35f
        val mr = 0.08f
        fill(MERCURY, mx - mr, my - mr, mx + mr, my + mr) { x, y -> (x - mx) * (x - mx) + (y - my) * (y - my) < mr * mr }
    }

    fun clear() = queueEvent {
        n = 0
        dead = 0
        counts.fill(0)
        inkMask.fill(0)
        inkDirty = true
    }

    fun drop() {
        val m = if (material == INK) SAND else material
        queueEvent {
            fill(m, 0.3f, hd * 0.05f, 0.7f, hd * 0.05f + 0.2f) { _, _ -> true }
        }
    }

    // =======================================================================
    // Saving
    // =======================================================================

    /** Write the box to disk. Called from the UI thread; runs on the GL thread and waits. */
    fun saveNow() {
        val done = CountDownLatch(1)
        queueEvent {
            try {
                if (ready) save()
            } catch (e: Exception) {
                Log.w("mbSand", "save failed", e)
            }
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
    }

    private fun save() {
        val parts = readParticles()
        val tmp = File(file.parentFile, file.name + ".tmp")
        DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { o ->
            o.writeInt(2)
            o.writeInt(GW)
            o.writeInt(gh)
            o.writeInt(parts.size / 16)
            for (v in parts) o.writeFloat(v)
            o.writeInt(inkW)
            o.writeInt(inkH)
            o.write(inkMask)
        }
        tmp.renameTo(file)
    }

    private fun load(): Boolean = try {
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { i ->
            if (i.readInt() != 2) return false
            val ow = i.readInt()
            val ogh = i.readInt()
            val count = i.readInt()
            if (ow != GW || count < 0 || count > MAXP) return false
            val data = FloatArray(count * 16)
            for (k in data.indices) data[k] = i.readFloat()
            shiftY(data, count, (gh - ogh) * dx)
            upload(data)
            val iw = i.readInt()
            val ih = i.readInt()
            val mask = ByteArray(iw * ih)
            i.readFully(mask)
            if (iw == inkW) {
                val dy = inkH - ih
                for (y in 0 until ih) {
                    val ny = y + dy
                    if (ny in 0 until inkH) System.arraycopy(mask, y * iw, inkMask, ny * inkW, iw)
                }
                inkDirty = true
            }
            true
        }
    } catch (e: Exception) {
        false
    }

    // =======================================================================
    // Touch (UI thread)
    // =======================================================================

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        synchronized(lock) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val i = e.actionIndex
                    val id = e.getPointerId(i)
                    if (id < MAX_FINGERS) {
                        tDown[id] = true
                        tNew[id] = true
                        tX[id] = e.getX(i)
                        tY[id] = e.getY(i)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    for (i in 0 until e.pointerCount) {
                        val id = e.getPointerId(i)
                        if (id < MAX_FINGERS) {
                            tX[id] = e.getX(i)
                            tY[id] = e.getY(i)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    val id = e.getPointerId(e.actionIndex)
                    if (id < MAX_FINGERS) tDown[id] = false
                }
                MotionEvent.ACTION_CANCEL -> tDown.fill(false)
            }
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val h = bottom - top
        val band = (200 * resources.displayMetrics.density).toInt()
        systemGestureExclusionRects = listOf(Rect(0, max(0, h - band), right - left, h))
    }

    // =======================================================================
    // Shader plumbing
    // =======================================================================

    private fun shader(type: Int, src: String): Int {
        val s = GLES31.glCreateShader(type)
        GLES31.glShaderSource(s, src)
        GLES31.glCompileShader(s)
        val ok = IntArray(1)
        GLES31.glGetShaderiv(s, GLES31.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES31.glGetShaderInfoLog(s)
            Log.e("mbSand", "shader: $log")
            throw RuntimeException("shader compile failed: $log")
        }
        return s
    }

    private fun link(p: Int): Int {
        GLES31.glLinkProgram(p)
        val ok = IntArray(1)
        GLES31.glGetProgramiv(p, GLES31.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES31.glGetProgramInfoLog(p)
            Log.e("mbSand", "link: $log")
            throw RuntimeException("link failed: $log")
        }
        return p
    }

    private fun compute(src: String): Int {
        val p = GLES31.glCreateProgram()
        GLES31.glAttachShader(p, shader(GLES31.GL_COMPUTE_SHADER, src))
        return link(p)
    }

    private fun program(vs: String, fs: String): Int {
        val p = GLES31.glCreateProgram()
        GLES31.glAttachShader(p, shader(GLES31.GL_VERTEX_SHADER, vs))
        GLES31.glAttachShader(p, shader(GLES31.GL_FRAGMENT_SHADER, fs))
        return link(p)
    }
}
