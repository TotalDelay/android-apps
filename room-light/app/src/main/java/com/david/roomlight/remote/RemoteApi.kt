package com.david.roomlight.remote

import com.david.roomlight.data.Swatch
import com.david.roomlight.data.WhiteTone
import com.david.roomlight.light.ConnectionState
import com.david.roomlight.light.LightCommand
import com.david.roomlight.light.LightProtocol
import com.david.roomlight.light.LightState
import com.david.roomlight.light.toHex
import com.david.roomlight.ui.label
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the PC control server can do with the light. The app implements it with the
 * same [com.david.roomlight.light.LightController] calls its own buttons use.
 */
interface LightPort {
    fun state(): LightState
    fun link(): ConnectionState
    fun swatches(): List<Swatch>
    fun power(on: Boolean)
    /** Like the brightness slider: the brightness command for the mode the light is in. */
    fun brightness(level: Int)
    /** 0xRRGGBB; switches the light on first, like tapping a colour in the app. */
    fun color(rgb: Int)
    /** Switches the light on first, like tapping a white in the app. */
    fun white(tone: WhiteTone)

    /**
     * Test-only ("/debug/raw"): writes [cmd] through the normal queue without any
     * brightness press, then reads the light's reply. Null when the light was not reached.
     */
    fun raw(cmd: LightCommand): RawReply?

    /** Test-only ("/debug/autopress"): whether colours are followed by brightness presses. */
    var autoPressOn: Boolean
}

/** The frame written to the light and what its reply characteristic held afterwards (often empty). */
class RawReply(val sent: ByteArray, val reply: ByteArray)

/**
 * The PC control contract (JSON over HTTP, port 8765). Every request needs
 * `Authorization: Bearer <pairing code>`; see the project notes for the full list.
 * Pure Kotlin so it can be tested without a phone.
 */
class RemoteApi(private val light: LightPort, private val code: () -> String?) {

