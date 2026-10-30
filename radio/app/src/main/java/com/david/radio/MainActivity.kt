package com.david.radio

import android.Manifest
import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.david.radio.data.PcSync
import com.david.radio.data.Station
import com.david.radio.data.Store
import com.david.radio.play.RadioService
import com.david.radio.ui.RadioApp
import com.david.radio.ui.RadioTheme
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.launch

/** What the screens show of the player. */
data class Now(val station: Station? = null, val song: String = "", val playing: Boolean = false, val buffering: Boolean = false, val error: String = "", val sleepAt: Long = 0)

class MainActivity : ComponentActivity() {
    val now = mutableStateOf(Now())
    private var controller: MediaController? = null
    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = Store.get(this)
        store.onChange = { lifecycleScope.launch { if (!PcSync.run(this@MainActivity)) PcSync.soon(this@MainActivity) } }
        store.onSyncChange = { on -> PcSync.schedule(this); if (on) syncNow() }
        PcSync.schedule(this)
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent { RadioTheme { RadioApp(this, store) } }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, RadioService::class.java))
        val f = MediaController.Builder(this, token).buildAsync()
        f.addListener({
            val c = f.get(); controller = c
            c.addListener(object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) = refresh() })
            refresh()
        }, MoreExecutors.directExecutor())
        if (store.syncOn.value) lifecycleScope.launch { PcSync.run(this@MainActivity) }
    }
    override fun onStop() { controller?.release(); controller = null; super.onStop() }

    private fun refresh() {
        val c = controller ?: return
        val st = c.currentMediaItem?.mediaId?.let(store::find)
        val song = c.mediaMetadata.title?.toString().orEmpty().takeIf { it.isNotBlank() && it != st?.name }.orEmpty()
        now.value = Now(st, song, c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING), c.playbackState == Player.STATE_BUFFERING,
            c.playerError?.let { "No signal, trying again" } ?: "", c.sessionExtras.getLong(RadioService.SLEEP_AT, 0))
    }

    // ---- what the screens call
    fun play(s: Station, list: List<Station>) {
        val c = controller ?: return
        store.remember(list)
        val q = if (list.any { it.uuid == s.uuid }) list else listOf(s)
        c.setMediaItems(q.map { MediaItem.Builder().setMediaId(it.uuid).setUri(it.url).setMediaMetadata(MediaMetadata.Builder().setTitle(it.name).build()).build() }, q.indexOfFirst { it.uuid == s.uuid }, 0)
        c.prepare(); c.play()
    }
    fun toggle() { val c = controller ?: return; if (c.isPlaying) c.pause() else { if (c.playerError != null || c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() } }
    fun stop() { controller?.stop(); controller?.clearMediaItems() }
    fun next() { controller?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() else if (it.mediaItemCount > 1) it.seekToDefaultPosition(0) } }
    fun prev() { controller?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else if (it.mediaItemCount > 1) it.seekToDefaultPosition(it.mediaItemCount - 1) } }
    fun random(pool: List<Station>) { if (pool.isEmpty()) return; val recent = store.recent.value.take(10).map { it.uuid }.toSet(); val p = pool.filter { it.uuid !in recent }.ifEmpty { pool }; play(p.random(), pool) }
    fun sleep(minutes: Int) { controller?.sendCustomCommand(SessionCommand(RadioService.CMD_SLEEP, Bundle.EMPTY), Bundle().apply { putInt("minutes", minutes) }) }
    fun syncNow() { if (store.syncOn.value) lifecycleScope.launch { if (!PcSync.run(this@MainActivity)) PcSync.soon(this@MainActivity) } }
}
