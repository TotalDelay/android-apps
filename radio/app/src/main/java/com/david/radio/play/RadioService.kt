package com.david.radio.play

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.david.radio.MainActivity
import com.david.radio.data.RadioBrowser
import com.david.radio.data.Station
import com.david.radio.data.Store
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch

/**
 * The player: plays on the phone in the background, with the media notification, lock screen,
 * headphone and Bluetooth buttons, and Android Auto (a browse tree: Pinned, Recent, Popular, Genres,
 * Countries, and search). A dropped stream is tuned in again by itself. Next and previous move in
 * the list the station was started from.
 */
class RadioService : MediaLibraryService() {
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaLibrarySession
    private lateinit var store: Store
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    private val lists = LinkedHashMap<String, List<Station>>()      // browse node -> its stations, last opened last (a station started from it gets that list as its queue)
    private var sleepAt = 0L
    private var retries = 0

    override fun onCreate() {
        super.onCreate()
        store = Store.get(this)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(com.david.radio.data.Net.client).setUserAgent(com.david.radio.data.Net.AGENT)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // reconnect: the same station again after a short wait, a few times
                if (retries++ < 6 && player.currentMediaItem != null) main.postDelayed({ player.prepare(); player.play() }, 3000L * retries)
            }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) retries = 0 }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { main.removeCallbacks(beat); main.post(beat) }
            // The stream's song title (ICY): shown as the item's title, the station as its artist, so the
            // notification, the lock screen and the car show the song too (only metadata changes, playback goes on).
            override fun onMetadata(metadata: androidx.media3.common.Metadata) {
                val song = (0 until metadata.length()).map { metadata[it] }.filterIsInstance<androidx.media3.extractor.metadata.icy.IcyInfo>()
                    .firstNotNullOfOrNull { it.title?.trim()?.takeIf { t -> t.isNotEmpty() } } ?: return
                val i = player.currentMediaItemIndex; val cur = player.currentMediaItem ?: return
                val s = store.find(cur.mediaId) ?: return
                if (song == s.name || song.startsWith("http") || cur.mediaMetadata.title?.toString() == song) return
                player.replaceMediaItem(i, item(s, song))
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                val s = item?.mediaId?.let(store::find) ?: return
                store.played(s); scope.launch { RadioBrowser.clicked(s.uuid) }
            }
        })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaLibrarySession.Builder(this, player, Callback()).setSessionActivity(open).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        Resume.note(this, null)
        scope.cancel(); main.removeCallbacksAndMessages(null)
        session.release(); player.release()
        super.onDestroy()
    }

    // ---- picking up after an update: while it plays it notes the station every 30 s; an update from the PC closes
    // the app mid-play, and Resume (on MY_PACKAGE_REPLACED) starts that station again if the note is fresh.
    private val beat = object : Runnable {
        override fun run() {
            val playing = player.playWhenReady && player.currentMediaItem != null
            Resume.note(this@RadioService, if (playing) player.currentMediaItem?.mediaId else null)
            if (playing) main.postDelayed(this, 30_000)
        }
    }

    // ---- sleep timer: fades out over the last 20 seconds, then pauses
    private val sleepTick = object : Runnable {
        override fun run() {
            if (sleepAt == 0L) return
            val left = sleepAt - System.currentTimeMillis()
            if (left <= 0) { player.pause(); player.volume = 1f; sleepAt = 0; publishSleep(); return }
            player.volume = if (left < 20000) left / 20000f else 1f
            main.postDelayed(this, 500)
        }
    }
    private fun setSleep(minutes: Int) {
        main.removeCallbacks(sleepTick); player.volume = 1f
        sleepAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0
        if (sleepAt > 0) main.post(sleepTick)
        publishSleep()
    }
    private fun publishSleep() = session.sessionExtras.let { session.setSessionExtras(Bundle().apply { putLong(SLEEP_AT, sleepAt) }) }

    // ---- what Android Auto and the app's own screens see
    private fun item(s: Station, song: String? = null): MediaItem = MediaItem.Builder()
        .setMediaId(s.uuid).setUri(s.url)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(song ?: s.name).setStation(s.name)
            .setArtist(if (song != null) s.name else listOf(s.country, s.tags.split(",").firstOrNull()?.trim()).filter { !it.isNullOrBlank() }.joinToString(" · "))
            .setArtworkUri(s.favicon.takeIf { it.startsWith("http") }?.let(Uri::parse))
            .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION).build())
        .build()
    private fun folder(id: String, title: String, type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsPlayable(false).setIsBrowsable(true).setMediaType(type).build()).build()

    private suspend fun children(id: String): List<MediaItem> = when {
        id == ROOT -> listOf(folder(PINNED, "Pinned"), folder(RECENT, "Recent"), folder(TOP, "Popular"),
            folder(GENRES, "Genres", MediaMetadata.MEDIA_TYPE_FOLDER_GENRES), folder(COUNTRIES, "Countries", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED))
        id == GENRES -> RadioBrowser.tags().take(40).map { folder("tag:${it.name}", it.name.replaceFirstChar { c -> c.uppercase() }) }
        id == COUNTRIES -> RadioBrowser.countries().take(60).map { folder("cc:${it.code}", it.name) }
        else -> stationsOf(id).map(::item)
    }
    private suspend fun stationsOf(id: String): List<Station> {
        val l = when {
            id == PINNED -> store.pins.value
            id == RECENT -> store.recent.value
            id == TOP -> RadioBrowser.top(60)
            id.startsWith("tag:") -> RadioBrowser.byTag(id.removePrefix("tag:"))
            id.startsWith("cc:") -> RadioBrowser.byCountry(id.removePrefix("cc:"))
            else -> emptyList()
        }
        store.remember(l); lists.remove(id); lists[id] = l; return l
    }
    /** A station's list to play in: where it was last listed, else the pinned ones if it is one, else itself. */
    private fun queueFor(s: Station): List<Station> =
        lists.values.reversed().firstOrNull { l -> l.any { it.uuid == s.uuid } } ?: store.pins.value.takeIf { p -> p.any { it.uuid == s.uuid } } ?: listOf(s)

    private inner class Callback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(SessionCommand(CMD_SLEEP, Bundle.EMPTY)).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(cmds).build()
        }
        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            if (customCommand.customAction == CMD_SLEEP) { setSleep(args.getInt("minutes", 0)); return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS)) }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?) =
            Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT, "Radio"), params))
        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?) = scope.future {
            try {
                val all = children(parentId)
                val from = (page * pageSize).coerceAtMost(all.size)
                LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, (from + pageSize).coerceAtMost(all.size))), params)
            } catch (e: Exception) { LibraryResult.ofError<ImmutableList<MediaItem>>(SessionError.network()) }
        }
        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String) =
            Futures.immediateFuture(store.find(mediaId)?.let { LibraryResult.ofItem(item(it), null) } ?: LibraryResult.ofError(SessionError.notFound()))
        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> = scope.future {
            val n = try { val l = RadioBrowser.search(query, limit = 50); store.remember(l); lists.remove("search:$query"); lists["search:$query"] = l; l.size } catch (_: Exception) { 0 }
            session.notifySearchResultChanged(browser, query, n, params)
            LibraryResult.ofVoid()
        }
        override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?) = scope.future {
            val l = lists["search:$query"] ?: try { RadioBrowser.search(query, limit = 50).also { store.remember(it); lists["search:$query"] = it } } catch (_: Exception) { emptyList() }
            LibraryResult.ofItemList(ImmutableList.copyOf(l.drop(page * pageSize).take(pageSize).map(::item)), params)
        }
        // Items arrive with only their id (Android Auto, the app) or a spoken search ("play jazz radio"): make them playable.
        override fun onSetMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) = scope.future {
            val one = mediaItems.singleOrNull()
            val query = one?.requestMetadata?.searchQuery
            val list: List<Station>; val start: Int
            if (one != null && one.mediaId.isBlank() && !query.isNullOrBlank()) {
                list = try { RadioBrowser.search(query, limit = 30) } catch (_: Exception) { emptyList() }; store.remember(list); start = 0
            } else if (one != null) {
                val s = store.find(one.mediaId) ?: Station.from(org.json.JSONObject().put("uuid", one.mediaId).put("url", one.localConfiguration?.uri?.toString() ?: "").put("name", one.mediaMetadata.title ?: ""))
                list = if (s == null) emptyList() else queueFor(s); start = list.indexOfFirst { it.uuid == s?.uuid }.coerceAtLeast(0)
            } else {
                list = mediaItems.mapNotNull { store.find(it.mediaId) }; start = startIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0))
            }
            MediaSession.MediaItemsWithStartPosition(list.map(::item), start, C.TIME_UNSET)
        }
        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.mapNotNull { m -> store.find(m.mediaId)?.let(::item) }.toMutableList())
        // The play button after a reboot or from the car's start: the last station.
        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean) =
            Futures.immediateFuture(store.recent.value.firstOrNull()?.let { s -> queueFor(s).let { l -> MediaSession.MediaItemsWithStartPosition(l.map(::item), l.indexOfFirst { it.uuid == s.uuid }.coerceAtLeast(0), C.TIME_UNSET) } }
                ?: MediaSession.MediaItemsWithStartPosition(emptyList(), 0, C.TIME_UNSET))
    }

    companion object {
        const val ROOT = "root"; const val PINNED = "pinned"; const val RECENT = "recent"; const val TOP = "top"; const val GENRES = "genres"; const val COUNTRIES = "countries"
        const val CMD_SLEEP = "com.david.radio.SLEEP"; const val SLEEP_AT = "sleepAt"
    }
}

private object SessionError {
    fun network() = androidx.media3.session.SessionError(androidx.media3.session.SessionError.ERROR_IO, "The station directory cannot be reached")
    fun notFound() = androidx.media3.session.SessionError(androidx.media3.session.SessionError.ERROR_BAD_VALUE, "No such station")
}
