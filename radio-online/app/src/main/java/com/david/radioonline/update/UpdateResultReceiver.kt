package com.david.radioonline.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log

/** Gets the result of an update install from Android. */
class UpdateResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android wants David to confirm (first self-update, or silent not allowed).
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    // From the background Android may not show the dialog: a notice lets them tap it later.
                    notifyReady(context, confirm)
                    try {
                        context.startActivity(confirm)
                    } catch (t: Throwable) {
                        Log.w(TAG, "could not show install dialog", t)
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Log.i(TAG, "update installed")
                context.getSystemService(android.app.NotificationManager::class.java)?.cancel(NOTE_ID)
                Updater.cleanUp(context)
            }
            else -> {
                Log.w(TAG, "update failed: status $status $message")
                Updater.cleanUp(context)
                // Often the first time: Android sent them to Settings to allow installs. Try again when they come back.
                Updater.forgetLastCheck(context)
            }
        }
    }

    private fun notifyReady(context: Context, confirm: Intent) {
        try {
            val nm = context.getSystemService(android.app.NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
                android.app.NotificationChannel("updates", "App updates", android.app.NotificationManager.IMPORTANCE_DEFAULT))
            val tap = android.app.PendingIntent.getActivity(context, 7, confirm,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(context, "updates")
                else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
            nm.notify(NOTE_ID, b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Radio: new version ready")
                .setContentText("Tap to install the update")
                .setContentIntent(tap).setAutoCancel(true).build())
        } catch (t: Throwable) {
            Log.w(TAG, "could not post update notice", t)
        }
    }

    companion object {
        private const val NOTE_ID = 4711
        private const val TAG = "RadioUpdater"
        const val ACTION = "com.david.radioonline.UPDATE_RESULT"
    }
}
