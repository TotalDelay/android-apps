package com.david.phototopc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.david.phototopc.data.PcApi
import com.david.phototopc.data.PcSettings

/** The PC's Tailscale address (host:port) and the phone door's key, with a connection test. */
@Composable
fun SettingsScreen(settings: PcSettings, api: PcApi, onBack: () -> Unit) {
    var address by remember { mutableStateOf(settings.address) }
    var key by remember { mutableStateOf(settings.key) }
    var test by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(0) }

    LaunchedEffect(testing) {
        if (testing == 0) return@LaunchedEffect
        settings.address = address; settings.key = key
        test = "Checking…"
        test = try { if (api.ping()) "The PC answers." else "The PC gave an odd answer." } catch (e: Exception) { e.message ?: "No answer" }
    }

    Column(Modifier.fillMaxSize().background(Ink).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            IconButton(onClick = { settings.address = address; settings.key = key; onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Paper) }
            Text("Settings", color = Paper, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(18.dp))
        Text("The PC", color = Fog, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
        Spacer(Modifier.height(8.dp))
        val colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Sky, unfocusedBorderColor = Line, focusedTextColor = Paper, unfocusedTextColor = Paper,
            focusedLabelColor = Sky, unfocusedLabelColor = Fog, cursorColor = Sky,
        )
        OutlinedTextField(address, { address = it }, label = { Text("Address (host:port)") }, singleLine = true, colors = colors, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(key, { key = it }, label = { Text("Key") }, singleLine = true, colors = colors, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill("Test the connection", onClick = { testing++ })
            if (test != null) Text(test!!, color = if (test!!.startsWith("The PC answers")) Mint else Fog, fontSize = 14.sp)
        }
        Spacer(Modifier.height(28.dp))
        Text("How it works", color = Fog, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Take a picture, pick a chat that is open on the PC, and the photo appears in that chat's typing box, " +
                "ready to send with your words. The PC also keeps it as a file in Pictures / From phone.\n\n" +
                "Both devices must be on Tailscale. The address and key were filled in when the app was built; change them only if the PC's address or key changes.",
            color = Fog, fontSize = 14.sp, lineHeight = 20.sp,
        )
        Spacer(Modifier.height(24.dp))
    }
}
