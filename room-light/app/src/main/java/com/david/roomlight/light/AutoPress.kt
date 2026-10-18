package com.david.roomlight.light

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.david.roomlight.light.LightProtocol as P

/**
 * The light (and its own iLink app) jumps to full brightness on every colour or white
 * preset. Moving the brightness slider by hand afterwards dims it correctly. So after
 * the light has acknowledged a colour or white preset, this presses the brightness
 * slider for the user, at the level the slider already shows:
 *
 * - [FIRST_MS] after the colour was acknowledged: one press.
 * - [RETRY_GAP_MS] after that press went through: the same press again, as a safety net.
 *
 * A press is what a hand on the slider sends: the slider never sends the value the
 * light already has, only changed values, so a hand that ends on level L has always
 * just sent a neighbouring level first. A press therefore sends L+1 (L-1 at the top),
 * waits until the light acknowledged it, then sends L. Both go through [write], the
 * same queue, worker and write the slider uses, and the brightness command for the
 * mode the slider is in: colour brightness after a colour, white brightness after a
 * white preset. A press is never skipped because the level looks unchanged.
 *
 * Anything the app itself sends ([userSent]) stops a pending press: a newer colour
 * starts its own, a slider move or on/off makes it unnecessary.
 *
 * Pure Kotlin so it can be tested on a pretend clock.
 */
class AutoPress(
    private val scope: CoroutineScope,
    /** What the screen shows right now (the slider level comes from here). */
    private val state: () -> LightState,
    /** Queues a command exactly like the slider does; completes true once the light acknowledged it. */
    private val write: (LightCommand) -> Deferred<Boolean>,
    /** Called when a press run has finished or was stopped, so waiting callers can carry on. */
    private val onIdle: () -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    companion object {
        /** Wait after the colour was acknowledged before the first press. */
        const val FIRST_MS = 300L
        /** Wait after the first press went through before the safety press. */
        const val RETRY_GAP_MS = 800L
        /** Gives up on a step the light never acknowledges (reconnects included). */
        const val STEP_TIMEOUT_MS = 30_000L

        fun setsColour(code: Int) = code == P.CMD_RGB || code == P.CMD_WHITE_PRESET
        fun setsBrightness(code: Int) = code == P.CMD_BRIGHTNESS || code == P.CMD_WHITE_BRIGHTNESS

        /**
         * The level the slider shows for that mode, as the slider sends it; null while
         * unknown (the slider then shows full, which is where the light already is).
         * A level of 0 would leave the light dark after picking a colour: full instead.
         */
        fun target(white: Boolean, s: LightState): Target? {
            val level = (if (white) s.whiteBrightness ?: s.brightness else s.brightness) ?: return null
            return Target(white, if (level <= 0) 255 else level)
        }

        /** The two writes of one press: a neighbouring level, then the level itself. */
        fun steps(t: Target): List<LightCommand> {
            val near = if (t.level >= 255) 254 else t.level + 1
            return listOf(t.command(near), t.command(t.level))
        }
    }

    /** One press: which brightness command (white or colour) and the level it ends on. */
    data class Target(val white: Boolean, val level: Int) {
        fun command(level: Int) =
            if (white) LightCommand.whiteBrightness(level) else LightCommand.brightness(level)
    }

    private val lock = Any()
    private var job: Job? = null
    private var generation = 0
    /** A press that was stopped after its first step: the next press ends on its level, not the neighbour. */
    private var cutShort: Target? = null

    /** True while presses are still to come for the last colour. */
    val busy: Boolean get() = synchronized(lock) { job?.isActive == true }

    /** The light acknowledged [cmd]. A colour or white preset starts the presses for it. */
    fun acknowledged(cmd: LightCommand) {
        if (!setsColour(cmd.code)) return
        val white = cmd.code == P.CMD_WHITE_PRESET
        synchronized(lock) {
            job?.cancel()
            val gen = ++generation
            log("colour $cmd acknowledged: brightness press in $FIRST_MS ms, again $RETRY_GAP_MS ms after that")
            val j = scope.launch {
                delay(FIRST_MS)
                if (!press(1, white, gen)) return@launch
                delay(RETRY_GAP_MS)
                press(2, white, gen)
            }
            job = j
            j.invokeOnCompletion { onIdle() }
        }
    }

    /** The app is sending [cmd] on its own: a pending press is no longer wanted. */
    fun userSent(cmd: LightCommand) {
        if (cmd.code == P.CMD_GET_LED_STATUS) return // only asks the light, changes nothing
        synchronized(lock) {
            if (setsBrightness(cmd.code)) cutShort = null // the user set the level himself
            if (job?.isActive == true) log("brightness press stopped by $cmd")
            job?.cancel()
            job = null
            generation++
        }
    }

    /** One press. False when it was stopped or the light did not take it. */
    private suspend fun press(n: Int, white: Boolean, gen: Int): Boolean {
        val t = synchronized(lock) {
            if (gen != generation) return false
            cutShort?.takeIf { it.white == white } ?: target(white, state())
        }
        if (t == null) {
            log("press $n: brightness not known yet, nothing to press")
            return false
        }
        val (near, final) = steps(t)
        log("press $n: ${t.command(t.level)} (via $near)")
        // Once the neighbour is on its way, a stopped press must still end on t.level next time.
        if (!step(near, gen) { cutShort = t }) return false
        if (!step(final, gen)) return false
        synchronized(lock) { if (cutShort == t) cutShort = null }
        return true
    }

    /** Queues [cmd] unless the presses were stopped, and waits for the light to acknowledge it. */
    private suspend fun step(cmd: LightCommand, gen: Int, queued: () -> Unit = {}): Boolean {
        val done = synchronized(lock) {
            if (gen != generation) return false
            queued()
            write(cmd)
        }
        return withTimeoutOrNull(STEP_TIMEOUT_MS) { done.await() } == true
    }
}
