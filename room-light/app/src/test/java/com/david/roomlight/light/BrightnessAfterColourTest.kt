package com.david.roomlight.light

import com.david.roomlight.data.Swatch
import com.david.roomlight.data.WhiteTone
import com.david.roomlight.widget.toWidgetColor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.david.roomlight.light.LightProtocol as P

/**
 * The light jumps to full brightness on a colour or a white preset. After the light has
 * acknowledged one, [AutoPress] presses the brightness slider for the user: once
 * shortly after, once more a bit later, each press being what a hand on the slider sends.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrightnessAfterColourTest {

    /**
     * Does what LightController does, on a pretend clock: [send] is the path of the
     * slider, the colour grid, the picker, Surprise me and the widget; one worker writes
     * the queue one command at a time, each acknowledged after [ACK_MS] like the real light.
     */
    private class Rig(private val test: TestScope, var state: LightState) {
        val queue = CommandQueue()
        /** Every write: when it started (ms on the pretend clock) and what it was. */
        val writes = ArrayList<Pair<Long, LightCommand>>()
        private val tracked = HashMap<LightCommand, CompletableDeferred<Boolean>>()
        private val wake = Channel<Unit>(Channel.CONFLATED)
        var idleSignals = 0

        val press = AutoPress(
            scope = test.backgroundScope,
            state = { state },
            write = { cmd ->
                CompletableDeferred<Boolean>().also {
                    tracked[cmd] = it
                    enqueue(cmd)
                    wake.trySend(Unit)
                }
            },
            onIdle = { idleSignals++; wake.trySend(Unit) },
        )

        init {
            test.backgroundScope.launch {
                while (true) {
                    wake.receive()
                    while (true) {
                        val cmd = queue.poll() ?: break
                        writes.add(test.testScheduler.currentTime to cmd)
                        delay(ACK_MS)
                        tracked.remove(cmd)?.complete(true)
                        press.acknowledged(cmd)
                    }
                }
            }
        }

        fun send(vararg cmds: LightCommand) {
            for (cmd in cmds) {
                press.userSent(cmd)
                enqueue(cmd)
            }
            wake.trySend(Unit)
        }

        private fun enqueue(cmd: LightCommand) {
            state = state.applying(cmd)
            queue.add(cmd).forEach { tracked.remove(it)?.complete(false) }
        }

        fun sent() = writes.map { it.second.toString() }
        fun hex() = writes.map { it.second.frame.toHex() }
        fun timeOf(i: Int) = writes[i].first
    }

    companion object {
        const val ACK_MS = 80L
        val FIRST = AutoPress.FIRST_MS
        val GAP = AutoPress.RETRY_GAP_MS
    }

    /** Lets everything still to come happen (the worker runs in the background, so "until idle" would stop early). */
    private fun TestScope.finish() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    private fun names(vararg cmds: LightCommand) = cmds.map { it.toString() }
    private fun b(level: Int) = LightCommand.brightness(level)
    private fun wb(level: Int) = LightCommand.whiteBrightness(level)

    private val rgb = LightCommand.rgb(0xFF, 0x69, 0x51)

    // One colour tap: the exact writes and their timing.

    @Test fun colourTapPressesTheSliderLevelTwiceAfterTheColourIsAcknowledged() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 0x50))
        rig.send(rgb)
        finish()
        assertEquals(
            listOf(
                "55 AA 03 08 02 FF 69 51 3A", // the colour
                "55 AA 01 08 01 51 A5", "55 AA 01 08 01 50 A6", // press 1: neighbour, then the level
                "55 AA 01 08 01 51 A5", "55 AA 01 08 01 50 A6", // press 2 (safety)
            ),
            rig.hex(),
        )
        val colourAck = rig.timeOf(0) + ACK_MS
        assertEquals(colourAck + FIRST, rig.timeOf(1))
        assertEquals(rig.timeOf(1) + ACK_MS, rig.timeOf(2)) // the level goes once the neighbour is acknowledged
        assertEquals(rig.timeOf(2) + ACK_MS + GAP, rig.timeOf(3))
        assertEquals(rig.timeOf(3) + ACK_MS, rig.timeOf(4))
        assertEquals(0x50, rig.state.brightness)
    }

    @Test fun thePressEndsWithTheSameBytesAsTheSliderSends() {
        // The slider sends LightCommand.brightness(level) for colours, whiteBrightness(level) for whites.
        for (level in listOf(1, 0x50, 200, 254, 255)) {
            assertEquals(b(level).frame.toHex(), AutoPress.steps(AutoPress.Target(false, level)).last().frame.toHex())
            assertEquals(wb(level).frame.toHex(), AutoPress.steps(AutoPress.Target(true, level)).last().frame.toHex())
        }
    }

    @Test fun theNeighbourIsOneStepAwaySoTheLevelAlwaysChanges() {
        assertEquals(names(b(81), b(80)), AutoPress.steps(AutoPress.Target(false, 80)).map { it.toString() })
        assertEquals(names(b(254), b(255)), AutoPress.steps(AutoPress.Target(false, 255)).map { it.toString() })
        assertEquals(names(wb(2), wb(1)), AutoPress.steps(AutoPress.Target(true, 1)).map { it.toString() })
    }

    @Test fun pressGoesOutEvenWhenTheScreenAlreadyShowsThatLevel() = runTest {
        // The slider shows 80 and the light was last given 80: still pressed, never skipped.
        val rig = Rig(this, LightState(power = true, brightness = 80))
        rig.send(b(80))
        finish()
        rig.send(rgb)
        finish()
        assertEquals(names(b(80), rgb, b(81), b(80), b(81), b(80)), rig.sent())
    }

    @Test fun colourWithTheLightOffTurnsItOnThenPresses() = runTest {
        // App grid, Surprise me and picker Save send power on first when the light is off.
        val rig = Rig(this, LightState(power = false, brightness = 80))
        rig.send(LightCommand.power(true))
        rig.send(rgb)
        finish()
        assertEquals(names(LightCommand.power(true), rgb, b(81), b(80), b(81), b(80)), rig.sent())
        assertEquals(rig.timeOf(1) + ACK_MS + FIRST, rig.timeOf(2))
    }

    // White presets use the white slider.

    @Test fun whitePresetPressesTheWhiteSlider() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 80, whiteBrightness = 40))
        rig.send(LightCommand.whitePreset(2))
        finish()
        assertEquals(names(LightCommand.whitePreset(2), wb(41), wb(40), wb(41), wb(40)), rig.sent())
        assertEquals("55 AA 01 08 08 28 C7", rig.writes[2].second.frame.toHex())
    }

    @Test fun whitePresetUsesTheLevelTheSliderShowsWhenWhiteLevelIsUnknown() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 80))
        rig.send(LightCommand.whitePreset(1))
        finish()
        assertEquals(names(LightCommand.whitePreset(1), wb(81), wb(80), wb(81), wb(80)), rig.sent())
    }

    @Test fun nothingKnownPressesNothing() = runTest {
        // The slider shows full while the level is unknown, which is where the light already is.
        val rig = Rig(this, LightState())
        rig.send(rgb)
        finish()
        assertEquals(names(rgb), rig.sent())
        assertFalse(rig.press.busy)
    }

    @Test fun aSliderAtZeroNeverHidesTheColour() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 0))
        rig.send(rgb)
        finish()
        assertEquals(names(rgb, b(254), b(255), b(254), b(255)), rig.sent())
        assertEquals(255, rig.state.brightness)
    }

    @Test fun otherCommandsPressNothing() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 80, whiteBrightness = 40))
        val cmds = listOf(LightCommand.power(true), b(10), wb(10), LightCommand.warmCool(10), LightCommand.getLedStatus())
        for (c in cmds) rig.send(c)
        finish()
        assertEquals(cmds.map { it.toString() }, rig.sent())
    }

    // Several things in a row.

    @Test fun draggingThePickerPressesOnlyAfterTheLastColour() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 80))
        for (r in 1..20) {
            rig.send(LightCommand.rgb(r, 0, 0))
            advanceTimeBy(100)
        }
        finish()
        val firstPress = rig.writes.indexOfFirst { it.second.code == P.CMD_BRIGHTNESS }
        assertTrue(rig.writes.drop(firstPress).none { it.second.code == P.CMD_RGB })
        assertEquals(LightCommand.rgb(20, 0, 0).toString(), rig.writes[firstPress - 1].second.toString())
        assertEquals(names(b(81), b(80), b(81), b(80)), rig.sent().drop(firstPress))
    }

    @Test fun movingTheSliderStopsThePendingPress() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 80))
        rig.send(rgb)
        advanceTimeBy(ACK_MS + 100)
        rig.send(b(30)) // the user's own press does the job
        finish()
        assertEquals(names(rgb, b(30)), rig.sent())
        assertFalse(rig.press.busy)
    }

    @Test fun aNewColourBeforeTheSafetyPressGetsItsOwnPresses() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 80))
        val red = LightCommand.rgb(0xFF, 0, 0)
        val blue = LightCommand.rgb(0, 0, 0xFF)
        rig.send(red)
        advanceTimeBy(ACK_MS + FIRST + 2 * ACK_MS + 100) // press 1 done, safety press still waiting
        rig.send(blue)
        finish()
        assertEquals(names(red, b(81), b(80), blue, b(81), b(80), b(81), b(80)), rig.sent())
    }

    @Test fun aPressCutShortAfterItsNeighbourStillEndsOnTheSliderLevel() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 80))
        rig.send(LightCommand.rgb(1, 0, 0))
        advanceTimeBy(ACK_MS + FIRST + 10) // the neighbour (81) is on its way
        runCurrent()
        rig.send(LightCommand.rgb(2, 0, 0))
        finish()
        assertEquals(
            names(LightCommand.rgb(1, 0, 0), b(81), LightCommand.rgb(2, 0, 0), b(81), b(80), b(81), b(80)),
            rig.sent(),
        )
        assertEquals(80, rig.state.brightness)
    }

    @Test fun askingTheLightForItsStatusDoesNotStopThePress() = runTest {
        val rig = Rig(this, LightState(power = true, brightness = 80))
        rig.send(rgb)
        advanceTimeBy(ACK_MS + 100)
        rig.send(LightCommand.getLedStatus()) // the app being opened
        finish()
        assertEquals(names(rgb, LightCommand.getLedStatus(), b(81), b(80), b(81), b(80)), rig.sent())
    }

    @Test fun busyUntilTheSafetyPressIsAcknowledged() = runTest {
        // The widget waits for this before it disconnects.
        val rig = Rig(this, LightState(power = true, brightness = 80))
        rig.send(rgb)
        runCurrent()
        assertFalse("nothing to press before the colour is acknowledged", rig.press.busy)
        advanceTimeBy(ACK_MS + 1)
        assertTrue(rig.press.busy)
        advanceTimeBy(FIRST + 2 * ACK_MS + GAP + ACK_MS)
        assertTrue("last write still waiting for its acknowledgement", rig.press.busy)
        finish()
        assertFalse(rig.press.busy)
        assertTrue(rig.idleSignals > 0)
    }

    // Widget: no slider on screen, uses the level the app remembers.

    @Test fun widgetColourPressesTheRememberedLevel() = runTest {
        val rig = Rig(this, LightState(brightness = 80, whiteBrightness = 40)) // as loaded from saved settings
        rig.send(*Swatch.Rgb(0xFF0000).toWidgetColor().commands())
        finish()
        assertEquals(names(LightCommand.power(true), LightCommand.rgb(0xFF, 0, 0), b(81), b(80), b(81), b(80)), rig.sent())
    }

    @Test fun widgetWhitePressesTheRememberedWhiteLevel() = runTest {
        val rig = Rig(this, LightState(brightness = 80, whiteBrightness = 40))
        val tone = WhiteTone.entries.first()
        rig.send(*Swatch.White(tone).toWidgetColor().commands())
        finish()
        assertEquals(
            names(LightCommand.power(true), LightCommand.whitePreset(tone.preset), wb(41), wb(40), wb(41), wb(40)),
            rig.sent(),
        )
    }

    // The queue.

    @Test fun queueReportsWhatANewerValueReplaced() {
        val q = CommandQueue()
        val first = b(10)
        assertTrue(q.add(first).isEmpty())
        q.add(rgb)
        assertEquals(listOf(first), q.add(b(20)))
        assertEquals(names(rgb, b(20)), q.snapshot().map { it.toString() })
    }
}
