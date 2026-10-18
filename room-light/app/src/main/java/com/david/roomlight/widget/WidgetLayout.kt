package com.david.roomlight.widget

import kotlin.math.max
import kotlin.math.min

/**
 * Sizes for the widget's single row: the power button, then as many colour
 * circles as fit. All sizes are in dp. Plain numbers so it can be unit tested.
 */
data class WidgetLayout(val power: Float, val circle: Float, val count: Int) {
    companion object {
        const val EDGE = 8f
        const val GAP = 6f
        /** A widget row can hold at most ten items; more are never shown. */
        const val MAX_CIRCLES = 10

        fun of(width: Float, height: Float, colorCount: Int): WidgetLayout {
            // Circles grow with the widget's height up to a comfortable size.
            val inner = height - EDGE * 2
            val power = max(min(inner, 52f), 32f)
            val circle = max(min(inner - 4f, 40f), 26f)
            val roomForCircles = width - EDGE * 2 - power - GAP * 2
            val fit = ((roomForCircles + GAP) / (circle + GAP)).toInt()
            val count = fit.coerceIn(0, min(colorCount, MAX_CIRCLES).coerceAtLeast(0))
            return WidgetLayout(power, circle, count)
        }
    }
}

/** The circles the widget shows: the first ones of the list, in the same order. */
fun visibleColors(colors: List<WidgetColor>, layout: WidgetLayout): List<WidgetColor> = colors.take(layout.count)
