package com.david.phototopc

import android.Manifest
import android.content.pm.PackageManager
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
import com.david.phototopc.data.PcApi
import com.david.phototopc.data.PcSettings
import com.david.phototopc.ui.CameraScreen
import com.david.phototopc.ui.Fog
import com.david.phototopc.ui.Ink
import com.david.phototopc.ui.Paper
import com.david.phototopc.ui.PhotoToPcTheme
import com.david.phototopc.ui.PickScreen
import com.david.phototopc.ui.Pill
import com.david.phototopc.ui.SettingsScreen
import com.david.phototopc.ui.Shot

/**
 * One flow: camera -> pick a chat -> sent -> the app closes. Settings sit behind the gear.
 * Opens straight into the camera every time, also from the quick settings tile.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                } else Flow(settings, api, onDone = { finishAndRemoveTask() })
            }
        }
    }
}

private sealed class Screen {
    object Camera : Screen()
    class Pick(val shot: Shot) : Screen()
    class Settings(val from: Screen) : Screen()
}

@Composable
private fun Flow(settings: PcSettings, api: PcApi, onDone: () -> Unit) {
    var screen by remember { mutableStateOf<Screen>(Screen.Camera) }
    when (val s = screen) {
        is Screen.Camera -> CameraScreen(
            onShot = { screen = Screen.Pick(it) }, onSettings = { screen = Screen.Settings(s) },
            hint = if (settings.configured) null else "Set the PC's address and key under the gear",
        )
        is Screen.Pick -> {
            BackHandler { screen = Screen.Camera }
            PickScreen(s.shot, api, onRetake = { screen = Screen.Camera }, onSettings = { screen = Screen.Settings(s) }, onSent = onDone)
        }
        is Screen.Settings -> {
            BackHandler { screen = s.from }
            SettingsScreen(settings, api, onBack = { screen = s.from })
        }
    }
}
