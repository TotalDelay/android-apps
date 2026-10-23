package com.david.roomlight.light

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.david.roomlight.light.LightProtocol as P

/**
 * Talks to the room light over a plain Bluetooth LE connection.
 *
 * - One instance per app process: [LightController.get].
 * - Every command goes through one serial queue (Bluetooth LE allows one operation
 *   at a time). A newer value of the same command replaces an older queued one.
 * - After the light accepts a colour or white preset, [AutoPress] presses the
 *   brightness slider for the user (the light jumps to full on those).
 * - Connects on demand: the first queued command connects (direct by address,
 *   falling back to a scan). After [IDLE_MS] with nothing sent it disconnects.
 * - Never pairs/bonds and never touches audio profiles, except a read-only look at
 *   which devices the phone uses as a speaker (see [speakerInUse]).
 */
@SuppressLint("MissingPermission") // every Bluetooth call is guarded by hasPermissions()
class LightController private constructor(context: Context) {

    companion object {
        private const val TAG = "RoomLight"
        const val IDLE_MS = 40_000L
        private const val DIRECT_CONNECT_MS = 5_000L
        private const val SCAN_MS = 10_000L
        private const val SCAN_CONNECT_MS = 8_000L
        private const val OP_MS = 3_000L
        private const val DISCOVER_MS = 6_000L
        private const val PREFS = "light"
        private const val KEY_ADDRESS = "address"
        private const val KEY_NAME = "name"
        // The last brightness levels the light took (the widget's slider level when the app is closed).
        private const val KEY_BRIGHTNESS = "brightness"
        private const val KEY_WHITE_BRIGHTNESS = "white_brightness"

        @Volatile private var instance: LightController? = null

        fun get(context: Context): LightController =
            instance ?: synchronized(this) {
                instance ?: LightController(context.applicationContext).also { instance = it }
            }
    }

    private val app = context.applicationContext
    private val manager = app.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    /** Starts from the brightness levels remembered from last time, so the widget can use them too. */
    private val remembered = LightState(
        brightness = prefs.getInt(KEY_BRIGHTNESS, -1).takeIf { it in 0..255 },
        whiteBrightness = prefs.getInt(KEY_WHITE_BRIGHTNESS, -1).takeIf { it in 0..255 },
    )

    private val _light = MutableStateFlow(remembered)
    val light: StateFlow<LightState> = _light.asStateFlow()

    /** What the light has actually accepted (or reported). [light] returns to this when sending fails. */
    @Volatile private var confirmed = remembered

    /** True when the phone currently uses the light as a Bluetooth speaker. */
    private val _speakerInUse = MutableStateFlow(false)
    val speakerInUse: StateFlow<Boolean> = _speakerInUse.asStateFlow()

    private val queue = CommandQueue()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    // Callers of sendAndWait() waiting for the queue to empty. Declared before init: the worker uses it.
    private val waiters = ArrayList<CompletableDeferred<Boolean>>()
    @Volatile private var releaseRequested = false

    // Connection session. Only the worker coroutine opens/closes it; the callback
    // only completes the waits below and flags a lost link.
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var ready = false
    private var writeChar: BluetoothGattCharacteristic? = null
    private var readChar: BluetoothGattCharacteristic? = null
    @Volatile private var connectWait: CompletableDeferred<Boolean>? = null
    @Volatile private var discoverWait: CompletableDeferred<Boolean>? = null
    @Volatile private var opWait: CompletableDeferred<OpResult>? = null

    private class OpResult(val status: Int, val value: ByteArray? = null)

    // When the last write started (for the log).
    private var lastWriteAt = 0L

    /**
     * Test-only raw commands from the PC (see [sendRaw]), waiting for the reply read from
     * a041 after their write: completed with the bytes read, or null when not sent.
     */
    private val rawWaits = HashMap<LightCommand, CompletableDeferred<ByteArray?>>()

