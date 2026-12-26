package com.markbolding.mbforecast

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

// Small ink-line weather icons, drawn on a 24 x 24 grid.

enum class Icon(val says: String) {
    CLEAR("clear"), PARTLY("partly cloudy"), CLOUDY("cloudy"),
    RAIN("rain"), STORM("thunderstorms"), SNOW("snow"), MIX("ice or a wintry mix"),
}

/** A forecast shows rain, storms or snow only from this chance up. Below it, just the sky. */
const val WET_FROM = 30

fun forecastIcon(sky: Sky?, chance: Int?) = icon(sky, (chance ?: 0) >= WET_FROM)

/** What the airport had: wet only if it measured something, so the icon and "dry" never disagree. */
fun actualIcon(sky: Sky?, fell: Int?) = icon(sky, (fell ?: 0) > 0)

private fun icon(sky: Sky?, wet: Boolean): Icon? = when {
    wet -> when (sky?.falls) {
        't' -> Icon.STORM
        's' -> Icon.SNOW
        'i' -> Icon.MIX
        else -> Icon.RAIN
    }
    sky?.cover == null -> null
    // The Weather Service's own words: mostly clear to 25%, partly or mostly cloudy to 69%.
    sky.cover <= 25 -> Icon.CLEAR
    sky.cover <= 69 -> Icon.PARTLY
    else -> Icon.CLOUDY
}

private const val CLOUD = "M7,19 A4.2,4.2 0 0 1 7,10.6 A5.6,5.6 0 0 1 17.6,9.8 A4.65,4.65 0 0 1 17.4,19 Z"
private const val MOON = "M14.5,4.5 A8,8 0 1 0 20,15 A6.6,6.6 0 0 1 14.5,4.5 Z"
private const val BOLT = "M13,15.2 L10,19.2 H13.6 L11,23"

/** Leaves an empty space of the same size when there's nothing to show, so columns stay lined up. */
@Composable
fun WeatherIcon(icon: Icon?, night: Boolean, size: Dp = 22.dp) {
    val pal = LocalPal.current
    val cloud = remember { PathParser().parsePathString(CLOUD).toPath() }
    val moon = remember { PathParser().parsePathString(MOON).toPath() }
    val bolt = remember { PathParser().parsePathString(BOLT).toPath() }
    val says = icon?.says ?: ""
    Canvas(Modifier.size(size).semantics { if (says.isNotEmpty()) contentDescription = says }) {
        if (icon == null) return@Canvas
        val ink = Stroke(1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        fun DrawScope.sun(c: Offset, r: Float, ray: Float) {
            drawCircle(pal.ink, r, c, style = ink)
            for (i in 0 until 8) {
                val a = Math.PI * i / 4
                val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
                drawLine(pal.ink, c + dir * (r + 2f), c + dir * (r + 2f + ray), 1.5f, StrokeCap.Round)
            }
        }

        fun DrawScope.drawCloud(up: Float) = translate(0f, up) {
            drawPath(cloud, pal.paper)          // hides the sun or moon behind it
            drawPath(cloud, pal.ink, style = ink)
        }

        scale(this.size.width / 24f, Offset.Zero) {
            when (icon) {
                Icon.CLEAR -> if (night) drawPath(moon, pal.ink, style = ink) else sun(Offset(12f, 12f), 4.4f, 2.6f)
                Icon.PARTLY -> {
                    if (night) translate(7.5f, -0.5f) { scale(0.68f, Offset.Zero) { drawPath(moon, pal.ink, style = Stroke(2.2f, join = StrokeJoin.Round)) } }
                    else sun(Offset(16f, 8f), 3.6f, 1.8f)
                    translate(-1.5f, 4.5f) { scale(0.86f, Offset.Zero) { drawCloud(0f) } }
                }
                Icon.CLOUDY -> drawCloud(-0.5f)
                Icon.RAIN -> {
                    drawCloud(-3.5f)
                    for (x in listOf(8.5f, 12.5f, 16.5f)) drawLine(pal.ink, Offset(x, 18.2f), Offset(x - 1.6f, 22.2f), 1.5f, StrokeCap.Round)
                }
                Icon.STORM -> {
                    drawCloud(-3.5f)
                    drawPath(bolt, pal.paper, style = Stroke(4f))
                    drawPath(bolt, pal.ink, style = ink)
                }
                Icon.SNOW -> {
                    drawCloud(-3.5f)
                    for ((x, y) in listOf(7.5f to 19f, 12f to 21.5f, 16.5f to 19f)) drawCircle(pal.ink, 1.1f, Offset(x, y))
                }
                Icon.MIX -> {
                    drawCloud(-3.5f)
                    drawLine(pal.ink, Offset(8.8f, 18.2f), Offset(7.2f, 22.2f), 1.5f, StrokeCap.Round)
                    drawCircle(pal.ink, 1.1f, Offset(12.2f, 20.2f))
                    drawLine(pal.ink, Offset(17f, 18.2f), Offset(15.4f, 22.2f), 1.5f, StrokeCap.Round)
                }
            }
        }
    }
}
