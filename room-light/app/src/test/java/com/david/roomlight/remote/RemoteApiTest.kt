package com.david.roomlight.remote

import com.david.roomlight.data.ColorStore
import com.david.roomlight.data.Swatch
import com.david.roomlight.data.WhiteTone
import com.david.roomlight.light.ConnectionState
import com.david.roomlight.light.FailReason
import com.david.roomlight.light.LightCommand
import com.david.roomlight.light.LightProtocol
import com.david.roomlight.light.LightState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress

class RemoteApiTest {

    /** Records what the PC asked for and keeps a pretend state. */
    private class FakeLight : LightPort {
        var s = LightState(power = false, brightness = 120, color = 0x00FF00)
        var link: ConnectionState = ConnectionState.Idle
        var list: List<Swatch> = ColorStore.DEFAULTS
        val calls = ArrayList<String>()
        override fun state() = s
        override fun link() = link
        override fun swatches() = list
        override fun power(on: Boolean) { calls += "power $on"; s = s.copy(power = on) }
        override fun brightness(level: Int) { calls += "brightness $level"; s = s.copy(brightness = level) }
        override fun color(rgb: Int) { calls += "color %06X".format(rgb); s = s.copy(power = true, color = rgb, whitePreset = null) }
        override fun white(tone: WhiteTone) { calls += "white ${tone.key}"; s = s.copy(power = true, whitePreset = tone.preset) }
        var reachable = true
        var nextReply = ByteArray(0)
        val raws = ArrayList<LightCommand>()
        override fun raw(cmd: LightCommand): RawReply? {
            raws += cmd
            return if (reachable) RawReply(cmd.frame, nextReply) else null
        }
        override var autoPressOn = true
    }

    private val light = FakeLight()
    private val api = RemoteApi(light) { "ABCD2345" }

    private fun req(method: String, path: String, body: String = "", auth: String? = "Bearer ABCD2345"): HttpResponse {
        val text = buildString {
            append("$method $path HTTP/1.1\r\nHost: phone:8765\r\n")
            if (auth != null) append("Authorization: $auth\r\n")
            val bytes = body.toByteArray()
            if (bytes.isNotEmpty()) append("Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\n")
            append("\r\n")
            append(body)
        }
        return api.handle(HttpRequest.read(ByteArrayInputStream(text.toByteArray())))
    }

    private fun HttpResponse.obj() = JSONObject(json)

    // ------------------------------------------------------------ request parsing

    @Test
    fun parsesRequestLineHeadersAndBody() {
        val raw = "POST /color/?x=1 HTTP/1.1\r\nAuthorization: Bearer abc\r\nContent-Length: 17\r\n\r\n{\"hex\":\"#FF0000\"}extra"
        val r = HttpRequest.read(ByteArrayInputStream(raw.toByteArray()))
        assertEquals("POST", r.method)
        assertEquals("/color", r.path)
        assertEquals("Bearer abc", r.header("authorization"))
        assertEquals("{\"hex\":\"#FF0000\"}", r.body)
    }

    @Test
    fun acceptsBareLineFeeds() {
        val r = HttpRequest.read(ByteArrayInputStream("GET /ping HTTP/1.0\nX: y\n\n".toByteArray()))
        assertEquals("/ping", r.path)
        assertEquals("y", r.header("X"))
        assertEquals("", r.body)
    }

    @Test(expected = BadRequest::class)
    fun rejectsGarbage() {
        HttpRequest.read(ByteArrayInputStream("hello\r\n\r\n".toByteArray()))
    }

    @Test(expected = BadRequest::class)
    fun rejectsHugeBody() {
        HttpRequest.read(ByteArrayInputStream("POST /color HTTP/1.1\r\nContent-Length: 999999\r\n\r\n".toByteArray()))
    }

    @Test
    fun responseHasJsonHeaders() {
        val out = ByteArrayOutputStream()
        HttpResponse(401, "{\"error\":\"x\"}").write(out)
        val text = out.toString("UTF-8")
        assertTrue(text.startsWith("HTTP/1.1 401 Unauthorized\r\n"))
        assertTrue(text.contains("Content-Type: application/json\r\n"))
        assertTrue(text.contains("Content-Length: 13\r\n"))
        assertTrue(text.endsWith("\r\n\r\n{\"error\":\"x\"}"))
    }

    // ------------------------------------------------------------ code check