    /**
     * Test-only switch (PC control "/debug/autopress"): false stops [AutoPress] from
     * pressing brightness after colours, so experiments see the light's own behaviour.
     * Not saved: every app start begins with it on.
     */
    @Volatile var autoPressOn = true

    /** Commands someone waits on (see [queueAndTrack]): completed true once the light acknowledged them. */
    private val tracked = HashMap<LightCommand, CompletableDeferred<Boolean>>()

    /** Presses the brightness slider after each colour, through the same queue as the slider. */
    private val autoPress = AutoPress(
        scope = scope,
        state = { _light.value },
        write = ::queueAndTrack,
        onIdle = { wake.trySend(Unit) },
        log = { Log.d(TAG, it) },
    )

    /**
     * Test builds only: with a file named "pretend_light" in the app's files folder, no
     * Bluetooth is used and every write is just logged and acknowledged after 80 ms, so
     * the exact bytes and timing can be checked on the emulator, which has no light.
     */
    private val pretendLight: Boolean
        get() = (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
            java.io.File(app.filesDir, "pretend_light").exists()

    init {
        scope.launch { worker() }
    }

    // ---------------------------------------------------------------- public API

    /** The light's address in use (remembered after a scan finds it). */
    val address: String get() = prefs.getString(KEY_ADDRESS, null) ?: P.DEFAULT_ADDRESS

    /** Connects (if needed) and refreshes power and brightness from the light. */
    fun connect() {
        // Opening the app can ask several times in a row (create, start, permission granted); once is enough.
        val now = SystemClock.elapsedRealtime()
        if (now - lastConnectRequest < 1_500 && _connection.value !is ConnectionState.Failed) return
        lastConnectRequest = now
        send(LightCommand.getLedStatus())
    }

    @Volatile private var lastConnectRequest = 0L

    fun setPower(on: Boolean) = send(LightCommand.power(on))

    fun setBrightness(level: Int) = send(LightCommand.brightness(level))

    /** [rgb] is 0xRRGGBB. */
    fun setColor(rgb: Int) = send(LightCommand.rgb(rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF))

    /** White presets 1..6 (iLink names 1-5: White, Natural light, Sunlight, Sunset, Candlelight). */
    fun setWhitePreset(preset: Int) = send(LightCommand.whitePreset(preset))

    fun setWhiteBrightness(level: Int) = send(LightCommand.whiteBrightness(level))

    /** Warm (0) to cool (255) on the white channel. */
    fun setWarmCool(level: Int) = send(LightCommand.warmCool(level))

    /** iLink sends mode 3 when opening its white tab. */
    fun selectMode(mode: Int) = send(LightCommand.selectMode(mode))

    /**
     * Queues any command; the brightness slider comes here too. Replaces an older queued
     * command with the same code. Stops a pending automatic brightness press.
     */
    fun send(cmd: LightCommand) {
        autoPress.userSent(cmd)
        enqueue(cmd)
        wake.trySend(Unit)
    }

    /** What came back from a raw command: [reply] is what a041 held after the write (often empty). */
    class RawResult(val sent: ByteArray, val reply: ByteArray)

    /**
     * Test-only (PC control "/debug/raw"): sends [cmd] through the same queue and write as
     * every other command, then reads a041 and returns what it holds. Never starts a
     * brightness press, and stops a pending one. Null when the light could not be reached.
     */
    suspend fun sendRaw(cmd: LightCommand, timeoutMs: Long = 30_000L): RawResult? {
        val done = CompletableDeferred<ByteArray?>()
        synchronized(rawWaits) { rawWaits[cmd] = done }
        autoPress.userSent(cmd)
        enqueue(cmd)
        wake.trySend(Unit)
        val reply = withTimeoutOrNull(timeoutMs) { done.await() }
        synchronized(rawWaits) { rawWaits.remove(cmd) }
        return reply?.let { RawResult(cmd.frame, it) }
    }

    private fun isRaw(cmd: LightCommand) = synchronized(rawWaits) { cmd in rawWaits }

    /** What [AutoPress] uses: the same queue and worker as [send], plus a signal once the light took it. */
    private fun queueAndTrack(cmd: LightCommand): CompletableDeferred<Boolean> {
        val done = CompletableDeferred<Boolean>()
        synchronized(tracked) { tracked[cmd] = done }
        enqueue(cmd)
        wake.trySend(Unit)
        return done
    }

    private fun enqueue(cmd: LightCommand) {
        // Show the change at once; it is rolled back if the light can't be reached.
        _light.update { it.applying(cmd) }
        queue.add(cmd).forEach { finished(it, false) }
        Log.d(TAG, "queued $cmd")
    }

    /** Tells whoever waits on [cmd] whether the light took it (false: replaced, dropped or failed). */
    private fun finished(cmd: LightCommand, ok: Boolean) {
        synchronized(tracked) { tracked.remove(cmd) }?.complete(ok)
        if (!ok) synchronized(rawWaits) { rawWaits.remove(cmd) }?.complete(null)
    }

    /** Saves the brightness levels the light now has, for the next start (app or widget). */
    private fun saveLevels(s: LightState) {
        val edit = prefs.edit()
        s.brightness?.let { edit.putInt(KEY_BRIGHTNESS, it) }
        s.whiteBrightness?.let { edit.putInt(KEY_WHITE_BRIGHTNESS, it) }
        edit.apply()
    }

    /**
     * Queues [cmds] and suspends until they have been sent. True when the light took
     * them, false when it could not be reached (see [connection] for why).
     * Used by the home screen widget, which has no screen to watch.
     */
    suspend fun sendAndWait(vararg cmds: LightCommand): Boolean {
        val done = CompletableDeferred<Boolean>()
        synchronized(waiters) {
            for (cmd in cmds) {
                autoPress.userSent(cmd)
                enqueue(cmd)
            }
            waiters.add(done)
        }
        wake.trySend(Unit)
        return done.await()
    }

    /** Disconnects as soon as nothing is left to send, instead of after [IDLE_MS]. */
    fun disconnectWhenIdle() {
        releaseRequested = true
        wake.trySend(Unit)
    }

    /**
     * Answers [sendAndWait] callers once the queue is empty and no brightness press is
     * still to come, then honours [disconnectWhenIdle].
     */
    private fun settle() {
        synchronized(waiters) {
            if (!queue.isEmpty() || autoPress.busy) return
            val ok = _connection.value !is ConnectionState.Failed
            waiters.forEach { it.complete(ok) }
            waiters.clear()
        }
        if (releaseRequested && queue.isEmpty()) {
            releaseRequested = false
            if (gatt != null) goIdle("asked to disconnect")
        }
    }

    fun hasPermissions(): Boolean =
        app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            app.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED

    val isBluetoothOn: Boolean get() = adapter?.isEnabled == true
    val hasBluetooth: Boolean get() = adapter != null

    /**
     * Looks (read-only) at the devices the phone currently plays audio to and sets
     * [speakerInUse] if the light is one of them. Creates no connection.
     */
    fun checkSpeaker() {
        val a = adapter ?: return
        if (!hasPermissions() || !a.isEnabled) return
        val ok = a.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                try {
                    val name = prefs.getString(KEY_NAME, null)
                    val inUse = proxy.connectedDevices.any { d ->
                        d.address.equals(address, ignoreCase = true) ||
                            (name != null && d.name == name)
                    }
                    _speakerInUse.value = inUse
                    Log.d(TAG, "speaker check: inUse=$inUse")
                } catch (e: Exception) {
                    Log.w(TAG, "speaker check failed", e)
                } finally {
                    a.closeProfileProxy(profile, proxy)
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, BluetoothProfile.A2DP)
        if (!ok) Log.d(TAG, "speaker check not available")
    }

    // ---------------------------------------------------------------- worker

    private suspend fun worker() {
        while (true) {
            val woke = if (ready) {
                withTimeoutOrNull(IDLE_MS) { wake.receive() } != null
            } else {
                wake.receive(); true
            }
            if (!woke) {
                if (queue.isEmpty()) goIdle("nothing sent for ${IDLE_MS / 1000} s")
                settle()
                continue
            }
            if (!ready && gatt != null && queue.isEmpty()) {
                goIdle("connection lost")
                settle()
                continue
            }
            try {
                drain()
            } catch (e: Exception) {
                Log.e(TAG, "worker error", e)
                closeGatt()
                dropQueued()
                _connection.value = ConnectionState.Failed(FailReason.ERROR)
            }
            // A send failed and nothing is left to retry: don't keep showing "Connected".
            if (!ready && _connection.value is ConnectionState.Connected) goIdle("link closed")
            settle()
        }
    }

    private suspend fun drain() {
        var retried: LightCommand? = null
        while (!queue.isEmpty()) {
            if (!ready) {
                val failure = establish()
                if (failure != null) {
                    dropQueued()
                    _connection.value = ConnectionState.Failed(failure)
                    return
                }
            }
            val cmd = queue.poll() ?: return
            val raw = isRaw(cmd)
            val t = SystemClock.elapsedRealtime()
            if (execute(cmd)) {
                val before = confirmed
                confirmed = confirmed.applying(cmd)
                if (confirmed.brightness != before.brightness || confirmed.whiteBrightness != before.whiteBrightness) {
                    saveLevels(confirmed)
                }
                val at = SystemClock.elapsedRealtime()
                Log.d(TAG, "acknowledged $cmd at t=$at ms, ${at - t} ms after its write")
                finished(cmd, true)
                if (!raw && autoPressOn) autoPress.acknowledged(cmd)
                continue
            }
            Log.w(TAG, "sending $cmd failed")
            closeGatt()
            if (retried !== cmd) {
                // Link dropped or the light was busy: reconnect and try this one again once.
                retried = cmd
                if (!queue.pushFront(cmd)) finished(cmd, false)
            } else {
                finished(cmd, false)
                dropQueued()
                _connection.value = ConnectionState.Failed(FailReason.ERROR)
                return
            }
        }
    }

    /** Gives up on everything queued and shows the last state the light really has. */
    private fun dropQueued() {
        queue.clear()
        _light.value = confirmed
        val waiting = synchronized(tracked) { tracked.values.toList().also { tracked.clear() } }
        waiting.forEach { it.complete(false) }
        val raws = synchronized(rawWaits) { rawWaits.values.toList().also { rawWaits.clear() } }
        raws.forEach { it.complete(null) }
    }

    private fun goIdle(why: String) {
        Log.d(TAG, "disconnecting: $why")
        closeGatt()
        _connection.value = ConnectionState.Idle
    }

    /** Opens the connection. Returns null on success or the reason it failed. */
    private suspend fun establish(): FailReason? {
        closeGatt()
        val a = adapter ?: return FailReason.NO_BLUETOOTH
        if (!hasPermissions()) return FailReason.NO_PERMISSION
        if (!a.isEnabled) return FailReason.BLUETOOTH_OFF
        val start = SystemClock.elapsedRealtime()
        if (pretendLight) {
            Log.d(TAG, "pretend light: not using Bluetooth")
            ready = true
            return connected(start)
        }

        // 1. Direct connect to the known address (fast path, no scan).
        _connection.value = ConnectionState.Connecting
        if (open(remoteDevice(a, address), DIRECT_CONNECT_MS)) return connected(start)

        // 2. Not reachable that way: scan for the light's service and remember what we find.
        _connection.value = ConnectionState.Searching
        val found = scan(a) ?: return FailReason.NOT_FOUND
        if (!found.address.equals(address, ignoreCase = true)) {
            Log.d(TAG, "light found at new address ${found.address}")
            prefs.edit().putString(KEY_ADDRESS, found.address).apply()
        }
        _connection.value = ConnectionState.Connecting
        if (open(found, SCAN_CONNECT_MS)) return connected(start)
        return FailReason.NOT_FOUND
    }

    private fun connected(start: Long): FailReason? {
        val ms = SystemClock.elapsedRealtime() - start
        Log.d(TAG, "connected in $ms ms")
        _connection.value = ConnectionState.Connected(ms)
        gatt?.device?.name?.let { prefs.edit().putString(KEY_NAME, it).apply() }
        checkSpeaker()
        return null
    }

    private fun remoteDevice(a: BluetoothAdapter, addr: String): BluetoothDevice =
        if (Build.VERSION.SDK_INT >= 34) {
            // The light uses a public address (seen in the iLink snoop log).
            a.getRemoteLeDevice(addr, BluetoothDevice.ADDRESS_TYPE_PUBLIC)
        } else {
            a.getRemoteDevice(addr)
        }

    /** Connects, discovers services, enables notifications. True when ready for commands. */
    private suspend fun open(device: BluetoothDevice, timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        // A quick second attempt helps with Android's occasional instant "error 133".
        for (attempt in 1..2) {
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 200) break
            val wait = CompletableDeferred<Boolean>()
            connectWait = wait
            val g = device.connectGatt(app, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (g == null) {
                Log.w(TAG, "connectGatt returned nothing")
                return false
            }
            gatt = g
            val ok = withTimeoutOrNull(left) { wait.await() } == true
            connectWait = null
            if (ok) return setUp(g)
            Log.d(TAG, "connect attempt $attempt to ${device.address} did not succeed")
            closeGatt()
        }
        return false
    }

    private suspend fun setUp(g: BluetoothGatt): Boolean {
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        val disc = CompletableDeferred<Boolean>()
        discoverWait = disc
        val discovered = g.discoverServices() && withTimeoutOrNull(DISCOVER_MS) { disc.await() } == true
        discoverWait = null
        if (!discovered) {
            Log.w(TAG, "service discovery failed")
            closeGatt()
            return false
        }
        val service = g.getService(P.SERVICE_UUID)
        val w = service?.getCharacteristic(P.WRITE_UUID)
        val r = service?.getCharacteristic(P.READ_UUID)
        if (w == null || r == null) {
            Log.w(TAG, "light service not found on ${g.device.address}")
            closeGatt()
            return false
        }
        writeChar = w
        readChar = r
        // Enable notifications on a042 once (like iLink). Failure here is not fatal.
        service.getCharacteristic(P.NOTIFY_UUID)?.let { n ->
            g.setCharacteristicNotification(n, true)
            n.getDescriptor(P.CCCD_UUID)?.let { d ->
                val res = runOp {
                    g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                        BluetoothStatusCodes.SUCCESS
                }
                if (res?.status != BluetoothGatt.GATT_SUCCESS) Log.w(TAG, "could not enable notifications")
            }
        }
        ready = true
        return true
    }

    private suspend fun execute(cmd: LightCommand): Boolean {
        val now = SystemClock.elapsedRealtime()
        val gap = if (lastWriteAt == 0L) "first" else "+${now - lastWriteAt} ms since last write"
        lastWriteAt = now
        Log.d(TAG, "write ${cmd.frame.toHex()} [$cmd] at t=$now ms ($gap)")
        if (pretendLight) {
            delay(80)
            if (ready) rawDone(cmd) { pretendReply(cmd) }
            return ready
        }
        val g = gatt ?: return false
        val w = writeChar ?: return false
        val wr = runOp {
            g.writeCharacteristic(w, cmd.frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                BluetoothStatusCodes.SUCCESS
        }
        if (wr?.status != BluetoothGatt.GATT_SUCCESS) return false
        if (cmd.code == P.CMD_GET_LED_STATUS) {
            val r = readChar ?: return false
            val rd = runOp { g.readCharacteristic(r) }
            if (rd?.status != BluetoothGatt.GATT_SUCCESS) return false
            handleIncoming(rd.value)
            rawDone(cmd) { rd.value ?: ByteArray(0) }
        } else if (isRaw(cmd)) {
            val r = readChar ?: return false
            val rd = runOp { g.readCharacteristic(r) }
            if (rd?.status != BluetoothGatt.GATT_SUCCESS) return false
            val value = rd.value ?: ByteArray(0)
            Log.d(TAG, "raw reply: ${value.toHex()}")
            handleIncoming(value)
            rawDone(cmd) { value }
        }
        return true
    }

    /** Hands the a041 bytes to the PC waiting on raw command [cmd], if it is one. */
    private fun rawDone(cmd: LightCommand, reply: () -> ByteArray) {
        val wait = synchronized(rawWaits) { rawWaits.remove(cmd) } ?: return
        wait.complete(reply())
    }

    /**
     * Pretend light only: a status request is answered like the real light does
     * (payload[1..3] colour, [5] brightness, [6] power), everything else with nothing.
     */
    private fun pretendReply(cmd: LightCommand): ByteArray {
        if (cmd.code != P.CMD_GET_LED_STATUS) return ByteArray(0)
        val s = confirmed
        val c = s.color ?: 0
        return P.frame(
            P.CMD_GET_LED_STATUS or P.REPLY_BIT,
            0, c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF, 0, s.brightness ?: 255, if (s.power == false) 0 else 1, 0, 0,
        )
    }

    /** Starts one GATT operation and waits for its callback. Null if it could not start or timed out. */
    private suspend fun runOp(start: () -> Boolean): OpResult? {
        val wait = CompletableDeferred<OpResult>()
        opWait = wait
        try {
            if (!start()) return null
            return withTimeoutOrNull(OP_MS) { wait.await() }
        } finally {
            opWait = null
        }
    }

    private fun handleIncoming(data: ByteArray?) {
        val reply = P.parse(data)
        if (reply == null) {
            Log.d(TAG, "ignored data: ${data?.toHex()}")
            return
        }
        Log.d(TAG, "light says $reply")
        P.parseLedStatus(reply)?.let { s ->
            confirmed = confirmed.copy(power = s.power, brightness = s.brightness)
            saveLevels(confirmed)
            // Keep showing anything still waiting to be sent on top of what the light reports.
            _light.value = queue.snapshot().fold(confirmed) { st, c -> st.applying(c) }
        }
    }

    private suspend fun scan(a: BluetoothAdapter): BluetoothDevice? {
        val scanner = a.bluetoothLeScanner ?: return null
        val found = CompletableDeferred<BluetoothDevice?>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                found.complete(result.device)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.firstOrNull()?.let { found.complete(it.device) }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "scan failed: $errorCode")
                found.complete(null)
            }
        }
        // Filters are OR-ed: the light's service, or its last known address.
        val filters = listOf(
            ScanFilter.Builder().setServiceUuid(ParcelUuid(P.SERVICE_UUID)).build(),
            ScanFilter.Builder().setDeviceAddress(address.uppercase()).build(),
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        Log.d(TAG, "scanning")
        scanner.startScan(filters, settings, cb)
        val device = withTimeoutOrNull(SCAN_MS) { found.await() }
        try {
            scanner.stopScan(cb)
        } catch (e: Exception) {
            Log.w(TAG, "stopScan", e)
        }
        Log.d(TAG, "scan result: ${device?.address}")
        return device
    }

    private fun closeGatt() {
        ready = false
        val g = gatt ?: return
        gatt = null
        writeChar = null
        readChar = null
        try {
            g.disconnect()
            g.close()
        } catch (e: Exception) {
            Log.w(TAG, "close", e)
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            Log.d(TAG, "link state=$newState status=$status")
            val current = gatt
            if (current != null && g !== current) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connectWait?.complete(true)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                ready = false
                connectWait?.complete(false)
                discoverWait?.complete(false)
                opWait?.complete(OpResult(-1))
                wake.trySend(Unit) // lets the worker tidy up
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g === gatt) discoverWait?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (g === gatt) opWait?.complete(OpResult(status))
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) {
            if (g === gatt) opWait?.complete(OpResult(status, value))
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (g === gatt) opWait?.complete(OpResult(status))
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (g === gatt) handleIncoming(value)
        }
    }
}
