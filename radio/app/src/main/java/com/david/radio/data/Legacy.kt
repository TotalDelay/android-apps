package com.david.radio.data

import android.content.Context
import androidx.work.WorkManager

/** One-time cleanup of the old PC sync: stop its background jobs so the phone no longer looks for the PC. */
object Legacy {
    fun cancelOldJobs(ctx: Context) {
        val prefs = ctx.getSharedPreferences("radio", Context.MODE_PRIVATE)
        if (prefs.getBoolean("oldJobsCancelled", false)) return
        val wm = WorkManager.getInstance(ctx)
        wm.cancelUniqueWork("pins"); wm.cancelUniqueWork("pins-now")
        prefs.edit().putBoolean("oldJobsCancelled", true).apply()
    }
}
