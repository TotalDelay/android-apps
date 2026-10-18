package com.david.roomlight.data

import kotlin.math.abs
import kotlin.math.roundToInt

/** Hue 0..360, saturation and value 0..1. */
data class Hsv(val hue: Float, val saturation: Float, val value: Float)

/** HSV to 0xRRGGBB. */
fun hsvToRgb(hue: Float, saturation: Float, value: Float): Int {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)
    val c = v * s
    val x = c * (1 - abs((h / 60f) % 2f - 1))
    val m = v - c
    val (r, g, b) = when ((h / 60f).toInt()) {
        0 -> Triple(c, x, 0f)
        1 -> Triple(x, c, 0f)
        2 -> Triple(0f, c, x)
        3 -> Triple(0f, x, c)
        4 -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    fun ch(f: Float) = ((f + m) * 255f).roundToInt().coerceIn(0, 255)
    return (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
}

fun hsvToRgb(hsv: Hsv): Int = hsvToRgb(hsv.hue, hsv.saturation, hsv.value)

/** 0xRRGGBB to HSV. */
fun rgbToHsv(rgb: Int): Hsv {
    val r = (rgb shr 16 and 0xFF) / 255f
    val g = (rgb shr 8 and 0xFF) / 255f
    val b = (rgb and 0xFF) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val d = max - min
    val h = when {
        d == 0f -> 0f
        max == r -> 60f * (((g - b) / d) % 6f)
        max == g -> 60f * ((b - r) / d + 2f)
        else -> 60f * ((r - g) / d + 4f)
    }
    return Hsv((h + 360f) % 360f, if (max == 0f) 0f else d / max, max)
}

/** Shortest distance between two hues around the colour circle, 0..180. */
fun hueDistance(a: Float, b: Float): Float {
    val d = abs(((a - b) % 360f + 360f) % 360f)
    return if (d > 180f) 360f - d else d
}
