package com.markbolding.mbpulp

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Books on their way from Project Gutenberg. The only thing in the app that uses the network, and only after a tap. */
object Downloads {
    sealed class State {
        /** [percent] is null until the size is known. */
        class Going(val percent: Int?) : State()
        class Failed(val why: String) : State()
    }

    /** By Gutenberg number. Changed only on the main thread. */
    val states = mutableStateMapOf<Int, State>()

    // Not tied to a screen, so a download carries on while you read something else.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs = HashMap<Int, Job>()

    fun start(context: Context, pick: Pick) {
        val ctx = context.applicationContext
        val n = pick.gutenberg
        if (states[n] is State.Going) return
        states[n] = State.Going(null)
        jobs[n] = scope.launch {
            val tmp = File.createTempFile("download", ".epub", ctx.cacheDir)
            try {
                val book = withContext(Dispatchers.IO) {
                    fetch(pick.epub, tmp) { p -> scope.launch { if (states[n] is State.Going) states[n] = State.Going(p) } }
                    Library.keep(ctx, tmp)
                }
                Library.add(ctx, book)
                states.remove(n)
            } catch (e: CancellationException) {
                throw e
            } catch (e: EpubException) {
                states[n] = State.Failed(e.message ?: "That download didn't work.")
            } catch (e: IOException) {
                states[n] = State.Failed("Couldn't download it. Check the connection and try again.")
            } finally {
                tmp.delete()
            }
        }
    }

    fun cancel(pick: Pick) {
        jobs.remove(pick.gutenberg)?.cancel()
        states.remove(pick.gutenberg)
    }

    private suspend fun fetch(url: String, to: File, progress: (Int) -> Unit) {
        val job = kotlinx.coroutines.currentCoroutineContext()
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            // The usual one names the phone's model and Android version.
            c.setRequestProperty("User-Agent", "mbPulp")
            if (c.responseCode != 200) throw EpubException("Project Gutenberg didn't send the book (${c.responseCode}). Try again later.")
            val size = c.contentLengthLong
            var last = -1
            c.inputStream.use { s ->
                to.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        job.ensureActive()
                        val k = s.read(buf)
                        if (k < 0) break
                        o.write(buf, 0, k)
                        total += k
                        if (total > Library.MAX_BOOK) throw EpubException("That file is too big to be a book.")
                        val p = if (size > 0) (100 * total / size).toInt().coerceAtMost(100) else -1
                        if (p != last) progress(p)
                        last = p
                    }
                    if (size > 0 && total < size) throw IOException("cut short")
                }
            }
        } finally {
            c.disconnect()
        }
    }
}
