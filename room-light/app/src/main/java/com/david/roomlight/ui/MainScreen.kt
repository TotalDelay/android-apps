package com.david.roomlight.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.david.roomlight.data.ColorStore
import com.david.roomlight.data.Hsv
import com.david.roomlight.data.SurprisePicker
import com.david.roomlight.data.Swatch
import com.david.roomlight.data.WhiteTone
import com.david.roomlight.data.rgbToHsv
import com.david.roomlight.light.ConnectionState
import com.david.roomlight.light.FailReason
import com.david.roomlight.light.LightController
import com.david.roomlight.light.LightState
import com.david.roomlight.remote.PcControlSettings
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The swatch matching what the light shows now, if any. */
fun activeSwatchKey(state: LightState): String? {
    val preset = state.whitePreset
    val color = state.color
    return when {
        preset != null -> WhiteTone.entries.firstOrNull { it.preset == preset }?.let { Swatch.White(it).key }
        color != null -> Swatch.Rgb(color).key
        else -> null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(light: LightController, colors: ColorStore) {
    val connection by light.connection.collectAsStateWithLifecycle()
    val state by light.light.collectAsStateWithLifecycle()
    val speakerInUse by light.speakerInUse.collectAsStateWithLifecycle()
    val swatches by colors.swatches.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val surprisePicker = remember { SurprisePicker() }
    var surprise by rememberSaveable { mutableStateOf<Int?>(null) }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var pickerStart by remember { mutableStateOf(Hsv(30f, 0.8f, 1f)) }
    var beforePicker by remember { mutableStateOf<LightState?>(null) }
    var pickerSent by remember { mutableStateOf(false) }
    var overflowOpen by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }

    fun note(text: String, action: String? = null, onAction: () -> Unit = {}) {
        snackbar.currentSnackbarData?.dismiss()
        scope.launch {
            val r = snackbar.showSnackbar(
                text,
                actionLabel = action,
                duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (r == SnackbarResult.ActionPerformed) onAction()
        }
    }

    // A colour or white is only visible when the light is on, so picking one switches it on.
    fun ensureOn() {
        if (state.power != true) light.setPower(true)
    }

    fun sendColor(rgb: Int) {
        ensureOn()
        light.setColor(rgb)
    }

    // No "select mode" command is needed first: iLink sends its 0x0102 03 only when opening
    // its Music tab (checked in its code and in the recorded session), never before white presets.
    fun apply(s: Swatch) {
        surprise = null
        ensureOn()
        when (s) {
            is Swatch.Rgb -> light.setColor(s.rgb)
            is Swatch.White -> light.setWhitePreset(s.tone.preset)
        }
    }

    fun surpriseMe() {
        val c = surprisePicker.next()
        surprise = c
        sendColor(c)
    }

    fun openPicker() {
        surprise = null
        beforePicker = state
        pickerSent = false
        val c = state.color
        pickerStart = if (state.whitePreset == null && c != null) {
            rgbToHsv(c).let { if (it.value < 0.25f) it.copy(value = 1f) else it }
        } else {
            Hsv(30f, 0.8f, 1f)
        }
        pickerOpen = true
    }

    /** Puts the light back the way it was before the picker started changing it. */
    fun undoPicker() {
        val before = beforePicker ?: return
        if (!pickerSent) return
        val preset = before.whitePreset
        val color = before.color
        when {
            preset != null -> light.setWhitePreset(preset)
            color != null -> light.setColor(color)
        }
        if (before.power == false) light.setPower(false)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Room Light") },
                actions = {
                    Box {
                        IconButton(onClick = { overflowOpen = true }) { Icon(AppIcons.MoreVert, "More") }
                        DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Restore defaults") },
                                onClick = { overflowOpen = false; confirmRestore = true },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            StatusLine(connection, onRetry = { light.connect() })
            if (speakerInUse) {
                Text(
                    "Your phone is also using the light as a speaker. Unpair it in Bluetooth settings to stop that.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            Spacer(Modifier.height(8.dp))
            PowerButton(state.power) { light.setPower(state.power != true) }

            Spacer(Modifier.height(20.dp))
            val whiteMode = state.whitePreset != null
            BrightnessSlider(
                title = if (whiteMode) "White brightness" else "Brightness",
                level = if (whiteMode) state.whiteBrightness ?: state.brightness else state.brightness,
                // White settings have their own brightness command on this light.
                onLevel = { if (whiteMode) light.setWhiteBrightness(it) else light.setBrightness(it) },
            )

            Spacer(Modifier.height(20.dp))
            SurpriseArea(
                color = surprise,
                onSurprise = { surpriseMe() },
                onSave = {
                    surprise?.let { c ->
                        if (colors.add(Swatch.Rgb(c))) note("Saved to your colours") else note("Already in your colours")
                    }
                    surprise = null
                },
                onClose = { surprise = null },
            )

            Spacer(Modifier.height(20.dp))
            Text(
                "Colours",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
            SwatchGrid(
                swatches = swatches,
                activeKey = activeSwatchKey(state),
                onTap = { apply(it) },
                onAdd = { openPicker() },
                onMoveTo = { key, index -> colors.move(key, index) },
                onMoveBy = { key, delta -> colors.moveBy(key, delta) },
                onDelete = { s ->
                    val before = swatches
                    colors.delete(s.key)
                    note("Deleted ${s.label().replaceFirstChar { it.lowercase() }}", "Undo") { colors.setAll(before) }
                },
            )
            if (swatches.isEmpty()) {
                Text(
                    "No colours yet. Tap + to add one, or use Restore defaults in the menu.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(4.dp),
                )
            }

            Spacer(Modifier.height(24.dp))
            PcControlCard(onNewCode = { old ->
                note("New code made. Pair your PC again.", "Undo") { PcControlSettings.get(context).setCode(old) }
            })
        }
    }

    if (pickerOpen) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        fun close() {
            scope.launch { sheetState.hide() }.invokeOnCompletion { pickerOpen = false }
        }
        ModalBottomSheet(
            onDismissRequest = { undoPicker(); pickerOpen = false },
            sheetState = sheetState,
        ) {
            ColorPickerContent(
                initial = pickerStart,
                onLive = { c ->
                    if (!pickerSent) {
                        pickerSent = true
                        ensureOn()
                    }
                    light.setColor(c)
                },
                onSave = { c ->
                    if (!colors.add(Swatch.Rgb(c))) note("Already in your colours")
                    if (state.color != c || state.whitePreset != null) sendColor(c)
                    close()
                },
                onCancel = { undoPicker(); close() },
            )
        }
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("Restore defaults?") },
            text = { Text("This brings back the three whites and the six basic colours. Colours you saved yourself will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false
                    val before = swatches
                    colors.restoreDefaults()
                    note("Default colours restored", "Undo") { colors.setAll(before) }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PowerButton(power: Boolean?, onClick: () -> Unit) {
    val on = power == true
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(80.dp),
        shape = RoundedCornerShape(24.dp),
        colors = if (on) {
            ButtonDefaults.buttonColors()
        } else {
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
            )
        },
    ) {
        Icon(AppIcons.Power, null, modifier = Modifier.size(30.dp))
        Spacer(Modifier.width(14.dp))
        Text(
            when (power) {
                true -> "On"
                false -> "Off"
                null -> "On / Off"
            },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun BrightnessSlider(title: String, level: Int?, onLevel: (Int) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shown = dragging ?: (level ?: 255).toFloat()
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(
                "${(shown / 255f * 100f).roundToInt()}%",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = shown,
            onValueChange = { v ->
                val before = dragging?.roundToInt() ?: level
                dragging = v
                if (v.roundToInt() != before) onLevel(v.roundToInt())
            },
            onValueChangeFinished = { dragging = null },
            valueRange = 0f..255f,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        )
    }
}

@Composable
private fun SurpriseArea(color: Int?, onSurprise: () -> Unit, onSave: () -> Unit, onClose: () -> Unit) {
    AnimatedContent(
        targetState = color != null,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        label = "surprise",
    ) { showing ->
        if (!showing) {
            FilledTonalButton(
                onClick = onSurprise,
                modifier = Modifier.fillMaxWidth().height(60.dp),
                shape = RoundedCornerShape(20.dp),
            ) {
                Icon(AppIcons.Sparkle, null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("Surprise me", style = MaterialTheme.typography.titleMedium)
            }
        } else {
            val c = color ?: 0
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(rgbColor(c))
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), CircleShape),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Surprise!",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                "#%06X".format(c),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
                            )
                        }
                        IconButton(onClick = onClose) {
                            Icon(AppIcons.Close, "Close", tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(
                            onClick = onSurprise,
                            modifier = Modifier.weight(1f).height(52.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
                        ) {
                            Icon(AppIcons.Sparkle, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Again")
                        }
                        Button(
                            onClick = onSave,
                            modifier = Modifier.weight(1f).height(52.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                        ) {
                            Icon(AppIcons.Add, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Save")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusLine(connection: ConnectionState, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp).padding(horizontal = 4.dp)) {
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
