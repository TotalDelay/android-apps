package com.david.radio.data

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * The app's own network client. Names are looked up through the phone first; when that fails
 * (for example the phone's DNS runs through a VPN that is off) they are looked up over HTTPS
 * straight to public resolvers by IP, and the answer is remembered. Used for the directory,
 * station streams and logos.
 */
object Net {
    const val AGENT = "Modularity Radio Android/1.4"
    private val resolvers = listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/resolve")

    private class Entry(val addrs: List<InetAddress>, val until: Long)
    private val cache = HashMap<String, Entry>()

    /** Plain client with no custom lookup; only used to reach the resolvers by IP. */
    private val bootstrap = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()

    internal fun dohLookup(host: String): List<InetAddress> {
        for (r in resolvers) {
            val out = ArrayList<InetAddress>(); var ttl = 300L
            for (type in listOf("A", "AAAA")) {
                try {
                    val req = Request.Builder().url("$r?name=$host&type=$type").header("Accept", "application/dns-json").build()
                    bootstrap.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val ans = JSONObject(resp.body?.string() ?: "{}").optJSONArray("Answer") ?: return@use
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
        }
        return emptyList()
    }

    val dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            synchronized(cache) { cache[hostname]?.takeIf { it.until > System.currentTimeMillis() }?.let { return it.addrs } }
            try { return Dns.SYSTEM.lookup(hostname) } catch (e: UnknownHostException) {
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
