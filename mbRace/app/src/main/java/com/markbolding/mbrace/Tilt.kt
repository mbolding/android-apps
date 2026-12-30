package com.markbolding.mbrace

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * The phone as a steering wheel. It measures how far the screen's right-hand edge has dipped below
 * its left, as an angle. Held upright that's the turn of the wheel, held flat like a tray it's the
 * lean, and everything between works the same, so it doesn't matter how you sit.
 */
class Tilt(private val sensors: SensorManager, private val out: (steer: Float, roll: Float) -> Unit) : SensorEventListener {
    @Volatile var rotation = Surface.ROTATION_90
    @Volatile var quick = 1           // gentle, normal, quick
    @Volatile var settling = false    // while true, however you hold it becomes straight ahead
        set(v) { if (v && !field) fresh = true; field = v }

    private var fresh = true
    private var angle = 0f            // radians, right side down is positive
    private var straight = 0f
    private var last = 0L

    fun start() {
        val s = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        s?.let { sensors.registerListener(this, it, 8_000) }
        last = 0L
    }
    fun stop() = sensors.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        val x = e.values[0]; val y = e.values[1]; val z = e.values[2]
        val g = sqrt(x * x + y * y + z * z)
        if (g < 1f) return
        // How far the screen's right edge points down
        val dip = (if (rotation == Surface.ROTATION_270) -y else y) / g
        val now = asin(dip.coerceIn(-1f, 1f))
        val dt = if (last == 0L) 1f else min(1f, (e.timestamp - last) / 1e9f)
        last = e.timestamp
        // Take out the shake of a hand but not much more: 25 thousandths of a second behind
        angle += (now - angle) * (1 - exp(-dt / 0.025f))
        if (settling) {
            val want = angle.coerceIn(-MOST, MOST)
            straight += (want - straight) * (if (fresh) 1f else 1 - exp(-dt / 0.25f))
            fresh = false
        }
        val d = angle - straight
        val degrees = d * 180f / PI.toFloat()
        val full = FULL[quick]
        val push = ((abs(degrees) - DEAD) / (full - DEAD)).coerceIn(0f, 1f)
        val upright = ((hypot(x, y) / g - 0.25f) / 0.4f).coerceIn(0f, 1f)
        out(push.pow(1.2f) * sign(d), max(-1.2f, min(1.2f, d)) * upright)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        private const val DEAD = 1f                          // degrees
        private val FULL = floatArrayOf(40f, 28f, 19f)       // degrees for full lock
        private const val MOST = 0.35f                       // straight ahead is never more than 20° off level
    }
}
