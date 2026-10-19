package com.david.roomlight.remote

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether PC control is on and the pairing code, kept in the app's settings. One per app: [get]. */
class PcControlSettings private constructor(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _code = MutableStateFlow(
        prefs.getString(KEY_CODE, null) ?: PairingCode.generate().also { prefs.edit().putString(KEY_CODE, it).apply() },
    )
    /** Made once on first use and kept until "New code". */
    val code: StateFlow<String> = _code.asStateFlow()

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /** Makes a new code (the PC has to be paired again). */
    fun newCode(): String = PairingCode.generate().also { setCode(it) }

    /** Puts back an earlier code (Undo). */
    fun setCode(code: String) {
        _code.value = code
        prefs.edit().putString(KEY_CODE, code).apply()
    }

    companion object {
        private const val PREFS = "pc_control"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_CODE = "code"

        @Volatile private var instance: PcControlSettings? = null

        fun get(context: Context): PcControlSettings =
            instance ?: synchronized(this) {
                instance ?: PcControlSettings(context.applicationContext).also { instance = it }
            }
    }
}
