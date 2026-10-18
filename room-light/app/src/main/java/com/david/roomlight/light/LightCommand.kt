package com.david.roomlight.light

import com.david.roomlight.light.LightProtocol as P

/** One command for the light. Commands with the same [code] replace each other in the queue. */
class LightCommand(val code: Int, val payload: ByteArray) {
    val frame: ByteArray get() = P.frame(code, payload)

    override fun toString(): String = "%04X %s".format(code, payload.toHex())

    companion object {
        private fun clamp(v: Int) = v.coerceIn(0, 255)

        fun power(on: Boolean) = LightCommand(P.CMD_POWER, byteArrayOf(if (on) 1 else 0))
        fun brightness(level: Int) = LightCommand(P.CMD_BRIGHTNESS, byteArrayOf(clamp(level).toByte()))
        fun rgb(r: Int, g: Int, b: Int) =
            LightCommand(P.CMD_RGB, byteArrayOf(clamp(r).toByte(), clamp(g).toByte(), clamp(b).toByte()))
        fun whitePreset(preset: Int): LightCommand {
            require(preset in 1..6) { "white preset must be 1 to 6" }
            return LightCommand(P.CMD_WHITE_PRESET, byteArrayOf(preset.toByte()))
        }
        fun whiteBrightness(level: Int) = LightCommand(P.CMD_WHITE_BRIGHTNESS, byteArrayOf(clamp(level).toByte()))
        fun warmCool(level: Int) = LightCommand(P.CMD_WARM_COOL, byteArrayOf(clamp(level).toByte()))
        fun selectMode(mode: Int) = LightCommand(P.CMD_SELECT_MODE, byteArrayOf(clamp(mode).toByte()))
        fun getLedStatus() = LightCommand(P.CMD_GET_LED_STATUS, byteArrayOf(0x06))
    }
}

/**
 * The light resets itself to full brightness when it gets a colour or a white preset.
 * This returns [cmd] followed by the brightness [state] remembers for that mode, so the
 * light ends up where the slider is: colour brightness after a colour, white brightness
 * after a white preset. Nothing is added while that brightness is still unknown.
 */
fun withRememberedBrightness(cmd: LightCommand, state: LightState): List<LightCommand> {
    val follow = when (cmd.code) {
        P.CMD_RGB -> state.brightness?.let { LightCommand.brightness(it) }
        // In white mode the slider shows the white level, or the colour level while that is unknown.
        P.CMD_WHITE_PRESET ->
            (state.whiteBrightness ?: state.brightness)?.let { LightCommand.whiteBrightness(it) }
        else -> null
    }
    return if (follow == null) listOf(cmd) else listOf(cmd, follow)
}

/**
 * Pending commands, sent one at a time. Adding a command drops any older queued
 * command with the same code, so while a slider is dragged only the newest value
 * waits to go out. The newest command moves to the back, keeping "last action wins"
 * order across different commands. Thread safe.
 */
class CommandQueue {
    private val items = ArrayDeque<LightCommand>()

    /**
     * Adds [cmds] together, in order, at the back. Older queued commands with any of
     * their codes are dropped first, so a colour and its brightness always stay in that
     * order (a waiting brightness never ends up before a newer colour).
     */
    @Synchronized
    fun add(vararg cmds: LightCommand) {
        items.removeAll { old -> cmds.any { it.code == old.code } }
        cmds.forEach { items.addLast(it) }
    }

    @Synchronized
    fun poll(): LightCommand? = items.removeFirstOrNull()

    /** Puts a command back at the front (used to retry after a lost connection) unless a newer one replaced it. */
    @Synchronized
    fun pushFront(cmd: LightCommand) {
        if (items.none { it.code == cmd.code }) items.addFirst(cmd)
    }

    @Synchronized
    fun isEmpty(): Boolean = items.isEmpty()

    @Synchronized
    fun clear() = items.clear()

    @Synchronized
    fun snapshot(): List<LightCommand> = items.toList()
}
