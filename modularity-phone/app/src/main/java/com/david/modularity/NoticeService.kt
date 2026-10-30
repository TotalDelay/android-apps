package com.david.modularity

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Notices while the app is closed: a small always-on connection to the PC's live events (only the
 * few kinds it needs: "notice" for done / waiting for you / stopped, and quick questions). Each becomes
 * a phone notification; tapping it opens that chat. A quick question has an Accept button that takes the
 * proposed answer, like the card on the PC. It reconnects by itself (PC asleep, phone out of signal).
 * It also hands apps sent from the PC to the Installer (each time it connects, and on "phoneapp.ready").
 */
class NoticeService : Service() {
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_LINK, "Connection to the PC", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(CH_NOTICE, "Done and waiting for you", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_QUESTION, "Quick questions", NotificationManager.IMPORTANCE_HIGH))
        Installer.channels(nm)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val link = Notification.Builder(this, CH_LINK).setSmallIcon(R.drawable.ic_notice).setContentTitle("Modularity")
            .setContentText("Listening for notices from the PC").setContentIntent(openApp(null, 0)).setOngoing(true).build()
        startForeground(1, link, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (!running) { running = true; thread(name = "notices") { listen() } }
        return START_STICKY
    }

    override fun onDestroy() { running = false; super.onDestroy() }

    private fun listen() {
        var wait = 3_000L
        while (running) {
            val pc = Pc(this)
            try {
                val c = URL("${pc.base}/events?type=notice,question.asked,question.closed,phoneapp.ready").openConnection() as HttpURLConnection
                c.setRequestProperty("x-key", pc.key)
                c.connectTimeout = 10_000; c.readTimeout = 60_000   // the stream sends a ping every 20 s
                c.inputStream.bufferedReader().use { r ->
                    wait = 3_000L
                    Installer.check(this)   // apps the PC kept for the phone while it was away
                    while (running) {
                        val line = r.readLine() ?: break
                        if (line.startsWith("data: ")) try { onEvent(JSONObject(line.substring(6))) } catch (_: Exception) {}
                    }
                }
                c.disconnect()
            } catch (_: Exception) {}
            Thread.sleep(wait); wait = minOf(wait * 2, 60_000L)
        }
    }

    private fun onEvent(ev: JSONObject) {
        val nm = getSystemService(NotificationManager::class.java)
        val session = ev.optString("session").ifBlank { null }
        when (ev.optString("type")) {
            "notice" -> {
                val id = (session ?: ev.optString("title")).hashCode()
                nm.notify(id, Notification.Builder(this, CH_NOTICE).setSmallIcon(R.drawable.ic_notice)
                    .setContentTitle(ev.optString("title")).setContentText(ev.optString("body"))
                    .setStyle(Notification.BigTextStyle().bigText(ev.optString("body")))
                    .setContentIntent(openApp(session, id)).setAutoCancel(true).build())
            }
            "question.asked" -> {
                val q = ev.optString("question"); val id = q.hashCode()
                val text = ev.optString("text"); val proposed = ev.optString("proposed")
                val accept = PendingIntent.getBroadcast(this, id, Intent(this, Accept::class.java).putExtra("question", q).putExtra("id", id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                nm.notify(id, Notification.Builder(this, CH_QUESTION).setSmallIcon(R.drawable.ic_notice)
                    .setContentTitle(text).setContentText("Proposed: $proposed").setSubText(ev.optString("title"))
                    .setStyle(Notification.BigTextStyle().bigText("Proposed: $proposed"))
                    .addAction(Notification.Action.Builder(null, "Accept", accept).build())
                    .setContentIntent(openApp(session, id)).setAutoCancel(true).build())
            }
            "question.closed" -> nm.cancel(ev.optString("question").hashCode())
            "phoneapp.ready" -> Installer.check(this)
        }
    }

    private fun openApp(session: String?, code: Int): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (session != null) i.putExtra("session", session)
        return PendingIntent.getActivity(this, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Accept on a quick question's notice: takes the proposed answer (an answer without text). */
    class Accept : BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) {
            val q = i.getStringExtra("question") ?: return
            val pending = goAsync()
            thread {
                try {
                    val pc = Pc(ctx)
                    val c = URL("${pc.base}/questions/${q}/answer").openConnection() as HttpURLConnection
                    c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("x-key", pc.key); c.setRequestProperty("content-type", "application/json")
                    c.outputStream.use { it.write("{}".toByteArray()) }
                    c.responseCode; c.disconnect()
                    ctx.getSystemService(NotificationManager::class.java).cancel(i.getIntExtra("id", 0))
                } catch (_: Exception) {}
                pending.finish()
            }
        }
    }

    /** Starts listening again after the phone restarts or the app is updated. */
    class Starter : BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) { start(ctx) }
    }

    companion object {
        const val CH_LINK = "link"; const val CH_NOTICE = "notices"; const val CH_QUESTION = "questions"
        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, NoticeService::class.java)) } catch (_: Exception) {}
        }
    }
}
