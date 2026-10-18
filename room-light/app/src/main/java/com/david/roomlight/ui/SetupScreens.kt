package com.david.roomlight.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
private fun CenteredScreen(
    title: String,
    body: String,
    buttonText: String? = null,
    onButton: () -> Unit = {},
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Text(body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            if (buttonText != null) {
                Spacer(Modifier.height(32.dp))
                Button(onClick = onButton, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text(buttonText, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
fun PermissionScreen(blockedForGood: Boolean, onAllow: () -> Unit, onOpenSettings: () -> Unit) {
    if (blockedForGood) {
        CenteredScreen(
            title = "One more step",
            body = "Room Light needs the \"Nearby devices\" permission to reach your light. " +
                "Turn it on in the app's settings, then come back.",
            buttonText = "Open settings",
            onButton = onOpenSettings,
        )
    } else {
        CenteredScreen(
            title = "Welcome to Room Light",
            body = "To find and control your room light, the app needs to use Bluetooth to reach " +
                "nearby devices. It does not use your location and never pairs with the light.",
            buttonText = "Allow",
            onButton = onAllow,
        )
    }
}

@Composable
fun BluetoothOffScreen(onTurnOn: () -> Unit) {
    CenteredScreen(
        title = "Bluetooth is off",
        body = "Room Light talks to your light over Bluetooth.",
        buttonText = "Turn on Bluetooth",
        onButton = onTurnOn,
    )
}

@Composable
fun MessageScreen(text: String) {
    CenteredScreen(title = "Room Light", body = text)
}
