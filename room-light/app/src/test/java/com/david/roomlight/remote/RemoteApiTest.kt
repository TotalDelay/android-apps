package com.david.roomlight.remote

import com.david.roomlight.data.ColorStore
import com.david.roomlight.data.Swatch
import com.david.roomlight.data.WhiteTone
import com.david.roomlight.light.ConnectionState
import com.david.roomlight.light.FailReason
import com.david.roomlight.light.LightState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
