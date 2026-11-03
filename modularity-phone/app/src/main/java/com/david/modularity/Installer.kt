package com.david.modularity

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Apps sent from the PC (a session's phone_install tool, engine/phoneapps.ts on the PC). The PC keeps a list of
 * apps waiting for the phone; this asks for it every time the connection to the PC opens and whenever the PC says a
 * new one is ready, downloads each app file through the phone door and installs it right away, even while that app
 * is in use (Android closes it for a moment). Each step is reported back: installing, installed, needs-tap, failed.
 *
 * Updates of apps this app installed before go in without a tap. The first install of an app (or an app first put
 * on by cable) needs one tap: a notice opens Android's install screen. Its own updates work the same way: the app is
 * closed, Android starts it again (MY_PACKAGE_REPLACED) and the next look at the list sees the new file is on the
 * phone and reports it installed.
 */
object Installer {
    private val queue = Executors.newSingleThreadExecutor()
    private val taken = ConcurrentHashMap.newKeySet<String>()   // ids handed to Android in this run of the app
    private val hashes = ConcurrentHashMap<String, Pair<Long, String>>()   // installed file -> (modified, sha256)
    val pendingConfirms = ConcurrentHashMap<String, Intent>()
    var onUpdateReady: ((id: String, label: String, version: String) -> Unit)? = null

    fun check(ctx: Context) {
        val app = ctx.applicationContext
        queue.execute { try { look(app) } catch (_: Exception) {} }
    }

    fun launchConfirm(ctx: Context, id: String?): Boolean {
        val intent = (if (id != null) pendingConfirms[id] else null) ?: pendingConfirms.values.firstOrNull()
        if (intent != null) {
            try {
                ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: Exception) {}
        }
        check(ctx)
        return false
    }

    private fun look(ctx: Context) {
        val pc = Pc(ctx)
        val list = JSONArray(get(pc, "/apps"))
        // its own update last: installing it closes this app
        val items = (0 until list.length()).map { list.getJSONObject(it) }.sortedBy { it.optString("package") == ctx.packageName }
        for (a in items) {
            val id = a.getString("id"); val pkg = a.getString("package")
            if (installedSha(ctx, pkg) == a.optString("sha256")) { report(pc, id, "installed"); taken.remove(id); continue }
            if (a.optString("state") == "needs-tap" && id in taken) continue   // its notice is still there
            if (!taken.add(id)) continue
            try { install(ctx, pc, a) } catch (e: Exception) {
                taken.remove(id)
                // could not reach the PC mid-download: it stays waiting and is tried again on the next look
                try { report(pc, id, "waiting", "download broke off: ${e.message}") } catch (_: Exception) {}
            }
        }
    }

    private fun install(ctx: Context, pc: Pc, a: JSONObject) {
        val id = a.getString("id"); val pkg = a.getString("package"); val size = a.optLong("size", -1)
        report(pc, id, "installing")
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(pkg)
            if (size > 0) setSize(size)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sid = pi.createSession(params)
        try {
            pi.openSession(sid).use { s ->
                val c = open(pc, "/apps/$id/apk")
                c.inputStream.use { input -> s.openWrite("base.apk", 0, size).use { out -> input.copyTo(out, 256 * 1024); s.fsync(out) } }
                c.disconnect()
                val done = Intent(ctx, Result::class.java).setPackage(ctx.packageName)
                    .putExtra("id", id).putExtra("label", a.optString("label", pkg)).putExtra("version", a.optString("versionName"))
                val pend = PendingIntent.getBroadcast(ctx, sid, done, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                s.commit(pend.intentSender)
            }
        } catch (e: Exception) { try { pi.abandonSession(sid) } catch (_: Exception) {}; throw e }
    }

    /** What Android said about one install. */
    class Result : BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) {
            val id = i.getStringExtra("id") ?: return
            val label = i.getStringExtra("label") ?: "App"; val version = i.getStringExtra("version") ?: ""
            val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            val nm = ctx.getSystemService(NotificationManager::class.java); channels(nm)
            val code = id.hashCode()
            val (state, detail) = when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val confirm = i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (confirm != null) {
                        pendingConfirms[id] = confirm
                        onUpdateReady?.invoke(id, label, version)
                        nm.notify(code, Notification.Builder(ctx, CH_ASK).setSmallIcon(R.drawable.ic_notice)
                            .setContentTitle("Install $label").setContentText("Tap to install it. Later updates go in without a tap.")
                            .setContentIntent(PendingIntent.getActivity(ctx, code, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                            .setAutoCancel(true).build())
                    }
                    "needs-tap" to null
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    nm.notify(code, Notification.Builder(ctx, CH_DONE).setSmallIcon(R.drawable.ic_notice)
                        .setContentTitle("$label updated").setContentText(if (version.isNotBlank()) "Version $version from the PC" else "From the PC")
                        .setTimeoutAfter(60_000).setAutoCancel(true).build())
                    "installed" to null
                }
                else -> {
                    val why = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android gave no reason (status $status)"
                    if (status != PackageInstaller.STATUS_FAILURE_ABORTED) nm.notify(code, Notification.Builder(ctx, CH_ASK).setSmallIcon(R.drawable.ic_notice)
                        .setContentTitle("$label could not be installed").setContentText(why).setStyle(Notification.BigTextStyle().bigText(why))
                        .setAutoCancel(true).build())
                    else nm.cancel(code)
                    // turned down on Android's screen: asked again the next time the list is read
                    (if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "waiting" to "the install was cancelled on the phone; it is offered again" else "failed" to why)
                }
            }
            if (state != "needs-tap") taken.remove(id)
            val pending = goAsync()
            thread { try { report(Pc(ctx), id, state, detail) } catch (_: Exception) {}; pending.finish() }
        }
    }

    // ---- small helpers
    private fun installedSha(ctx: Context, pkg: String): String? = try {
        val f = File(ctx.packageManager.getPackageInfo(pkg, 0).applicationInfo!!.sourceDir)
        val known = hashes[f.path]
        if (known != null && known.first == f.lastModified()) known.second
        else {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s -> val b = ByteArray(256 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }.also { hashes[f.path] = f.lastModified() to it }
        }
    } catch (_: Exception) { null }

    private fun open(pc: Pc, path: String): HttpURLConnection = (URL("${pc.base}$path").openConnection() as HttpURLConnection).apply {
        setRequestProperty("x-key", pc.key); connectTimeout = 10_000; readTimeout = 60_000
    }
    private fun get(pc: Pc, path: String): String { val c = open(pc, path); try { return c.inputStream.bufferedReader().readText() } finally { c.disconnect() } }
    private fun report(pc: Pc, id: String, state: String, detail: String? = null) {
        val c = open(pc, "/apps/$id/state")
        c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("content-type", "application/json")
        c.outputStream.use { it.write(JSONObject().put("state", state).apply { if (detail != null) put("detail", detail) }.toString().toByteArray()) }
        c.responseCode; c.disconnect()
    }

    const val CH_ASK = "installs"; const val CH_DONE = "installed"
    fun channels(nm: NotificationManager) {
        nm.createNotificationChannel(NotificationChannel(CH_ASK, "App installs that need you", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "Apps updated from the PC", NotificationManager.IMPORTANCE_LOW))
    }
}
