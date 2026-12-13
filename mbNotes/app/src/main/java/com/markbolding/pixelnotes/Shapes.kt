package com.markbolding.pixelnotes

import kotlin.math.abs
import kotlin.math.hypot

fun pathLength(pts: List<Pt>): Float {
    var s = 0f
    for (i in 1 until pts.size) s += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
    return s
}

/**
 * The Newton's scrub: a quick zigzag back and forth over something erases it. Counted as at least
 * four reversals of horizontal direction (ignoring jitter under 6 dp), in a mark that's wider
 * than it is tall and much longer than it is wide. Handwriting mostly moves one way across, so
 * it rarely looks like this.
 */
fun isScrub(pts: List<Pt>): Boolean {
    if (pts.size < 8) return false
    val b = boxOf(pts)
    var reversals = 0
    var dir = 0
    var acc = 0f
    for (i in 1 until pts.size) {
        acc += pts[i].x - pts[i - 1].x
        if (abs(acc) >= 6f) {
            val d = if (acc > 0) 1 else -1
            if (dir != 0 && d != dir) reversals++
            dir = d
            acc = 0f
        }
    }
    return reversals >= 4 && b.w > 24f && b.h < b.w * 0.9f && pathLength(pts) > 2.5f * b.w
}
