package com.david.roomlight.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SurprisePickerTest {

    @Test fun picksAreVividAndFullBrightness() {
        val picker = SurprisePicker(Random(1))
        repeat(2_000) {
            val c = picker.nextHsv()
            assertTrue("hue ${c.hue}", c.hue >= 0f && c.hue < 360f)
            assertTrue("saturation ${c.saturation}", c.saturation >= 0.6f && c.saturation <= 1.0f)
            assertEquals(1f, c.value)
        }
    }

    @Test fun neverRepeatsANearIdenticalHueBackToBack() {
        val picker = SurprisePicker(Random(7))
        var prev = picker.nextHsv().hue
        repeat(5_000) {
            val h = picker.nextHsv().hue
            assertTrue("$prev then $h", hueDistance(prev, h) >= SurprisePicker.MIN_HUE_STEP - 0.001f)
            prev = h
        }
    }

    @Test fun coversTheWholeColourCircle() {
        val picker = SurprisePicker(Random(3))
        val buckets = BooleanArray(12)
        repeat(1_000) { buckets[(picker.nextHsv().hue / 30f).toInt().coerceIn(0, 11)] = true }
        assertTrue(buckets.all { it })
    }

    @Test fun rememberLastHue() {
        val picker = SurprisePicker(Random(5))
        assertNull(picker.lastHue)
        val c = picker.nextHsv()
        assertEquals(c.hue, picker.lastHue)
    }

    @Test fun rgbResultMatchesHsv() {
        val a = SurprisePicker(Random(11))
        val b = SurprisePicker(Random(11))
        repeat(50) { assertEquals(hsvToRgb(a.nextHsv()), b.next()) }
    }

    @Test fun rgbResultIsNeverGreyOrDark() {
        val picker = SurprisePicker(Random(2))
        repeat(1_000) {
            val rgb = picker.next()
            val r = rgb shr 16 and 0xFF
            val g = rgb shr 8 and 0xFF
            val b = rgb and 0xFF
            assertEquals(255, maxOf(r, g, b)) // full value
            assertTrue(minOf(r, g, b) <= 103) // saturation >= 0.6
        }
    }

    // Colour maths used by the picker and the colour sheet.

    @Test fun hsvToRgbPrimaries() {
        assertEquals(0xFF0000, hsvToRgb(0f, 1f, 1f))
        assertEquals(0xFFFF00, hsvToRgb(60f, 1f, 1f))
        assertEquals(0x00FF00, hsvToRgb(120f, 1f, 1f))
        assertEquals(0x00FFFF, hsvToRgb(180f, 1f, 1f))
        assertEquals(0x0000FF, hsvToRgb(240f, 1f, 1f))
        assertEquals(0xFF00FF, hsvToRgb(300f, 1f, 1f))
        assertEquals(0xFF0000, hsvToRgb(360f, 1f, 1f))
        assertEquals(0xFFFFFF, hsvToRgb(123f, 0f, 1f))
        assertEquals(0x000000, hsvToRgb(200f, 1f, 0f))
    }

    @Test fun rgbHsvRoundTrip() {
        for (rgb in listOf(0xFF6951, 0xB38AFF, 0x74EFFF, 0x92FF54, 0x123456, 0x808080)) {
            assertEquals("%06X".format(rgb), rgb, hsvToRgb(rgbToHsv(rgb)))
        }
    }

    @Test fun hueDistanceWrapsAround() {
        assertEquals(20f, hueDistance(350f, 10f), 0.001f)
        assertEquals(180f, hueDistance(0f, 180f), 0.001f)
        assertEquals(0f, hueDistance(720f, 0f), 0.001f)
    }
}
