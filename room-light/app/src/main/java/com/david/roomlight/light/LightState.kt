package com.david.roomlight.light

/** Where the connection to the light stands. */
sealed interface ConnectionState {
    /** Not connected right now; the next command connects again quietly. */
    data object Idle : ConnectionState
    /** Scanning for the light because a direct connect did not work. */
    data object Searching : ConnectionState
    data object Connecting : ConnectionState
    /** Connected; [connectMs] is how long the last connect took. */
    data class Connected(val connectMs: Long) : ConnectionState
    data class Failed(val reason: FailReason) : ConnectionState
}

enum class FailReason { NOT_FOUND, BLUETOOTH_OFF, NO_PERMISSION, NO_BLUETOOTH, ERROR }

/**
 * What we know about the light. Null means unknown. Values are updated as soon as a
 * command is queued (so the screen reacts instantly) and corrected by the light's
 * status reply after each connect.
 */
data class LightState(
    val power: Boolean? = null,
    /** 0..255, colour-mode brightness. */
    val brightness: Int? = null,
    /** Last colour sent, as 0xRRGGBB. */
    val color: Int? = null,
    /** Last white preset sent (1..6). */
    val whitePreset: Int? = null,
    val whiteBrightness: Int? = null,
    val warmCool: Int? = null,
)

/** The state after [cmd] took effect (commands that don't change what we track leave it as is). */
fun LightState.applying(cmd: LightCommand): LightState {
    fun b(i: Int) = cmd.payload.getOrNull(i)?.toInt()?.and(0xFF)
    return when (cmd.code) {
        LightProtocol.CMD_POWER -> b(0)?.let { copy(power = it != 0) } ?: this
        LightProtocol.CMD_BRIGHTNESS -> copy(brightness = b(0) ?: brightness)
        LightProtocol.CMD_RGB -> if (cmd.payload.size == 3) {
            copy(color = (b(0)!! shl 16) or (b(1)!! shl 8) or b(2)!!, whitePreset = null)
        } else this
        LightProtocol.CMD_WHITE_PRESET -> copy(whitePreset = b(0) ?: whitePreset)
        LightProtocol.CMD_WHITE_BRIGHTNESS -> copy(whiteBrightness = b(0) ?: whiteBrightness)
        LightProtocol.CMD_WARM_COOL -> copy(warmCool = b(0) ?: warmCool)
        else -> this
    }
}
