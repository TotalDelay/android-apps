package com.david.radioonline.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServersTest {
    @Test fun fallsBackToNextServer() {
        val tried = mutableListOf<String>()
        val s = Servers(listOf("a", "b", "c")) { h, _ ->
            tried += h
            when (h) { "a" -> throw java.io.IOException("down"); "b" -> "<html>login</html>"; else -> "[]" }
        }
        assertEquals("[]", s.get("/x"))
        assertEquals(listOf("a", "b", "c"), tried)
        assertEquals("c", s.lastGood)
    }

    @Test fun lastGoodServerIsTriedFirst() {
        var down = setOf("a")
        val tried = mutableListOf<String>()
        val s = Servers(listOf("a", "b")) { h, _ -> tried += h; if (h in down) throw java.io.IOException(); "[]" }
        s.get("/x"); tried.clear(); down = emptySet()
        s.get("/y")
        assertEquals(listOf("b"), tried)
    }

    @Test fun allDownThrows() {
        val s = Servers(listOf("a", "b")) { _, _ -> throw java.net.UnknownHostException() }
        try { s.get("/x"); fail() } catch (e: Servers.NoServerException) { assertTrue(e.cause is java.net.UnknownHostException) }
    }

    @Test fun defaultOrder() {
        assertEquals("all.api.radio-browser.info", Servers.DEFAULT_HOSTS.first())
        assertEquals(6, Servers.DEFAULT_HOSTS.size)
    }
}
