package com.david.radioonline.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder

/** A list plus whether it came from the saved backup list. */
data class Answer<T>(val items: T, val fromBackup: Boolean)

/** Stations from radio-browser.info, or from the built-in list when no server answers. */
class Directory(context: Context) {
    private val app = context.applicationContext
    val backup: Backup by lazy { Backup.parse(app.assets.open("stations.json").bufferedReader().readText()) }
    private val servers = Servers(fetch = ::httpGet)
    @Volatile private var offlineUntil = 0L

    private fun httpGet(host: String, pathAndQuery: String): String {
        InetAddress.getAllByName(host) // normal system DNS; fails fast when the name is gone
        val c = URL("https://$host$pathAndQuery").openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 5000
        c.setRequestProperty("User-Agent", "DavidRadio/1.0")
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode != 200) throw IllegalStateException("answered ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    private suspend fun <T> online(onlineCall: () -> T, offline: () -> T): Answer<T> = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() < offlineUntil) return@withContext Answer(offline(), true)
        try {
            Answer(onlineCall(), false)
        } catch (e: Exception) {
            offlineUntil = System.currentTimeMillis() + 600_000 // do not wait on dead servers on every tap; retry after 10 minutes
            Answer(offline(), true)
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun stations(path: String) = Station.listFromJson(servers.get(path))

    suspend fun top() = online(
        { stations("/json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit=100") },
        { backup.top() })

    suspend fun search(q: String) = online({
        val base = "/json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit=100"
        val byName = stations("$base&name=${enc(q.trim())}")
        val byTag = try { stations("$base&tag=${enc(q.trim().lowercase())}") } catch (_: Exception) { emptyList() }
        (byName + byTag).distinctBy { it.url }.sortedByDescending { it.clicks }
    }, { backup.search(q) })

    suspend fun countries() = online({
        val a = JSONArray(servers.get("/json/countries?hidebroken=true&order=stationcount&reverse=true"))
        (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optInt("stationcount") > 0 && it.optString("name").isNotBlank() }
            .map { Country(it.getString("name"), it.optString("iso_3166_1"), it.optInt("stationcount")) }
    }, { backup.countries() })

    suspend fun byCountry(c: Country) = online({
        val path = if (c.code.length == 2) "/json/stations/bycountrycodeexact/${c.code.uppercase()}" else "/json/stations/bycountryexact/${enc(c.name)}"
        stations("$path?hidebroken=true&order=clickcount&reverse=true&limit=300")
    }, { backup.byCountry(c) })
}
