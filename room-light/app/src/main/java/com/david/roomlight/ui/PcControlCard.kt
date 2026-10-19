package com.david.roomlight.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.david.roomlight.remote.AddressFilter
import com.david.roomlight.remote.PcControlService
import com.david.roomlight.remote.PcControlSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Control from PC": a switch that runs the small server the PC talks to, and while
 * it is on, the pairing code to type on the PC and a button for a new one.
 */
@Composable
fun PcControlCard(onNewCode: (old: String) -> Unit) {
    val context = LocalContext.current
    val settings = PcControlSettings.get(context)
    val enabled by settings.enabled.collectAsStateWithLifecycle()
    val code by settings.code.collectAsStateWithLifecycle()
    val status by PcControlService.status.collectAsStateWithLifecycle()

    // The phone's own Tailscale address, looked up again whenever the switch changes.
    val address by produceState<String?>(null, enabled) {
        value = withContext(Dispatchers.IO) { AddressFilter.ownTailscaleAddress() }
    }

    // PC control was on but is not running (for example after the app was force-stopped): start it again.
    LaunchedEffect(Unit) {
        if (settings.enabled.value && PcControlService.status.value !is PcControlService.Status.Running) {
            PcControlService.start(context)
        }
    }

    fun turnOn() {
        settings.setEnabled(true)
        PcControlService.start(context)
    }

    // Asks once to show the "PC control on" notification; PC control works either way.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { turnOn() }

    fun onSwitch(on: Boolean) {
        if (!on) {
            settings.setEnabled(false)
            PcControlService.stop(context)
        } else if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            turnOn()
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().animateContentSize(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Control from PC", style = MaterialTheme.typography.titleMedium)
                    val failed = status as? PcControlService.Status.Failed
                    Text(
                        when {
                            !enabled -> "Lets your computer use the light through this phone."
                            failed != null -> "Not running: ${failed.why.replaceFirstChar { it.lowercase() }}."
                            else -> "On. Type this code on your PC to pair it."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (enabled && failed != null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = enabled, onCheckedChange = { onSwitch(it) })
            }
            if (enabled) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Pairing code",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SelectionContainer {
                            Text(
                                code.chunked(4).joinToString(" "),
                                style = MaterialTheme.typography.headlineMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 3.sp,
                            )
                        }
                    }
                    OutlinedButton(onClick = { onNewCode(code); settings.newCode() }) { Text("New code") }
                }
                address?.let {
                    Text(
                        "Phone address on Tailscale: $it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}