    @Test
    fun missingOrWrongCodeIs401() {
        assertEquals(401, req("GET", "/ping", auth = null).status)
        assertEquals(401, req("GET", "/ping", auth = "Bearer WRONG234").status)
        assertEquals(401, req("GET", "/ping", auth = "Basic ABCD2345").status)
        assertEquals(401, req("GET", "/nothing", auth = null).status)
        assertEquals(401, req("POST", "/power", "{\"on\":true}", auth = "Bearer ABCD234").status)
        assertTrue(light.calls.isEmpty())
    }

    @Test
    fun codeIgnoresCaseAndSpaces() {
        assertTrue(PairingCode.matches("Bearer ABCD2345", "ABCD2345"))
        assertTrue(PairingCode.matches("bearer abcd2345", "ABCD2345"))
        assertTrue(PairingCode.matches("Bearer ABCD 2345", "ABCD2345"))
        assertTrue(PairingCode.matches("Bearer ABCD-2345 ", "ABCD2345"))
        assertFalse(PairingCode.matches("Bearer ABCD2346", "ABCD2345"))
        assertFalse(PairingCode.matches("Bearer", "ABCD2345"))
        assertFalse(PairingCode.matches("ABCD2345", "ABCD2345"))
        assertFalse(PairingCode.matches("Bearer ABCD2345", null))
        assertFalse(PairingCode.matches("Bearer ", ""))
    }

    @Test
    fun generatedCodesAreEightClearCharacters() {
        val codes = (1..500).map { PairingCode.generate() }
        codes.forEach { c ->
            assertEquals(8, c.length)
            assertTrue(c, c.all { it in PairingCode.ALPHABET })
        }
        assertTrue(codes.toSet().size > 490)
        "0O1lI".forEach { assertFalse(PairingCode.ALPHABET.contains(it)) }
    }

    // ------------------------------------------------------------ address filter

    private fun ip(s: String) = InetAddress.getByName(s)

    @Test
    fun onlyTailscaleAndLoopbackAllowed() {
        listOf("100.64.0.1", "100.100.1.2", "100.127.255.255", "127.0.0.1", "::1",
            "fd7a:115c:a1e0::1", "fd7a:115c:a1e0:ab12:4843:cd96:6258:b240", "::ffff:100.101.102.103")
            .forEach { assertTrue(it, AddressFilter.allowed(ip(it))) }
        listOf("100.63.255.255", "100.128.0.0", "192.168.1.20", "10.0.0.5", "8.8.8.8", "0.0.0.0",
            "fd7a:115c:a1e1::1", "fe80::1", "2001:db8::1", "::ffff:192.168.1.20")
            .forEach { assertFalse(it, AddressFilter.allowed(ip(it))) }
        assertFalse(AddressFilter.allowed(null))
    }

    // ------------------------------------------------------------ endpoints

    @Test
    fun ping() {
        val r = req("GET", "/ping")
        assertEquals(200, r.status)
        assertEquals("room-light", r.obj().getString("app"))
        assertEquals(1, r.obj().getInt("version"))
    }

    @Test
    fun stateInColourMode() {
        light.link = ConnectionState.Connected(500)
        val o = req("GET", "/state").obj()
        assertEquals(false, o.get("on"))
        assertEquals(120, o.getInt("brightness"))
        assertEquals("color", o.getString("mode"))
        assertEquals("#00FF00", o.getString("color"))
        assertEquals("connected", o.getString("link"))
    }

    @Test
    fun stateInWhiteModeUsesWhiteBrightness() {
        light.s = LightState(power = true, brightness = 50, color = 0xFF0000, whitePreset = 3, whiteBrightness = 200)
        val o = RemoteApi.stateJson(light.s, ConnectionState.Failed(FailReason.NOT_FOUND))
        assertEquals("white", o.getString("mode"))
        assertEquals(200, o.getInt("brightness"))
        assertTrue(o.isNull("color"))
        assertEquals("failed", o.getString("link"))
    }

    @Test
    fun unknownStateIsNull() {
        val o = RemoteApi.stateJson(LightState(), ConnectionState.Searching)
        listOf("on", "brightness", "mode", "color").forEach { assertTrue(it, o.has(it) && o.isNull(it)) }
        assertEquals("searching", o.getString("link"))
        assertEquals("resting", RemoteApi.linkName(ConnectionState.Idle))
        assertEquals("connecting", RemoteApi.linkName(ConnectionState.Connecting))
    }

