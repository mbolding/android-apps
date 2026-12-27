package com.markbolding.mbpulp

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** A book kept in the app, and where you are in it: a section, a block in it, and pixels into that block. */
data class Book(
    val id: String, val title: String, val author: String, val added: Long,
    val section: Int = 0, val block: Int = 0, val offset: Int = 0,
    /** The chapter's name and how far through the book, for the shelf. */
    val chapter: String = "", val percent: Int = 0,
)

/** The books, as files in filesDir/books with a list in filesDir/books.json. */
object Library {
    const val MAX_BOOK = 300L * 1024 * 1024

    /** Most recently added first. */
    val books = mutableStateOf<List<Book>>(emptyList())

    private fun dir(ctx: Context) = File(ctx.filesDir, "books").apply { mkdirs() }
    private fun list(ctx: Context) = File(ctx.filesDir, "books.json")
    fun file(ctx: Context, id: String) = File(dir(ctx), "$id.epub")

    fun load(ctx: Context) {
        val a = try {
            JSONArray(list(ctx).readText())
        } catch (e: Exception) {
            return
        }
        books.value = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Book(
                o.optString("id"), o.optString("title"), o.optString("author"), o.optLong("added"),
                o.optInt("section"), o.optInt("block"), o.optInt("offset"), o.optString("chapter"), o.optInt("percent"),
            ).takeIf { it.id.isNotEmpty() && file(ctx, it.id).exists() }
        }
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        for (b in books.value) a.put(
            JSONObject().put("id", b.id).put("title", b.title).put("author", b.author).put("added", b.added)
                .put("section", b.section).put("block", b.block).put("offset", b.offset)
                .put("chapter", b.chapter).put("percent", b.percent)
        )
        // Write beside it and swap, so a crash can't leave half a list.
        val tmp = File(ctx.filesDir, "books.json.tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(list(ctx))
    }

    /**
     * Copy a book in and check that it opens. The slow part, so call it off the main thread, then hand
     * the result to [add]. The same file again gives the same id.
     */
    fun copyIn(ctx: Context, uri: Uri): Book {
        val tmp = File.createTempFile("incoming", ".epub", ctx.cacheDir)
        try {
            val input = try {
                ctx.contentResolver.openInputStream(uri)
            } catch (e: Exception) {
                null
            } ?: throw EpubException("That file couldn't be read.")
            input.use { s ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = s.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BOOK) throw EpubException("That file is too big to be a book.")
                        o.write(buf, 0, n)
                    }
                }
            }
            return keep(ctx, tmp)
        } finally {
            tmp.delete()
        }
    }

    /** Check that a file opens as a book and copy it into the shelf's folder. Also off the main thread. */
    fun keep(ctx: Context, from: File): Book {
        val sha = MessageDigest.getInstance("SHA-256")
        from.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                sha.update(buf, 0, n)
            }
        }
        val id = sha.digest().take(12).joinToString("") { "%02x".format(it) }
        val book = Epub(from).use { Book(id, it.title, it.author, System.currentTimeMillis()) }
        from.copyTo(file(ctx, id), overwrite = true)
        return book
    }

    fun add(ctx: Context, book: Book) {
        if (books.value.any { it.id == book.id }) return
        books.value = listOf(book) + books.value
        save(ctx)
    }

    fun keepPlace(ctx: Context, id: String, section: Int, block: Int, offset: Int, chapter: String, percent: Int) {
        val old = books.value.firstOrNull { it.id == id } ?: return
        val new = old.copy(section = section, block = block, offset = offset, chapter = chapter, percent = percent)
        if (new == old) return
        books.value = books.value.map { if (it.id == id) new else it }
        save(ctx)
    }

    fun remove(ctx: Context, id: String) {
        books.value = books.value.filter { it.id != id }
        save(ctx)
        file(ctx, id).delete()
    }
}
