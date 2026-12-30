package com.markbolding.mbcam

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A still or time-lapse mbCam saved to the phone's photos. */
data class Saved(val id: Long, val name: String, val video: Boolean, val addedAt: Long) {
    val uri: Uri get() = ContentUris.withAppendedId(home(video), id)
}

private fun home(video: Boolean): Uri =
    if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI

private fun folder(video: Boolean) =
    (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/mbCam"

private fun stamp() = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())

/** Saves through Android's media store, which needs no storage permission. */
private fun save(ctx: Context, video: Boolean, write: (Uri) -> Boolean): String? {
    val cr = ctx.contentResolver
    val name = "mbCam_${stamp()}" + if (video) ".mp4" else ".jpg"
    val uri = cr.insert(home(video), ContentValues().apply {
        put(MediaColumns.DISPLAY_NAME, name)
        put(MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/jpeg")
        put(MediaColumns.RELATIVE_PATH, folder(video))
        put(MediaColumns.IS_PENDING, 1)
    }) ?: throw IOException("the media store wouldn't make a file")
    var ok = false
    try {
        ok = write(uri)
        if (ok) cr.update(uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null)
    } finally {
        if (!ok) cr.delete(uri, null, null)
    }
    return name.takeIf { ok }
}

fun saveStill(ctx: Context, jpeg: ByteArray): String? = save(ctx, false) { uri ->
    ctx.contentResolver.openOutputStream(uri)?.use { it.write(jpeg); true } ?: false
}

/** Null when the file held no frames. */
fun saveLapse(ctx: Context, raw: File): String? = save(ctx, true) { uri ->
    ctx.contentResolver.openFileDescriptor(uri, "rw")?.use { Lapse.writeMp4(raw, it.fileDescriptor) > 0 } ?: false
}

/** The newest stills and time-lapses, newest first. Android only shows an app its own files here. */
fun recentShots(ctx: Context, limit: Int): List<Saved> =
    listOf(false, true).flatMap { video ->
        val out = mutableListOf<Saved>()
        ctx.contentResolver.query(
            home(video),
            arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.DATE_ADDED),
            "${MediaColumns.RELATIVE_PATH} = ? AND ${MediaColumns.IS_PENDING} = 0", arrayOf(folder(video) + "/"),
            "${MediaColumns.DATE_ADDED} DESC, ${MediaColumns._ID} DESC",
        )?.use { c ->
            while (c.moveToNext() && out.size < limit) out += Saved(c.getLong(0), c.getString(1), video, c.getLong(2))
        }
        out
    }.sortedByDescending { it.addedAt }.take(limit)

/** One of mbCam's own saved files, or null for anything else. */
fun findShot(ctx: Context, video: Boolean, id: Long): Saved? =
    ctx.contentResolver.query(
        home(video), arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.DATE_ADDED),
        "${MediaColumns._ID} = ? AND ${MediaColumns.RELATIVE_PATH} = ?", arrayOf("$id", folder(video) + "/"), null,
    )?.use { if (it.moveToFirst()) Saved(it.getLong(0), it.getString(1), video, it.getLong(2)) else null }
