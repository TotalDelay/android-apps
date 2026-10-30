package com.david.radioonline.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** Station logos, loaded small and kept in memory. */
private object Logos {
    val cache = LruCache<String, Bitmap>(300)
    val failed = HashSet<String>()
    val gate = Semaphore(6)

    suspend fun load(url: String): Bitmap? {
        cache.get(url)?.let { return it }
        if (synchronized(failed) { url in failed }) return null
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 5000; c.readTimeout = 5000; c.instanceFollowRedirects = true
                    c.setRequestProperty("User-Agent", "DavidRadio/1.0")
                    val bytes = c.inputStream.use { it.readBytes() }
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    var s = 1; while (o.outWidth / (s * 2) >= 96 && o.outHeight / (s * 2) >= 96) s *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
                        ?.also { cache.put(url, it) }
                } catch (_: Exception) { null }
            } ?: run { synchronized(failed) { failed.add(url) }; null }
        }
    }
}

@Composable
fun StationIcon(url: String, modifier: Modifier = Modifier) {
    var bmp by remember(url) { mutableStateOf(if (url.isBlank()) null else Logos.cache.get(url)) }
    LaunchedEffect(url) { if (bmp == null && url.startsWith("http")) bmp = Logos.load(url) }
    Box(modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(44.dp), contentScale = ContentScale.Crop)
        else Icon(Icons.Filled.Radio, null, tint = MaterialTheme.colorScheme.primary)
    }
}
