package com.markbolding.mbrace

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

private const val RATE = 44100
private const val BLOCK = 512

/**
 * The sound, made up as it goes: a nib scratching across paper, faster and higher with speed, over
 * a small purring engine. Skids squeak, rough ground rumbles. No recordings.
 * Like mbYule it doesn't ask for audio focus, so your own music keeps playing.
 */
class Scratch {
    @Volatile var on = true
    @Volatile var speed = 0f          // m/s
    @Volatile var gas = 0f
    @Volatile var slip = 0f
    @Volatile var rough = 0f
    @Volatile var near = 0f           // 0 up above the page, 1 on the road
    @Volatile private var beepHz = 0f
    @Volatile private var beepNew = false

    fun beep(high: Boolean) { beepHz = if (high) 1046f else 523f; beepNew = true }

    @Volatile private var knockHard = 0f
    fun knock(hard: Float) { knockHard = hard }

    @Volatile private var alive = false
    private var worker: Thread? = null

    fun start() {
        if (alive) return
        alive = true
        worker = thread(name = "scratch", priority = Thread.MAX_PRIORITY) { play() }
    }

    fun stop() {
        alive = false
        worker?.join(500)
        worker = null
    }

    private fun play() {
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val size = max(
            AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT), BLOCK * 4 * 3
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            .setAudioFormat(fmt).setBufferSizeInBytes(size)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build()
        val buf = FloatArray(BLOCK)
        try {
            track.play()
            while (alive) {
                fill(buf)
                if (track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING) < 0) break
            }
        } finally {
            track.release()
        }
    }

    private var gain = 0f; private var v = 0f; private var g = 0f; private var s = 0f; private var r = 0f; private var n = 0f
    private var phase = 0f; private var beepPhase = 0f; private var beepLoud = 0f
    private var lowA = 0f; private var bandA = 0f; private var lowB = 0f; private var bandB = 0f
    private var engineLow = 0f; private var rumble = 0f; private var grain = 0.5f; private var grainTo = 0.5f
    private var thump = 0f; private var thumpAge = 0f
    private var noise = 1234567

    private fun white(): Float {
        noise = noise xor (noise shl 13)
        noise = noise xor (noise ushr 17)
        noise = noise xor (noise shl 5)
        return noise * 4.656613e-10f
    }

    private fun fill(out: FloatArray) {
        val to = if (on) 1f else 0f
        if (beepNew) { beepNew = false; beepLoud = 0.35f; beepPhase = 0f }
        if (knockHard > 0f) { thump = knockHard; knockHard = 0f; thumpAge = 0f }
        for (i in out.indices) {
            gain += (to - gain) * 0.0008f
            v += (speed - v) * 0.0006f; g += (gas - g) * 0.0009f
            s += (slip - s) * 0.002f; r += (rough - r) * 0.001f; n += (near - n) * 0.0004f
            val fast = min(1f, v / TOP)
            val w = white()

            // The nib: hiss through a filter that climbs with speed, catching on the grain of the paper
            if (white() * 0.5f + 0.5f < (12f + 260f * fast) / RATE) grainTo = 0.25f + 0.75f * (white() * 0.5f + 0.5f)
            grain += (grainTo - grain) * 0.02f
            val f = 2f * sin(PI.toFloat() * (1100f + 3000f * fast) / RATE)
            lowA += f * bandA
            bandA += f * (w - lowA - 0.55f * bandA)
            val scratch = bandA * grain * min(1f, v / 6f) * (0.05f + 0.07f * fast)

            // The engine: two slightly rough cylinders' worth of buzz, softened
            val hz = 38f + gear(v) * 78f + 6f * g
            phase += hz / RATE
            if (phase >= 1f) phase -= 1f
            val buzz = (2 * phase - 1) * 0.6f + (if (phase * 2 % 1f < 0.35f) 0.5f else -0.27f)
            engineLow += (buzz - engineLow) * (0.02f + 0.05f * g)
            val engine = engineLow * (0.10f + 0.10f * g)

            // Tyres letting go
            val q = 2f * sin(PI.toFloat() * (820f + 260f * s) / RATE)
            lowB += q * bandB
            bandB += q * (w - lowB - 0.07f * bandB)
            val squeal = bandB * s * s * 0.045f

            rumble += (w - rumble) * 0.012f
            val rough = rumble * r * min(1f, v / 8f) * 2.2f

            beepPhase += beepHz / RATE
            if (beepPhase >= 1f) beepPhase -= 1f
            beepLoud *= 0.99985f
            val beep = sin(2 * PI.toFloat() * beepPhase) * beepLoud

            // A knock: a dull thump that drops in pitch, with a crack of noise on the front
            thump *= 0.9997f; thumpAge += 1f / RATE
            val knock = thump * (sin(2 * PI.toFloat() * (70f * thumpAge + 3f * min(1f, thumpAge * 30f))) * 0.6f +
                (if (thumpAge < 0.012f) w * 0.4f else 0f))
            out[i] = tanh((scratch + engine + squeal + rough) * n * 1.6f + beep + knock) * gain * 0.8f
        }
    }

    /** Where the engine is in its range: it climbs, drops, and climbs again through four gears. */
    private fun gear(v: Float): Float {
        val top = gears
        var from = 0f
        for (i in top.indices) {
            if (v < top[i] || i == top.size - 1) {
                val low = if (i == 0) 0f else 0.45f
                return low + (1f - low) * ((v - from) / (top[i] - from)).coerceIn(0f, 1.1f)
            }
            from = top[i]
        }
        return 1f
    }
    private val gears = floatArrayOf(13f, 26f, 42f, 62f)
}
