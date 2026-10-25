package com.david.phototopc.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Always dark: the camera and the list over it sit on black, like a camera app. */
val Ink = Color(0xFF0B0D12)
val Panel = Color(0xFF151921)
val PanelHi = Color(0xFF1E242E)
val Line = Color(0xFF2A313D)
val Fog = Color(0xFF8B93A3)
val Paper = Color(0xFFECEFF4)
val Sky = Color(0xFF7FD1FF)
val Mint = Color(0xFF7FE0B0)
val Rose = Color(0xFFFF8A9A)

private val scheme = darkColorScheme(
    primary = Sky, onPrimary = Ink,
    background = Ink, onBackground = Paper,
    surface = Panel, onSurface = Paper,
    surfaceVariant = PanelHi, onSurfaceVariant = Fog,
    outline = Line, error = Rose,
)

@Composable
fun PhotoToPcTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
