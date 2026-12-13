package com.markbolding.mbsand

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.PerformanceHintManager
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

const val PUSH = 0
const val POUR = 1
const val ERASE = 2

private const val GRID_W = 240           // cells across; each is about 6 px on the Pixel 6 Pro
private const val STEPS_PER_SEC = 480f   // grid steps a second, 4 a frame at 120 Hz
private const val STEP_BUDGET_NS = 9_000_000L
private const val PUSH_R = 13f           // finger radius in cells, about 5 mm
private const val POUR_R = 6f
private const val INK_R = 2.6f
private const val ERASE_R = 10f
private const val MAX_FINGERS = 10

/**
 * The sand box: a SurfaceView with its own thread. The thread runs the simulation and draws it
 * once per display frame (Choreographer on that thread), so the UI thread only collects touches.
 */
class SandView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Choreographer.FrameCallback {
    @Volatile var material = SAND
    @Volatile var tool = PUSH
    @Volatile var tilt = true
    @Volatile var gravX = 0f      // from the accelerometer, in g, screen axes
    @Volatile var gravY = 1f
    @Volatile var paper = 0xFFFFFFF8.toInt()
    @Volatile var ink = 0xFF111111.toInt()

    private val file = File(context.filesDir, "sand.bin")
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var choreo: Choreographer? = null
    private var hint: PerformanceHintManager.Session? = null

    // Render-thread state.
    private var sim: Sim? = null
    private var bmp: Bitmap? = null
    private var pixels = IntArray(0)
    private var running = false
    private var lastNs = 0L
    private var stepAcc = 0f
    private var surfW = 1
    private var surfH = 1
    private val dst = RectF()
    private val paint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    private val prevX = FloatArray(MAX_FINGERS)
    private val prevY = FloatArray(MAX_FINGERS)
    private val hadPrev = BooleanArray(MAX_FINGERS)
    private var statFrames = 0
    private var statNs = 0L
    private var statT = 0L
    private var statSim = 0L
    private var statRender = 0L

    // Touches, written on the UI thread.
    private val lock = Any()
    private val tDown = BooleanArray(MAX_FINGERS)
    private val tNew = BooleanArray(MAX_FINGERS)
    private val tX = FloatArray(MAX_FINGERS)
    private val tY = FloatArray(MAX_FINGERS)
    private val sDown = BooleanArray(MAX_FINGERS)
    private val sX = FloatArray(MAX_FINGERS)
    private val sY = FloatArray(MAX_FINGERS)

    init {
        holder.addCallback(this)
    }

