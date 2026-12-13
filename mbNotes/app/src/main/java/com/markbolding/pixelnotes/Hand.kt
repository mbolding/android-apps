package com.markbolding.pixelnotes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink

/**
 * Handwriting recognition with ML Kit, fully on the phone. The English model (about 20 MB) is
 * downloaded once; after that recognition works offline.
 */
object Hand {
    /** "checking", "missing", "downloading", "ready", or an error message. */
    var status by mutableStateOf("checking")
        private set

    val ready get() = status == "ready"

    private var model: DigitalInkRecognitionModel? = null
    private var recognizer: DigitalInkRecognizer? = null

    fun init() {
        if (model != null) return
        val id = try {
            DigitalInkRecognitionModelIdentifier.fromLanguageTag("en-US")
        } catch (e: MlKitException) {
            null
        }
        if (id == null) {
            status = "no English handwriting model"
            return
        }
        val m = DigitalInkRecognitionModel.builder(id).build()
        model = m
        RemoteModelManager.getInstance().isModelDownloaded(m)
            .addOnSuccessListener { ok ->
                if (ok == true) {
                    makeRecognizer()
                } else {
                    status = "missing"
                }
            }
            .addOnFailureListener { status = "missing" }
    }

    fun download() {
        val m = model ?: return
        if (status == "downloading" || ready) return
        status = "downloading"
        RemoteModelManager.getInstance().download(m, DownloadConditions.Builder().build())
            .addOnSuccessListener { makeRecognizer() }
            .addOnFailureListener { e -> status = "download failed: ${e.message ?: "no connection?"}" }
    }

    private fun makeRecognizer() {
        val m = model ?: return
        recognizer = DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(m).build())
        status = "ready"
    }

    /** Recognize some strokes as one line of text. [done] gets the best guess, or null. */
    fun recognize(strokes: List<Scribble>, done: (String?) -> Unit) {
        val r = recognizer
        if (r == null || strokes.isEmpty()) {
            done(null)
            return
        }
        val ink = Ink.builder()
        strokes.sortedBy { it.pts.first().t }.forEach { s ->
            val sb = Ink.Stroke.builder()
            s.pts.forEach { p -> sb.addPoint(Ink.Point.create(p.x, p.y, p.t)) }
            ink.addStroke(sb.build())
        }
        r.recognize(ink.build())
            .addOnSuccessListener { result -> done(result.candidates.firstOrNull()?.text) }
            .addOnFailureListener { done(null) }
    }
}
