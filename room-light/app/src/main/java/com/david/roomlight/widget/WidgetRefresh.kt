package com.david.roomlight.widget

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.glance.appwidget.updateAll
import androidx.startup.Initializer
import android.util.Log
import com.david.roomlight.data.ColorStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Redraws the widget when Bluetooth access changes while the app is open (granted
 * on the app's first screen), so its taps switch from "open the app" to acting
 * directly, and whenever the saved colour list changes (add, delete, reorder, undo,
 * restore defaults), so the widget's circles always match the app's grid.
 * Runs once at app start; costs nothing otherwise.
 */
class WidgetRefreshInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        val app = context.applicationContext as Application
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            // Every change of the list goes through this one flow; skip the value it starts with.
            ColorStore.get(app).swatches.drop(1).collectLatest {
                try {
                    RoomLightWidget().updateAll(app)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w("RoomLightWidget", "could not redraw the widget", e)
                }
            }
        }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private fun check() {
                if (WidgetStatus.refreshPermission(app)) scope.launch { RoomLightWidget().updateAll(app) }
            }

            override fun onActivityResumed(activity: Activity) = check()
            override fun onActivityPaused(activity: Activity) = check()
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
