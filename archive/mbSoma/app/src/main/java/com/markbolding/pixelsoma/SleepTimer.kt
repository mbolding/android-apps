package com.markbolding.pixelsoma

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue

/**
 * Stops the music after a while. It belongs to the playback service, not the screen, so swiping
 * the app away doesn't lose it. The screen reads [minutes] and [left], which are Compose state.
 * Main thread only.
 */
object SleepTimer {
    /** What it was set to, or 0 when it's off. */
    var minutes by mutableIntStateOf(0)
        private set

    /** Time left in ms, updated every 15 seconds or so. */
    var left by mutableLongStateOf(0L)
        private set

    /** Stops the player. Set by the playback service while it exists. */
    var stopPlaying: (() -> Unit)? = null

    private var end = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val tick = Runnable { check() }

    /** Start it over at [min] minutes, or turn it off with 0. */
    fun set(min: Int) {
        minutes = min
        end = SystemClock.elapsedRealtime() + min * 60_000L
        check()
    }

    private fun check() {
        handler.removeCallbacks(tick)
        if (minutes == 0) return
        left = end - SystemClock.elapsedRealtime()
        if (left <= 0L) {
            minutes = 0
            stopPlaying?.invoke()
        } else {
            handler.postDelayed(tick, minOf(left, 15_000L))
        }
    }
}
