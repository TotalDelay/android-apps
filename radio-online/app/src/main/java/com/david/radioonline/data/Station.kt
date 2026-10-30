package com.david.radioonline.data

import org.json.JSONArray
import org.json.JSONObject

data class Station(
    val name: String,
    val url: String,
    val country: String = "",
    val countryCode: String = "",
    val tags: String = "",
    val favicon: String = "",
    val votes: Int = 0,
    val clicks: Int = 0,
    val lat: Double? = null,
    val lon: Double? = null,
) {
    val tagList: List<String> get() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    fun toJson(): JSONObject = JSONObject().put("name", name).put("url", url).put("country", country)
        .put("countrycode", countryCode).put("tags", tags).put("favicon", favicon).put("votes", votes).put("clickcount", clicks)
        .apply { if (lat != null && lon != null) put("geo_lat", lat).put("geo_long", lon) }

    companion object {
        /** A station object as the directory sends it (also how pins are saved). */
        fun fromJson(o: JSONObject): Station? {
            val url = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
            val name = o.optString("name").trim()
            if (url.isEmpty() || name.isEmpty()) return null
            return Station(name, url, o.optString("country"), o.optString("countrycode"), o.optString("tags"),
                o.optString("favicon"), o.optInt("votes"), o.optInt("clickcount"),
                o.optDouble("geo_lat").takeUnless { it.isNaN() }, o.optDouble("geo_long").takeUnless { it.isNaN() })
        }

        fun listFromJson(text: String): List<Station> {
            val a = JSONArray(text)
            return (0 until a.length()).mapNotNull { fromJson(a.getJSONObject(it)) }.distinctBy { it.url }
        }
    }
}

data class Country(val name: String, val code: String, val count: Int)

/** Countries whose name contains the text (any case), or whose two-letter code it is: the country search box. */
fun List<Country>.matching(text: String): List<Country> {
    val t = text.trim().lowercase()
    return if (t.isEmpty()) this else filter { it.name.lowercase().contains(t) || it.code.equals(t, true) }
}

/** Stations whose name or tags contain every word of the text: the search inside a country's list. */
fun List<Station>.matchingText(text: String): List<Station> {
    val words = text.lowercase().split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return this
    return filter { s -> val hay = (s.name + " " + s.tags).lowercase(); words.all { hay.contains(it) } }
}

private val SHORT_COUNTRY = mapOf(
    "the united states of america" to "USA",
    "the united kingdom of great britain and northern ireland" to "UK",
    "the russian federation" to "Russia",
    "islamic republic of iran" to "Iran",
    "the democratic peoples republic of korea" to "North Korea",
    "the republic of korea" to "South Korea",
    "the united arab emirates" to "UAE",
    "taiwan, republic of china" to "Taiwan",
    "bosnia and herzegovina" to "Bosnia",
    "syrian arab republic" to "Syria",
    "the democratic republic of the congo" to "DR Congo",
    "republic of north macedonia" to "North Macedonia",
    "the republic of moldova" to "Moldova",
    "the dominican republic" to "Dominican Rep.",
    "the falkland islands malvinas" to "Falklands",
    "united republic of tanzania" to "Tanzania",
    "the netherlands" to "Netherlands",
    "the philippines" to "Philippines",
)

/** A short country name for station rows, so the tags still fit ("UK", "USA", "Bosnia"). */
fun shortCountry(name: String): String {
    val n = name.trim()
    SHORT_COUNTRY[n.lowercase()]?.let { return it }
    return if (n.startsWith("The ", ignoreCase = true)) n.substring(4) else n
}
