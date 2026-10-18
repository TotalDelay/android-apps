package com.david.roomlight.widget

import android.content.Context
import com.david.roomlight.light.LightCommand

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

/** Where the widget gets its colours from, in the order they are shown. */
fun interface WidgetColorSource {
    fun colors(context: Context): List<WidgetColor>
}

/** The colours the app ships with. */
object DefaultWidgetColors : WidgetColorSource {
    private val list = listOf(
        // White presets: 1 = warm, 2 = neutral, 3 = cool is a guess, not yet checked on the light.
        WidgetColor("Warm white", 0xFFD9A8, WidgetColor.Kind.WHITE_PRESET, 1),
        WidgetColor("Neutral white", 0xFFF4E4, WidgetColor.Kind.WHITE_PRESET, 2),
        WidgetColor("Cool white", 0xE4EEFF, WidgetColor.Kind.WHITE_PRESET, 3),
        WidgetColor("Red", 0xFF0000, WidgetColor.Kind.RGB, 0xFF0000),
        WidgetColor("Yellow", 0xFFFF00, WidgetColor.Kind.RGB, 0xFFFF00),
        WidgetColor("Green", 0x00FF00, WidgetColor.Kind.RGB, 0x00FF00),
        WidgetColor("Light blue", 0x00FFFF, WidgetColor.Kind.RGB, 0x00FFFF),
        WidgetColor("Blue", 0x0000FF, WidgetColor.Kind.RGB, 0x0000FF),
        WidgetColor("Purple", 0xFF00FF, WidgetColor.Kind.RGB, 0xFF00FF),
    )

    override fun colors(context: Context): List<WidgetColor> = list
}

object WidgetColors {
    // TODO: once the saved colour list (ColorStore) is merged, read it here instead of the
    //  defaults, and refresh the widget (RoomLightWidget().updateAll(context)) when it changes.
    //  This is the only place the widget gets its colours from.
    val source: WidgetColorSource = DefaultWidgetColors
}
