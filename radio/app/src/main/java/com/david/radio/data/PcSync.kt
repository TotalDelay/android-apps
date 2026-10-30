package com.david.radio.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.david.radio.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Keeps the pinned stations the same on the phone and the PC, through the PC's phone door
 * (Modularity, engine/phone.ts: GET and POST /radio/pins, header x-key). The PC is reachable only
 * over Tailscale while it is on, so changes made here wait in Store.pending and are sent in order
 * when it answers; then the PC's list is taken as the truth. Runs on app start and resume, after
 * each pin change, and every 15 minutes in the background. Only while the Store's syncOn setting is
 * on; off (the default) nothing here talks to the PC and the background work is cancelled.
 */
object PcSync {
    private val lock = Mutex()
    private val base get() = "http://${BuildConfig.PC_ADDRESS}"

    private fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 4000; c.readTimeout = 10000
        c.setRequestProperty("x-key", BuildConfig.PC_KEY)
        try {
            if (body != null) { c.doOutput = true; c.setRequestProperty("content-type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
            val code = c.responseCode
            if (code == 401) throw Exception("The PC refused the key")
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
            if (code !in 200..299) throw Exception(runCatching { JSONObject(text).optString("error") }.getOrNull()?.ifBlank { null } ?: "The PC answered $code")
            return JSONObject(text)
        } finally { c.disconnect() }
    }

    /** One round: send what waits, then take the PC's list. Returns false when the PC cannot be reached. */
    suspend fun run(ctx: Context): Boolean = lock.withLock {
        val store = Store.get(ctx)
        if (!store.syncOn.value) return false
        if (BuildConfig.PC_ADDRESS.isBlank()) { store.syncState(store.sync.value.copy(error = "No PC address in this build")); return false }
        store.syncState(store.sync.value.copy(busy = true))
        withContext(Dispatchers.IO) {
            try {
                while (true) {
                    val op = store.firstPending() ?: break
                    try { call("POST", "/radio/pins", op) }
                    catch (e: java.io.IOException) { throw e }
                    catch (e: Exception) { if (e.message == "The PC refused the key") throw e }   // a change the PC cannot take (already gone): drop it
                    store.dropFirstPending()
                }
                val got = call("GET", "/radio/pins")
                store.takeFromPc(Station.list(got.optJSONArray("pins")))
                store.syncState(Store.SyncState(System.currentTimeMillis(), null))
                true
            } catch (e: Exception) {
                store.syncState(store.sync.value.copy(busy = false, error = if (e is java.io.IOException) "PC not reachable" else (e.message ?: "Sync failed")))
                false
            }
        }
    }

    /** Background sync on or off, following the setting. */
    fun schedule(ctx: Context) {
        if (!Store.get(ctx).syncOn.value) { cancel(ctx); return }
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("pins", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<Worker>(15, TimeUnit.MINUTES).setConstraints(net).build())
    }
    fun cancel(ctx: Context) { WorkManager.getInstance(ctx).apply { cancelUniqueWork("pins"); cancelUniqueWork("pins-now") } }
    /** Soon, with retries while the PC is away (a change was made). */
    fun soon(ctx: Context) {
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("pins-now", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<Worker>().setConstraints(net).setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }

    class Worker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
        override suspend fun doWork(): Result {
            if (!Store.get(applicationContext).syncOn.value) return Result.success()
            val ok = run(applicationContext)
            return if (ok || Store.get(applicationContext).pending.value.isEmpty()) Result.success() else Result.retry()
        }
    }
}