    companion object {
        const val PORT = 8765
        const val VERSION = 1
        const val MAX_FAVORITES = 8

        /** The PC's "warm" and "cool" are the app's own warm and cool white presets. */
        val WHITES = linkedMapOf("warm" to WhiteTone.WARM, "cool" to WhiteTone.COOL)

        private val HEX = Regex("^#?([0-9A-Fa-f]{6})$")

        /** Hex bytes for "/debug/raw"; spaces, colons and dashes between bytes are ignored. Null if not hex. */
        fun bytesOf(text: String): ByteArray? {
            val clean = text.replace(Regex("[\\s:-]"), "").removePrefix("0x").removePrefix("0X")
            if (clean.isEmpty() || clean.length % 2 != 0 || !clean.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
            return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }

        /** The answer to "/debug/raw": both frames as hex, plus what the reply means when it is a status. */
        fun rawJson(r: RawReply): JSONObject {
            val json = JSONObject().put("sent", r.sent.toHex()).put("reply", r.reply.toHex())
            val parsed = LightProtocol.parse(r.reply)
            if (parsed == null) {
                json.put("parsed", JSONObject.NULL)
                return json
            }
            json.put("parsed", JSONObject()
                .put("cmd", "%04X".format(parsed.command))
                .put("isReply", parsed.isReply)
                .put("payload", parsed.payload.toHex()))
            if (parsed.command == LightProtocol.CMD_GET_LED_STATUS && parsed.payload.size >= 7) {
                fun b(i: Int) = parsed.byte(i)!!
                json.put("status", JSONObject()
                    .put("on", b(6) != 0)
                    .put("brightness", b(5))
                    .put("rgb", "#%02X%02X%02X".format(b(1), b(2), b(3))))
            }
            return json
        }

        fun linkName(c: ConnectionState): String = when (c) {
            ConnectionState.Idle -> "resting"
            ConnectionState.Searching -> "searching"
            ConnectionState.Connecting -> "connecting"
            is ConnectionState.Connected -> "connected"
            is ConnectionState.Failed -> "failed"
        }

        fun hexOf(rgb: Int) = "#%06X".format(rgb and 0xFFFFFF)

        fun stateJson(s: LightState, link: ConnectionState): JSONObject {
            val white = s.whitePreset != null
            val mode = when {
                white -> "white"
                s.color != null -> "color"
                else -> null
            }
            // The level the app's brightness slider shows for this mode.
            val brightness = if (white) s.whiteBrightness ?: s.brightness else s.brightness
            return JSONObject()
                .put("on", s.power ?: JSONObject.NULL)
                .put("brightness", brightness ?: JSONObject.NULL)
                .put("mode", mode ?: JSONObject.NULL)
                .put("color", if (mode == "color") hexOf(s.color!!) else JSONObject.NULL)
                .put("link", linkName(link))
        }

        /** Up to 8 colours from the top of the app's list (whites skipped), plus warm and cool white. */
        fun favoritesJson(swatches: List<Swatch>): JSONObject {
            val colors = JSONArray()
            swatches.filterIsInstance<Swatch.Rgb>().take(MAX_FAVORITES).forEach {
                colors.put(JSONObject().put("name", it.label()).put("hex", hexOf(it.rgb)))
            }
            val whites = JSONArray()
            WHITES.forEach { (id, tone) -> whites.put(JSONObject().put("name", tone.label).put("id", id)) }
            return JSONObject().put("colors", colors).put("whites", whites)
        }

        private fun error(status: Int, message: String) =
            HttpResponse(status, JSONObject().put("error", message).toString())
    }

    /** Answers one request that already passed the address check. */
    fun handle(req: HttpRequest): HttpResponse {
        if (!PairingCode.matches(req.header("Authorization"), code())) return error(401, "wrong or missing code")

        val get = req.method == "GET"
        val post = req.method == "POST"
        return when (req.path) {
            "/ping" -> if (get) ok(JSONObject().put("app", "room-light").put("version", VERSION)) else notAllowed()
            "/state" -> if (get) ok(state()) else notAllowed()
            "/favorites" -> if (get) ok(favoritesJson(light.swatches())) else notAllowed()
            "/power", "/brightness", "/color", "/white" -> if (post) command(req) else notAllowed()
            "/debug/raw" -> if (post) debugRaw(req) else notAllowed()
            "/debug/autopress" -> when {
                get -> ok(JSONObject().put("on", light.autoPressOn))
                post -> debugAutoPress(req)
                else -> notAllowed()
            }
            else -> error(404, "unknown path ${req.path}")
        }
    }

    private fun command(req: HttpRequest): HttpResponse {
        val body = try {
            JSONObject(req.body.ifBlank { "{}" })
        } catch (e: Exception) {
            return error(400, "body must be a JSON object")
        }
        when (req.path) {
            "/power" -> {
                val on = body.opt("on") as? Boolean ?: return error(400, "\"on\" must be true or false")
                light.power(on)
            }
            "/brightness" -> {
                val level = intOf(body.opt("level"))
                if (level == null || level !in 1..255) return error(400, "\"level\" must be a whole number from 1 to 255")
                light.brightness(level)
            }
            "/color" -> {
                val hex = (body.opt("hex") as? String)?.let { HEX.find(it.trim()) }
                    ?: return error(400, "\"hex\" must look like #RRGGBB")
                light.color(hex.groupValues[1].toInt(16))
            }
            "/white" -> {
                val tone = WHITES[body.opt("id") as? String]
                    ?: return error(400, "\"id\" must be \"warm\" or \"cool\"")
                light.white(tone)
            }
        }
        return ok(state())
    }

    private fun bodyOf(req: HttpRequest): JSONObject? = try {
        JSONObject(req.body.ifBlank { "{}" })
    } catch (e: Exception) {
        null
    }

    /** Test-only: one command (or whole frame) straight to the light; answers with its reply. */
    private fun debugRaw(req: HttpRequest): HttpResponse {
        val body = bodyOf(req) ?: return error(400, "body must be a JSON object")
        val cmd = (body.opt("hex") as? String)?.let { bytesOf(it) }?.let { LightCommand.raw(it) }
            ?: return error(400, "\"hex\" must be command and payload bytes (08 02 FF 00 00) or a whole frame (55 AA ...)")
        val result = light.raw(cmd) ?: return error(503, "the light could not be reached")
        return ok(rawJson(result))
    }

    private fun debugAutoPress(req: HttpRequest): HttpResponse {
        val body = bodyOf(req) ?: return error(400, "body must be a JSON object")
        val on = body.opt("on") as? Boolean ?: return error(400, "\"on\" must be true or false")
        light.autoPressOn = on
        return ok(JSONObject().put("on", light.autoPressOn))
    }

    /** A JSON number that is a whole number (5 or 5.0), else null. */
    private fun intOf(v: Any?): Int? = when (v) {
        is Int -> v
        is Long -> if (v in Int.MIN_VALUE..Int.MAX_VALUE) v.toInt() else null
        is Number -> v.toDouble().let { d -> if (d == Math.floor(d) && !d.isInfinite() && kotlin.math.abs(d) < 1e9) d.toInt() else null }
        else -> null
    }

    private fun state() = stateJson(light.state(), light.link())

    private fun ok(json: JSONObject) = HttpResponse(200, json.toString())

    private fun notAllowed() = error(405, "method not allowed")
}
