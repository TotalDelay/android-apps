package com.david.roomlight.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.david.roomlight.light.ConnectionState
import com.david.roomlight.light.FailReason
import com.david.roomlight.light.LightController
import kotlin.math.roundToInt

/** Temporary test screen; the next job replaces the main area with a colour grid. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TestScreen(light: LightController) {
    val connection by light.connection.collectAsStateWithLifecycle()
    val state by light.light.collectAsStateWithLifecycle()
    val speakerInUse by light.speakerInUse.collectAsStateWithLifecycle()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Text("Room Light", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(8.dp))
            StatusLine(connection, onRetry = { light.connect() })
            if (speakerInUse) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Your phone is also using the light as a speaker. Unpair it in Bluetooth settings to stop that.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(24.dp))
            val on = state.power == true
            Button(
                onClick = { light.setPower(!on) },
                modifier = Modifier.fillMaxWidth().height(96.dp),
                colors = if (on) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
            ) {
                Text(if (on) "On  ·  tap to turn off" else "Off  ·  tap to turn on", style = MaterialTheme.typography.titleLarge)
            }

            Spacer(Modifier.height(24.dp))
            var dragging by remember { mutableStateOf<Float?>(null) }
            val shown = dragging ?: (state.brightness ?: 0).toFloat()
            Text("Brightness  ${shown.roundToInt()}", style = MaterialTheme.typography.titleMedium)
            Slider(
                value = shown,
                onValueChange = { v ->
                    val before = dragging?.roundToInt()
                    dragging = v
                    if (v.roundToInt() != before) light.setBrightness(v.roundToInt())
                },
                onValueChangeFinished = { dragging = null },
                valueRange = 0f..255f,
            )

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(16.dp))

            Text("Test colours", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ColourButton("Red", 0xFF0000) { light.setColor(it) }
                ColourButton("Green", 0x00FF00) { light.setColor(it) }
                ColourButton("Blue", 0x0000FF) { light.setColor(it) }
                ColourButton("White", 0xFFFFFF) { light.setColor(it) }
            }

            Spacer(Modifier.height(16.dp))
            Text("White light (the light's own presets)", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Names as iLink shows them for presets 1 to 5.
                listOf("White", "Natural", "Sunlight", "Sunset", "Candle").forEachIndexed { i, name ->
                    val preset = i + 1
                    val chosen = state.whitePreset == preset
                    if (chosen) {
                        Button(onClick = { light.setWhitePreset(preset) }) { Text("$preset  $name") }
                    } else {
                        FilledTonalButton(onClick = { light.setWhitePreset(preset) }) { Text("$preset  $name") }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Light: ${light.address}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusLine(connection: ConnectionState, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
        val busy = connection is ConnectionState.Searching || connection is ConnectionState.Connecting
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        }
        val text = when (connection) {
            ConnectionState.Idle -> "Resting. Reconnects when you tap something."
            ConnectionState.Searching -> "Searching..."
            ConnectionState.Connecting -> "Connecting..."
            is ConnectionState.Connected -> "Connected (took %.1f s)".format(connection.connectMs / 1000.0)
            is ConnectionState.Failed -> when (connection.reason) {
                FailReason.NOT_FOUND -> "Can't find the light"
                FailReason.BLUETOOTH_OFF -> "Bluetooth is off"
                FailReason.NO_PERMISSION -> "No permission to use Bluetooth"
                FailReason.NO_BLUETOOTH -> "This phone has no Bluetooth"
                FailReason.ERROR -> "Lost the light"
            }
        }
        val color = when (connection) {
            is ConnectionState.Connected -> MaterialTheme.colorScheme.primary
            is ConnectionState.Failed -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Text(text, style = MaterialTheme.typography.bodyLarge, color = color, modifier = Modifier.weight(1f, fill = false))
        if (connection is ConnectionState.Failed) {
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = onRetry) { Text("Retry") }
        }
    }
}

@Composable
private fun ColourButton(name: String, rgb: Int, onPick: (Int) -> Unit) {
    val swatch = Color(0xFF000000 or rgb.toLong())
    OutlinedButton(onClick = { onPick(rgb) }) {
        Surface(Modifier.size(16.dp), shape = CircleShape, color = swatch) {}
        Spacer(Modifier.width(8.dp))
        Text(name)
    }
}
