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

    fun loadCountries(): List<Country> = try {
        val a = JSONArray(prefs.getString("countries", "[]"))
        (0 until a.length()).map { a.getJSONArray(it) }.map { Country(it.getString(0), it.getString(1), it.optInt(2)) }
    } catch (_: Exception) { emptyList() }

    fun saveCountries(list: List<Country>) {
        val a = JSONArray(); list.forEach { a.put(JSONArray().put(it.name).put(it.code).put(it.count)) }
        prefs.edit().putString("countries", a.toString()).apply()
    }

    fun save(list: List<Station>) {
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        prefs.edit().putString("list", a.toString()).apply()
    }
}
