package com.david.roomlight.widget

import com.david.roomlight.data.ColorStore
import com.david.roomlight.data.Swatch
import com.david.roomlight.data.WhiteTone
import com.david.roomlight.light.LightCommand
import com.david.roomlight.light.LightProtocol
import com.david.roomlight.light.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetColorTest {

    private class MemoryStorage(var value: String? = null) : ColorStore.Storage {
        override fun read() = value
        override fun write(value: String) { this.value = value }
    }

    private val defaults = widgetColors(ColorStore.DEFAULTS)

    @Test
    fun defaultListInGridOrder() {
        assertEquals(
            listOf("Warm white", "Neutral white", "Cool white") +
                listOf(0xFF0000, 0xFFFF00, 0x00FF00, 0x00FFFF, 0x0000FF, 0xFF00FF).map { "Colour #%06X".format(it) },
            defaults.map { it.name },
        )
    }

    @Test
    fun colourTapTurnsOnThenSetsColour() {
        val red = Swatch.Rgb(0xFF0000).toWidgetColor().commands()
        assertEquals("55 AA 01 08 05 01 F1", red[0].frame.toHex())
        assertEquals("55 AA 03 08 02 FF 00 00 F4", red[1].frame.toHex())
    }

    @Test
    fun rgbSwatchLooksAndSendsLikeTheApp() {
        val c = Swatch.Rgb(0x12AB34).toWidgetColor()
        assertEquals(0x12AB34, c.swatch)
        assertEquals(LightCommand.rgb(0x12, 0xAB, 0x34).frame.toHex(), c.commands()[1].frame.toHex())
    }

    @Test
    fun whiteSwatchUsesItsToneLookAndPreset() {
        for (tone in WhiteTone.entries) {
            val c = Swatch.White(tone).toWidgetColor()
            assertEquals(tone.label, c.name)
            assertEquals(tone.displayRgb, c.swatch)
            assertEquals(WidgetColor.Kind.WHITE_PRESET, c.kind)
            val cmd = c.commands()[1]
            assertEquals(LightProtocol.CMD_WHITE_PRESET, cmd.code)
            assertEquals(tone.preset, cmd.payload[0].toInt())
            assertEquals(LightCommand.whitePreset(tone.preset).frame.toHex(), cmd.frame.toHex())
        }
    }

    @Test
    fun followsTheStoreAfterDeleteAndReorder() {
        val store = ColorStore(MemoryStorage())
        store.delete(Swatch.Rgb(0x00FF00).key)
        store.move(Swatch.White(WhiteTone.COOL).key, 0)
        store.add(Swatch.Rgb(0x123456))
        val colors = widgetColors(store.swatches.value)
        assertEquals(store.swatches.value.size, colors.size)
        assertEquals(WhiteTone.COOL.displayRgb, colors[0].swatch)
        assertEquals(WhiteTone.COOL.preset, colors[0].value)
        assertEquals(WhiteTone.WARM.preset, colors[1].value)
        assertTrue(colors.none { it.value == 0x00FF00 && it.kind == WidgetColor.Kind.RGB })
        assertEquals(0x123456, colors.last().value)
    }

    @Test
    fun emptyListGivesNoCircles() {
        val store = ColorStore(MemoryStorage())
        store.setAll(emptyList())
        assertEquals(emptyList<WidgetColor>(), widgetColors(store.swatches.value))
    }

    private val fifteen = widgetColors((1..15).map { Swatch.Rgb(it * 0x010101) })

    @Test
    fun longListShowsAtMostTheMaximumInOrder() {
        // A very wide widget would fit far more than ten circles.
        val layout = WidgetLayout.of(width = 2000f, height = 72f, colorCount = fifteen.size)
        assertEquals(WidgetLayout.MAX_CIRCLES, layout.count)
        val shown = visibleColors(fifteen, layout)
        assertEquals(fifteen.take(WidgetLayout.MAX_CIRCLES), shown)
    }

    @Test
    fun normalWidgetShowsTheFirstColoursThatFitInOrder() {
        val layout = WidgetLayout.of(width = 360f, height = 72f, colorCount = fifteen.size)
        assertTrue(layout.count in 1 until WidgetLayout.MAX_CIRCLES)
        assertEquals(fifteen.take(layout.count), visibleColors(fifteen, layout))
    }

    @Test
    fun tinyWidgetShowsNoCirclesWithoutCrashing() {
        for ((w, h) in listOf(0f to 0f, 40f to 40f, 80f to 40f, -10f to -10f)) {
            val layout = WidgetLayout.of(w, h, fifteen.size)
            assertEquals(0, layout.count)
            assertEquals(emptyList<WidgetColor>(), visibleColors(fifteen, layout))
        }
    }

    @Test
    fun smallWidgetShowsFewCircles() {
        val layout = WidgetLayout.of(width = 140f, height = 56f, colorCount = fifteen.size)
        assertTrue(layout.count in 1..2)
        assertEquals(fifteen.take(layout.count), visibleColors(fifteen, layout))
    }

    @Test
    fun neverMoreCirclesThanColours() {
        val layout = WidgetLayout.of(width = 2000f, height = 72f, colorCount = 3)
        assertEquals(3, layout.count)
        assertEquals(0, WidgetLayout.of(width = 2000f, height = 72f, colorCount = 0).count)
    }
}
