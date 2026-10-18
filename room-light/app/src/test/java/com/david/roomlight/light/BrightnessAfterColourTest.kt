package com.david.roomlight.light

import com.david.roomlight.data.Swatch
import com.david.roomlight.data.WhiteTone
import com.david.roomlight.widget.toWidgetColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The light jumps to full brightness on a colour or a white preset, so each one must be
 * followed by the brightness the user chose, and the queue must keep that order.
 */
class BrightnessAfterColourTest {

    /**
     * Does what LightController.send / sendAndWait and its worker do: follow-up, update the
     * state, queue as one group; then send one at a time on a pretend clock, waiting where
     * [Pacing] says so. Each write is acknowledged after [ACK_MS], like the real light.
     */
    private class Sender(var state: LightState) {
        val queue = CommandQueue()
        val sent = ArrayList<LightCommand>()
        /** When each write in [sent] started, in ms on the pretend clock. */
        val times = ArrayList<Long>()
        var now = 0L
        private var last: LightCommand? = null
        private var lastAt = 0L

        fun send(vararg cmds: LightCommand) {
            for (cmd in cmds) {
                val group = withRememberedBrightness(cmd, state)
                group.forEach { state = state.applying(it) }
                queue.add(*group.toTypedArray())
            }
        }

        /** The worker sends the next queued command, waiting first if it has to. */
        fun sendOne() {
            val head = queue.peek() ?: return
            now += Pacing.waitBefore(head, last, lastAt, now)
            val cmd = queue.poll() ?: return
            sent.add(cmd)
            times.add(now)
            now += ACK_MS
            last = cmd
            lastAt = now
        }

        fun sendAll() { while (!queue.isEmpty()) sendOne() }

        /** ms between the light accepting command [i] and the write of command [i + 1]. */
        fun gapAfter(i: Int) = times[i + 1] - (times[i] + ACK_MS)
    }

    companion object {
        const val ACK_MS = 80L
    }

    private fun names(cmds: List<LightCommand>) = cmds.map { it.toString() }

    private val rgb = LightCommand.rgb(0xFF, 0x69, 0x51)

    // App: colour grid, Surprise me, colour picker Save (all turn the light on, then send the colour).

    @Test fun appColourIsFollowedByColourBrightness() {
        val s = Sender(LightState(power = false, brightness = 80))
        s.send(LightCommand.power(true))
        s.send(rgb)
        s.sendAll()
        assertEquals(names(listOf(LightCommand.power(true), rgb, LightCommand.brightness(80))), names(s.sent))
    }

    @Test fun appWhitePresetIsFollowedByWhiteBrightness() {
        val s = Sender(LightState(power = true, brightness = 80, whiteBrightness = 40))
        s.send(LightCommand.whitePreset(2))
        s.sendAll()
        assertEquals(names(listOf(LightCommand.whitePreset(2), LightCommand.whiteBrightness(40))), names(s.sent))
    }

    @Test fun whitePresetUsesTheLevelTheSliderShowsWhenWhiteLevelIsUnknown() {
        // The white slider shows the colour level until a white level is known.
        val s = Sender(LightState(brightness = 80))
        s.send(LightCommand.whitePreset(1))
        s.sendAll()
        assertEquals(names(listOf(LightCommand.whitePreset(1), LightCommand.whiteBrightness(80))), names(s.sent))
    }

    @Test fun nothingKnownKeepsTheOldBehaviour() {
        val s = Sender(LightState())
        s.send(rgb)
        s.send(LightCommand.whitePreset(3))
        s.sendAll()
        assertEquals(names(listOf(rgb, LightCommand.whitePreset(3))), names(s.sent))
    }

    @Test fun otherCommandsGetNoFollowUp() {
        val st = LightState(brightness = 80, whiteBrightness = 40)
        for (cmd in listOf(
            LightCommand.power(true), LightCommand.brightness(10), LightCommand.whiteBrightness(10),
            LightCommand.warmCool(10), LightCommand.getLedStatus(),
        )) {
            assertEquals(listOf(cmd), withRememberedBrightness(cmd, st))
        }
    }

