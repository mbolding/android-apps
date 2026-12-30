package com.markbolding.mbcam

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.nio.ByteBuffer

const val LAPSE_FPS = 30

/**
 * A time-lapse being made. Each frame goes straight into an H.264 encoder and what comes out is
 * appended to a plain file, so a long one stays small and a crash or flat battery loses almost nothing.
 * [writeMp4] turns that file into a video. Use from one thread.
 */
class Lapse(private val raw: File, private val turn: Int) {
    var frames = 0; private set
    private var out: DataOutputStream? = null
    private var codec: MediaCodec? = null
    private var wroteFormat = false

    fun add(image: Image) {
        try {
            feed(image)
        } catch (e: IllegalStateException) {
            // Android can take the encoder back from an app in the background. A new one carries on.
            Log.w(TAG, "encoder lost, starting another", e)
            dropCodec()
            feed(image)
        }
    }

    private fun feed(image: Image) {
        if (out == null) {
            out = DataOutputStream(FileOutputStream(raw)).apply {
                writeInt(MAGIC); writeInt(image.width); writeInt(image.height); writeInt(turn)
            }
        }
        val c = codec ?: start(image.width, image.height).also { codec = it }
        drain(c, false)
        val i = c.dequeueInputBuffer(2_000_000)
        check(i >= 0) { "encoder is stuck" }
        copy(image, c.getInputImage(i)!!)
        c.queueInputBuffer(i, 0, image.width * image.height * 3 / 2, frames * 1_000_000L / LAPSE_FPS, 0)
        frames++
        drain(c, false)
    }

    private fun start(w: Int, h: Int): MediaCodec {
        val f = videoFormat(w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 14_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, LAPSE_FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
    }

    private fun drain(c: MediaCodec, toEnd: Boolean) {
        val o = out ?: return
        val info = MediaCodec.BufferInfo()
        var idle = 0
        while (true) {
            val i = c.dequeueOutputBuffer(info, if (toEnd) 100_000 else 0)
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!toEnd || ++idle > 30) return
            } else if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!wroteFormat) {
                    c.outputFormat.getByteBuffer("csd-0")?.let { record(o, CSD0, 0, it) }
                    c.outputFormat.getByteBuffer("csd-1")?.let { record(o, CSD1, 0, it) }
                    wroteFormat = true
                }
            } else if (i >= 0) {
                val b = c.getOutputBuffer(i)!!
                b.position(info.offset).limit(info.offset + info.size)
                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (info.size > 0 && !config) {
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    record(o, if (key) KEY else FRAME, info.presentationTimeUs, b)
                }
                c.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
    }

    private fun record(o: DataOutputStream, type: Int, pts: Long, b: ByteBuffer) {
        val bytes = ByteArray(b.remaining()).also { b.get(it) }
        o.writeInt(type); o.writeLong(pts); o.writeInt(bytes.size); o.write(bytes)
        o.flush()
    }

    /** Gets the last frames out of the encoder and closes the file. */
    fun finish() {
        val c = codec
        if (c != null) try {
            val i = c.dequeueInputBuffer(2_000_000)
            if (i >= 0) {
                c.queueInputBuffer(i, 0, 0, frames * 1_000_000L / LAPSE_FPS, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(c, true)
            }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "encoder lost at the end", e)
        }
        dropCodec()
        runCatching { out?.close() }
        out = null
    }

    private fun dropCodec() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
    }

    companion object {
        private const val MAGIC = 0x6D624331 // "mbC1"
        private const val CSD0 = 1
        private const val CSD1 = 2
        private const val KEY = 3
        private const val FRAME = 4

        /** Camera frames are full range BT.601. Saying so keeps the blacks and whites right. */
        private fun videoFormat(w: Int, h: Int) =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_FULL)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_PAL)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }

        /** Makes the MP4. Returns how many frames went in; 0 means there was nothing to save. */
        fun writeMp4(raw: File, to: FileDescriptor): Int {
            DataInputStream(raw.inputStream().buffered()).use { d ->
                var muxer: MediaMuxer? = null
                var n = 0
                try {
                    if (d.readInt() != MAGIC) return 0
                    val format = videoFormat(d.readInt(), d.readInt())
                    val turn = d.readInt()
                    var track = 0
                    val info = MediaCodec.BufferInfo()
                    while (true) {
                        val type = d.readInt()
                        val pts = d.readLong()
                        val bytes = ByteArray(d.readInt()).also { d.readFully(it) }
                        when (type) {
                            CSD0 -> format.setByteBuffer("csd-0", ByteBuffer.wrap(bytes))
                            CSD1 -> format.setByteBuffer("csd-1", ByteBuffer.wrap(bytes))
                            else -> {
                                val m = muxer ?: MediaMuxer(to, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also {
                                    it.setOrientationHint(turn)
                                    track = it.addTrack(format)
                                    it.start()
                                    muxer = it
                                }
                                info.set(0, bytes.size, pts, if (type == KEY) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                                m.writeSampleData(track, ByteBuffer.wrap(bytes), info)
                                n++
                            }
                        }
                    }
                } catch (_: EOFException) {
                    // The end, or a last frame cut short by a crash
                }
                muxer?.stop()
                muxer?.release()
                return n
            }
        }

        private fun copy(from: Image, to: Image) {
            for (p in 0..2) {
                val s = from.planes[p]
                val t = to.planes[p]
                val w = if (p == 0) from.width else from.width / 2
                val h = if (p == 0) from.height else from.height / 2
                val sb = s.buffer
                val tb = t.buffer
                val line = ByteArray((w - 1) * s.pixelStride + 1)
                for (y in 0 until h) {
                    sb.position(y * s.rowStride)
                    sb.get(line)
                    var o = y * t.rowStride
                    if (s.pixelStride == 1 && t.pixelStride == 1) {
                        tb.position(o); tb.put(line)
                    } else {
                        var i = 0
                        repeat(w) { tb.put(o, line[i]); i += s.pixelStride; o += t.pixelStride }
                    }
                }
            }
        }
    }
}
