package com.david.radio.data

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class StoreTest {
    private class Fake {
        val m = HashMap<String, Any?>()
        val prefs: SharedPreferences = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, a ->
            when (method.name) {
                "getString" -> m[a[0] as String] ?: a[1]
                "contains" -> m.containsKey(a[0])
                "getBoolean" -> m[a[0] as String] ?: a[1]
                "edit" -> editor()
                else -> null
            }
        } as SharedPreferences
        private fun editor(): Any {
            val e = arrayOfNulls<Any>(1)
            e[0] = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, a ->
                when (method.name) { "putString", "putBoolean" -> m[a[0] as String] = a[1]; "remove" -> m.remove(a[0]) }
                e[0]
            }
            return e[0]!!
        }
    }

    private fun st(n: Int) = Station.list(org.json.JSONArray().put(org.json.JSONObject().put("stationuuid", "u$n").put("name", "S$n").put("url_resolved", "http://x/$n")))[0]

    @Test fun pinsRoundTripWithoutPc() {
        val f = Fake()
        val a = Store(f.prefs)
        a.pin(st(1)); a.pin(st(2)); a.pin(st(3)); a.move("u3", 0); a.unpin("u2")
        val b = Store(f.prefs)
        assertEquals(listOf("u3", "u1"), b.pins.value.map { it.uuid })
    }

    @Test fun leftoverSyncDataIsDropped() {
        val f = Fake(); f.m["pending"] = "[{}]"; f.m["syncedAt"] = 5L
        Store(f.prefs)
        assertFalse(f.m.containsKey("pending")); assertFalse(f.m.containsKey("syncedAt"))
    }

    @Test fun freshInstallHasNoPins() {
        val f = Fake()
        assertTrue(Store(f.prefs).pins.value.isEmpty())
    }

    @Test fun oldPinsAreClearedOnceThenNewPinsStay() {
        val f = Fake()
        f.m["pins"] = Station.toArray(listOf(st(1), st(2))).toString(); f.m["seeded"] = true
        val a = Store(f.prefs)
        assertTrue(a.pins.value.isEmpty())
        assertFalse(f.m.containsKey("seeded"))
        a.pin(st(7))
        // next start, and the one after: the new pin is kept
        assertEquals(listOf("u7"), Store(f.prefs).pins.value.map { it.uuid })
        assertEquals(listOf("u7"), Store(f.prefs).pins.value.map { it.uuid })
    }

    @Test fun recentIsNotCleared() {
        val f = Fake()
        f.m["recent"] = Station.toArray(listOf(st(3))).toString()
        assertEquals(listOf("u3"), Store(f.prefs).recent.value.map { it.uuid })
    }
}
