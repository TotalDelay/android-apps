package com.david.roomlight.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.CircularProgressIndicator
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.action.actionStartService
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.unit.ColorProvider
import com.david.roomlight.MainActivity
import com.david.roomlight.R
import com.david.roomlight.data.ColorStore

/**
 * Home screen widget: an on/off button and a row of colour circles (as many as fit).
 * Taps go straight to the light through [LightWidgetService]; nothing polls.
 */
class RoomLightWidget : GlanceAppWidget() {

    // Redrawn for the exact size it has on the home screen.
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        WidgetStatus.refreshPermission(context)
        val store = ColorStore.get(context)
        provideContent {
            val state by WidgetStatus.state(context).collectAsState()
            // Read inside the content so a running widget redraws as soon as the list changes.
            val swatches by store.swatches.collectAsState()
            GlanceTheme { Content(state, widgetColors(swatches)) }
        }
    }
}

class RoomLightWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RoomLightWidget()
}

private val EDGE = 8.dp
private val GAP = 6.dp
/** A widget row can hold at most ten items; more are never shown. */
private const val MAX_CIRCLES = 10

@Composable
private fun Content(state: WidgetState, colors: List<WidgetColor>) {
    val context = LocalContext.current
    val size = LocalSize.current
    // One row, centred. Circles grow with the widget's height up to a comfortable size.
    val inner = size.height - EDGE * 2
    val power = min(inner, 52.dp).coerceAtLeast(32.dp)
    val circle = min(inner - 4.dp, 40.dp).coerceAtLeast(26.dp)
    val roomForCircles = size.width - EDGE * 2 - power - GAP * 2
    val count = ((roomForCircles + GAP) / (circle + GAP)).toInt().coerceIn(0, minOf(colors.size, MAX_CIRCLES))

    val openApp = actionStartActivity<MainActivity>()
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(android.R.dimen.system_app_widget_background_radius)
            .padding(EDGE),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = Alignment.Start,
        ) {
            PowerButton(
                state = state,
                diameter = power,
                action = if (state.permitted) actionStartService(LightWidgetService.toggleIntent(context), true) else openApp,
            )
            if (count > 0) {
                Spacer(GlanceModifier.width(GAP * 2))
                // Spread the circles evenly over the space left.
                Row(
                    modifier = GlanceModifier.defaultWeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    colors.take(count).forEach { c ->
                        Box(modifier = GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
                            ColorCircle(
                                color = c,
                                diameter = circle,
                                action = if (state.permitted) {
                                    actionStartService(LightWidgetService.colorIntent(context, c), true)
                                } else openApp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PowerButton(state: WidgetState, diameter: Dp, action: Action) {
    val c = GlanceTheme.colors
    val (bg, fg) = when {
        state.error -> c.errorContainer to c.onErrorContainer
        state.power == true -> c.primary to c.onPrimary
        state.power == false -> c.surfaceVariant to c.onSurfaceVariant
        else -> c.secondaryContainer to c.onSecondaryContainer
    }
    val label = when {
        state.sending -> "Sending to the light"
        state.error -> "Light not found. Tap to try again"
        state.power == true -> "Light is on. Tap to turn off"
        state.power == false -> "Light is off. Tap to turn on"
        else -> "Turn the light on or off"
    }
    Box(
        modifier = GlanceModifier
            .size(diameter)
            .cornerRadius(diameter / 2)
            .background(bg)
            .clickable(action)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (state.sending) {
            CircularProgressIndicator(modifier = GlanceModifier.size(diameter * 0.45f), color = fg)
        } else {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_power),
                contentDescription = null,
                colorFilter = ColorFilter.tint(fg),
                modifier = GlanceModifier.size(diameter * 0.5f),
            )
        }
    }
}

@Composable
private fun ColorCircle(color: WidgetColor, diameter: Dp, action: Action) {
    // A thin ring keeps pale colours visible on a light background.
    Box(
        modifier = GlanceModifier
            .size(diameter)
            .cornerRadius(diameter / 2)
            .background(GlanceTheme.colors.outline)
            .clickable(action)
            .semantics { contentDescription = color.name },
        contentAlignment = Alignment.Center,
    ) {
        val inner = diameter - 2.dp
        Box(
            modifier = GlanceModifier
                .size(inner)
                .cornerRadius(inner / 2)
                .background(ColorProvider(Color(0xFF000000.toInt() or color.swatch))),
        ) {}
    }
}
