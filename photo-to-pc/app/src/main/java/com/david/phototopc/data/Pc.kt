package com.david.phototopc.data

import android.content.Context
import com.david.phototopc.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Where the PC is and the key its phone door wants. Defaults are baked in at build time. */
class PcSettings(context: Context) {
    private val prefs = context.getSharedPreferences("pc", Context.MODE_PRIVATE)
    var address: String
        get() = prefs.getString("address", null) ?: BuildConfig.PC_ADDRESS
        set(v) = prefs.edit().putString("address", v.trim()).apply()
    var key: String
        get() = prefs.getString("key", null) ?: BuildConfig.PC_KEY
        set(v) = prefs.edit().putString("key", v.trim()).apply()
    val configured get() = address.isNotBlank() && key.isNotBlank()
}

/** One chat on the PC the photo can go to. Open chats have a window; recent ones get one opened. */
data class Chat(
    val label: String,
    val detail: String,
    val envId: String,
    val envName: String,
    val win: String?,
    val key: String?,
    val session: String?,
    val focused: Boolean,
    val updated: Long,
)

data class ChatGroup(val envId: String, val envName: String, val chats: List<Chat>)
data class Chats(val open: List<ChatGroup>, val recent: List<Chat>)

class PcError(message: String) : Exception(message)

/** Talks to the phone door on the PC (engine/phone.ts in Modularity). */
class PcApi(private val settings: PcSettings) {
    private fun url(path: String) = URL("http://${settings.address}$path")

    private fun open(path: String, method: String): HttpURLConnection {
        if (!settings.configured) throw PcError("The PC's address and key are not set")
        val c = url(path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 4000
        c.readTimeout = 20000
        c.setRequestProperty("x-key", settings.key)
        return c
    }

    private fun read(c: HttpURLConnection): JSONObject {
        val code = try { c.responseCode } catch (e: Exception) { throw PcError("Can't reach the PC (${e.message ?: "no connection"})") }
        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        if (code == 401) throw PcError("The PC refused the key")
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(body).optString("error") }.getOrNull()
            throw PcError(if (msg.isNullOrBlank()) "The PC answered with an error ($code)" else msg)
        }
        return JSONObject(body)
    }

    suspend fun ping(): Boolean = withContext(Dispatchers.IO) {
        val c = open("/ping", "GET")
        try { read(c).optBoolean("ok") } finally { c.disconnect() }
    }

    suspend fun chats(): Chats = withContext(Dispatchers.IO) {
        val c = open("/chats", "GET")
        try {
            val j = read(c)
            val open = ArrayList<ChatGroup>()
            val envs = j.optJSONArray("environments")
            if (envs != null) for (i in 0 until envs.length()) {
                val e = envs.getJSONObject(i)
                val list = ArrayList<Chat>()
                val arr = e.optJSONArray("open")
                if (arr != null) for (k in 0 until arr.length()) {
                    val o = arr.getJSONObject(k)
                    val label = o.optString("label").ifBlank { o.optString("title") }
                    val state = o.optString("state", "")
                    list.add(Chat(
                        label = label.ifBlank { "Chat" },
                        detail = when {
                            o.optBoolean("focused") -> "On screen now"
                            state == "running" -> "Working"
                            o.optString("title").isNotBlank() && o.optString("title") != label -> o.optString("title")
                            else -> "Open window"
                        },
                        envId = e.optString("id"), envName = e.optString("name"),
                        win = o.optString("win").ifBlank { null }, key = o.optString("key").ifBlank { null },
                        session = if (o.isNull("session")) null else o.optString("session").ifBlank { null },
                        focused = o.optBoolean("focused"), updated = o.optLong("updated", 0),
                    ))
                }
                open.add(ChatGroup(e.optString("id"), e.optString("name"), list))
            }
            val recent = ArrayList<Chat>()
            val rec = j.optJSONArray("recent")
            if (rec != null) for (i in 0 until rec.length()) {
                val o = rec.getJSONObject(i)
                recent.add(Chat(
                    label = o.optString("title").ifBlank { "Chat" }, detail = o.optString("envName"),
                    envId = o.optString("env"), envName = o.optString("envName"),
                    win = null, key = null, session = o.optString("session"),
                    focused = false, updated = o.optLong("updated", 0),
                ))
            }
            Chats(open, recent)
        } finally { c.disconnect() }
    }

    /** Hands the photo file to one chat. Returns the name the PC saved it under. */
    suspend fun sendPhoto(file: File, to: Chat, name: String): String = withContext(Dispatchers.IO) {
        val q = StringBuilder("/photo?name=" + URLEncoder.encode(name, "UTF-8"))
        if (to.win != null && to.key != null) q.append("&win=").append(to.win).append("&key=").append(to.key)
        if (to.session != null) q.append("&session=").append(to.session)
        val c = open(q.toString(), "POST")
        c.doOutput = true
        c.setRequestProperty("content-type", "image/jpeg")
        c.setFixedLengthStreamingMode(file.length())
        try {
            file.inputStream().use { it.copyTo(c.outputStream) }
            read(c).optString("name", name)
        } catch (e: PcError) { throw e } catch (e: Exception) {
            throw PcError("Sending failed (${e.message ?: "connection lost"})")
        } finally { c.disconnect() }
    }
}