    @Test
    fun favoritesTakeTopEightColoursAndSkipWhites() {
        light.list = listOf(Swatch.White(WhiteTone.NEUTRAL)) +
            (1..10).map { Swatch.Rgb(it * 0x10) } + Swatch.White(WhiteTone.WARM)
        val o = req("GET", "/favorites").obj()
        val colors = o.getJSONArray("colors")
        assertEquals(8, colors.length())
        assertEquals("#000010", colors.getJSONObject(0).getString("hex"))
        assertEquals("Colour #000010", colors.getJSONObject(0).getString("name"))
        assertEquals("#000080", colors.getJSONObject(7).getString("hex"))
        val whites = o.getJSONArray("whites")
        assertEquals(2, whites.length())
        assertEquals("warm", whites.getJSONObject(0).getString("id"))
        assertEquals("Warm white", whites.getJSONObject(0).getString("name"))
        assertEquals("cool", whites.getJSONObject(1).getString("id"))
        assertEquals("Cool white", whites.getJSONObject(1).getString("name"))
    }

    @Test
    fun favoritesWithDefaultList() {
        val colors = RemoteApi.favoritesJson(ColorStore.DEFAULTS).getJSONArray("colors")
        assertEquals(
            listOf("#FF0000", "#FFFF00", "#00FF00", "#00FFFF", "#0000FF", "#FF00FF"),
            (0 until colors.length()).map { colors.getJSONObject(it).getString("hex") },
        )
    }

    @Test
    fun warmAndCoolAreTheAppsWhitePresets() {
        assertEquals(WhiteTone.WARM, RemoteApi.WHITES["warm"])
        assertEquals(WhiteTone.COOL, RemoteApi.WHITES["cool"])
        req("POST", "/white", "{\"id\":\"cool\"}")
        req("POST", "/white", "{\"id\":\"warm\"}")
        assertEquals(listOf("white cool", "white warm"), light.calls)
    }

    @Test
    fun commandsReturnTheNewState() {
        var o = req("POST", "/power", "{\"on\":true}").obj()
        assertEquals(true, o.get("on"))
        o = req("POST", "/brightness", "{\"level\":42}").obj()
        assertEquals(42, o.getInt("brightness"))
        o = req("POST", "/color", "{\"hex\":\"#12abEF\"}").obj()
        assertEquals("#12ABEF", o.getString("color"))
        o = req("POST", "/white", "{\"id\":\"warm\"}").obj()
        assertEquals("white", o.getString("mode"))
        assertEquals(listOf("power true", "brightness 42", "color 12ABEF", "white warm"), light.calls)
    }

    @Test
    fun badInputIs400() {
        val bad = listOf(
            "/power" to "", "/power" to "{\"on\":\"yes\"}", "/power" to "[true]", "/power" to "not json",
            "/brightness" to "{\"level\":0}", "/brightness" to "{\"level\":256}", "/brightness" to "{\"level\":\"5\"}",
            "/brightness" to "{\"level\":5.5}", "/brightness" to "{}",
            "/color" to "{\"hex\":\"red\"}", "/color" to "{\"hex\":\"#FFF\"}", "/color" to "{\"hex\":12}",
            "/white" to "{\"id\":\"neutral\"}", "/white" to "{}",
        )
        bad.forEach { (path, body) ->
            val r = req("POST", path, body)
            assertEquals("$path $body", 400, r.status)
            assertTrue(r.obj().getString("error").isNotEmpty())
        }
        assertTrue(light.calls.isEmpty())
        // Edge values that are fine.
        assertEquals(200, req("POST", "/brightness", "{\"level\":1}").status)
        assertEquals(200, req("POST", "/brightness", "{\"level\":255.0}").status)
        assertEquals(200, req("POST", "/color", "{\"hex\":\"00ff00\"}").status)
    }

    @Test
    fun wrongMethodAndUnknownPath() {
        assertEquals(405, req("GET", "/power").status)
        assertEquals(405, req("POST", "/state").status)
        assertEquals(404, req("GET", "/nope").status)
    }

    // ------------------------------------------------------------ test-only debug commands

