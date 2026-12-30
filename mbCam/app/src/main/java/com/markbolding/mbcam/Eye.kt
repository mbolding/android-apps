package com.markbolding.mbcam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

const val TAG = "mbCam"

/** One of the back camera's lenses. [physicalId] is null on a phone (or emulator) with just one. */
data class Lens(val key: String, val label: String, val physicalId: String?, val zoom: Float)

enum class Kind { STILL, LAPSE }

/**
 * The camera, on plain Camera2. It opens only while something needs it: a live view ([live]), a still
 * or a time-lapse frame ([shoot]). It closes again [lingerMs] after the last need.
 *
 * Camera state belongs to the "camera" thread. Pictures arrive on the "frames" thread.
 */
class Eye(
    ctx: Context,
    private val onFrame: (jpeg: ByteArray) -> Unit,
    private val onChange: () -> Unit,
) {
    private val cm = ctx.getSystemService(CameraManager::class.java)
    private val camThread = HandlerThread("camera").apply { start() }
    private val frameThread = HandlerThread("frames").apply { start() }
    private val h = Handler(camThread.looper)
    private val fh = Handler(frameThread.looper)

    private val cameraId: String = cm.cameraIdList.let { ids ->
        ids.firstOrNull { cm.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK }
            ?: ids.firstOrNull() ?: error("This phone has no camera")
    }
    private val chars = cm.getCameraCharacteristics(cameraId)
    private val sensorTurn = chars[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90
    val lenses: List<Lens> = findLenses()

    @Volatile var lens: Lens = lenses.firstOrNull { it.key == "main" } ?: lenses.first()
        private set
    @Volatile var isOpen = false
        private set
    @Volatile var problem: String? = null
        private set
    @Volatile var lingerMs = 3_000L

    /** How the phone is held, clockwise from upright: 0, 90, 180 or 270. */
    @Volatile var held = 0
    val turn get() = (sensorTurn + held) % 360

    private class Shot(val kind: Kind, val done: (Image?, String?) -> Unit) {
        val finished = AtomicBoolean(false)
        fun finish(image: Image?, problem: String?) {
            if (finished.compareAndSet(false, true)) done(image, problem)
        }
    }

    @Volatile private var live = false
    private var released = false
    private var opening = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var sessionLens: Lens? = null
    private var configuring = false
    private var neededAt = 0L
    private var startedAt = 0L
    private val waiting = ArrayDeque<Shot>()
    @Volatile private var inFlight: Shot? = null
    private var streamReader: ImageReader? = null
    private var lapseReader: ImageReader? = null
    private var stillReader: ImageReader? = null
    private var template: CaptureRequest.Builder? = null
    private var byZoom = false

    // ---- What callers use ------------------------------------------------

    fun setLive(on: Boolean) { h.post { live = on; update() } }

    fun pick(l: Lens) { lens = l; h.post { update() } }

    /** Takes one picture. [done] runs once, on the frames thread, with the picture or what went wrong. */
    fun shoot(kind: Kind, done: (Image?, String?) -> Unit) {
        val s = Shot(kind, done)
        h.post {
            waiting.add(s)
            h.postDelayed({
                if (!s.finished.get()) {
                    waiting.remove(s)
                    if (inFlight === s) inFlight = null
                    fail(s, problem ?: "The camera didn't answer")
                    update()
                }
            }, 20_000)
            update()
        }
    }

    /** Runs [block] on the frames thread, after any picture already being handled. */
    fun onFrames(block: () -> Unit) { fh.post(block) }

    fun release() {
        h.post {
            released = true
            live = false
            shut()
            while (waiting.isNotEmpty()) fail(waiting.removeFirst(), "mbCam was stopped")
            fh.post { frameThread.quitSafely() }
            camThread.quitSafely()
        }
    }

    // ---- Opening and closing ---------------------------------------------

    private val recheck = Runnable { update() }

    private fun update() {
        if (released) return
        h.removeCallbacks(recheck)
        val now = SystemClock.elapsedRealtime()
        if (live || waiting.isNotEmpty() || inFlight != null) neededAt = now
        val left = neededAt + lingerMs - now
        when {
            neededAt == 0L || left <= 0 -> { shut(); problem = null; onChange() }
            device == null -> if (!opening) open()
            configuring -> {}
            sessionLens != lens && inFlight == null -> startSession()
            else -> pump()
        }
        if (device != null && !live && left > 0) h.postDelayed(recheck, left + 20)
    }

    @SuppressLint("MissingPermission") // the app asks before it starts the service
    private fun open() {
        opening = true
        try {
            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    opening = false
                    if (released) { d.close(); return }
                    device = d
                    isOpen = true
                    onChange()
                    update()
                }
                override fun onDisconnected(d: CameraDevice) = lost(d, "Another app took the camera")
                override fun onError(d: CameraDevice, error: Int) = lost(d, "The camera stopped (error $error)")
            }, h)
        } catch (e: Exception) {
            Log.w(TAG, "open failed", e)
            opening = false
            retry("The camera wouldn't open")
        }
    }

    private fun lost(d: CameraDevice, why: String) {
        Log.w(TAG, why)
        opening = false
        d.close()
        if (device === d || device == null) { shut(); retry(why) }
    }

    /** Say what's wrong and try again in a few seconds, if anyone still wants a picture. */
    private fun retry(why: String) {
        problem = why
        onChange()
        h.removeCallbacks(recheck)
        h.postDelayed(recheck, 4_000)
    }

    private fun shut() {
        inFlight?.let { fail(it, "The camera closed first") }
        inFlight = null
        closeSession()
        device?.close()
        device = null
        if (isOpen) { isOpen = false; onChange() }
    }

    private fun closeSession() {
        session?.close()
        session = null
        sessionLens = null
        configuring = false
        val old = listOfNotNull(streamReader, lapseReader, stillReader)
        streamReader = null; lapseReader = null; stillReader = null
        // On the frames thread, so a picture being read isn't pulled out from under it
        fh.post { old.forEach { it.close() } }
    }

    // ---- The session -----------------------------------------------------

    private fun startSession(zoomOnly: Boolean = false) {
        val d = device ?: return
        val want = lens
        closeSession()
        configuring = true
        sessionLens = want
        val physical = want.physicalId.takeUnless { zoomOnly }
        byZoom = physical == null
        try {
            val map = (physical?.let { cm.getCameraCharacteristics(it) } ?: chars)[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]!!
            fun yuv(w: Int, ht: Int): Size = map.getOutputSizes(ImageFormat.YUV_420_888)
                .minBy { abs(it.width * it.height - w * ht) + if (it.width * 9 == it.height * 16) 0 else 200_000 }
            val streamSize = yuv(1280, 720)
            val lapseSize = yuv(1920, 1080)
            val stillSize = map.getOutputSizes(ImageFormat.JPEG).maxBy { it.width.toLong() * it.height }
            Log.i(TAG, "lens ${want.key}: physical=$physical stream=$streamSize lapse=$lapseSize still=$stillSize")

            val stream = ImageReader.newInstance(streamSize.width, streamSize.height, ImageFormat.YUV_420_888, 3)
            val lapse = ImageReader.newInstance(lapseSize.width, lapseSize.height, ImageFormat.YUV_420_888, 2)
            val still = ImageReader.newInstance(stillSize.width, stillSize.height, ImageFormat.JPEG, 2)
            streamReader = stream; lapseReader = lapse; stillReader = still
            stream.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.use { streamed(it) } }, fh)
            lapse.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.use { arrived(Kind.LAPSE, it) } }, fh)
            still.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.use { arrived(Kind.STILL, it) } }, fh)

            val outputs = listOf(stream, lapse, still).map { r ->
                OutputConfiguration(r.surface).apply { if (physical != null) setPhysicalCameraId(physical) }
            }
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(stream.surface)
                common(this)
            }
            template = req
            val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, { h.post(it) },
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (streamReader !== stream || device !== d) { s.close(); return }
                        session = s
                        configuring = false
                        startedAt = SystemClock.elapsedRealtime()
                        aeState = null
                        try {
                            s.setRepeatingRequest(req.build(), watcher, h)
                            problem = null
                        } catch (e: Exception) {
                            Log.w(TAG, "repeating request failed", e)
                            shut(); retry("The camera wouldn't start"); return
                        }
                        onChange()
                        update()
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        if (streamReader !== stream) return
                        configureFailed(physical, null)
                    }
                })
            d.createCaptureSession(config)
        } catch (e: Exception) {
            configureFailed(physical, e)
        }
    }

    private fun configureFailed(physical: String?, e: Exception?) {
        Log.w(TAG, "session failed, physical=$physical", e)
        // Second best: ask the logical camera to zoom there, and let the phone choose the lens
        if (physical != null) startSession(zoomOnly = true)
        else { shut(); retry("The camera wouldn't start") }
    }

    private fun common(b: CaptureRequest.Builder) {
        b[CaptureRequest.CONTROL_AF_MODE] = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        b[CaptureRequest.CONTROL_AE_MODE] = CaptureRequest.CONTROL_AE_MODE_ON
        fpsRange()?.let { b[CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE] = it }
        val zooms = chars[CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE]
        if (zooms != null && byZoom) b[CaptureRequest.CONTROL_ZOOM_RATIO] = lens.zoom.coerceIn(zooms.lower, zooms.upper)
    }

    /** About 15 frames a second is plenty, and slower in the dark means a brighter picture. */
    private fun fpsRange(): Range<Int>? =
        chars[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]
            ?.filter { it.upper >= 15 }
            ?.minWithOrNull(compareBy({ it.upper }, { it.lower }))

    // ---- Taking pictures -------------------------------------------------

    private var aeState: Int? = null

    private val watcher = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            if (s !== session) return
            aeState = result[CaptureResult.CONTROL_AE_STATE]
            if (waiting.isNotEmpty()) pump()
        }
    }

    /** Fires the next waiting picture once the exposure has settled. */
    private fun pump() {
        val s = session ?: return
        val d = device ?: return
        if (inFlight != null || waiting.isEmpty() || sessionLens != lens) return
        val age = SystemClock.elapsedRealtime() - startedAt
        val settled = aeState == CaptureResult.CONTROL_AE_STATE_CONVERGED ||
            aeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED
        if (age < 1_000 || (!settled && age < 3_000)) return

        val shot = waiting.removeFirst()
        inFlight = shot
        try {
            val isStill = shot.kind == Kind.STILL
            val b = d.createCaptureRequest(if (isStill) CameraDevice.TEMPLATE_STILL_CAPTURE else CameraDevice.TEMPLATE_PREVIEW)
            common(b)
            b.addTarget((if (isStill) stillReader else lapseReader)!!.surface)
            if (isStill) {
                b[CaptureRequest.JPEG_ORIENTATION] = turn
                b[CaptureRequest.JPEG_QUALITY] = 93
            }
            s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) {
                    Log.w(TAG, "capture failed, reason ${f.reason}")
                    fail(shot, "The camera missed that one")
                    if (inFlight === shot) inFlight = null
                    update()
                }
            }, h)
        } catch (e: Exception) {
            Log.w(TAG, "capture failed", e)
            inFlight = null
            fail(shot, "The camera missed that one")
        }
    }

    private fun fail(s: Shot, why: String) { fh.post { s.finish(null, why) } }

    private fun arrived(kind: Kind, image: Image) {
        val shot = inFlight?.takeIf { it.kind == kind } ?: return
        try {
            shot.finish(image, null)
        } finally {
            h.post { if (inFlight === shot) inFlight = null; update() }
        }
    }

    // ---- The live view ---------------------------------------------------

    private var lastStream = 0L
    private val jpeg = ByteArrayOutputStream(256 * 1024)
    private val upright = Upright()

    private fun streamed(image: Image) {
        if (!live) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastStream < 60) return
        lastStream = now
        val yuv = upright.nv21(image, turn)
        jpeg.reset()
        YuvImage(yuv, ImageFormat.NV21, upright.width, upright.height, null)
            .compressToJpeg(Rect(0, 0, upright.width, upright.height), 75, jpeg)
        onFrame(jpeg.toByteArray())
    }

    // ---- Lenses ----------------------------------------------------------

    /**
     * The lenses behind the back camera, told apart by how much they magnify next to the main one.
     * Some phones also list crops of a lens as cameras (the Pixel 10 Pro has a 2× crop of each), with
     * the same focal length on a smaller sensor. Only the widest view of each lens is kept.
     */
    private fun findLenses(): List<Lens> {
        fun focal(c: CameraCharacteristics) = c[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull()
        fun reach(c: CameraCharacteristics): Float? {
            val f = focal(c) ?: return null
            val w = c[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE]?.width ?: return null
            return if (w > 0) f / w else null
        }
        val main = reach(chars)
        val found = if (main == null) emptyList() else chars.physicalCameraIds.mapNotNull { id ->
            val c = cm.getCameraCharacteristics(id)
            Triple(id, focal(c) ?: return@mapNotNull null, (reach(c) ?: return@mapNotNull null) / main)
        }.sortedBy { it.third }.distinctBy { it.second }.map { (id, _, x) ->
            when {
                x < 0.85f -> Lens("wide", "wide", id, x)
                x < 1.5f -> Lens("main", "main", id, 1f)
                else -> Lens("tele", "${x.roundToInt()}×", id, x)
            }
        }.distinctBy { it.key }
        Log.i(TAG, "lenses: ${found.joinToString { "${it.label}=${it.physicalId}" }}")
        return found.ifEmpty { listOf(Lens("main", "main", null, 1f)) }
    }
}

