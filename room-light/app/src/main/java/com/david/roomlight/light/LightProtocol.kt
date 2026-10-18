package com.david.roomlight.light

import java.util.UUID

/**
 * The light's wire protocol (see ~/light-control/BRIEF.md). Pure Kotlin, no Android
 * dependencies, so it is covered by plain unit tests.
 *
 * Frame: 55 AA LEN CMD_HI CMD_LO PAYLOAD... CHK
 *  - LEN counts payload bytes only.
 *  - CHK makes the sum of every byte after 55 AA (CHK included) 0 mod 256.
 */
object LightProtocol {
    const val DEFAULT_ADDRESS = "D0:3D:C0:C8:99:D0"

    val SERVICE_UUID: UUID = UUID.fromString("0000a032-0000-1000-8000-00805f9b34fb")
    /** Commands are written here (write with response). */
    val WRITE_UUID: UUID = UUID.fromString("0000a040-0000-1000-8000-00805f9b34fb")
    /** The reply to the last command is read here. */
    val READ_UUID: UUID = UUID.fromString("0000a041-0000-1000-8000-00805f9b34fb")
    /** Notifications (enabled once after connect, like iLink does). */
    val NOTIFY_UUID: UUID = UUID.fromString("0000a042-0000-1000-8000-00805f9b34fb")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Command codes.
    const val CMD_SELECT_MODE = 0x0102
    const val CMD_BRIGHTNESS = 0x0801
    const val CMD_RGB = 0x0802
    const val CMD_POWER = 0x0805
    const val CMD_SCENE = 0x0806
    const val CMD_WARM_COOL = 0x0807
    const val CMD_WHITE_BRIGHTNESS = 0x0808
    const val CMD_WHITE_PRESET = 0x0809
    const val CMD_GET_LED_STATUS = 0x0815

    /** Reply commands have this bit set (0x0805 is answered as 0x8805). */
    const val REPLY_BIT = 0x8000

    /** Builds a complete frame for [cmd] with [payload]. */
    fun frame(cmd: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        require(cmd in 0..0xFFFF) { "command out of range" }
        require(payload.size <= 0xFF) { "payload too long" }
        val out = ByteArray(payload.size + 6)
        out[0] = 0x55
        out[1] = 0xAA.toByte()
        out[2] = payload.size.toByte()
        out[3] = (cmd shr 8).toByte()
        out[4] = (cmd and 0xFF).toByte()
        payload.copyInto(out, 5)
        var sum = 0
        for (i in 2 until out.size - 1) sum += out[i].toInt() and 0xFF
        out[out.size - 1] = ((256 - (sum and 0xFF)) and 0xFF).toByte()
        return out
    }

    fun frame(cmd: Int, vararg payload: Int): ByteArray =
        frame(cmd, ByteArray(payload.size) { payload[it].toByte() })

    /** A validated frame received from the light. [command] has the reply bit removed. */
    class Reply(val command: Int, val isReply: Boolean, val payload: ByteArray) {
        fun byte(i: Int): Int? = if (i in payload.indices) payload[i].toInt() and 0xFF else null
        override fun toString(): String =
            "Reply(cmd=%04X reply=%s payload=%s)".format(command, isReply, payload.toHex())
    }

    /**
     * Validates a frame the way iLink does (length >= 6, header 55 AA,
     * LEN == total - 6, checksum ok) and returns it, or null if it is not valid.
     */
    fun parse(data: ByteArray?): Reply? {
        if (data == null || data.size < 6) return null
        if (data[0] != 0x55.toByte() || data[1] != 0xAA.toByte()) return null
        val len = data[2].toInt() and 0xFF
        if (len != data.size - 6) return null
        var sum = 0
        for (i in 2 until data.size) sum += data[i].toInt() and 0xFF
        if (sum and 0xFF != 0) return null
        val raw = ((data[3].toInt() and 0xFF) shl 8) or (data[4].toInt() and 0xFF)
        return Reply(
            command = raw and 0x7FFF,
            isReply = raw and REPLY_BIT != 0,
            payload = data.copyOfRange(5, 5 + len),
        )
    }

    /** Power and brightness from a GET_LED_STATUS reply (payload[5] / payload[6]). */
    data class LedStatus(val power: Boolean, val brightness: Int)

    fun parseLedStatus(reply: Reply): LedStatus? {
        if (reply.command != CMD_GET_LED_STATUS) return null
        val brightness = reply.byte(5) ?: return null
        val power = reply.byte(6) ?: return null
        return LedStatus(power = power != 0, brightness = brightness)
    }
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