    private fun ensureThread(): Handler {
        handler?.let { return it }
        val t = HandlerThread("sand", android.os.Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
        thread = t
        return Handler(t.looper).also { h ->
            handler = h
            h.post {
                choreo = Choreographer.getInstance()
                // Tell the CPU governor how long a frame's work takes, so it gives this thread a
                // fast enough core instead of leaving it on a slow one (Android's performance hints).
                hint = try {
                    context.getSystemService(PerformanceHintManager::class.java)
                        ?.createHintSession(intArrayOf(android.os.Process.myTid()), 6_000_000L)
                } catch (e: Exception) {
                    null
                }
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        ensureThread()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        holder.surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
        ensureThread().post {
            setup(width, height)
            if (!running) {
                running = true
                lastNs = 0L
                choreo?.postFrameCallback(this)
            }
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val h = handler ?: return
        val done = CountDownLatch(1)
        h.post {
            running = false
            choreo?.removeFrameCallback(this)
            sim?.let {
                it.settle()
                try { it.save(file) } catch (e: Exception) { Log.w("mbSand", "save failed", e) }
            }
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler?.post { hint?.close(); hint = null }
        thread?.quitSafely()
        thread = null
        handler = null
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // Keep the lower part of the box free of the back gesture, where the sand usually is.
        val h = bottom - top
        val band = (200 * resources.displayMetrics.density).toInt()
        systemGestureExclusionRects = listOf(Rect(0, max(0, h - band), right - left, h))
    }

    /** Make (or resize) the grid for a surface of this size. Render thread. */
    private fun setup(width: Int, height: Int) {
        surfW = width
        surfH = height
        val cellPx = width.toFloat() / GRID_W
        val gh = max(1, (height / cellPx).roundToInt())
        val old = sim
        if (old == null || old.w != GRID_W || old.h != gh) {
            sim = when {
                old != null -> Sim(GRID_W, gh).also { it.copyFrom(old) }
                else -> Sim.load(file, GRID_W, gh) ?: Sim(GRID_W, gh).also { it.seedScene() }
            }
            bmp = Bitmap.createBitmap(GRID_W, gh, Bitmap.Config.ARGB_8888)
            pixels = IntArray(GRID_W * gh)
        }
        dst.set(0f, 0f, width.toFloat(), height.toFloat())
    }

    fun clear() {
        handler?.post { sim?.clear() }
    }

    fun drop() {
        val m = if (material == INK) SAND else material
        handler?.post { sim?.drop(m) }
    }

    // -----------------------------------------------------------------------
    // Touch (UI thread)
    // -----------------------------------------------------------------------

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

    // -----------------------------------------------------------------------
    // Frames (render thread)
    // -----------------------------------------------------------------------

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        choreo?.postFrameCallback(this)
        val s = sim ?: return
        val t0 = SystemClock.elapsedRealtimeNanos()
        val dt = if (lastNs == 0L) 1f / 120f else ((frameTimeNanos - lastNs) / 1e9f).coerceIn(0f, 0.05f)
        lastNs = frameTimeNanos
        stepAcc += dt * STEPS_PER_SEC
        var n = stepAcc.toInt()
        stepAcc -= n
        if (n > 8) {
            n = 8
            stepAcc = 0f
        }
        if (tilt) s.setGravity(gravX, gravY) else s.setGravity(0f, 1f)
        fingers(s, max(n, 1))
        // If the steps run long (everything sliding at once), skip the rest: a moment of slow
        // motion looks better than a dropped frame.
        for (k in 0 until n) {
            s.step()
            s.stepParticles()
            if (SystemClock.elapsedRealtimeNanos() - t0 > STEP_BUDGET_NS) {
                stepAcc = 0f
                break
            }
        }
        val t1 = SystemClock.elapsedRealtimeNanos()
        draw(s)
        statSim += t1 - t0
        hint?.reportActualWorkDuration(max(1L, SystemClock.elapsedRealtimeNanos() - t0))
        stats(t0)
    }

    private fun fingers(s: Sim, n: Int) {
        synchronized(lock) {
            for (id in 0 until MAX_FINGERS) {
                sDown[id] = tDown[id] || tNew[id]
                sX[id] = tX[id]
                sY[id] = tY[id]
                tNew[id] = false
            }
        }
        s.clearBlocked()
        val kx = s.w / surfW.toFloat()
        val ky = s.h / surfH.toFloat()
        val tool = tool
        val mat = material
        for (id in 0 until MAX_FINGERS) {
            if (!sDown[id]) {
                hadPrev[id] = false
                continue
            }
            val x1 = sX[id] * kx
            val y1 = sY[id] * ky
            val x0 = if (hadPrev[id]) prevX[id] else x1
            val y0 = if (hadPrev[id]) prevY[id] else y1
            val fvx = (x1 - x0) / n
            val fvy = (y1 - y0) / n
            when {
                tool == PUSH -> along(x0, y0, x1, y1, PUSH_R * 0.5f) { x, y -> s.push(x, y, PUSH_R, fvx, fvy) }
                tool == ERASE -> along(x0, y0, x1, y1, ERASE_R * 0.5f) { x, y -> s.paint(x, y, ERASE_R, EMPTY) }
                mat == INK -> along(x0, y0, x1, y1, INK_R * 0.5f) { x, y -> s.paint(x, y, INK_R, INK) }
                else -> s.pour(x1, y1, POUR_R, mat, fvx, fvy, 10 * n)
            }
            prevX[id] = x1
            prevY[id] = y1
            hadPrev[id] = true
        }
        if (tool == PUSH) {
            for (id in 0 until MAX_FINGERS) if (sDown[id]) s.block(prevX[id], prevY[id], PUSH_R)
        }
    }

    /** Call f at points along a segment no further apart than gap, ending at (x1, y1). */
    private inline fun along(x0: Float, y0: Float, x1: Float, y1: Float, gap: Float, f: (Float, Float) -> Unit) {
        val steps = max(1, ceil(hypot(x1 - x0, y1 - y0) / gap).toInt())
        for (k in 1..steps) {
            val t = k.toFloat() / steps
            f(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t)
        }
    }

    private var drawnPaper = 0
    private var drawnInk = 0
    private var drawnSim: Sim? = null

    private fun draw(s: Sim) {
        val b = bmp ?: return
        // When nothing has moved, keep showing the last frame.
        val paper = paper
        val ink = ink
        if (!s.dirty && paper == drawnPaper && ink == drawnInk && s === drawnSim) return
        drawnPaper = paper
        drawnInk = ink
        drawnSim = s
        val r0 = SystemClock.elapsedRealtimeNanos()
        s.render(pixels, paper, ink)
        statRender += SystemClock.elapsedRealtimeNanos() - r0
        b.setPixels(pixels, 0, s.w, 0, 0, s.w, s.h)
        val c = try { holder.lockHardwareCanvas() } catch (e: Exception) { null } ?: return
        try {
            c.drawBitmap(b, null, dst, paint)
        } finally {
            holder.unlockCanvasAndPost(c)
        }
    }

    private fun stats(t0: Long) {
        val now = SystemClock.elapsedRealtimeNanos()
        statFrames++
        statNs += now - t0
        if (statT == 0L) statT = now
        if (now - statT > 3_000_000_000L) {
            val fps = statFrames * 1e9 / (now - statT)
            val t = sim?.totals() ?: IntArray(5)
            Log.d("mbSand", "%.0f fps, %.2f ms a frame (%.2f simulating, %.2f drawing pixels), %d in flight, %d chunks awake, sand %d water %d mercury %d".format(
                fps, statNs / 1e6 / statFrames, statSim / 1e6 / statFrames, statRender / 1e6 / statFrames, sim?.np ?: 0, sim?.activeChunks ?: 0, t[SAND], t[WATER], t[MERCURY]))
            statSim = 0L
            statRender = 0L
            statFrames = 0
            statNs = 0L
            statT = now
        }
    }
}
