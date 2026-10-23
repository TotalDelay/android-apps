package com.david.roomlight.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.david.roomlight.MainActivity
import com.david.roomlight.R
import com.david.roomlight.data.ColorStore
import com.david.roomlight.data.Swatch
import com.david.roomlight.data.WhiteTone
import com.david.roomlight.light.ConnectionState
import com.david.roomlight.light.LightCommand
import com.david.roomlight.light.LightController
import com.david.roomlight.light.LightState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Keeps the PC control server running while PC control is on: a foreground service of
 * the "connected device" kind (it drives the Bluetooth light, has no time limit and may
 * start after a restart), with a small ongoing notification.
 *
 * The server listens on port 8765 on every network, but answers only Tailscale
 * addresses and this phone itself ([AddressFilter]); every other connection is closed
 * at once. Requests are answered by [RemoteApi]; commands go through the same
 * [LightController] calls the app's own buttons use.
 */
class PcControlService : Service() {

    sealed interface Status {
        data object Off : Status
        data object Running : Status
        data class Failed(val why: String) : Status
    }

    companion object {
        private const val TAG = "RoomLightPc"
        private const val CHANNEL = "pc_control"
        private const val NOTIFICATION_ID = 2
        private const val SOCKET_TIMEOUT_MS = 5_000
        private const val WAKE_MS = 20_000L
        private const val WRONG_CODE_DELAY_MS = 400L

        private val _status = MutableStateFlow<Status>(Status.Off)
        val status: StateFlow<Status> = _status.asStateFlow()

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, PcControlService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "could not start PC control", e)
                _status.value = Status.Failed("Android did not allow it to start")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PcControlService::class.java))
        }
    }

    @Volatile private var server: ServerSocket? = null
    private var workers: ExecutorService? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val settings = PcControlSettings.get(this)
        val light = LightController.get(this)
        val allowed = settings.enabled.value && light.hasPermissions()
        try {
            // Without Bluetooth access Android refuses the "connected device" kind; the
            // short kind lets the service end politely in that case.
            startForeground(
                NOTIFICATION_ID, notification(),
                if (allowed) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE,
            )
        } catch (e: Exception) {
            Log.w(TAG, "startForeground refused", e)
            _status.value = Status.Failed("Android did not allow it to start")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!allowed) {
            Log.d(TAG, "not starting: enabled=${settings.enabled.value} permission=${light.hasPermissions()}")
            if (settings.enabled.value) _status.value = Status.Failed("Bluetooth access is needed")
            stopSelf()
            return START_NOT_STICKY
        }
        if (server == null) startServer(light, settings)
        return START_STICKY
    }

    private fun startServer(light: LightController, settings: PcControlSettings) {
        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(RemoteApi.PORT), 16) // every network, IPv4 and IPv6
            }
        } catch (e: IOException) {
            Log.e(TAG, "could not open port ${RemoteApi.PORT}", e)
            _status.value = Status.Failed("Port ${RemoteApi.PORT} is in use")
            stopSelf()
            return
        }
        server = socket
        val pool = Executors.newFixedThreadPool(4)
        workers = pool
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RoomLight:pc")
            .apply { setReferenceCounted(false) }
        val api = RemoteApi(ControllerPort(light, ColorStore.get(this)), code = { settings.code.value })
        _status.value = Status.Running
        Log.d(TAG, "listening on port ${RemoteApi.PORT}")

        Thread({
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break // closed by onDestroy
                }
                if (!AddressFilter.allowed(client.inetAddress)) {
                    Log.d(TAG, "refused ${client.inetAddress?.hostAddress}")
                    client.closeQuietly()
                    continue
                }
                try {
                    pool.execute { serve(client, api) }
                } catch (e: RejectedExecutionException) {
                    client.closeQuietly()
                }
            }
        }, "pc-control-server").start()
    }

    private fun serve(client: Socket, api: RemoteApi) {
        // Keep the phone awake long enough to answer and pass the command to the light.
        wakeLock?.acquire(WAKE_MS)
        client.use { s ->
            try {
                s.soTimeout = SOCKET_TIMEOUT_MS
                val response = try {
                    val req = HttpRequest.read(s.getInputStream())
                    api.handle(req).also {
                        Log.d(TAG, "${req.method} ${req.path} -> ${it.status}")
                        if (it.status == 401) Thread.sleep(WRONG_CODE_DELAY_MS) // slows down guessing
                    }
                } catch (e: BadRequest) {
                    HttpResponse(400, org.json.JSONObject().put("error", e.message ?: "bad request").toString())
                }
                response.write(s.getOutputStream())
            } catch (e: Exception) {
                Log.d(TAG, "connection ended: $e")
            }
        }
    }

    private fun Socket.closeQuietly() = try { close() } catch (_: IOException) {}

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.pc_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_widget_power)
            .setContentTitle(getString(R.string.pc_notification))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    /** Only reached when started with the short kind (no Bluetooth access); it stops at once anyway. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        try { server?.close() } catch (_: IOException) {}
        server = null
        workers?.shutdownNow()
        workers = null
        wakeLock?.let { if (it.isHeld) it.release() }
        if (_status.value == Status.Running) _status.value = Status.Off
        Log.d(TAG, "stopped")
        super.onDestroy()
    }
}

/** The PC's commands, done exactly as the app's buttons do them. */
private class ControllerPort(private val light: LightController, private val colors: ColorStore) : LightPort {
    override fun state(): LightState = light.light.value
    override fun link(): ConnectionState = light.connection.value
    override fun swatches(): List<Swatch> = colors.swatches.value

    override fun power(on: Boolean) = light.setPower(on)

    override fun brightness(level: Int) {
        // Same as the slider: white settings have their own brightness command.
        if (light.light.value.whitePreset != null) light.setWhiteBrightness(level) else light.setBrightness(level)
    }

    // A colour or white is only visible when the light is on, so picking one switches it on (as in the app).
    private fun ensureOn() {
        if (light.light.value.power != true) light.setPower(true)
    }

    override fun color(rgb: Int) {
        ensureOn()
        light.setColor(rgb)
    }

    override fun white(tone: WhiteTone) {
        ensureOn()
        light.setWhitePreset(tone.preset)
    }

    // Test-only. Runs on a server worker thread, so waiting here is fine.
    override fun raw(cmd: LightCommand): RawReply? =
        runBlocking { light.sendRaw(cmd) }?.let { RawReply(it.sent, it.reply) }

    override var autoPressOn: Boolean
        get() = light.autoPressOn
        set(value) { light.autoPressOn = value }
}

/** Starts PC control again after the phone restarts or the app is updated, if it was on. */
class PcControlBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val settings = PcControlSettings.get(context)
                if (settings.enabled.value && LightController.get(context).hasPermissions()) {
                    Log.d("RoomLightPc", "starting after ${intent.action}")
                    PcControlService.start(context)
                }
            }
        }
    }
}
