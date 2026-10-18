package com.david.roomlight.widget

import com.david.roomlight.light.LightProtocol
import com.david.roomlight.light.toHex
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetColorTest {
    private val colors = DefaultWidgetColors.colors(android.content.ContextWrapper(null))

    @Test
    fun defaultListInShippingOrder() {
        assertEquals(
            listOf("Warm white", "Neutral white", "Cool white", "Red", "Yellow", "Green", "Light blue", "Blue", "Purple"),
            colors.map { it.name },
        )
    }

    @Test
    fun colourTapTurnsOnThenSetsColour() {
        val red = colors.first { it.name == "Red" }.commands()
        assertEquals("55 AA 01 08 05 01 F1", red[0].frame.toHex())
        assertEquals("55 AA 03 08 02 FF 00 00 F4", red[1].frame.toHex())
    }

    @Test
    fun whitesUsePresets1To3() {
        val presets = colors.take(3).map { it.commands()[1] }
        presets.forEachIndexed { i, cmd ->
            assertEquals(LightProtocol.CMD_WHITE_PRESET, cmd.code)
            assertEquals(i + 1, cmd.payload[0].toInt())
        }
    }
}
