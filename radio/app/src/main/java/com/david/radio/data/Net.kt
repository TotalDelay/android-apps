package com.david.radio.data

import com.david.radio.BuildConfig
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** The public resolvers answered: this name has no address (it does not exist, or no longer exists). */
class NameNotFound(host: String) : UnknownHostException("$host does not exist")

/**
 * The app's own network client. Names are looked up through the phone first, as every app does. Only when that fails
 * (for example the phone's DNS runs through a VPN that is off) are they looked up over HTTPS straight to public
 * resolvers by IP, and that answer is remembered. Used for the directory, station streams and logos.
 */
object Net {
    val AGENT = "Modularity Radio Android/${BuildConfig.VERSION_NAME}"
    private val resolvers = listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/resolve")

    private class Entry(val addrs: List<InetAddress>, val until: Long)
    private val cache = HashMap<String, Entry>()
    /** Names the resolvers said do not exist, so they are not asked again every time. */
    private val missing = HashMap<String, Long>()

    /** Plain client with no custom lookup; only used to reach the resolvers by IP. */
    private val bootstrap = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()

    /** Addresses from the public resolvers; empty when they could not be reached. Throws [NameNotFound] when they answered "no such name". */
    internal fun dohLookup(host: String): List<InetAddress> {
        var answered = false
        for (r in resolvers) {
            val out = ArrayList<InetAddress>(); var ttl = 300L
            for (type in listOf("A", "AAAA")) {
                try {
                    val req = Request.Builder().url("$r?name=$host&type=$type").header("Accept", "application/dns-json").build()
                    bootstrap.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val o = JSONObject(resp.body?.string() ?: "{}")
                        if (o.optInt("Status", -1) in listOf(0, 3)) answered = true
                        val ans = o.optJSONArray("Answer") ?: return@use
                        for (i in 0 until ans.length()) {
                            val a = ans.getJSONObject(i)
                            val t = a.optInt("type")
                            if ((t == 1 || t == 28) && a.optString("data").isNotEmpty()) {
                                // data is an IP literal, so this does no lookup
                                out.add(InetAddress.getByName(a.getString("data"))); ttl = minOf(ttl, a.optLong("TTL", 300).coerceAtLeast(30))
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
            if (out.isNotEmpty()) { synchronized(cache) { cache[host] = Entry(out, System.currentTimeMillis() + ttl.coerceAtMost(3600) * 1000) }; return out }
            if (answered) break
        }
        if (answered) { synchronized(missing) { missing[host] = System.currentTimeMillis() + 10 * 60_000L }; throw NameNotFound(host) }
        return emptyList()
    }

    val dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            try { return Dns.SYSTEM.lookup(hostname) } catch (e: UnknownHostException) {
                synchronized(cache) { cache[hostname]?.takeIf { it.until > System.currentTimeMillis() }?.let { return it.addrs } }
                synchronized(missing) { if ((missing[hostname] ?: 0) > System.currentTimeMillis()) throw NameNotFound(hostname) }
                val got = dohLookup(hostname)
                if (got.isNotEmpty()) return got
                // an old answer is better than none
                synchronized(cache) { cache[hostname]?.let { return it.addrs } }
                throw e
            }
        }
    }

    val client: OkHttpClient = OkHttpClient.Builder().dns(dns)
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", AGENT).build()) }.build()
}
