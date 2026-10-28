package com.david.modularity

import android.content.Context

/** Where the PC is and the key its phone door wants (same door as Photo to PC). Defaults are baked in at build time. */
class Pc(context: Context) {
    private val prefs = context.getSharedPreferences("pc", Context.MODE_PRIVATE)
    var address: String
        get() = prefs.getString("address", null) ?: BuildConfig.PC_ADDRESS
        set(v) = prefs.edit().putString("address", v.trim()).apply()
    var key: String
        get() = prefs.getString("key", null) ?: BuildConfig.PC_KEY
        set(v) = prefs.edit().putString("key", v.trim()).apply()
    val base get() = "http://$address"
    /** The phone app's page: the full app, chats as reels (ui/phone.js on the PC). */
    val appUrl get() = "$base/?mode=phone&key=$key"
}
