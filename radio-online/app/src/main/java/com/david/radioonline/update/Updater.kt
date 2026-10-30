package com.david.radioonline.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Self-update from the public releases page (TotalDelay/radio-releases).
 * Call [checkInBackground] on app start; it checks at most once a day.
 */
object Updater {
    private const val TAG = "RadioUpdater"
    const val LATEST_URL =
        "https://github.com/TotalDelay/radio-releases/releases/latest/download/latest.json"

    private const val PREFS = "updater"
    private const val KEY_LAST_CHECK = "last_check"
    private const val APK_NAME = "update.apk"

    private val running = AtomicBoolean(false)

    /** Checks once a day at most, on a background thread. Safe to call from onCreate. */
    fun checkInBackground(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!UpdateCheck.isCheckDue(prefs.getLong(KEY_LAST_CHECK, 0L), now)) return
        if (!running.compareAndSet(false, true)) return
        Thread({
            try {
                val ok = checkAndInstall(app)
                // Remember the check only when the server answered, so a failed
                // check (no network) is retried on the next start.
                if (ok) prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
            } catch (t: Throwable) {
                Log.w(TAG, "update check failed", t)
            } finally {
                running.set(false)
            }
        }, "radio-updater").start()
    }

    /** Blocking, for the background job. Skips (and counts as done) when a check is already running. */
    fun checkNowIfIdle(context: Context): Boolean {
        if (!running.compareAndSet(false, true)) return true
        try {
            return checkAndInstall(context)
        } finally {
            running.set(false)
        }
    }

    /** Blocking. Returns true when latest.json was read (update or not). */
    fun checkAndInstall(context: Context): Boolean {
        val json = try {
            fetchText(LATEST_URL)
        } catch (t: Throwable) {
            Log.i(TAG, "no latest.json: ${t.message}"); return false
        }
        val info = UpdateCheck.parse(json) ?: run {
            Log.w(TAG, "latest.json not usable"); return false
        }
        val installed = installedVersionCode(context)
        if (!UpdateCheck.isNewer(info, installed)) {
            Log.i(TAG, "up to date ($installed, latest ${info.versionCode})"); return true
        }
        Log.i(TAG, "update $installed -> ${info.versionCode} (${info.versionName})")
        val apk = File(context.cacheDir, APK_NAME)
        download(info.apkUrl, apk)
        install(context, apk)
        return true
    }

    fun installedVersionCode(context: Context): Long {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
        else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true // GitHub redirects to its file servers (https to https)
        c.setRequestProperty("User-Agent", "RadioOnline-Updater")
        if (c.responseCode !in 200..299) {
            val code = c.responseCode
            c.disconnect()
            throw IllegalStateException("HTTP $code for $url")
        }
        return c
    }

    private fun fetchText(url: String): String {
        val c = open(url)
        try {
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun download(url: String, target: File) {
        val tmp = File(target.parentFile, target.name + ".part")
        val c = open(url)
        try {
            c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        } finally {
            c.disconnect()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true); tmp.delete()
        }
    }

    /** Hands the APK to Android. The result arrives in [UpdateResultReceiver]. */
    private fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) {
            // Silent when Android allows it (we installed the current version ourselves);
            // otherwise Android asks once and the receiver shows its dialog.
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(context, UpdateResultReceiver::class.java)
                .setAction(UpdateResultReceiver.ACTION)
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            // Android fills in the result, so the intent must be mutable on 12+.
            if (Build.VERSION.SDK_INT >= 31) flags = flags or PendingIntent.FLAG_MUTABLE
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        }
    }

    /** After a failed or cancelled install: check again on the next start or return to the app. */
    internal fun forgetLastCheck(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_LAST_CHECK).apply()
    }

    /** Called by the receiver once the install is over (or failed). */
    internal fun cleanUp(context: Context) {
        File(context.cacheDir, APK_NAME).delete()
    }
}
