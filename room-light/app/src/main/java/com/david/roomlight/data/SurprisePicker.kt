package com.david.roomlight.data

import kotlin.random.Random

/**
 * Picks random pleasant colours for "Surprise me": any hue, saturation 0.6 to 1.0,
 * full brightness. Two picks in a row are always at least [MIN_HUE_STEP] degrees
 * apart on the colour circle, so "Again" always looks clearly different.
 */
class SurprisePicker(private val random: Random = Random.Default) {

    companion object {
        const val MIN_SATURATION = 0.6f
        const val MAX_SATURATION = 1.0f
        const val MIN_HUE_STEP = 45f
    }

    /** Hue of the last pick, or null before the first. */
    var lastHue: Float? = null
        private set

    fun nextHsv(): Hsv {
        val prev = lastHue
        val hue = if (prev == null) {
            random.nextFloat() * 360f
        } else {
            // Anywhere on the circle except within MIN_HUE_STEP of the previous hue.
            val span = 360f - 2 * MIN_HUE_STEP
            (prev + MIN_HUE_STEP + random.nextFloat() * span) % 360f
        }
        lastHue = hue
        val sat = MIN_SATURATION + random.nextFloat() * (MAX_SATURATION - MIN_SATURATION)
        return Hsv(hue, sat, 1f)
    }

    /** The next colour as 0xRRGGBB. */
    fun next(): Int = hsvToRgb(nextHsv())
}
