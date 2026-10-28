package com.david.radio.data

import org.json.JSONArray
import org.json.JSONObject

/** A radio station, with the same field names as the PC's radio (engine/radio.ts), so pins travel as they are. */
data class Station(
    val uuid: String, val name: String, val url: String,
    val homepage: String = "", val favicon: String = "", val country: String = "", val countryCode: String = "",
    val state: String = "", val language: String = "", val tags: String = "", val codec: String = "",
    val bitrate: Int = 0, val votes: Int = 0, val clicks: Int = 0, val latitude: Double? = null, val longitude: Double? = null,
) {
    /** "HR · MP3 · 128 kbps · pop, rock" */
    val meta: String get() = listOfNotNull(
        countryCode.ifBlank { null }, codec.ifBlank { null }?.uppercase(), if (bitrate > 0) "$bitrate kbps" else null,
        tags.split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(2).joinToString(", ").ifBlank { null },
    ).joinToString(" · ")

    fun toJson(): JSONObject = JSONObject().apply {
        put("uuid", uuid); put("name", name); put("url", url); put("homepage", homepage); put("favicon", favicon)
        put("country", country); put("countryCode", countryCode); put("state", state); put("language", language)
        put("tags", tags); put("codec", codec); put("bitrate", bitrate); put("votes", votes); put("clicks", clicks)
        put("latitude", latitude ?: JSONObject.NULL); put("longitude", longitude ?: JSONObject.NULL)
    }

    companion object {
        private fun JSONObject.s(vararg keys: String): String {
            for (k in keys) { val v = optString(k, ""); if (v.isNotBlank() && v != "null") return v.replace(Regex("[\\r\\n\\t]+"), " ").trim() }
            return ""
        }
        private fun JSONObject.d(vararg keys: String): Double? {
            for (k in keys) if (has(k) && !isNull(k)) { val v = optString(k).toDoubleOrNull(); if (v != null) return v }
            return null
        }
        /** From the PC's form or from a Radio Browser row (stationuuid, url_resolved, countrycode, clickcount, geo_lat). */
        fun from(o: JSONObject): Station? {
            val uuid = o.s("uuid", "stationuuid")
            val url = o.s("url_resolved", "url")
            if (uuid.isBlank() || !url.startsWith("http", ignoreCase = true)) return null
            val lat = o.d("latitude", "geo_lat"); val lon = o.d("longitude", "geo_long")
            return Station(
                uuid = uuid.take(64), name = o.s("name").ifBlank { "Unknown station" }.take(160), url = url,
                homepage = o.s("homepage"), favicon = o.s("favicon"), country = o.s("country"),
                countryCode = o.s("countryCode", "countrycode").uppercase().take(2), state = o.s("state"),
                language = o.s("language"), tags = o.s("tags").take(500), codec = o.s("codec"),
                bitrate = o.optInt("bitrate", 0), votes = o.optInt("votes", 0), clicks = o.optInt("clicks", o.optInt("clickcount", 0)),
                latitude = lat?.takeIf { it in -90.0..90.0 }, longitude = lon?.takeIf { it in -180.0..180.0 },
            )
        }
        fun list(a: JSONArray?): List<Station> {
            if (a == null) return emptyList()
            val seen = HashSet<String>()
            return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::from) }.filter { seen.add(it.uuid) }
        }
        fun toArray(list: List<Station>) = JSONArray().apply { list.forEach { put(it.toJson()) } }
    }
}
