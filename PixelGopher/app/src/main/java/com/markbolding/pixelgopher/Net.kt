package com.markbolding.pixelgopher

// Net: the one kind of request gopher, Gemini, Spartan and finger all make: connect, send a
// line, read until the server closes. Gemini wraps the socket in TLS; the rest is the same.
// FTP uses the same sockets for its two connections.

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.coroutines.cancellation.CancellationException

/** A failure with a message written for the person reading it. */
class NetFailure(message: String) : Exception(message)

/** The sockets one request opens, all closed at once when the request is stopped. */
class Sockets {
    private val all = mutableListOf<Socket>()
    private var closed = false

    @Synchronized
    fun add(socket: Socket): Socket {
        if (closed) {
            runCatching { socket.close() }
            throw CancellationException()
        }
        all += socket
        return socket
    }

    @Synchronized
    fun closeAll() {
        closed = true
        all.forEach { runCatching { it.close() } }
    }
}

object Net {
    /** Pages bigger than this are stopped rather than shown. */
    const val LIMIT = 64 shl 20

    /**
     * Runs blocking network work on the IO threads. Stopping the coroutine closes every socket
     * the work opened, which is what wakes a blocked read.
     */
    suspend fun <T> withSockets(block: (Sockets) -> T): T = coroutineScope {
        val sockets = Sockets()
        val watcher = launch {
            try {
                awaitCancellation()
            } finally {
                sockets.closeAll()
            }
        }
        try {
            runInterruptible(Dispatchers.IO) { block(sockets) }
        } finally {
            watcher.cancel()
        }
    }

    fun connect(sockets: Sockets, host: String, port: Int): Socket {
        if (port !in 1..65535) throw NetFailure("$port isn't a port number.")
        val socket = sockets.add(Socket())
        socket.connect(InetSocketAddress(host, port), 15_000)
        socket.soTimeout = 30_000
        return socket
    }

    /** Wraps a connected socket in TLS, naming the server so shared hosts send the right certificate. */
    fun secure(sockets: Sockets, plain: Socket, host: String, port: Int, factory: SSLSocketFactory): SSLSocket {
        val ssl = factory.createSocket(plain, host, port, true) as SSLSocket
        sockets.add(ssl)
        try {
            val params = ssl.sslParameters
            params.serverNames = listOf(SNIHostName(host))
            ssl.sslParameters = params
        } catch (e: IllegalArgumentException) {
            // An IP address has no name to send.
        }
        ssl.soTimeout = 30_000
        ssl.startHandshake()
        return ssl
    }

    /** Sends `request` and returns everything the server sends back before it closes. */
    fun request(
        sockets: Sockets, host: String, port: Int, request: ByteArray,
        tls: SSLSocketFactory? = null, progress: (Int) -> Unit = {},
    ): ByteArray {
        var socket = connect(sockets, host, port)
        if (tls != null) socket = secure(sockets, socket, host, port, tls)
        socket.getOutputStream().apply {
            write(request)
            flush()
        }
        return readAll(socket, LIMIT, progress)
    }

    fun readAll(socket: Socket, limit: Int, progress: (Int) -> Unit): ByteArray {
        val input = socket.getInputStream()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = try {
                input.read(buf)
            } catch (e: SocketTimeoutException) {
                throw NetFailure("The server stopped answering.")
            } catch (e: IOException) {
                // A server that resets instead of closing (or, over TLS, closes without saying
                // so) has usually sent it all.
                if (out.size() > 0) break else throw e
            }
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > limit) throw NetFailure("It's larger than ${limit shr 20} MB, so it was stopped.")
            progress(out.size())
        }
        return out.toByteArray()
    }

    /** What went wrong, in words. */
    fun describe(e: Throwable): String = when (e) {
        is NetFailure -> e.message ?: "Something went wrong."
        is UnknownHostException -> "There's no server by that name, or the phone is offline."
        is ConnectException -> "The server refused the connection."
        is SocketTimeoutException -> "The server didn't answer."
        is NoRouteToHostException -> "There's no way through to that server."
        is SSLException -> "The secure connection to the server failed."
        else -> e.message ?: e.javaClass.simpleName
    }

    /** Text as servers send it: UTF-8 these days, Latin-1 on older servers. */
    fun text(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        String(bytes, Charsets.ISO_8859_1)
    }

    fun size(bytes: Long): String = when {
        bytes < 1000 -> "$bytes bytes"
        bytes < 1_000_000 -> "%.0f KB".format(bytes / 1000.0)
        bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1e6)
        else -> "%.2f GB".format(bytes / 1e9)
    }
}

/** Percent-escaping, done by hand so a + stays a + and nothing else is guessed at. */
object Url {
    private const val HEX = "0123456789ABCDEF"
    const val PATH = "!$&'()*+,;=:@/"
    const val QUERY = "!$'()*,;:@/"
    /** Everything printable that java.net.URI takes as it is. */
    private const val LOOSE = "!#$%&'()*+,-./:;=?@_~"

    fun escape(s: String, keep: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            val ch = c.toChar()
            if (c < 128 && (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "-._~" || ch in keep)) {
                sb.append(ch)
            } else {
                sb.append('%').append(HEX[c shr 4]).append(HEX[c and 15])
            }
        }
        return sb.toString()
    }

    /** Escapes only what java.net.URI refuses: spaces, non-ASCII and a few marks. */
    fun loose(s: String): String = escape(s, LOOSE)

    /** Undoes %XX escapes, leaving any that aren't escapes alone. */
    fun unescape(s: String): String {
        if ('%' !in s) return s
        val out = ByteArrayOutputStream()
        var i = 0
        val bytes = s.toByteArray(Charsets.UTF_8)
        while (i < bytes.size) {
            val b = bytes[i]
            if (b == '%'.code.toByte() && i + 2 < bytes.size) {
                val h = Character.digit(bytes[i + 1].toInt(), 16)
                val l = Character.digit(bytes[i + 2].toInt(), 16)
                if (h >= 0 && l >= 0) {
                    out.write(h * 16 + l)
                    i += 3
                    continue
                }
            }
            out.write(b.toInt())
            i++
        }
        return Net.text(out.toByteArray())
    }
}
