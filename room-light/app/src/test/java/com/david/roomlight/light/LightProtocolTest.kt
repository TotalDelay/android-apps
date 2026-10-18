package com.david.roomlight.light

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LightProtocolTest {
    private fun hex(s: String): ByteArray =
        s.split(" ").filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()

    // The three checked examples from the brief.

    @Test fun powerOnFrame() {
        assertArrayEquals(hex("55 AA 01 08 05 01 F1"), LightCommand.power(true).frame)
    }

    @Test fun brightness0x89Frame() {
        assertArrayEquals(hex("55 AA 01 08 01 89 6D"), LightCommand.brightness(0x89).frame)
    }

    @Test fun rgbRedFrame() {
        assertArrayEquals(hex("55 AA 03 08 02 FF 00 00 F4"), LightCommand.rgb(255, 0, 0).frame)
    }

    // Other frames seen in the snoop log.

    @Test fun getLedStatusFrame() {
        assertArrayEquals(hex("55 AA 01 08 15 06 DC"), LightCommand.getLedStatus().frame)
    }

    @Test fun emptyPayloadFrame() {
        assertArrayEquals(hex("55 AA 00 0B 0A EB"), LightProtocol.frame(0x0B0A))
    }

    @Test fun checksumMakesSumZero() {
        val f = LightCommand.rgb(0x92, 0xFF, 0x54).frame
        assertEquals(0, f.drop(2).sumOf { it.toInt() and 0xFF } % 256)
    }

    // Reply parsing and validation.

    @Test fun parsesLedStatusReply() {
        val reply = LightProtocol.parse(hex("55 AA 09 88 15 00 00 00 FF 00 FF 01 00 00 5B"))
        assertNotNull(reply)
        reply!!
        assertEquals(0x0815, reply.command)
        assertTrue(reply.isReply)
        assertEquals(9, reply.payload.size)
        val status = LightProtocol.parseLedStatus(reply)
        assertEquals(LightProtocol.LedStatus(power = true, brightness = 255), status)
    }

    @Test fun parsesVersionReply() {
        val reply = LightProtocol.parse(hex("55 AA 02 8B 01 02 13 5D"))!!
        assertEquals(0x0B01, reply.command)
        assertArrayEquals(hex("02 13"), reply.payload)
    }

    @Test fun parsesEmptyReply() {
        val reply = LightProtocol.parse(hex("55 AA 00 88 16 62"))!!
        assertEquals(0x0816, reply.command)
        assertEquals(0, reply.payload.size)
    }

    @Test fun sentFrameIsNotAReply() {
        val parsed = LightProtocol.parse(LightCommand.power(false).frame)!!
        assertFalse(parsed.isReply)
        assertEquals(0x0805, parsed.command)
    }

    @Test fun rejectsBadChecksum() {
        assertNull(LightProtocol.parse(hex("55 AA 02 8B 01 02 13 5E")))
    }

    @Test fun rejectsBadHeader() {
        assertNull(LightProtocol.parse(hex("55 AB 02 8B 01 02 13 5D")))
    }

    @Test fun rejectsWrongLength() {
        assertNull(LightProtocol.parse(hex("55 AA 03 8B 01 02 13 5C")))
        assertNull(LightProtocol.parse(hex("55 AA 00 88")))
        assertNull(LightProtocol.parse(null))
    }

    @Test fun ledStatusNeedsSevenBytes() {
        val short = LightProtocol.parse(LightProtocol.frame(0x8815, 0, 0, 0))!!
        assertNull(LightProtocol.parseLedStatus(short))
    }

    @Test fun ledStatusPowerOff() {
        val r = LightProtocol.parse(LightProtocol.frame(0x8815, 0, 0, 0, 0xFF, 0, 0x40, 0, 0, 0))!!
        assertEquals(LightProtocol.LedStatus(power = false, brightness = 0x40), LightProtocol.parseLedStatus(r))
    }

    // Queue coalescing.

    @Test fun queueDropsOlderValueOfSameCommand() {
        val q = CommandQueue()
        q.add(LightCommand.brightness(10))
        q.add(LightCommand.rgb(1, 2, 3))
        q.add(LightCommand.brightness(20))
        q.add(LightCommand.brightness(30))
        val left = q.snapshot()
        assertEquals(2, left.size)
        assertEquals(LightProtocol.CMD_RGB, left[0].code)
        assertArrayEquals(byteArrayOf(30), left[1].payload)
    }

    @Test fun pushFrontSkipsWhenNewerValueQueued() {
        val q = CommandQueue()
        q.add(LightCommand.brightness(30))
        q.pushFront(LightCommand.brightness(10))
        q.pushFront(LightCommand.power(true))
        assertEquals(LightProtocol.CMD_POWER, q.poll()!!.code)
        assertArrayEquals(byteArrayOf(30), q.poll()!!.payload)
        assertNull(q.poll())
    }

    @Test fun clampsAndValidatesValues() {
        assertArrayEquals(byteArrayOf(0xFF.toByte()), LightCommand.brightness(999).payload)
        assertArrayEquals(byteArrayOf(0), LightCommand.warmCool(-5).payload)
        try {
            LightCommand.whitePreset(7)
            throw AssertionError("preset 7 should be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }
}

class LightStateTest {
    @Test fun applyingCommandsUpdatesState() {
        val s = LightState()
            .applying(LightCommand.power(true))
            .applying(LightCommand.brightness(0x89))
            .applying(LightCommand.whitePreset(5))
            .applying(LightCommand.rgb(0x12, 0x34, 0x56))
            .applying(LightCommand.getLedStatus())
        assertEquals(LightState(power = true, brightness = 0x89, color = 0x123456, whitePreset = null), s)
        assertEquals(false, s.applying(LightCommand.power(false)).power)
    }
}
