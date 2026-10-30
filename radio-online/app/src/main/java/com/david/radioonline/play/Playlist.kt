package com.david.radioonline.play

import java.net.HttpURLConnection
import java.net.URL

/** Some stations link to a .pls or .m3u playlist instead of the stream: take the first stream in it. */
object Playlist {
    fun resolve(url: String): String {
        val path = url.substringBefore('?').lowercase()
        if (!(path.endsWith(".pls") || path.endsWith(".m3u"))) return url
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 5000; c.readTimeout = 5000
            c.setRequestProperty("User-Agent", "DavidRadio/1.0")
            val text = c.inputStream.bufferedReader().use { it.readText() }
            firstStream(text) ?: url
        } catch (_: Exception) { url }
    }

    fun firstStream(text: String): String? = text.lineSequence()
        .map { it.trim().substringAfter('=', it.trim()).trim() }
        .firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
}
