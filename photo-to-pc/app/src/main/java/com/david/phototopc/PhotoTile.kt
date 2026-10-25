package com.david.phototopc

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.TileService

/** The quick settings tile: one tap opens the camera (works over the lock screen too). */
class PhotoTile : TileService() {
    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startActivityAndCollapse(pi)
    }
}
