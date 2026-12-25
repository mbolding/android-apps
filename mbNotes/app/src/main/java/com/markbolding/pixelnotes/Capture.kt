package com.markbolding.pixelnotes

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/** An app with its own send button. */
enum class Target(val label: String, val pkg: String) {
    Claude("Claude", "com.anthropic.claude"),
    Craft("Craft", "com.craft.docs"),
}

/**
 * The one thought being captured: some text and any pictures. It's saved on every change and stays
 * until it's cleared, so a cancelled share, a phone call or a restart loses nothing.
 */
object Capture {
    var text by mutableStateOf("")
        private set
    val pics = mutableStateListOf<File>()

    /** What "undo" brings back after a clear. */
    var cleared by mutableStateOf<Pair<String, List<File>>?>(null)
        private set

    private var loaded = false

    val isEmpty get() = text.isBlank() && pics.isEmpty()

    private fun dir(ctx: Context) = File(ctx.filesDir, "capture").apply { mkdirs() }

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        text = p.getString("text", "").orEmpty()
        val d = dir(ctx)
        pics.addAll(p.getString("pics", "").orEmpty().lines().filter { it.isNotBlank() }.map { File(d, it) }.filter { it.exists() })
        // Pictures from cleared captures go after a day, not at once: the app they were sent to
        // may still be reading them.
        val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        val waiting = p.getString("camera", null)
        d.listFiles()?.forEach { if (it !in pics && it.name != waiting && it.lastModified() < dayAgo) it.delete() }
    }

    private fun save(ctx: Context) {
        prefs(ctx).edit().putString("text", text).putString("pics", pics.joinToString("\n") { it.name }).apply()
    }

    fun type(ctx: Context, t: String) {
        text = t
        if (t.isNotEmpty()) cleared = null
        save(ctx)
    }

    private fun add(ctx: Context, f: File) {
        pics.add(f)
        cleared = null
        save(ctx)
    }

    fun remove(ctx: Context, f: File) {
        pics.remove(f)
        save(ctx)
    }

    fun clear(ctx: Context) {
        if (isEmpty) return
        cleared = text to pics.toList()
        text = ""
        pics.clear()
        save(ctx)
    }

    fun undoClear(ctx: Context) {
        val c = cleared ?: return
        text = c.first
        pics.addAll(0, c.second)
        cleared = null
        save(ctx)
    }

    private fun uriOf(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

    /** A new file for the camera app to fill. Its name is saved, in case Android closes mbNotes meanwhile. */
    fun cameraFile(ctx: Context): Uri {
        val f = File(dir(ctx), UUID.randomUUID().toString() + ".jpg")
        prefs(ctx).edit().putString("camera", f.name).commit()
        return uriOf(ctx, f)
    }

    fun cameraDone(ctx: Context, ok: Boolean) {
        val name = prefs(ctx).getString("camera", null) ?: return
        prefs(ctx).edit().remove("camera").apply()
        val f = File(dir(ctx), name)
        if (ok && f.length() > 0) add(ctx, f) else f.delete()
    }

    /**
     * Copy a chosen picture in, off the main thread. JPEG, PNG, GIF and WebP stay as they are;
     * anything else (HEIC, say) becomes a JPEG, which every app can read. Null if it can't be read.
     */
    fun copyIn(ctx: Context, uri: Uri): File? {
        val ext = when (ctx.contentResolver.getType(uri)) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            else -> null
        }
        val f = File(dir(ctx), UUID.randomUUID().toString() + "." + (ext ?: "jpg"))
        return try {
            if (ext != null) {
                ctx.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
            } else {
                val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, _, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }
            f
        } catch (e: Exception) {
            f.delete()
            null
        }
    }

    fun addCopied(ctx: Context, f: File) = add(ctx, f)

    private fun sendIntent(ctx: Context): Intent {
        val t = text.trim()
        val uris = ArrayList(pics.map { uriOf(ctx, it) })
        val i = Intent(if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND)
        if (t.isNotEmpty()) i.putExtra(Intent.EXTRA_TEXT, t)
        if (uris.isEmpty()) return i.setType("text/plain")
        i.type = if (uris.size == 1) ctx.contentResolver.getType(uris[0]) ?: "image/*" else "image/*"
        if (uris.size == 1) i.putExtra(Intent.EXTRA_STREAM, uris[0]) else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        return i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun installed(ctx: Context, t: Target) = ctx.packageManager.getLaunchIntentForPackage(t.pkg) != null

    /** Send to [target], or open the Share sheet if it's null. Returns what went wrong, or null. */
    fun send(ctx: Context, target: Target?): String? {
        val both = text.isNotBlank() && pics.isNotEmpty()
        val i = sendIntent(ctx)
        try {
            ctx.startActivity(if (target == null) Intent.createChooser(i, null) else i.setPackage(target.pkg))
        } catch (e: ActivityNotFoundException) {
            val what = if (pics.isEmpty()) "text" else if (pics.size == 1) "a picture" else "several pictures at once"
            return "${target?.label ?: "No app here"} doesn't take $what from other apps."
        }
        // Some apps keep the pictures and drop the words, so leave the words ready to paste.
        // A toast shows over the app that just
        // opened (but would cover the Share sheet, where Android's own copy bubble has to do).
        if (both) {
            copy(ctx)
            if (target != null) Toast.makeText(ctx, "Words copied too. Paste them if only the picture arrives.", Toast.LENGTH_LONG).show()
        }
        return null
    }

    fun copy(ctx: Context) {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mbNotes", text.trim()))
    }
}
