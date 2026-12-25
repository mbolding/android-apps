package com.markbolding.pixeldrawer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.max

/**
 * The pictures on cards: files in filesDir/pictures, each named after its contents, so the same
 * picture sent again is the same card. Beside each is a small ".thumb" for the list and the widget.
 */
object Pictures {
    private const val THUMB = 480

    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "pictures").apply { mkdirs() }

    fun file(ctx: Context, name: String) = File(dir(ctx), name)

    fun uri(ctx: Context, name: String): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file(ctx, name))

    /** Only content links that say they're pictures, never file paths. */
    fun isPicture(ctx: Context, uri: Uri): Boolean = uri.scheme == "content" && try {
        ctx.contentResolver.getType(uri)?.startsWith("image/") == true
    } catch (e: Exception) {
        false
    }

    /** The pictures in a clip: copied, or dropped. */
    fun inClip(ctx: Context, clip: ClipData?): List<Uri> =
        (0 until (clip?.itemCount ?: 0)).mapNotNull { clip?.getItemAt(it)?.uri }.filter { isPicture(ctx, it) }

    /** The copied pictures. Only works while one of our windows has focus. */
    fun onClipboard(ctx: Context): List<Uri> = inClip(ctx, ctx.getSystemService(ClipboardManager::class.java).primaryClip)

    /**
     * Copy a picture in and return its name, or null if it can't be read. Slow: call it off the
     * main thread. JPEG, PNG, GIF and WebP stay as they are; anything else becomes a JPEG.
     */
    fun keep(ctx: Context, uri: Uri): String? {
        if (!isPicture(ctx, uri)) return null
        val ext = when (ctx.contentResolver.getType(uri)) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            else -> null
        }
        val tmp = File(dir(ctx), UUID.randomUUID().toString() + ".tmp")
        return try {
            if (ext != null) {
                ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            } else {
                val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, _, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                tmp.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }
            // Making the thumb also proves it really is a picture.
            val small = ImageDecoder.decodeBitmap(ImageDecoder.createSource(tmp)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val s = THUMB.toFloat() / max(info.size.width, info.size.height)
                if (s < 1f) d.setTargetSize(max(1, (info.size.width * s).toInt()), max(1, (info.size.height * s).toInt()))
            }
            val name = hash(tmp) + "." + (ext ?: "jpg")
            thumbFile(ctx, name).outputStream().use { small.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, it) }
            if (tmp.renameTo(file(ctx, name))) name else null
        } catch (e: Exception) {
            null
        } finally {
            tmp.delete()
        }
    }

    private fun hash(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun thumbFile(ctx: Context, name: String) = File(dir(ctx), "$name.thumb")

    /** The small version, at most [size] pixels or so on its long side. */
    fun thumb(ctx: Context, name: String, size: Int = THUMB): Bitmap? {
        val o = BitmapFactory.Options().apply { inSampleSize = max(1, THUMB / size) }
        return BitmapFactory.decodeFile(thumbFile(ctx, name).path, o)
    }

    /**
     * A card with this picture went. Its file stays another day, because it may just have been
     * copied or shared, and the other app reads it from here.
     */
    fun letGo(ctx: Context, name: String) {
        file(ctx, name).setLastModified(System.currentTimeMillis())
        thumbFile(ctx, name).setLastModified(System.currentTimeMillis())
    }

    /** Delete files no card has used for a day. */
    fun tidy(ctx: Context, used: Set<String>) {
        val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir(ctx).listFiles()?.forEach { if (it.name.removeSuffix(".thumb") !in used && it.lastModified() < dayAgo) it.delete() }
    }
}
