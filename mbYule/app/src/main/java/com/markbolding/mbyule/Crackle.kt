package com.markbolding.mbyule

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

private const val RATE = 44100
private const val BLOCK = 1024            // frames made at a time
private const val VOICES = 40

/**
 * The sound of the fire, made up as it goes: a low roar that breathes, a stream of small
 * crackles that come in flurries, and pops that go with the sparks. No recordings, no loop.
 * It never asks for audio focus, so it plays under music from another app.
 */
class Crackle {
    @Volatile var fire = 0f               // 0 out to about 1 roaring
    @Volatile var on = true

    private class Event(val kind: Int, val power: Float, val x: Float)
    private val events = ConcurrentLinkedQueue<Event>()

    fun pop(power: Float, x: Float) { if (events.size < 20) events.add(Event(0, power, x)) }
    fun poke(power: Float) { if (events.size < 20) events.add(Event(1, power, 0f)) }

    @Volatile private var alive = false
    private var worker: Thread? = null

    fun start() {
        if (alive) return
        alive = true
        worker = thread(name = "crackle", priority = Thread.MAX_PRIORITY) { play() }
    }

    fun stop() {
        alive = false
        worker?.join(500)
        worker = null
    }

    private fun play() {
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val size = max(
            AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT),
            BLOCK * 2 * 4 * 3
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            .setAudioFormat(fmt).setBufferSizeInBytes(size).build()
        val buf = FloatArray(BLOCK * 2)
        var playing = false
        try {
            while (alive) {
                // Muted and faded out: let the speaker sleep.
                if (!on && gain < 0.001f) {
                    if (playing) { track.pause(); track.flush(); playing = false }
                    events.clear()
                    Thread.sleep(50)
                    continue
                }
                if (!playing) { track.play(); playing = true }
                fill(buf)
                if (track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING) < 0) break
            }
        } finally {
            track.release()
        }
    }

    // =======================================================================
    // The sound itself
    // =======================================================================
    private val rnd = Random(System.nanoTime())
    private var gain = 0f
    private var level = 0f
    private val brown = FloatArray(2)
    private val low = FloatArray(2)
    private val hissA = FloatArray(2)
    private val hissB = FloatArray(2)
    private var breath = 0.5f
    private var breathTo = 0.5f
    private var flurry = 1f
    private var wait = 0f

    // Each voice is a burst of noise through a ringing filter.
    private val amp = FloatArray(VOICES)
    private val decay = FloatArray(VOICES)
    private val c1 = FloatArray(VOICES)
    private val c2 = FloatArray(VOICES)
    private val y1 = FloatArray(VOICES)
    private val y2 = FloatArray(VOICES)
    private val inG = FloatArray(VOICES)
    private val panL = FloatArray(VOICES)
    private val panR = FloatArray(VOICES)
    private val delay = IntArray(VOICES)
    private var next = 0
    private val live = IntArray(VOICES)   // the voices still sounding
    private var nLive = 0
    private var noise = 1 + Random.nextInt(1_000_000)

    // A quick xorshift: this runs a couple of hundred thousand times a second.
    private fun white(): Float {
        noise = noise xor (noise shl 13)
        noise = noise xor (noise ushr 17)
        noise = noise xor (noise shl 5)
        return noise * 4.656613e-10f
    }
    private fun chance() = white() * 0.5f + 0.5f

    private fun burst(a: Float, ms: Float, hz: Float, ring: Float, x: Float, later: Int = 0) {
        val v = next
        next = (next + 1) % VOICES
        var known = false
        for (k in 0 until nLive) if (live[k] == v) known = true
        if (!known) live[nLive++] = v
        amp[v] = a
        decay[v] = exp(-1f / (RATE * ms / 1000f))
        val w = 2f * PI.toFloat() * hz / RATE
        c1[v] = 2f * ring * cos(w)
        c2[v] = -ring * ring
        inG[v] = (1f - ring) * 2.2f
        y1[v] = 0f; y2[v] = 0f
        val p = (x + 0.5f).coerceIn(0.1f, 0.9f) * PI.toFloat() / 2f
        panL[v] = cos(p); panR[v] = sin(p)
        delay[v] = later
    }

    private fun fill(out: FloatArray) {
        while (true) {
            val e = events.poll() ?: break
            if (e.kind == 0) {
                burst(1.5f * e.power, 3f + 5f * e.power, 700f + 1500f * rnd.nextFloat(), 0.93f, e.x)
                burst(1.0f * e.power, 1.0f, 3500f + 2500f * rnd.nextFloat(), 0.80f, e.x)
                repeat((e.power * 7).toInt()) { trail(e.power * 0.5f, e.x, 0.30f) }
            } else {
                // A log shifts: a dull knock, then a shower of crackle.
                burst(3.2f * e.power, 38f, 95f + 30f * rnd.nextFloat(), 0.990f, 0f)
                burst(1.3f * e.power, 14f, 330f + 120f * rnd.nextFloat(), 0.975f, 0f)
                repeat((6 + e.power * 14).toInt()) { trail(e.power * 0.6f, (rnd.nextFloat() - 0.5f) * 0.6f, 0.7f) }
            }
        }
        val n = out.size / 2
        val to = if (on) 1f else 0f
        for (i in 0 until n) {
            gain += (to - gain) * 0.00012f
            if (to == 0f && gain < 0.002f) gain = 0f
            level += (fire - level) * 0.00004f
            // The roar breathes over a second or so.
            if (chance() < 3f / RATE) breathTo = 0.35f + 0.65f * rnd.nextFloat()
            breath += (breathTo - breath) * 0.00006f
            // Crackles come in flurries.
            if (chance() < 0.8f / RATE) flurry = if (rnd.nextFloat() < 0.3f) 3.2f else 0.35f + rnd.nextFloat()
            wait -= 1f / RATE
            if (wait <= 0f) {
                val perSec = (1.2f + 9f * level) * flurry
                wait = -ln(max(1e-4f, rnd.nextFloat())) / perSec
                val r = rnd.nextFloat()
                burst(0.10f + 0.75f * r * r * r * r, 0.5f + 2.5f * rnd.nextFloat(), 1300f + 4800f * rnd.nextFloat(),
                    0.72f + 0.2f * rnd.nextFloat(), (rnd.nextFloat() - 0.5f) * 0.8f)
            }
            var l = 0f
            var r = 0f
            var k = 0
            while (k < nLive) {
                val v = live[k]
                if (amp[v] < 1e-4f && y1[v] * y1[v] < 1e-9f) { live[k] = live[--nLive]; continue }
                k++
                if (delay[v] > 0) { delay[v]--; continue }
                val y = c1[v] * y1[v] + c2[v] * y2[v] + inG[v] * amp[v] * white()
                y2[v] = y1[v]; y1[v] = y
                amp[v] *= decay[v]
                l += y * panL[v]
                r += y * panR[v]
            }
            for (c in 0..1) {
                val w = white()
                brown[c] = brown[c] * 0.996f + w * 0.055f
                low[c] += (brown[c] - low[c]) * 0.045f
                hissA[c] += (w - hissA[c]) * 0.16f
                hissB[c] += (hissA[c] - hissB[c]) * 0.05f
                val bed = low[c] * 0.34f * breath + (hissA[c] - hissB[c]) * 0.030f * (0.4f + breath)
                val s = bed * level + (if (c == 0) l else r) * 0.62f
                out[2 * i + c] = tanh(s) * gain * 0.9f
            }
        }
    }

    private fun trail(power: Float, x: Float, spread: Float) {
        val r = rnd.nextFloat()
        burst(power * (0.15f + 0.7f * r * r), 0.6f + 2f * rnd.nextFloat(), 1600f + 4200f * rnd.nextFloat(), 0.82f,
            x + (rnd.nextFloat() - 0.5f) * 0.2f, (rnd.nextFloat() * spread * RATE).toInt())
    }
}
