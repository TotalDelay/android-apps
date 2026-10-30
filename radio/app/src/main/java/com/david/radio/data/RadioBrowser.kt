package com.david.radio.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** The community Radio Browser directory (radio-browser.info): where every station comes from. */
object RadioBrowser {
    private const val AGENT = "Modularity Radio Android/1.0"
    private val hosts = mutableListOf("https://all.api.radio-browser.info", "https://de1.api.radio-browser.info", "https://fi1.api.radio-browser.info", "https://nl1.api.radio-browser.info")

    data class Named(val name: String, val count: Int, val code: String = "")

    private suspend fun get(path: String, params: Map<String, Any?> = emptyMap(), readMs: Int = 15000): String = withContext(Dispatchers.IO) {
        val q = params.filterValues { it != null && it.toString().isNotEmpty() }
            .map { (k, v) -> "$k=${URLEncoder.encode(v.toString(), "UTF-8")}" }.joinToString("&")
        var last: Exception? = null
        for (h in hosts.toList()) {
            try {
                val c = URL("$h$path${if (q.isEmpty()) "" else "?$q"}").openConnection() as HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = readMs; c.setRequestProperty("User-Agent", AGENT)
                try {
                    if (c.responseCode != 200) throw Exception("Radio Browser answered ${c.responseCode}")
                    val body = c.inputStream.bufferedReader().readText()
                    if (h != hosts[0]) { hosts.remove(h); hosts.add(0, h) }
                    return@withContext body
                } finally { c.disconnect() }
            } catch (e: Exception) { last = e }
        }
        throw Exception("Radio Browser cannot be reached (${last?.message})")
    }

    suspend fun search(name: String = "", tag: String = "", countryCode: String = "", language: String = "", order: String = "clickcount", limit: Int = 100): List<Station> {
        val p = mapOf("name" to name.trim(), "tag" to tag, "countrycode" to countryCode, "language" to language,
            "hidebroken" to "true", "order" to order, "reverse" to (order != "name").toString(), "limit" to limit)
        var out = Station.list(JSONArray(get("/json/stations/search", p)))
        if (out.isEmpty() && name.isNotBlank() && tag.isBlank()) out = Station.list(JSONArray(get("/json/stations/search", p + ("name" to "") + ("tag" to name.trim()))))
        return out
    }
    suspend fun top(limit: Int = 60) = search(limit = limit)
    suspend fun byTag(tag: String, limit: Int = 60) = search(tag = tag, limit = limit)
    suspend fun byCountry(code: String, limit: Int = 80) = search(countryCode = code, limit = limit)

    /** A country's stations, most listened first (the globe's list when a country is tapped). */
    suspend fun countryExact(code: String, limit: Int = 150) =
        Station.list(JSONArray(get("/json/stations/bycountrycodeexact/${code.uppercase()}", mapOf("hidebroken" to "true", "order" to "clickcount", "reverse" to "true", "limit" to limit))))
    /** The globe's stations: the most listened ones with a place, and more without one (the same two lists the PC's globe uses). */
    suspend fun world(): List<Station> {
        val p = mapOf("hidebroken" to "true", "order" to "clickcount", "reverse" to "true", "limit" to 1500)
        val geo = JSONArray(get("/json/stations/search", p + ("has_geo_info" to "true"), 45000))
        val top = JSONArray(get("/json/stations/search", p, 45000))
        for (i in 0 until top.length()) geo.put(top.get(i))
        return Station.list(geo).take(2500)
    }

    suspend fun tags(): List<Named> {
        val a = JSONArray(get("/json/tags", mapOf("order" to "stationcount", "reverse" to "true", "hidebroken" to "true", "limit" to 120)))
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optInt("stationcount") >= 60 }.map { Named(it.getString("name"), it.optInt("stationcount")) }
    }
    suspend fun countries(): List<Named> {
        val a = JSONArray(get("/json/countries", mapOf("order" to "stationcount", "reverse" to "true", "hidebroken" to "true")))
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optInt("stationcount") >= 10 && it.optString("iso_3166_1").length == 2 }
            .map { Named(it.getString("name"), it.optInt("stationcount"), it.getString("iso_3166_1")) }
    }
    suspend fun languages(): List<Named> {
        val a = JSONArray(get("/json/languages", mapOf("order" to "stationcount", "reverse" to "true", "hidebroken" to "true", "limit" to 80)))
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optInt("stationcount") >= 30 }.map { Named(it.getString("name"), it.optInt("stationcount")) }
    }
    /** Counts a listen, as the directory asks apps to. */
    suspend fun clicked(uuid: String) { try { get("/json/url/$uuid") } catch (_: Exception) {} }
}
