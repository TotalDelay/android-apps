package com.david.modularity

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.net.HttpURLConnection
import java.net.URL
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.concurrent.thread

/**
 * The Modularity phone app: a full-screen view of the PC's own screens (the engine's ?mode=phone page,
 * reached through the phone door on the Tailscale address). Everything the app does lives on the PC;
 * this adds what only the phone can: Back, picking or taking pictures, the clipboard, sharing into a
 * chat from other apps, and notices while it is closed (NoticeService).
 */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var pc: Pc
    private var filePick: ValueCallback<Array<Uri>>? = null
    private var cameraFile: Uri? = null
    private var offline = false
    private var pendingAudioPermission: PermissionRequest? = null
    private var dictationPending = false
    private var audioRecord: AudioRecord? = null
    private var audioThread: Thread? = null
    private var pcmBuffer: ByteArrayOutputStream? = null
    @Volatile private var isRecordingAudio = false

    private val chooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val cb = filePick ?: return@registerForActivityResult
        filePick = null
        val data = r.data
        val picked: Array<Uri>? = when {
            r.resultCode != RESULT_OK -> null
            data?.clipData != null -> Array(data.clipData!!.itemCount) { data.clipData!!.getItemAt(it).uri }
            data?.data != null -> arrayOf(data.data!!)
            cameraFile != null -> arrayOf(cameraFile!!)   // the camera wrote its picture to our file
            else -> null
        }
        cb.onReceiveValue(picked)
    }
    private val askNotices = registerForActivityResult(ActivityResultContracts.RequestPermission()) { NoticeService.start(this) }
    private val askAudio = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val req = pendingAudioPermission
        pendingAudioPermission = null
        if (granted) {
            req?.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
            if (dictationPending) {
                dictationPending = false
                startDictation()
            }
        } else {
            req?.deny()
            if (dictationPending) {
                dictationPending = false
                sendDictationEvent("error", "", "Microphone permission denied")
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pc = Pc(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#0d0d0d")) }
        web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0d0d0d"))
            overScrollMode = View.OVER_SCROLL_NEVER
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.textZoom = 100
            settings.setSupportZoom(false)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        // the page sits between the status bar and the navigation bar, and above the keyboard
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        web.addJavascriptInterface(Bridge(), "ModularityApp")
        web.webViewClient = object : WebViewClient() {
            override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (req.isForMainFrame) showOffline(err.description?.toString() ?: "")
            }
            override fun onPageFinished(view: WebView, url: String) { if (!offline) handle(intent) }
            // a link out of the app (any address but the PC's) opens in the phone's browser
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                if (u.scheme !in listOf("http", "https") || u.host == Uri.parse(pc.appUrl).host) return false
                openOutside(u.toString()); return true
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { recreate(); return true }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val audio = request.resources.filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
                if (audio.isNotEmpty()) {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        request.grant(audio.toTypedArray())
                    } else {
                        pendingAudioPermission = request
                        askAudio.launch(Manifest.permission.RECORD_AUDIO)
                    }
                } else {
                    request.deny()
                }
            }
            override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                filePick?.onReceiveValue(null)
                filePick = cb
                val gallery = Intent(Intent.ACTION_GET_CONTENT).apply {
                    type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                val shot = File(cacheDir, "camera").apply { mkdirs() }.let { File(it, "photo-${System.currentTimeMillis()}.jpg") }
                cameraFile = FileProvider.getUriForFile(this@MainActivity, "com.david.modularity.files", shot)
                val camera = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    putExtra(MediaStore.EXTRA_OUTPUT, cameraFile); addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
                val pick = Intent.createChooser(gallery, "Add pictures").apply { putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(camera)) }
                return try { chooser.launch(pick); true } catch (e: Exception) { filePick = null; false }
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (offline) { moveTaskToBack(true); return }
                web.evaluateJavascript("(window.modularityBack && window.modularityBack()) ? 1 : 0") { r ->
                    if (r != "1") moveTaskToBack(true)
                }
            }
        })
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(pc.appUrl)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            askNotices.launch(Manifest.permission.POST_NOTIFICATIONS)
        else NoticeService.start(this)

        Installer.onUpdateReady = { id, label, version ->
            val json = JSONObject().apply {
                put("id", id)
                put("label", label)
                put("version", version)
            }.toString()
            runOnUiThread {
                web.evaluateJavascript("""
                    window.dispatchEvent(new CustomEvent('modularity-update-ready', { detail: $json }));
                """.trimIndent(), null)
            }
        }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }

    override fun onDestroy() {
        super.onDestroy()
        isRecordingAudio = false
        try { audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        // back from sleep: the page checks its live connection at once instead of after its next timer
        web.evaluateJavascript("window.dispatchEvent(new Event('focus'))", null)
    }

    /** A notice tapped (open its chat) or something shared from another app (into the chat on screen). */
    private fun handle(i: Intent?) {
        if (i == null || i.getBooleanExtra("handled", false)) return
        val session = i.getStringExtra("session")
        val js = mutableListOf<String>()
        if (session != null) js += "p.open(${JSONObject.quote(session)})"
        when (i.action) {
            Intent.ACTION_SEND -> {
                i.getStringExtra(Intent.EXTRA_TEXT)?.let { js += "p.addText(${JSONObject.quote(it)})" }
                @Suppress("DEPRECATION") (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { u -> sendPicture(u) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION") i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.forEach { sendPicture(it) }
            }
        }
        i.putExtra("handled", true)
        js.forEach { whenReady(it) }
    }

    /** Runs a call on the shell (window.modularityPhone as p) once its page has started. */
    private fun whenReady(call: String) {
        web.evaluateJavascript("(function go(){ var p = window.modularityPhone; if (p) { $call } else setTimeout(go, 300); })()", null)
    }

    /** A shared picture, made at most 2000 px on its long side (Claude's limit) and sent to the page as a JPEG. */
    private fun sendPicture(u: Uri) {
        thread {
            try {
                val raw = contentResolver.openInputStream(u)!!.use { it.readBytes() }
                var bm = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return@thread
                val long = maxOf(bm.width, bm.height)
                if (long > 2000) bm = Bitmap.createScaledBitmap(bm, bm.width * 2000 / long, bm.height * 2000 / long, true)
                val out = ByteArrayOutputStream(); bm.compress(Bitmap.CompressFormat.JPEG, 90, out)
                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                runOnUiThread { whenReady("p.attach('image/jpeg', '$b64')") }
            } catch (_: Exception) {}
        }
    }

    /** The PC cannot be reached: a small page with Try again and the address and key. */
    private fun showOffline(why: String) {
        offline = true
        val html = """
            <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
            <style>body{background:#0d0d0d;color:#bebebe;font:15px sans-serif;padding:28px}h1{color:#eaeaea;font-size:20px;font-weight:500}
            p{color:#8a8a8d}input{width:100%;box-sizing:border-box;background:#090909;color:#eaeaea;border:1px solid #333;padding:12px;font:14px monospace;margin:4px 0 14px}
            button{background:#e68e0d;color:#090909;border:0;height:46px;width:100%;font:600 12px sans-serif;letter-spacing:.14em;text-transform:uppercase}
            label{font-size:11px;letter-spacing:.14em;text-transform:uppercase;color:#555}</style></head><body>
            <h1>Can't reach the PC</h1><p>Is the PC on, with Tailscale connected on both? ${why.replace("<", "&lt;")}</p>
            <button onclick="ModularityApp.retry(document.getElementById('a').value, document.getElementById('k').value)">Try again</button>
            <p style="margin-top:40px"></p><label>PC address</label><input id="a" value="${pc.address}"><label>Key</label><input id="k" value="${pc.key}">
            </body></html>"""
        web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }

    private fun openOutside(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    private val cyrToLat = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'ђ' to "đ", 'е' to "e", 'ж' to "ž", 'з' to "z", 'и' to "i",
        'ј' to "j", 'к' to "k", 'л' to "l", 'љ' to "lj", 'м' to "m", 'н' to "n", 'њ' to "nj", 'о' to "o", 'п' to "p", 'р' to "r",
        'с' to "s", 'т' to "t", 'ћ' to "ć", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "c", 'ч' to "č", 'џ' to "dž", 'ш' to "š",
        'А' to "A", 'Б' to "B", 'В' to "V", 'Г' to "G", 'Д' to "D", 'Ђ' to "Đ", 'Е' to "E", 'Ж' to "Ž", 'З' to "Z", 'И' to "I",
        'Ј' to "J", 'К' to "K", 'Л' to "L", 'Љ' to "Lj", 'М' to "M", 'Н' to "N", 'Њ' to "Nj", 'О' to "O", 'П' to "P", 'Р' to "R",
        'С' to "S", 'Т' to "T", 'Ћ' to "Ć", 'У' to "U", 'Ф' to "F", 'Х' to "H", 'Ц' to "C", 'Ч' to "Č", 'Џ' to "Dž", 'Ш' to "Š"
    )
    private fun toLatin(s: String): String = buildString(s.length) {
        for (c in s) append(cyrToLat[c] ?: c)
    }

    fun isDictationAvailable(): Boolean = true

    fun startDictation() {
        runOnUiThread {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                dictationPending = true
                askAudio.launch(Manifest.permission.RECORD_AUDIO)
                return@runOnUiThread
            }
            if (isRecordingAudio) {
                stopDictation()
                return@runOnUiThread
            }
            startAudioRecording()
        }
    }

    private fun startAudioRecording() {
        val sampleRate = 16000
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        if (minBuf <= 0) {
            sendDictationEvent("error", "", "Microphone format not supported")
            return
        }
        val bufSize = maxOf(minBuf * 2, 4096)
        try {
            audioRecord?.release()
            val rec = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, channelConfig, audioFormat, bufSize)
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                sendDictationEvent("error", "", "Failed to initialize microphone")
                return
            }
            rec.startRecording()
            audioRecord = rec
            isRecordingAudio = true
            pcmBuffer = ByteArrayOutputStream()
            sendDictationEvent("ready", "")
            sendDictationEvent("speaking", "")

            audioThread = thread(name = "dictation-record") {
                val buf = ByteArray(bufSize)
                while (isRecordingAudio) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) {
                        synchronized(pcmBuffer!!) {
                            pcmBuffer?.write(buf, 0, n)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            isRecordingAudio = false
            try { audioRecord?.release() } catch (_: Exception) {}
            audioRecord = null
            sendDictationEvent("error", "", e.message ?: "Failed to start recording")
        }
    }

    fun stopDictation() {
        runOnUiThread {
            if (!isRecordingAudio && audioRecord == null) return@runOnUiThread
            isRecordingAudio = false
            sendDictationEvent("waiting", "")

            thread(name = "dictation-finish") {
                try { audioThread?.join(1500) } catch (_: Exception) {}
                audioThread = null
                try {
                    audioRecord?.stop()
                    audioRecord?.release()
                } catch (_: Exception) {}
                audioRecord = null

                val pcm = synchronized(pcmBuffer ?: return@thread) { pcmBuffer?.toByteArray() }
                pcmBuffer = null
                if (pcm == null || pcm.size < 1600) {
                    sendDictationEvent("error", "", "No speech detected (too short)")
                    return@thread
                }

                val wavBytes = makeWav(pcm, 16000, 1, 16)
                sendToTranscribe(wavBytes)
            }
        }
    }

    fun cancelDictation() {
        runOnUiThread {
            isRecordingAudio = false
            try { audioRecord?.stop(); audioRecord?.release() } catch (_: Exception) {}
            audioRecord = null
            audioThread = null
            pcmBuffer = null
            sendDictationEvent("cancelled", "")
        }
    }

    private fun sendToTranscribe(wavBytes: ByteArray) {
        try {
            val url = URL("${pc.base}/transcribe")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "audio/wav")
                setRequestProperty("x-key", pc.key)
                connectTimeout = 10_000
                readTimeout = 30_000
                setFixedLengthStreamingMode(wavBytes.size)
            }
            conn.outputStream.use { it.write(wavBytes) }
            val code = conn.responseCode
            if (code in 200..299) {
                val resp = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(resp)
                val text = json.optString("text", "").trim()
                if (text.isNotBlank()) {
                    sendDictationEvent("result", text)
                } else {
                    sendDictationEvent("error", "", "No speech detected")
                }
            } else {
                val err = try { conn.errorStream?.bufferedReader()?.readText() } catch (_: Exception) { null }
                sendDictationEvent("error", "", "Transcription error ($code): ${err ?: ""}")
            }
        } catch (e: Exception) {
            sendDictationEvent("error", "", "PC dictation error: ${e.message}")
        }
    }

    private fun makeWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm.size)
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalDataLen = pcm.size + 36

        out.write("RIFF".toByteArray())
        out.write(intToByteArray(totalDataLen))
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.write(intToByteArray(16))
        out.write(shortToByteArray(1))
        out.write(shortToByteArray(channels))
        out.write(intToByteArray(sampleRate))
        out.write(intToByteArray(byteRate))
        out.write(shortToByteArray(blockAlign))
        out.write(shortToByteArray(bitsPerSample))
        out.write("data".toByteArray())
        out.write(intToByteArray(pcm.size))
        out.write(pcm)
        return out.toByteArray()
    }

    private fun intToByteArray(v: Int): ByteArray = byteArrayOf(
        (v and 0xff).toByte(),
        ((v shr 8) and 0xff).toByte(),
        ((v shr 16) and 0xff).toByte(),
        ((v shr 24) and 0xff).toByte()
    )

    private fun shortToByteArray(v: Int): ByteArray = byteArrayOf(
        (v and 0xff).toByte(),
        ((v shr 8) and 0xff).toByte()
    )

    private fun sendDictationEvent(type: String, text: String, error: String = "") {
        val clean = toLatin(text)
        val json = JSONObject().apply {
            put("type", type)
            put("text", clean)
            put("error", error)
        }.toString()
        runOnUiThread {
            web.evaluateJavascript("""
                (function() {
                    var d = $json;
                    window.dispatchEvent(new CustomEvent('modularity-dictation', { detail: d }));
                    try {
                        if (window.modularityPhone && window.modularityPhone.forwardDictation) {
                            window.modularityPhone.forwardDictation(d);
                        }
                    } catch(e) {}
                })();
            """.trimIndent(), null)
        }
    }

    inner class Bridge {
        /** A link clicked in the page (ui/lib.js): open it in the phone's browser. */
        @JavascriptInterface fun openUrl(url: String) {
            if (url.startsWith("http://") || url.startsWith("https://")) runOnUiThread { openOutside(url) }
        }
        @JavascriptInterface fun copy(text: String) {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Modularity", text))
        }
        @JavascriptInterface fun retry(address: String, key: String) {
            runOnUiThread {
                if (address.isNotBlank()) pc.address = address
                if (key.isNotBlank()) pc.key = key
                offline = false
                web.loadUrl(pc.appUrl)
                NoticeService.start(this@MainActivity)
            }
        }
        @JavascriptInterface fun startDictation() = this@MainActivity.startDictation()
        @JavascriptInterface fun stopDictation() = this@MainActivity.stopDictation()
        @JavascriptInterface fun cancelDictation() = this@MainActivity.cancelDictation()
        @JavascriptInterface fun isDictationAvailable(): Boolean = this@MainActivity.isDictationAvailable()
        @JavascriptInterface fun isDictating(): Boolean = isRecordingAudio
        @JavascriptInterface fun launchUpdate(appId: String? = null) {
            runOnUiThread {
                val launched = Installer.launchConfirm(this@MainActivity, appId)
                if (!launched) {
                    val pc = Pc(this@MainActivity)
                    openOutside("${pc.base}/modularity.apk")
                }
            }
        }
    }
}