    @Test fun slider_thenColour_keepsBrightnessAfterTheColour() {
        val s = Sender(LightState(brightness = 200))
        s.send(LightCommand.brightness(60)) // slider moved, not sent yet
        s.send(rgb)
        s.sendAll()
        assertEquals(names(listOf(rgb, LightCommand.brightness(60))), names(s.sent))
    }

    @Test fun colour_thenSlider_endsAtTheNewSliderLevel() {
        val s = Sender(LightState(brightness = 200))
        s.send(rgb)
        s.send(LightCommand.brightness(60))
        s.sendAll()
        assertEquals(names(listOf(rgb, LightCommand.brightness(60))), names(s.sent))
    }

    @Test fun queuedBrightnessNeverEndsUpBeforeANewerColour() {
        val q = CommandQueue()
        q.add(LightCommand.rgb(1, 0, 0), LightCommand.brightness(80))
        q.add(LightCommand.rgb(2, 0, 0), LightCommand.brightness(80))
        assertEquals(names(listOf(LightCommand.rgb(2, 0, 0), LightCommand.brightness(80))), names(q.snapshot()))
        q.add(LightCommand.whitePreset(4), LightCommand.whiteBrightness(30))
        q.add(LightCommand.rgb(3, 0, 0), LightCommand.brightness(80))
        assertEquals(
            names(listOf(
                LightCommand.whitePreset(4), LightCommand.whiteBrightness(30),
                LightCommand.rgb(3, 0, 0), LightCommand.brightness(80),
            )),
            names(q.snapshot()),
        )
    }

    @Test fun draggingTheWheelSendsBrightnessOnceAtTheEnd() {
        // The wheel gives new colours faster than the light takes them: each new colour
        // replaces the waiting one and pushes the brightness behind it again.
        val s = Sender(LightState(power = true, brightness = 80))
        s.send(LightCommand.rgb(10, 0, 0))
        s.sendOne()
        for (r in 11..20) s.send(LightCommand.rgb(r, 0, 0))
        s.sendOne()
        for (r in 21..30) s.send(LightCommand.rgb(r, 0, 0))
        s.sendAll()
        assertEquals(
            names(listOf(
                LightCommand.rgb(10, 0, 0), LightCommand.rgb(20, 0, 0),
                LightCommand.rgb(30, 0, 0), LightCommand.brightness(80),
            )),
            names(s.sent),
        )
    }

    // Widget: no slider, uses the brightness the app remembers.

    @Test fun widgetColourIsFollowedByRememberedBrightness() {
        val s = Sender(LightState(brightness = 80, whiteBrightness = 40)) // as loaded from saved settings
        s.send(*Swatch.Rgb(0xFF0000).toWidgetColor().commands())
        s.sendAll()
        assertEquals(
            names(listOf(LightCommand.power(true), LightCommand.rgb(0xFF, 0, 0), LightCommand.brightness(80))),
            names(s.sent),
        )
    }

    @Test fun widgetWhiteIsFollowedByRememberedWhiteBrightness() {
        val s = Sender(LightState(brightness = 80, whiteBrightness = 40))
        val tone = WhiteTone.entries.first()
        s.send(*Swatch.White(tone).toWidgetColor().commands())
        s.sendAll()
        assertEquals(
            names(listOf(LightCommand.power(true), LightCommand.whitePreset(tone.preset), LightCommand.whiteBrightness(40))),
            names(s.sent),
        )
    }

    @Test fun widgetWithNothingRememberedKeepsTheOldBehaviour() {
        val s = Sender(LightState())
        s.send(*Swatch.Rgb(0x00FF00).toWidgetColor().commands())
        s.sendAll()
        assertEquals(names(listOf(LightCommand.power(true), LightCommand.rgb(0, 0xFF, 0))), names(s.sent))
    }

