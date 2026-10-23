package com.david.roomlight.light

import com.david.roomlight.light.LightProtocol as P

/**
 * One command for the light. Commands with the same [code] replace each other in the queue.
 * [exact] (test-only raw commands from the PC) is written as it is instead of a built frame.
 */
class LightCommand(val code: Int, val payload: ByteArray, private val exact: ByteArray? = null) {
    val frame: ByteArray get() = exact?.copyOf() ?: P.frame(code, payload)

    override fun toString(): String =
        if (exact != null) "raw ${exact.toHex()}" else "%04X %s".format(code, payload.toHex())

    companion object {
        private fun clamp(v: Int) = v.coerceIn(0, 255)

        /**
         * Test-only: [bytes] is either "CMD_HI CMD_LO payload..." (framed here) or a whole
         * frame starting 55 AA (sent exactly as given, even with a wrong length or checksum).
         * Null when it is too short to be either.
         */
        fun raw(bytes: ByteArray): LightCommand? {
            fun u(i: Int) = bytes[i].toInt() and 0xFF
            if (bytes.size < 2) return null
            val header = u(0) == 0x55 && u(1) == 0xAA
            return when {
                header && bytes.size >= 6 ->
                    LightCommand((u(3) shl 8) or u(4), bytes.copyOfRange(5, bytes.size - 1), bytes.copyOf())
                header -> null
                bytes.size - 2 > 0xFF -> null
                else -> LightCommand((u(0) shl 8) or u(1), bytes.copyOfRange(2, bytes.size))
            }
        }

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
 * Pending commands, sent one at a time. Adding a command drops any older queued
 * command with the same code, so while a slider is dragged only the newest value
 * waits to go out. The newest command moves to the back, keeping "last action wins"
 * order across different commands. Thread safe.
 */
class CommandQueue {
    private val items = ArrayDeque<LightCommand>()

    /** Adds [cmd] at the back and returns the older queued commands with its code, which it replaces. */
    @Synchronized
    fun add(cmd: LightCommand): List<LightCommand> {
        val replaced = items.filter { it.code == cmd.code }
        items.removeAll { it.code == cmd.code }
        items.addLast(cmd)
        return replaced
    }

    @Synchronized
    fun poll(): LightCommand? = items.removeFirstOrNull()

    @Synchronized
    fun peek(): LightCommand? = items.firstOrNull()

    /** Puts a command back at the front (used to retry after a lost connection) unless a newer one replaced it. */
    @Synchronized
    fun pushFront(cmd: LightCommand): Boolean {
        if (items.any { it.code == cmd.code }) return false
        items.addFirst(cmd)
        return true
    }

    @Synchronized
    fun isEmpty(): Boolean = items.isEmpty()

    @Synchronized
    fun clear() = items.clear()

    @Synchronized
    fun snapshot(): List<LightCommand> = items.toList()
}
