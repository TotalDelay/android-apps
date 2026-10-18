package com.david.roomlight.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.david.roomlight.data.Hsv
import com.david.roomlight.data.hsvToRgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

fun rgbColor(rgb: Int) = Color(0xFF000000 or rgb.toLong())

/**
 * Contents of the "add a colour" sheet: a colour wheel (hue around, saturation from
 * the centre out), a brightness bar, and Cancel / Save. [onLive] is called with every
 * new colour while dragging so the light can follow.
 */
@Composable
fun ColorPickerContent(
    initial: Hsv,
    onLive: (Int) -> Unit,
    onSave: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    var hue by rememberSaveable { mutableFloatStateOf(initial.hue) }
    var sat by rememberSaveable { mutableFloatStateOf(initial.saturation) }
    var value by rememberSaveable { mutableFloatStateOf(initial.value) }
    val rgb = hsvToRgb(hue, sat, value)
    var lastSent by remember { mutableIntStateOf(-1) } // -1 = nothing sent yet

    fun changed() {
        val c = hsvToRgb(hue, sat, value)
        if (lastSent != c) {
            lastSent = c
            onLive(c)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("New colour", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(rgbColor(rgb))
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), CircleShape),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "#%06X".format(rgb),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(20.dp))
        HueSaturationWheel(
            hue = hue,
            saturation = sat,
            onChange = { h, s -> hue = h; sat = s; changed() },
            modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth(0.82f),
        )
        Spacer(Modifier.height(24.dp))
        BrightnessBar(
            value = value,
            fullColor = rgbColor(hsvToRgb(hue, sat, 1f)),
            onChange = { value = it; changed() },
        )
        Spacer(Modifier.height(24.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(52.dp)) { Text("Cancel") }
            Button(onClick = { onSave(rgb) }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Save") }
        }
    }
}

private val HUES = listOf(
    Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00), Color(0xFF00FFFF),
    Color(0xFF0000FF), Color(0xFFFF00FF), Color(0xFFFF0000),
)

/** Hue is the angle (0 at the right, clockwise), saturation the distance from the centre. */
@Composable
fun HueSaturationWheel(
    hue: Float,
    saturation: Float,
    onChange: (hue: Float, saturation: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val update by rememberUpdatedState(onChange)
    val thumbColor = rgbColor(hsvToRgb(hue, saturation, 1f))
    var sizePx by remember { mutableIntStateOf(0) }
    // The wheel is drawn pixel by pixel once (exact colours, no seams), off the main thread.
    val wheel by produceState<ImageBitmap?>(null, sizePx) {
        if (sizePx > 0) value = withContext(Dispatchers.Default) { wheelBitmap(sizePx) }
    }
    Canvas(
        modifier
            .aspectRatio(1f)
            .onSizeChanged { sizePx = it.width }
            .pointerInput(Unit) {
                fun pick(p: Offset) {
                    val r = size.width / 2f
                    val dx = p.x - r
                    val dy = p.y - r
                    val deg = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
                    update((deg + 360f) % 360f, (hypot(dx, dy) / r).coerceIn(0f, 1f))
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pick(down.position)
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        ch.consume() // keeps the sheet from moving while picking
                        pick(ch.position)
                    }
                }
            },
    ) {
        val r = size.minDimension / 2f
        val bitmap = wheel
        if (bitmap != null && bitmap.width == size.width.toInt()) {
            drawImage(bitmap)
        } else {
            drawCircle(Brush.sweepGradient(HUES, center), r)
            drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), center, r), r)
        }
        val a = Math.toRadians(hue.toDouble())
        val p = Offset(center.x + cos(a).toFloat() * saturation * r, center.y + sin(a).toFloat() * saturation * r)
        val tr = 14.dp.toPx()
        drawCircle(Color.Black.copy(alpha = 0.25f), tr + 3.dp.toPx(), p)
        drawCircle(thumbColor, tr, p)
        drawCircle(Color.White, tr, p, style = Stroke(3.dp.toPx()))
    }
}

private fun wheelBitmap(size: Int): ImageBitmap {
    val pixels = IntArray(size * size)
    val r = size / 2f
    for (y in 0 until size) {
        for (x in 0 until size) {
            val dx = x + 0.5f - r
            val dy = y + 0.5f - r
            val d = hypot(dx, dy) / r
            if (d > 1.02f) continue
            val deg = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
            val rgb = hsvToRgb((deg + 360f) % 360f, d.coerceAtMost(1f), 1f)
            // Soft one-pixel edge.
            val alpha = ((1.02f - d) / 0.02f * 255f).toInt().coerceIn(0, 255)
            pixels[y * size + x] = (alpha shl 24) or rgb
        }
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Brightness of the colour, dark on the left to full on the right. */
@Composable
fun BrightnessBar(value: Float, fullColor: Color, onChange: (Float) -> Unit) {
    val update by rememberUpdatedState(onChange)
    val height = 44.dp
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(Unit) {
                fun pick(x: Float) = update((x / size.width).coerceIn(0f, 1f))
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pick(down.position.x)
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        ch.consume()
                        pick(ch.position.x)
                    }
                }
            },
    ) {
        val thumb = 36.dp
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val thumbPx = with(LocalDensity.current) { thumb.toPx() }
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .clip(RoundedCornerShape(50))
                .background(Brush.horizontalGradient(listOf(Color.Black, fullColor)))
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(50)),
        )
        val x = (4f + value * (widthPx - thumbPx - 8f)).roundToInt()
        Box(
            Modifier
                .offset { IntOffset(x, ((height.toPx() - thumbPx) / 2).roundToInt()) }
                .size(thumb)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White)
                .padding(4.dp)
                .clip(CircleShape)
                .background(lerpBlack(fullColor, value)),
        )
    }
}

private fun lerpBlack(c: Color, t: Float) = Color(c.red * t, c.green * t, c.blue * t)