    @Test
    fun rawCommandBytesAreFramed() {
        val r = req("POST", "/debug/raw", "{\"hex\":\"08 02 ff 00 00 80\"}")
        assertEquals(200, r.status)
        val cmd = light.raws.single()
        assertEquals(0x0802, cmd.code)
        assertEquals("55 AA 04 08 02 FF 00 00 80 73", r.obj().getString("sent"))
        assertEquals("", r.obj().getString("reply"))
        assertTrue(r.obj().isNull("parsed"))
        // Nothing else was done to the light.
        assertTrue(light.calls.isEmpty())
    }

    @Test
    fun wholeFrameIsSentExactly() {
        // A deliberately wrong checksum must go out unchanged.
        val r = req("POST", "/debug/raw", "{\"hex\":\"55AA030802FF000000\"}")
        assertEquals(200, r.status)
        assertEquals("55 AA 03 08 02 FF 00 00 00", r.obj().getString("sent"))
        assertEquals(0x0802, light.raws.single().code)
    }

    @Test
    fun statusReplyIsExplained() {
        light.nextReply = LightProtocol.frame(0x8815, 0x00, 0x00, 0x00, 0xFF, 0x00, 0x40, 0x01, 0x00, 0x00)
        val r = req("POST", "/debug/raw", "{\"hex\":\"0815 06\"}").obj()
        assertEquals("55 AA 09 88 15 00 00 00 FF 00 40 01 00 00 1A", r.getString("reply"))
        val parsed = r.getJSONObject("parsed")
        assertEquals("0815", parsed.getString("cmd"))
        assertTrue(parsed.getBoolean("isReply"))
        val status = r.getJSONObject("status")
        assertEquals(0x40, status.getInt("brightness"))
        assertTrue(status.getBoolean("on"))
        assertEquals("#0000FF", status.getString("rgb"))
    }

    @Test
    fun rawWhenLightUnreachableIs503() {
        light.reachable = false
        assertEquals(503, req("POST", "/debug/raw", "{\"hex\":\"0805 01\"}").status)
    }

    @Test
    fun rawBadInputIs400() {
        listOf("{}", "{\"hex\":\"\"}", "{\"hex\":\"08\"}", "{\"hex\":\"0802F\"}", "{\"hex\":\"zz00\"}",
            "{\"hex\":\"55AA01\"}", "{\"hex\":5}", "not json").forEach {
            assertEquals(it, 400, req("POST", "/debug/raw", it).status)
        }
        assertTrue(light.raws.isEmpty())
    }

    @Test
    fun debugNeedsTheCode() {
        assertEquals(401, req("POST", "/debug/raw", "{\"hex\":\"0805 01\"}", auth = null).status)
        assertEquals(401, req("POST", "/debug/autopress", "{\"on\":false}", auth = "Bearer WRONG234").status)
        assertTrue(light.raws.isEmpty())
        assertTrue(light.autoPressOn)
        assertEquals(405, req("GET", "/debug/raw").status)
    }

    @Test
    fun autoPressSwitch() {
        assertTrue(req("GET", "/debug/autopress").obj().getBoolean("on"))
        assertFalse(req("POST", "/debug/autopress", "{\"on\":false}").obj().getBoolean("on"))
        assertFalse(light.autoPressOn)
        assertEquals(400, req("POST", "/debug/autopress", "{\"on\":\"yes\"}").status)
        assertFalse(light.autoPressOn)
        assertTrue(req("POST", "/debug/autopress", "{\"on\":true}").obj().getBoolean("on"))
        assertTrue(light.autoPressOn)
    }

    @Test
    fun rawCommandParsing() {
        assertNull(LightCommand.raw(byteArrayOf(0x08)))
        assertNull(LightCommand.raw(byteArrayOf(0x55, 0xAA.toByte(), 0x01)))
        val bare = LightCommand.raw(byteArrayOf(0x08, 0x01, 0x40))!!
        assertEquals(LightCommand.brightness(0x40).frame.toList(), bare.frame.toList())
        val noPayload = LightCommand.raw(byteArrayOf(0x0B, 0x0A))!!
        assertEquals("55 AA 00 0B 0A EB", RemoteApi.rawJson(RawReply(noPayload.frame, ByteArray(0))).getString("sent"))
        assertEquals(listOf<Byte>(1, 2), RemoteApi.bytesOf("01:02")!!.toList())
        assertEquals(listOf<Byte>(1, 2), RemoteApi.bytesOf("0x01-02")!!.toList())
    }
}
