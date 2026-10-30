package com.david.radio.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.net.URLEncoder

/** The community Radio Browser directory (radio-browser.info): where every station comes from. */
object RadioBrowser {
    private val fixed = listOf("https://all.api.radio-browser.info", "https://de1.api.radio-browser.info", "https://de2.api.radio-browser.info", "https://at1.api.radio-browser.info", "https://fi1.api.radio-browser.info", "https://nl1.api.radio-browser.info")
    private val hosts = fixed.toMutableList()
    private var listAt = 0L

    data class Named(val name: String, val count: Int, val code: String = "")

    private fun fetch(h: String, path: String, q: String, readMs: Long): String {
        val req = Request.Builder().url("$h$path${if (q.isEmpty()) "" else "?$q"}").build()
        Net.client.newBuilder().readTimeout(readMs, TimeUnit.MILLISECONDS).build().newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw Exception("Radio Browser answered ${r.code}")
            return r.body!!.string()
        }
    }

    /** The directory's own list of servers; the fixed names stay as the last resort. */
    private fun refreshServers() {
        if (System.currentTimeMillis() - listAt < 6 * 3600_000L) return
        listAt = System.currentTimeMillis()
        for (h in hosts.toList()) {
            try {
                val a = JSONArray(fetch(h, "/json/servers", "", 8000))
                val names = (0 until a.length()).map { a.getJSONObject(it).optString("name") }
                    .filter { it.endsWith(".radio-browser.info") }.distinct().map { "https://$it" }
                if (names.isNotEmpty()) {
                    val keep = hosts.filter { it in names }
                    hosts.clear(); hosts.addAll(keep + names.filter { it !in keep } + fixed.filter { it !in names })
                    return
                }
            } catch (_: Exception) {}
        }
        listAt = 0
    }

    private suspend fun get(path: String, params: Map<String, Any?> = emptyMap(), readMs: Int = 15000): String = withContext(Dispatchers.IO) {
        val q = params.filterValues { it != null && it.toString().isNotEmpty() }
            .map { (k, v) -> "$k=${URLEncoder.encode(v.toString(), "UTF-8")}" }.joinToString("&")
        refreshServers()
        var last: Exception? = null; var answered = false
        for (h in hosts.toList()) {
            try {
                val body = fetch(h, path, q, readMs.toLong())
                if (h != hosts[0]) { hosts.remove(h); hosts.add(0, h) }
                return@withContext body
            } catch (e: Exception) { last = e; if (e !is java.io.IOException) answered = true }
        }
        throw Exception(if (answered) "Radio Browser is not answering right now (${last?.message})" else "No internet connection")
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
