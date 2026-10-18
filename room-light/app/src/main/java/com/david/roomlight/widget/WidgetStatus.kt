package com.david.roomlight.widget

import android.content.Context
import com.david.roomlight.light.LightController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

/**
 * What the widget shows. Power and the error are kept across restarts (last known
 * state); "sending" only lives in memory so it can never get stuck on.
 */
data class WidgetState(
    /** Last known power, null when unknown. */
    val power: Boolean? = null,
    val sending: Boolean = false,
    /** True when the last tap could not reach the light. */
    val error: Boolean = false,
    /** False until the app has been given Bluetooth access; taps then open the app. */
    val permitted: Boolean = false,
)

object WidgetStatus {
    private const val PREFS = "widget"
    private const val KEY_POWER = "power" // -1 unknown, 0 off, 1 on
    private const val KEY_ERROR = "error"

    @Volatile private var flow: MutableStateFlow<WidgetState>? = null

    fun state(context: Context): StateFlow<WidgetState> = flow(context)

    private fun flow(context: Context): MutableStateFlow<WidgetState> =
        flow ?: synchronized(this) {
            flow ?: run {
                val p = prefs(context)
                val power = when (p.getInt(KEY_POWER, -1)) { 0 -> false; 1 -> true; else -> null }
                MutableStateFlow(
                    WidgetState(
                        power = power,
                        error = p.getBoolean(KEY_ERROR, false),
                        permitted = LightController.get(context).hasPermissions(),
                    ),
                ).also { flow = it }
            }
        }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun setSending(context: Context) = flow(context).update { it.copy(sending = true) }

    /** The result of one tap. [power] null keeps the last known value. */
    fun setResult(context: Context, ok: Boolean, power: Boolean?) {
        val new = flow(context).updateAndGet {
            it.copy(sending = false, error = !ok, power = power ?: it.power)
        }
        prefs(context).edit()
            .putInt(KEY_POWER, when (new.power) { true -> 1; false -> 0; null -> -1 })
            .putBoolean(KEY_ERROR, new.error)
            .apply()
    }

    /** Re-checks Bluetooth access. True when it changed (the widget then needs redrawing). */
    fun refreshPermission(context: Context): Boolean {
        val now = LightController.get(context).hasPermissions()
        val f = flow(context)
        if (f.value.permitted == now) return false
        f.update { it.copy(permitted = now) }
        return true
    }
}
