package com.markbolding.mbcat

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One thing the model found, in the pixels of the upright frame. */
data class Det(val label: String, val score: Float, val box: RectF)

/** The result for one camera frame: its upright size, what was found, and how long the model took. */
data class Frame(val w: Int, val h: Int, val dets: List<Det>, val ms: Long)

const val MODEL = "efficientdet_lite0.tflite"

/**
 * Runs EfficientDet-Lite0 (COCO, 80 labels, one of them "cat") on each frame CameraX hands over.
 * Frames come one at a time on the analysis thread; CameraX drops the ones that arrive while busy.
 */
class CatDetector(ctx: Context) : ImageAnalysis.Analyzer {
    private val detector: ObjectDetector = ObjectDetector.createFromOptions(
        ctx,
        ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
            .setRunningMode(RunningMode.IMAGE)
            .setMaxResults(8)
            .setScoreThreshold(0.25f)
            .build()
    )

    /** Mirror frames from the front camera so boxes line up with the mirrored preview. */
    @Volatile var front = false

    /** The last upright frame and what was in it, for a snapshot. */
    @Volatile var last: Pair<Bitmap, List<Det>>? = null

    @Volatile var onFrame: ((Frame) -> Unit)? = null

    @Volatile private var closed = false

    override fun analyze(image: ImageProxy) {
        try {
            if (closed) return
            val raw = image.toBitmap()
            val m = Matrix()
            m.postRotate(image.imageInfo.rotationDegrees.toFloat())
            if (front) m.postScale(-1f, 1f)
            val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
            val t0 = SystemClock.uptimeMillis()
            val result = detector.detect(BitmapImageBuilder(bmp).build())
            val ms = SystemClock.uptimeMillis() - t0
            val dets = result.detections().mapNotNull { d ->
                val c = d.categories().maxByOrNull { it.score() } ?: return@mapNotNull null
                Det(c.categoryName() ?: "?", c.score(), RectF(d.boundingBox()))
            }
            last = bmp to dets
            onFrame?.invoke(Frame(bmp.width, bmp.height, dets, ms))
        } catch (e: Exception) {
            // A bad frame is skipped; the next one comes along in a few milliseconds.
        } finally {
            image.close()
        }
    }

    /** Call on the analysis thread, after the camera is unbound, so no frame is mid-detection. */
    fun close() {
        closed = true
        detector.close()
    }
}

/**
 * Draw the boxes onto a copy of the frame and save it to Pictures/mbCat.
 * Returns the file name, or null if it couldn't be saved.
 */
fun saveSnapshot(ctx: Context, frame: Bitmap, dets: List<Det>, sure: Float, showAll: Boolean, dark: Boolean): String? {
    val bmp = frame.copy(Bitmap.Config.ARGB_8888, true)
    val c = Canvas(bmp)
    val unit = bmp.width / 360f
    val red = if (dark) 0xFFFF6B5E.toInt() else 0xFFC21F1F.toInt()
    val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.SERIF
        textSize = 13f * unit
    }
    val tag = Paint().apply { color = 0xFFFFFFF8.toInt() }
    for (d in dets) {
        val isCat = d.label == "cat" && d.score >= sure
        if (!isCat && !(showAll && d.score >= sure)) continue
        box.color = if (isCat) red else 0xFF77756C.toInt()
        box.strokeWidth = (if (isCat) 2.5f else 1.2f) * unit
        c.drawRect(d.box, box)
        val label = "${d.label} ${(d.score * 100).toInt()}%"
        text.color = if (isCat) red else 0xFF111111.toInt()
        val w = text.measureText(label)
        val y = (d.box.top - 4 * unit).coerceAtLeast(text.textSize + 2 * unit)
        c.drawRect(d.box.left, y - text.textSize, d.box.left + w + 6 * unit, y + 4 * unit, tag)
        c.drawText(label, d.box.left + 3 * unit, y, text)
    }
    val name = "mbCat_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/mbCat")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = ctx.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    return try {
        resolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        name
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        null
    }
}
