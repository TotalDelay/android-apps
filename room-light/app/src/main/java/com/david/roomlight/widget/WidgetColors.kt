package com.david.roomlight.widget

import com.david.roomlight.data.Swatch
import com.david.roomlight.light.LightCommand
import com.david.roomlight.ui.label

/** One colour circle on the widget. */
data class WidgetColor(
    val name: String,
    /** What the circle looks like on the widget, 0xRRGGBB. */
    val swatch: Int,
    val kind: Kind,
    /** 0xRRGGBB for [Kind.RGB], the preset number (1..6) for [Kind.WHITE_PRESET]. */
    val value: Int,
) {
    enum class Kind { RGB, WHITE_PRESET }

    /** What the light is sent when this circle is tapped. Turns the light on first. */
    fun commands(): Array<LightCommand> = arrayOf(
        LightCommand.power(true),
        when (kind) {
            Kind.RGB -> LightCommand.rgb(value shr 16 and 0xFF, value shr 8 and 0xFF, value and 0xFF)
            Kind.WHITE_PRESET -> LightCommand.whitePreset(value)
        },
    )
}

/**
 * The widget's circles come from the app's saved colour list (ColorStore), in the
 * same order as the grid. A white looks like it does in the app and sends the same
 * white preset; a colour sends the same RGB value the app sends.
 */
fun Swatch.toWidgetColor(): WidgetColor = when (this) {
    is Swatch.Rgb -> WidgetColor(label(), rgb, WidgetColor.Kind.RGB, rgb)
    is Swatch.White -> WidgetColor(label(), tone.displayRgb, WidgetColor.Kind.WHITE_PRESET, tone.preset)
}

fun widgetColors(swatches: List<Swatch>): List<WidgetColor> = swatches.map { it.toWidgetColor() }
