package com.david.radioonline.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.david.radioonline.data.Country
import com.david.radioonline.data.Directory
import com.david.radioonline.data.Pins
import com.david.radioonline.data.Station
import com.david.radioonline.play.PlaybackService
import com.david.radioonline.play.Playlist
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tab { Home, Search, Countries, Globe }

class RadioModel(private val activity: ComponentActivity) {
    val dir = Directory(activity)
    private val pinStore = Pins(activity)
    private val scope get() = activity.lifecycleScope

    var tab by mutableStateOf(Tab.Home)
    val pins = mutableStateListOf<Station>().apply { addAll(pinStore.load()) }

    var top by mutableStateOf<List<Station>>(emptyList())
    var topLoading by mutableStateOf(false)
    var fromBackup by mutableStateOf(false)

    var query by mutableStateOf("")
    var results by mutableStateOf<List<Station>?>(null)
    var searching by mutableStateOf(false)
    private var searchJob: Job? = null

    var countries by mutableStateOf<List<Country>>(emptyList())
    var countryQuery by mutableStateOf("")
    var countryStationQuery by mutableStateOf("")
    val pinnedCountries = mutableStateListOf<Country>().apply { addAll(pinStore.loadCountries()) }
    var countriesLoading by mutableStateOf(false)
    var country by mutableStateOf<Country?>(null)
    var countryStations by mutableStateOf<List<Station>>(emptyList())
    var countryLoading by mutableStateOf(false)

    var current by mutableStateOf<Station?>(null)
    var playing by mutableStateOf(false)
    var buffering by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    init { loadTop() }

    fun loadTop() {
        topLoading = true
        scope.launch {
            val a = dir.top(); top = a.items; fromBackup = a.fromBackup; topLoading = false
        }
    }

    fun search() {
        val q = query.trim(); if (q.isEmpty()) return
        searchJob?.cancel(); searching = true
        searchJob = scope.launch {
            val a = dir.search(q); results = a.items; fromBackup = a.fromBackup; searching = false
        }
    }

    fun loadCountries() {
        if (countries.isNotEmpty() || countriesLoading) return
        countriesLoading = true
        scope.launch {
            val a = dir.countries(); countries = a.items; fromBackup = a.fromBackup; countriesLoading = false
        }
    }

    fun isPinned(c: Country) = pinnedCountries.any { it.name == c.name }
    fun togglePin(c: Country) {
        if (isPinned(c)) pinnedCountries.removeAll { it.name == c.name } else pinnedCountries.add(c)
        pinStore.saveCountries(pinnedCountries.toList())
    }

    fun openCountry(c: Country?) {
        country = c; countryStations = emptyList(); countryStationQuery = ""
        if (c == null) return
        countryLoading = true
        scope.launch {
            val a = dir.byCountry(c); if (country == c) { countryStations = a.items; fromBackup = a.fromBackup; countryLoading = false }
        }
    }

    fun isPinned(s: Station) = pins.any { it.url == s.url }
    fun togglePin(s: Station) {
        if (isPinned(s)) pins.removeAll { it.url == s.url } else pins.add(s)
        pinStore.save(pins.toList())
    }

    // Player

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = readPlayer(player)
        override fun onPlayerError(e: PlaybackException) {
            error = "This station is not playing right now (${e.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')}). Try another one."
        }
    }

    private fun readPlayer(p: Player) {
        playing = p.isPlaying
        buffering = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady
        val item = p.currentMediaItem
        if (item != null && current?.url != item.mediaId) {
            current = Station(item.mediaMetadata.title?.toString() ?: "Radio", item.mediaId, item.mediaMetadata.artist?.toString() ?: "")
        }
    }

    fun connect() {
        val token = SessionToken(activity, ComponentName(activity, PlaybackService::class.java))
        val f = MediaController.Builder(activity, token).buildAsync()
        future = f
        f.addListener({
            val c = try { f.get() } catch (_: Exception) { return@addListener }
            controller = c; c.addListener(listener); readPlayer(c)
        }, ContextCompat.getMainExecutor(activity))
    }

    fun disconnect() {
        controller?.removeListener(listener); controller = null
        future?.let { MediaController.releaseFuture(it) }; future = null
    }

    fun play(s: Station) {
        current = s; error = null; buffering = true
        scope.launch {
            val url = withContext(Dispatchers.IO) { Playlist.resolve(s.url) }
            val meta = MediaMetadata.Builder().setTitle(s.name).setArtist(s.country).setStation(s.name)
                .apply { if (s.favicon.startsWith("http")) setArtworkUri(android.net.Uri.parse(s.favicon)) }.build()
            val b = MediaItem.Builder().setMediaId(s.url).setUri(url).setMediaMetadata(meta)
                .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build())
            if (url.substringBefore('?').lowercase().endsWith(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
            val c = controller ?: return@launch
            c.setMediaItem(b.build()); c.prepare(); c.play()
        }
    }

    fun stop() { controller?.run { stop(); clearMediaItems() }; playing = false; buffering = false }
    fun toggle() { val s = current ?: return; if (playing || buffering) stop() else play(s) }
}
