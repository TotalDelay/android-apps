package com.david.radio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

/** Always dark, an orange glow like the PC's radio display. */
val Ink = Color(0xFF0A0B0E)
val Panel = Color(0xFF14161B)
val PanelHi = Color(0xFF1D2027)
val Line = Color(0xFF2A2E37)
val Fog = Color(0xFF8A8F9A)
val Dim = Color(0xFF555A64)
val Paper = Color(0xFFE9EAEE)
val Amber = Color(0xFFE68E0D)
val AmberHi = Color(0xFFF5A623)
val Rose = Color(0xFFE0645F)
val Mono = FontFamily.Monospace

private val scheme = darkColorScheme(
    primary = Amber, onPrimary = Ink, secondary = AmberHi,
    background = Ink, onBackground = Paper,
    surface = Panel, onSurface = Paper,
    surfaceVariant = PanelHi, onSurfaceVariant = Fog,
    surfaceContainer = Panel, surfaceContainerHigh = PanelHi,
    outline = Line, error = Rose,
)

@Composable
fun RadioTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)
