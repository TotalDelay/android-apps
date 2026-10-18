package com.david.roomlight.widget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.glance.appwidget.updateAll
import com.david.roomlight.MainActivity
import com.david.roomlight.R
import com.david.roomlight.light.LightCommand
import com.david.roomlight.light.LightController
import com.david.roomlight.light.ConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs one widget tap while the app is closed: connect, send, disconnect.
 *
 * Started by the widget as a short foreground service of the "connected device"
 * kind, which current Android allows to start from a widget tap and to use
 * Bluetooth from the background. It reuses [LightController] for all Bluetooth
 * work (plain connection, no pairing, no audio). The notification Android requires
 * is only shown if a send takes longer than about ten seconds.
 */
class LightWidgetService : Service() {

    companion object {
        private const val TAG = "RoomLightWidget"
        private const val CHANNEL = "widget"
        private const val NOTIFICATION_ID = 1
        /** The whole tap gives up after this (connect, search, send). */
        private const val TAP_TIMEOUT_MS = 40_000L

        private const val EXTRA_ACTION = "action"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_VALUE = "value"
        private const val ACTION_TOGGLE = "toggle"
        private const val ACTION_COLOR = "color"

        fun toggleIntent(context: Context) = Intent(context, LightWidgetService::class.java)
            .setData(Uri.parse("roomlight-widget://toggle"))
            .putExtra(EXTRA_ACTION, ACTION_TOGGLE)

        fun colorIntent(context: Context, c: WidgetColor) = Intent(context, LightWidgetService::class.java)
            // A distinct address per circle, so Android keeps one tap target per colour.
            .setData(Uri.parse("roomlight-widget://color/${c.kind}/${c.value}"))
            .putExtra(EXTRA_ACTION, ACTION_COLOR)
            .putExtra(EXTRA_KIND, c.kind.name)
            .putExtra(EXTRA_VALUE, c.value)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Taps run one after the other. */
    private val oneAtATime = Mutex()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val light = LightController.get(this)
        if (!light.hasPermissions()) {
            // The widget was drawn before access was taken away. Android still needs
            // startForeground(); the short kind needs no Bluetooth access.
            val type = if (Build.VERSION.SDK_INT >= 34) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            startForeground(NOTIFICATION_ID, notification(), type)
            Log.d(TAG, "no Bluetooth access: opening the app")
            try {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                Log.w(TAG, "could not open the app", e)
            }
            scope.launch {
                WidgetStatus.refreshPermission(this@LightWidgetService)
                RoomLightWidget().updateAll(this@LightWidgetService)
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

        val action = intent?.getStringExtra(EXTRA_ACTION)
        val color = if (action == ACTION_COLOR) {
            val kind = intent.getStringExtra(EXTRA_KIND)?.let { k -> WidgetColor.Kind.entries.find { it.name == k } }
            if (kind == null) null else WidgetColor("", 0, kind, intent.getIntExtra(EXTRA_VALUE, 0))
        } else null

        scope.launch {
            oneAtATime.withLock {
                try {
                    when {
                        action == ACTION_TOGGLE -> toggle(light)
                        color != null -> send(light, *color.commands())
                        else -> Log.w(TAG, "unknown widget action $action")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "widget action failed", e)
                    WidgetStatus.setResult(this@LightWidgetService, ok = false, power = null)
                    RoomLightWidget().updateAll(this@LightWidgetService)
                }
            }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private suspend fun toggle(light: LightController) {
        perform(light) {
            // Ask the light first so the button does the right thing even if it was
            // switched with the remote; fall back to what we knew.
            if (!light.sendAndWait(LightCommand.getLedStatus())) return@perform false
            val on = light.light.value.power ?: WidgetStatus.state(this).value.power ?: false
            light.sendAndWait(LightCommand.power(!on))
        }
    }

    private suspend fun send(light: LightController, vararg cmds: LightCommand) {
        perform(light) { light.sendAndWait(*cmds) }
    }

    /** Shows "sending", runs [work], disconnects (unless the app was already connected), shows the result. */
    private suspend fun perform(light: LightController, work: suspend () -> Boolean) {
        WidgetStatus.setSending(this)
        RoomLightWidget().updateAll(this)
        val wasConnected = light.connection.value is ConnectionState.Connected
        val ok = withTimeoutOrNull(TAP_TIMEOUT_MS) { work() } == true
        if (!wasConnected) light.disconnectWhenIdle()
        Log.d(TAG, "widget tap done: ok=$ok connection=${light.connection.value}")
        WidgetStatus.setResult(this, ok, if (ok) light.light.value.power else null)
        RoomLightWidget().updateAll(this)
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.widget_channel), NotificationManager.IMPORTANCE_MIN),
            )
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_widget_power)
            .setContentTitle(getString(R.string.widget_sending))
            .setOngoing(true)
            .build()
    }

    /** Android ends short services after a few minutes; ours finish in seconds anyway. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
