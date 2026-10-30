package com.david.radio.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray

/**
 * What the phone keeps: pinned stations and recent stations, kept only on the phone. One instance for the whole app (the screens
 * and the player service share it).
 */
class Store internal constructor(private val prefs: SharedPreferences, private val defaultPins: () -> String? = { null }) {
    init {
        // Leftovers from the old PC sync: harmless to drop, pins and recent keep their keys and format.
        if (prefs.contains("pending") || prefs.contains("syncedAt")) prefs.edit().remove("pending").remove("syncedAt").apply()
    }

    private val _pins = MutableStateFlow(read("pins"))
    val pins: StateFlow<List<Station>> = _pins
    private val _recent = MutableStateFlow(read("recent"))
    val recent: StateFlow<List<Station>> = _recent

    /** Every station seen (search, lists), so the player can find one by its id (Android Auto asks by id). */
    val known = HashMap<String, Station>().apply { (_pins.value + _recent.value).forEach { put(it.uuid, it) } }
    fun remember(list: List<Station>) = synchronized(known) { list.forEach { known[it.uuid] = it } }
    fun find(uuid: String): Station? = synchronized(known) { known[uuid] }

    private fun read(key: String) = try { Station.list(JSONArray(prefs.getString(key, "[]"))) } catch (_: Exception) { emptyList() }
    private fun write(key: String, list: List<Station>) = prefs.edit().putString(key, Station.toArray(list).toString()).apply()

    fun isPinned(uuid: String) = _pins.value.any { it.uuid == uuid }

    @Synchronized fun pin(s: Station) {
        if (isPinned(s.uuid)) return
        setPins(_pins.value + s)
    }
    @Synchronized fun unpin(uuid: String) {
        if (!isPinned(uuid)) return
        setPins(_pins.value.filter { it.uuid != uuid })
    }
    fun togglePin(s: Station) = if (isPinned(s.uuid)) unpin(s.uuid) else pin(s)
    @Synchronized fun move(uuid: String, to: Int) {
        val l = _pins.value.toMutableList(); val i = l.indexOfFirst { it.uuid == uuid }; if (i < 0) return
        val s = l.removeAt(i); val at = to.coerceIn(0, l.size); l.add(at, s)
        setPins(l)
    }
    private fun setPins(l: List<Station>) { _pins.value = l; write("pins", l); remember(l) }
    init {
        // First run: start with David's pinned stations, shipped with the app (assets/default_pins.json).
        if (_pins.value.isEmpty() && !prefs.getBoolean("seeded", false)) {
            try { defaultPins()?.let { setPins(Station.list(JSONArray(it))) } } catch (_: Exception) {}
            prefs.edit().putBoolean("seeded", true).apply()
        }
    }

    @Synchronized fun played(s: Station) {
        val l = (listOf(s) + _recent.value.filter { it.uuid != s.uuid }).take(40)
        _recent.value = l; write("recent", l); remember(listOf(s))
    }

    companion object {
        @Volatile private var one: Store? = null
        fun get(ctx: Context): Store = one ?: synchronized(this) { one ?: Store(ctx.applicationContext.getSharedPreferences("radio", Context.MODE_PRIVATE)) { try { ctx.applicationContext.assets.open("default_pins.json").bufferedReader().readText() } catch (_: Exception) { null } }.also { one = it } }
    }
}
