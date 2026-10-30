package com.david.radioonline.data

import android.content.Context
import org.json.JSONArray

/** Pinned stations, saved on the phone. */
class Pins(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("pins", Context.MODE_PRIVATE)

    fun load(): List<Station> = try {
        val a = JSONArray(prefs.getString("list", "[]"))
        (0 until a.length()).mapNotNull { Station.fromJson(a.getJSONObject(it)) }
    } catch (_: Exception) { emptyList() }

    fun save(list: List<Station>) {
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        prefs.edit().putString("list", a.toString()).apply()
    }
}
