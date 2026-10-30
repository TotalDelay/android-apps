package com.david.phototopc

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalContext
import com.david.phototopc.data.PcApi
import com.david.phototopc.data.PcSettings
import com.david.phototopc.data.Pictures
import com.david.phototopc.data.Shot
import com.david.phototopc.ui.Rose
import com.david.phototopc.ui.Sky
import com.david.phototopc.ui.CameraScreen
import com.david.phototopc.ui.Fog
import com.david.phototopc.ui.Ink
import com.david.phototopc.ui.Paper
import com.david.phototopc.ui.PhotoToPcTheme
import com.david.phototopc.ui.PickScreen
import com.david.phototopc.ui.Pill
import com.david.phototopc.ui.SettingsScreen

/**
 * One flow: camera (or pictures from the gallery, or shared in) -> pick a chat -> sent -> the app
 * closes. Settings sit behind the gear. Opens straight into the camera every time, also from the
 * quick settings tile; a Share from the gallery skips the camera.
 */
class MainActivity : ComponentActivity() {
    // Pictures shared into the app (Share → Photo to PC); a new share while open replaces them.
    private val shared = mutableStateOf<List<Uri>>(emptyList())
    private val shareTick = mutableIntStateOf(0)

    private fun sharedUris(intent: Intent?): List<Uri> = when (intent?.action) {
        Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.filterNotNull() ?: emptyList()
        else -> emptyList()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val u = sharedUris(intent)
        if (u.isNotEmpty()) { shared.value = u; shareTick.intValue++ }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        shared.value = sharedUris(intent)
        val settings = PcSettings(this)
        val api = PcApi(settings)
        setContent {
            PhotoToPcTheme {
                var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
                var asked by remember { mutableStateOf(false) }
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
                LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
                if (!granted) {
                    Column(Modifier.fillMaxSize().background(Ink).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text("This app needs the camera.", color = Paper, fontSize = 18.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("Allow it to take pictures for your PC.", color = Fog, fontSize = 14.sp)
                        Spacer(Modifier.height(20.dp))
                        if (asked) Pill("Allow the camera", onClick = { ask.launch(Manifest.permission.CAMERA) })
                    }
                } else Flow(settings, api, shared.value, shareTick.intValue, onDone = { finishAndRemoveTask() })
            }
        }
    }
}

private sealed class Screen {
    object Camera : Screen()
    class Loading(val uris: List<Uri>) : Screen()   // gallery or shared pictures being read
    class Pick(val shots: List<Shot>) : Screen()
    class Settings(val from: Screen) : Screen()
}

@Composable
private fun Flow(settings: PcSettings, api: PcApi, shared: List<Uri>, shareTick: Int, onDone: () -> Unit) {
    var screen by remember { mutableStateOf<Screen>(if (shared.isEmpty()) Screen.Camera else Screen.Loading(shared)) }
    LaunchedEffect(shareTick) { if (shareTick > 0 && shared.isNotEmpty()) screen = Screen.Loading(shared) }
    val context = LocalContext.current
    when (val s = screen) {
        is Screen.Camera -> CameraScreen(
            onShot = { screen = Screen.Pick(listOf(it)) }, onPicked = { screen = Screen.Loading(it) }, onSettings = { screen = Screen.Settings(s) },
            hint = if (settings.configured) null else "Set the PC's address and key under the gear",
        )
        is Screen.Loading -> {
            var error by remember { mutableStateOf<String?>(null) }
            BackHandler { screen = Screen.Camera }
            LaunchedEffect(s) {
                val shots = ArrayList<Shot>()
                for (u in s.uris) try { shots.add(Pictures.fromUri(context, u)) } catch (e: Exception) { android.util.Log.w("PhotoToPc", "cannot read $u", e) }
                if (shots.isEmpty()) error = "Those pictures could not be read" else screen = Screen.Pick(shots)
            }
            Column(Modifier.fillMaxSize().background(Ink).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                if (error == null) {
                    CircularProgressIndicator(color = Sky, strokeWidth = 3.dp, modifier = Modifier.size(44.dp))
                    Spacer(Modifier.height(18.dp))
                    Text(if (s.uris.size > 1) "Reading ${s.uris.size} pictures…" else "Reading the picture…", color = Fog, fontSize = 14.sp)
                } else {
                    Text(error!!, color = Rose, fontSize = 16.sp)
                    Spacer(Modifier.height(18.dp))
                    Pill("Back to the camera", onClick = { screen = Screen.Camera })
                }
            }
        }
        is Screen.Pick -> {
            BackHandler { screen = Screen.Camera }
            PickScreen(s.shots, api, onRetake = { screen = Screen.Camera }, onSettings = { screen = Screen.Settings(s) }, onSent = onDone)
        }
        is Screen.Settings -> {
            BackHandler { screen = s.from }
            SettingsScreen(settings, api, onBack = { screen = s.from })
        }
    }
}
