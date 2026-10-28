package com.david.radio.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.david.radio.data.Station
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private val cache = LruCache<String, Bitmap>(200)
private val failed = HashSet<String>()

private suspend fun load(url: String): Bitmap? = withContext(Dispatchers.IO) {
    cache.get(url)?.let { return@withContext it }
    if (url in failed) return@withContext null
    try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 8000; c.instanceFollowRedirects = true
        val bytes = c.inputStream.use { it.readBytes() }; c.disconnect()
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1; while (o.outWidth / s > 256) s *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })?.also { cache.put(url, it) }
    } catch (_: Exception) { null }.also { if (it == null) failed.add(url) }
}

/** The station's own logo, or its first letter when it has none. */
@Composable
fun Logo(s: Station, size: Dp = 40.dp) {
    var bmp by remember(s.favicon) { mutableStateOf(cache.get(s.favicon)) }
    LaunchedEffect(s.favicon) { if (bmp == null && s.favicon.startsWith("http")) bmp = load(s.favicon) }
    Box(Modifier.size(size).background(Ink).border(1.dp, Line), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size), contentScale = ContentScale.Fit)
        else Text(s.name.trim('_', '-', ' ', '.').take(1).uppercase(), color = Dim, fontFamily = Mono, fontSize = (size.value * 0.4f).sp)
    }
}
