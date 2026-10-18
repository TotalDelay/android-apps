package com.david.roomlight.widget

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.glance.appwidget.updateAll
import androidx.startup.Initializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Redraws the widget when Bluetooth access changes while the app is open (granted
 * on the app's first screen), so its taps switch from "open the app" to acting
 * directly. Runs once at app start; costs nothing otherwise.
 */
class WidgetRefreshInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        val app = context.applicationContext as Application
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
