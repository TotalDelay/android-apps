package com.david.roomlight

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.david.roomlight.data.ColorStore
import com.david.roomlight.light.LightController
import com.david.roomlight.ui.BluetoothOffScreen
import com.david.roomlight.ui.MainScreen
import com.david.roomlight.ui.MessageScreen
import com.david.roomlight.ui.PermissionScreen
import com.david.roomlight.ui.RoomLightTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val light = LightController.get(this)
        // Start connecting before the first frame is drawn: every millisecond counts.
        if (light.hasPermissions() && light.isBluetoothOn) light.connect()
        setContent {
            RoomLightTheme { Root(this, light) }
        }
    }
}

private val PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)

@Composable
private fun Root(activity: ComponentActivity, light: LightController) {
    val context = LocalContext.current
    var permitted by remember { mutableStateOf(light.hasPermissions()) }
    var askedOnce by remember { mutableStateOf(false) }
    var blockedForGood by remember { mutableStateOf(false) }
    var bluetoothOn by remember { mutableStateOf(light.isBluetoothOn) }

    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permitted = light.hasPermissions()
        askedOnce = true
        // Android stops showing its dialog after repeated refusals; then only Settings helps.
        blockedForGood = !permitted && PERMISSIONS.none { p -> activity.shouldShowRequestPermissionRationale(p) }
    }
    val askBluetoothOn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        bluetoothOn = light.isBluetoothOn
    }

    // Follow Bluetooth being switched on or off while the app is open.
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                bluetoothOn = light.isBluetoothOn
            }
        }
        context.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }

    // Coming back to the app: re-check everything and refresh the light's state.
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        permitted = light.hasPermissions()
        bluetoothOn = light.isBluetoothOn
        if (permitted && bluetoothOn) {
            light.connect()
            light.checkSpeaker()
        }
    }
    LaunchedEffect(permitted, bluetoothOn) {
        if (permitted && bluetoothOn) {
            light.connect()
            light.checkSpeaker()
        }
    }

    when {
        !light.hasBluetooth -> MessageScreen("This phone has no Bluetooth, so it can't reach the light.")
        !permitted -> PermissionScreen(
            blockedForGood = blockedForGood && askedOnce,
            onAllow = { askPermissions.launch(PERMISSIONS) },
            onOpenSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            },
        )
        !bluetoothOn -> BluetoothOffScreen(onTurnOn = {
            askBluetoothOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        })
        else -> MainScreen(light, ColorStore.get(context))
    }
}