    // The regression: the brightness went out a few ms after the colour and the colour never showed.

    @Test fun colourIsWrittenWithItsExactBytesAndTheBrightnessWaitsForTheLight() {
        val s = Sender(LightState(power = false, brightness = 80))
        s.send(LightCommand.power(true))
        s.send(rgb)
        s.sendAll()
        assertEquals(listOf("55 AA 01 08 05 01 F1", "55 AA 03 08 02 FF 69 51 3A", "55 AA 01 08 01 50 A6"),
            s.sent.map { it.frame.toHex() })
        assertEquals("power on goes out at once, then the colour", 0L, s.gapAfter(0))
        assertTrue("brightness came ${s.gapAfter(1)} ms after the colour", s.gapAfter(1) >= Pacing.SETTLE_MS)
    }

    @Test fun whiteBrightnessWaitsAfterAWhitePreset() {
        val s = Sender(LightState(power = true, brightness = 80, whiteBrightness = 40))
        s.send(LightCommand.whitePreset(2))
        s.sendAll()
        assertEquals(2, s.sent.size)
        assertTrue(s.gapAfter(0) >= Pacing.SETTLE_MS)
    }

    @Test fun widgetColourAlsoWaitsBeforeTheBrightness() {
        val s = Sender(LightState(brightness = 80))
        s.send(*Swatch.Rgb(0x0000FF).toWidgetColor().commands())
        s.sendAll()
        assertEquals("55 AA 03 08 02 00 00 FF F4", s.sent[1].frame.toHex())
        assertTrue(s.gapAfter(1) >= Pacing.SETTLE_MS)
    }

    @Test fun nothingElseIsSlowedDown() {
        val c = LightCommand.rgb(1, 2, 3)
        assertEquals(0L, Pacing.waitBefore(LightCommand.brightness(9), null, 0, 0))
        assertEquals(0L, Pacing.waitBefore(LightCommand.brightness(9), LightCommand.power(true), 100, 100))
        assertEquals(0L, Pacing.waitBefore(LightCommand.brightness(9), LightCommand.brightness(8), 100, 100))
        assertEquals(0L, Pacing.waitBefore(LightCommand.rgb(4, 5, 6), c, 100, 100))
        assertEquals(0L, Pacing.waitBefore(LightCommand.power(false), c, 100, 100))
        assertEquals(Pacing.SETTLE_MS, Pacing.waitBefore(LightCommand.brightness(9), c, 100, 100))
        assertEquals(Pacing.SETTLE_MS - 200, Pacing.waitBefore(LightCommand.whiteBrightness(9), c, 100, 300))
        assertEquals(0L, Pacing.waitBefore(LightCommand.brightness(9), c, 100, 100 + Pacing.SETTLE_MS))
    }

    @Test fun aNewColourDuringTheWaitGoesOutAtOnce() {
        val s = Sender(LightState(power = true, brightness = 80))
        s.send(LightCommand.rgb(10, 0, 0))
        s.sendOne()
        s.now += 200 // the brightness is still waiting when the next colour is tapped
        s.send(LightCommand.rgb(20, 0, 0))
        s.sendAll()
        assertEquals(
            names(listOf(LightCommand.rgb(10, 0, 0), LightCommand.rgb(20, 0, 0), LightCommand.brightness(80))),
            names(s.sent),
        )
        assertEquals(200L, s.gapAfter(0))
        assertTrue(s.gapAfter(1) >= Pacing.SETTLE_MS)
    }

    @Test fun aRememberedLevelOfZeroNeverHidesTheColour() {
        val s = Sender(LightState(power = true, brightness = 0, whiteBrightness = 0))
        s.send(rgb)
        s.send(LightCommand.whitePreset(1))
        s.sendAll()
        assertEquals(
            names(listOf(rgb, LightCommand.brightness(255), LightCommand.whitePreset(1), LightCommand.whiteBrightness(255))),
            names(s.sent),
        )
        assertEquals(255, s.state.brightness)
    }
}
