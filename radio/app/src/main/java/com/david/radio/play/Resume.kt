package com.david.radio.play

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken

/**
 * Keeps playing across an update. Updates come from the PC over Tailscale and install at once, even while the radio
 * plays (in the car too): Android closes the app, installs, then sends MY_PACKAGE_REPLACED. If the radio was playing
 * when it was closed (its note is less than two minutes old), the same station starts again; the car reconnects
 * to the player by itself.
 */
class Resume : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val station = p.getString("station", null) ?: return
        if (System.currentTimeMillis() - p.getLong("at", 0) > FRESH) return
        val pending = goAsync()
        val app = ctx.applicationContext
        val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, RadioService::class.java))).buildAsync()
        future.addListener({
            try {
                val c = future.get()
                c.setMediaItem(MediaItem.Builder().setMediaId(station).build())
                c.prepare(); c.play()
                // Android refuses sound to an app in the background: the first play only brings the player to the
                // front (its notice), so it is asked again once it is there, a few times if needed
                val h = Handler(Looper.getMainLooper())
                for (n in 1..4) h.postDelayed({ if (!c.isPlaying) c.play() }, n * 1_500L)
                h.postDelayed({ c.release() }, 8_000)
            } catch (_: Exception) {}
            pending.finish()
        }, ContextCompat.getMainExecutor(app))
    }

    companion object {
        private const val PREFS = "resume"
        private const val FRESH = 120_000L
        /** What is playing now (null: nothing), with the time, written while it plays. */
        fun note(ctx: Context, station: String?) {
            val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            if (station == null) e.remove("station").remove("at") else e.putString("station", station).putLong("at", System.currentTimeMillis())
            e.apply()
        }
    }
}
