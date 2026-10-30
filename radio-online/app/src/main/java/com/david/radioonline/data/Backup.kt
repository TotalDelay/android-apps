package com.david.radioonline.data

import org.json.JSONArray

/** The station list shipped inside the app, used when the online directory does not answer. */
class Backup(val stations: List<Station>) {

    fun top(limit: Int = 100): List<Station> = stations.sortedByDescending { it.clicks + it.votes / 10 }.take(limit)

    fun search(query: String, limit: Int = 200): List<Station> {
        val words = query.lowercase().split(' ').map { it.trim() }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return stations.filter { s ->
            val hay = (s.name + " " + s.tags).lowercase()
            words.all { hay.contains(it) }
        }.sortedByDescending { it.clicks + it.votes / 10 }.take(limit)
    }

    fun countries(): List<Country> = stations.filter { it.country.isNotBlank() }
        .groupBy { it.country }
        .map { (name, list) -> Country(name, list.first().countryCode, list.size) }
        .sortedWith(compareByDescending<Country> { it.count }.thenBy { it.name })

    fun byCountry(c: Country, limit: Int = 300): List<Station> = stations
        .filter { (c.code.isNotBlank() && it.countryCode.equals(c.code, true)) || it.country == c.name }
        .sortedByDescending { it.clicks + it.votes / 10 }.take(limit)

    companion object {
        /** Compact asset: [[name, url, country, countrycode, tags, favicon, votes, clicks, (lat, lon)], ...] (made by make_stations.py) */
        fun parse(text: String): Backup {
            val a = JSONArray(text)
            val list = (0 until a.length()).map {
                val r = a.getJSONArray(it)
                Station(r.getString(0), r.getString(1), r.optString(2), r.optString(3), r.optString(4), r.optString(5), r.optInt(6), r.optInt(7),
                    if (r.length() > 9) r.getDouble(8) else null, if (r.length() > 9) r.getDouble(9) else null)
            }
            return Backup(list)
        }
    }
}