/** Copies a camera frame into NV21, turned upright. Keeps its buffers between frames. */
class Upright {
    var width = 0; private set
    var height = 0; private set
    private var out = ByteArray(0)
    private val planes = Array(3) { ByteArray(0) }

    fun nv21(image: Image, turn: Int): ByteArray {
        val w = image.width
        val h = image.height
        val swap = turn == 90 || turn == 270
        width = if (swap) h else w
        height = if (swap) w else h
        if (out.size != w * h * 3 / 2) out = ByteArray(w * h * 3 / 2)
        for (i in 0..2) {
            val b = image.planes[i].buffer
            if (planes[i].size < b.remaining()) planes[i] = ByteArray(b.remaining())
            b.get(planes[i], 0, b.remaining())
        }
        fun plane(i: Int, pw: Int, ph: Int, at: Int, step: Int) =
            turnPlane(planes[i], image.planes[i].rowStride, image.planes[i].pixelStride, pw, ph, turn, out, at, step)
        plane(0, w, h, 0, 1)
        plane(2, w / 2, h / 2, w * h, 2)      // NV21 is V first, then U
        plane(1, w / 2, h / 2, w * h + 1, 2)
        return out
    }
}

/** Writes one plane turned clockwise by [turn] into [out], from [at], one value every [step] bytes. */
fun turnPlane(src: ByteArray, row: Int, px: Int, w: Int, h: Int, turn: Int, out: ByteArray, at: Int, step: Int) {
    val start: Int; val right: Int; val down: Int
    when (turn) {
        90 -> { start = (h - 1) * row; right = -row; down = px }
        180 -> { start = (h - 1) * row + (w - 1) * px; right = -px; down = -row }
        270 -> { start = (w - 1) * px; right = row; down = -px }
        else -> { start = 0; right = px; down = row }
    }
    val swap = turn == 90 || turn == 270
    val outW = if (swap) h else w
    val outH = if (swap) w else h
    var o = at
    for (y in 0 until outH) {
        var s = start + y * down
        for (x in 0 until outW) {
            out[o] = src[s]
            o += step
            s += right
        }
    }
}
