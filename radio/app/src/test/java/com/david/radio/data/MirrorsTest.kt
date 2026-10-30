package com.david.radio.data

import org.junit.Assert.*
import org.junit.Test
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class MirrorsTest {
    private val a = "https://all.api.radio-browser.info"
    private val d1 = "https://de1.api.radio-browser.info"
    private val d2 = "https://de2.api.radio-browser.info"
    private val n1 = "https://nl1.api.radio-browser.info"
    private var now = 1_000_000L
    private fun m() = Mirrors(listOf(a, d1, d2, n1)) { now }

    @Test fun firstServerThatAnswersWins() {
        val m = m(); val asked = ArrayList<String>()
        val r = m.first(25_000) { h -> asked += h; if (h == d2) "ok:$h" else throw BadAnswer("answered 503") }
        assertEquals("ok:$d2", r)
        assertEquals(listOf(a, d1, d2), asked)
    }

    @Test fun serverThatAnsweredIsAskedFirstNextTime() {
        val m = m()
        m.first(25_000) { h -> if (h == d2) "ok" else throw BadAnswer("answered 503") }
        assertEquals(d2, m.candidates().first())
    }

    @Test fun failedServersRestAndGoLastThenComeBack() {
        val m = m()
        m.failed(a); now += 1000; m.failed(d1)
        assertEquals(listOf(d2, n1, a, d1), m.candidates())
        now += Mirrors.REST_MS + 1
        assertEquals(listOf(a, d1, d2, n1), m.candidates())
    }

    @Test fun restingServersAreStillTriedWhenNothingElseWorks() {
        val m = m()
        listOf(a, d1, d2).forEach(m::failed)
        val r = m.first(25_000) { h -> if (h == a) "ok" else throw BadAnswer("answered 503") }
        assertEquals("ok", r)
    }

    @Test fun deadlineStopsTheTriesButAlwaysTriesOne() {
        val m = m(); val asked = ArrayList<String>()
        val e = try { m.first(10_000) { h -> asked += h; now += 6_000; throw SocketTimeoutException("timeout") }; null } catch (e: DirectoryUnavailable) { e }
        assertNotNull(e)
        assertEquals(listOf(a, d1), asked)
        assertTrue(e!!.message!!.contains("2 of its 4 servers"))
    }

    @Test fun deadDirectoryGivesAClearMessageNotNoInternet() {
        // What the directory did on 30 Oct 2026: 503 "no available server", dropped connections, retired names.
        val m = m()
        val e = try {
            m.first(25_000) { h -> when (h) { a -> throw BadAnswer("answered 503"); d1 -> throw SSLHandshakeException("Connection reset by peer"); n1 -> throw NameNotFound("nl1"); else -> throw BadAnswer("answered 503") } }
            null
        } catch (e: DirectoryUnavailable) { e }!!
        assertFalse(e.noInternet)
        assertTrue(e.message!!, e.message!!.contains("radio-browser.info") && e.message!!.contains("all 4"))
        assertTrue(e.message!!, e.message!!.contains("answered 503") && e.message!!.contains("connection dropped"))
        assertFalse(e.message!!, e.message!!.contains("nl1"))
    }

    @Test fun noNetworkAnywhereSaysNoInternet() {
        val m = m()
        val e = try { m.first(25_000) { h -> if (h == a) throw NoRouteToHostException("x") else throw UnknownHostException(h) }; null } catch (e: DirectoryUnavailable) { e }!!
        assertTrue(e.noInternet)
        assertTrue(e.message!!.startsWith("No internet connection"))
    }

    @Test fun oneServerAnsweringWithAnErrorMeansInternetWorks() {
        val m = m()
        val e = try { m.first(25_000) { h -> if (h == d2) throw ConnectException("Failed to connect") else throw UnknownHostException(h) }; null } catch (e: DirectoryUnavailable) { e }!!
        assertFalse(e.noInternet)
    }

    @Test fun directoryServerListIsMergedWithFixedNamesLast() {
        val m = m()
        m.first(25_000) { h -> if (h == d2) "ok" else throw BadAnswer("answered 503") }
        assertTrue(m.wantsList())
        m.listed(listOf("fi1.api.radio-browser.info", "de2.api.radio-browser.info.", "evil.example.com", "", "fi1.api.radio-browser.info"))
        assertFalse(m.wantsList())
        // the one that answered stays first, then the listed ones, then the remaining fixed names
        assertEquals(listOf(d2, "https://fi1.api.radio-browser.info", a, d1, n1), m.hosts())
        now += Mirrors.LIST_MS + 1
        assertTrue(m.wantsList())
    }

    @Test fun emptyServerListKeepsTheOrder() {
        val m = m()
        m.listed(emptyList())
        assertEquals(listOf(a, d1, d2, n1), m.hosts())
    }

    @Test fun bootstrapListStartsWithTheRoundRobinName() {
        assertEquals(a, RadioBrowser.fixed.first())
        assertTrue(RadioBrowser.fixed.size >= 4)
        assertTrue(RadioBrowser.fixed.all { it.startsWith("https://") && it.endsWith(".api.radio-browser.info") })
    }
}
