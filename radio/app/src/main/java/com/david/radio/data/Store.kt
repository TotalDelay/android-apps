package com.david.radio.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the phone keeps: pinned stations (synced with the PC, see PcSync), recent stations, and the
 * pin changes made here that the PC has not taken yet. One instance for the whole app (the screens
 * and the player service share it).
 */
class Store private constructor(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("radio", Context.MODE_PRIVATE)

    /** Whether pins are kept the same as on the PC (PcSync). Off unless turned on: the app stands on its own. */
    private val _syncOn = MutableStateFlow(prefs.getBoolean("syncOn", false))
    val syncOn: StateFlow<Boolean> = _syncOn

    private val _pins = MutableStateFlow(read("pins"))
    val pins: StateFlow<List<Station>> = _pins
    private val _recent = MutableStateFlow(read("recent"))
    val recent: StateFlow<List<Station>> = _recent
    /** Pin changes waiting for the PC, oldest first: {op, station | uuid, to}. */
    private val _pending = MutableStateFlow(readOps())
    val pending: StateFlow<List<JSONObject>> = _pending
    private val _sync = MutableStateFlow(SyncState(prefs.getLong("syncedAt", 0), null))
    val sync: StateFlow<SyncState> = _sync

    data class SyncState(val syncedAt: Long, val error: String?, val busy: Boolean = false)

    /** Every station seen (search, lists), so the player can find one by its id (Android Auto asks by id). */
    val known = HashMap<String, Station>().apply { (_pins.value + _recent.value).forEach { put(it.uuid, it) } }
    fun remember(list: List<Station>) = synchronized(known) { list.forEach { known[it.uuid] = it } }
    fun find(uuid: String): Station? = synchronized(known) { known[uuid] }

    private fun read(key: String) = try { Station.list(JSONArray(prefs.getString(key, "[]"))) } catch (_: Exception) { emptyList() }
    private fun readOps() = try { val a = JSONArray(prefs.getString("pending", "[]")); (0 until a.length()).map { a.getJSONObject(it) } } catch (_: Exception) { emptyList() }
    private fun write(key: String, list: List<Station>) = prefs.edit().putString(key, Station.toArray(list).toString()).apply()
    private fun writeOps(list: List<JSONObject>) = prefs.edit().putString("pending", JSONArray(list).toString()).apply()

    init {
        // First run: start with David's pinned stations, shipped with the app (assets/default_pins.json).
        if (_pins.value.isEmpty() && !prefs.getBoolean("seeded", false)) {
            try { setPins(Station.list(JSONArray(ctx.assets.open("default_pins.json").bufferedReader().readText()))) } catch (_: Exception) {}
            prefs.edit().putBoolean("seeded", true).apply()
        }
    }

    /** Turning sync on offers every pin held here to the PC (it ignores ones it has); then the PC's list is the truth. */
    @Synchronized fun setSyncOn(on: Boolean) {
        if (on == _syncOn.value) return
        prefs.edit().putBoolean("syncOn", on).apply(); _syncOn.value = on
        if (on) { val l = _pins.value.map { JSONObject().put("op", "add").put("station", it.toJson()) }; _pending.value = l; writeOps(l) }
        else { _pending.value = emptyList(); writeOps(emptyList()); _sync.value = SyncState(0, null) }
        onSyncChange?.invoke(on)
    }
    var onSyncChange: ((Boolean) -> Unit)? = null

    fun isPinned(uuid: String) = _pins.value.any { it.uuid == uuid }

    @Synchronized fun pin(s: Station) {
        if (isPinned(s.uuid)) return
        setPins(_pins.value + s); queue(JSONObject().put("op", "add").put("station", s.toJson()))
    }
    @Synchronized fun unpin(uuid: String) {
        if (!isPinned(uuid)) return
        setPins(_pins.value.filter { it.uuid != uuid }); queue(JSONObject().put("op", "remove").put("uuid", uuid))
    }
    fun togglePin(s: Station) = if (isPinned(s.uuid)) unpin(s.uuid) else pin(s)
    @Synchronized fun move(uuid: String, to: Int) {
        val l = _pins.value.toMutableList(); val i = l.indexOfFirst { it.uuid == uuid }; if (i < 0) return
        val s = l.removeAt(i); val at = to.coerceIn(0, l.size); l.add(at, s)
        setPins(l); queue(JSONObject().put("op", "move").put("uuid", uuid).put("to", at))
    }
    private fun setPins(l: List<Station>) { _pins.value = l; write("pins", l); remember(l) }
    private fun queue(op: JSONObject) { if (!_syncOn.value) return; val l = _pending.value + op; _pending.value = l; writeOps(l); onChange?.invoke() }
    var onChange: (() -> Unit)? = null

    // ---- used by PcSync
    @Synchronized fun firstPending(): JSONObject? = _pending.value.firstOrNull()
    @Synchronized fun dropFirstPending() { val l = _pending.value.drop(1); _pending.value = l; writeOps(l) }
    /** The PC's list is the truth once our own changes reached it. */
    @Synchronized fun takeFromPc(list: List<Station>) { if (_pending.value.isEmpty()) setPins(list) }
    fun syncState(s: SyncState) { _sync.value = s; if (s.error == null && !s.busy) prefs.edit().putLong("syncedAt", s.syncedAt).apply() }

    @Synchronized fun played(s: Station) {
        val l = (listOf(s) + _recent.value.filter { it.uuid != s.uuid }).take(40)
        _recent.value = l; write("recent", l); remember(listOf(s))
    }

    companion object {
        @Volatile private var one: Store? = null
        fun get(ctx: Context): Store = one ?: synchronized(this) { one ?: Store(ctx.applicationContext).also { one = it } }
    }
}
