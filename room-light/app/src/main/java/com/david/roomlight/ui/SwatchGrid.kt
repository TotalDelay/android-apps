package com.david.roomlight.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.david.roomlight.data.Swatch
import kotlin.math.roundToInt

/** Screen colour of a swatch. */
fun Swatch.displayColor(): Color = when (this) {
    is Swatch.Rgb -> Color(0xFF000000 or rgb.toLong())
    is Swatch.White -> Color(0xFF000000 or tone.displayRgb.toLong())
}

fun Swatch.label(): String = when (this) {
    is Swatch.Rgb -> "Colour #%06X".format(rgb)
    is Swatch.White -> tone.label
}

private val MIN_CELL = 84.dp
private val CIRCLE = 62.dp
private val WHITE_TEXT = Color(0xFF4A3F33)

/**
 * The colour grid: one tap applies a swatch, holding one opens a small menu (move,
 * delete), holding and dragging reorders. The last cell is "+" ([onAdd]).
 */
@Composable
fun SwatchGrid(
    swatches: List<Swatch>,
    activeKey: String?,
    onTap: (Swatch) -> Unit,
    onAdd: () -> Unit,
    onMoveTo: (key: String, index: Int) -> Unit,
    onMoveBy: (key: String, delta: Int) -> Unit,
    onDelete: (Swatch) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val cols = maxOf(4, (maxWidth / MIN_CELL).toInt())
        val cell = maxWidth / cols
        val cellPx = with(LocalDensity.current) { cell.toPx() }
        val haptics = LocalHapticFeedback.current

        // While dragging (and until the saved list catches up) the grid shows this order.
        var localOrder by remember { mutableStateOf<List<Swatch>?>(null) }
        var dragKey by remember { mutableStateOf<String?>(null) }
        var dragTopLeft by remember { mutableStateOf(Offset.Zero) }
        var pressedIndex by remember { mutableIntStateOf(-1) }
        var menuKey by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(swatches) { if (dragKey == null) localOrder = null }

        val shown = localOrder ?: swatches
        val rows = (shown.size + 1 + cols - 1) / cols
        val current by rememberUpdatedState(shown)
        val tap by rememberUpdatedState(onTap)
        val add by rememberUpdatedState(onAdd)
        val moveTo by rememberUpdatedState(onMoveTo)

        fun topLeft(index: Int) = Offset((index % cols) * cellPx, (index / cols) * cellPx)

        /** Index of the cell under [p], at most [last]; null outside the grid. */
        fun indexAt(p: Offset, last: Int): Int? {
            val col = (p.x / cellPx).toInt()
            val row = (p.y / cellPx).toInt()
            if (p.x < 0 || p.y < 0 || col >= cols) return null
            val i = row * cols + col
            return if (i <= last) i else null
        }

        val gestures = Modifier.pointerInput(cols, cellPx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val list = current
                val index = indexAt(down.position, list.size) ?: return@awaitEachGesture
                pressedIndex = index
                try {
                    val slop = viewConfiguration.touchSlop
                    var tapped = false
                    var cancelled = false
                    // Phase 1: a tap, a scroll of the page (moved early), or a long press (timeout).
                    val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || ch.isConsumed) { cancelled = true; break }
                            if (!ch.pressed) { tapped = true; ch.consume(); break }
                            if ((ch.position - down.position).getDistance() > slop) { cancelled = true; break }
                        }
                    }
                    if (ended != null) {
                        if (tapped) {
                            if (index == list.size) add() else tap(list[index])
                        }
                        return@awaitEachGesture
                    }
                    if (cancelled) return@awaitEachGesture

                    // Phase 2: long press. Release without moving = menu; moving = drag to reorder.
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (index == list.size) {
                        do {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            ch.consume()
                        } while (ch.pressed)
                        add()
                        return@awaitEachGesture
                    }
                    val item = list[index]
                    val start = topLeft(index)
                    var order = list
                    localOrder = order
                    dragKey = item.key
                    dragTopLeft = start
                    var moved = false
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) { ch.consume(); break }
                        val delta = ch.position - down.position
                        if (!moved && delta.getDistance() > slop) moved = true
                        if (moved) {
                            dragTopLeft = start + delta
                            val centre = dragTopLeft + Offset(cellPx / 2, cellPx / 2)
                            // Nearest cell, clamped so dragging past an edge still works.
                            val col = (centre.x / cellPx).toInt().coerceIn(0, cols - 1)
                            val row = (centre.y / cellPx).toInt().coerceAtLeast(0)
                            val target = (row * cols + col).coerceIn(0, order.size - 1)
                            val from = order.indexOfFirst { it.key == item.key }
                            if (target != from) {
                                order = order.toMutableList().apply { add(target, removeAt(from)) }
                                localOrder = order
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        }
                        ch.consume()
                    }
                    val final = order.indexOfFirst { it.key == item.key }
                    when {
                        !moved -> { localOrder = null; menuKey = item.key }
                        final == index -> localOrder = null
                        else -> moveTo(item.key, final)
                    }
                } finally {
                    pressedIndex = -1
                    dragKey = null
                }
            }
        }

        Box(gestures.fillMaxWidth().height(cell * rows)) {
            shown.forEachIndexed { i, s ->
                key(s.key) {
                    val dragged = s.key == dragKey
                    PlacedCell(
                        target = topLeft(i).round(),
                        dragged = dragged,
                        dragPosition = { dragTopLeft.round() },
                        size = cell,
                    ) {
                        SwatchCircle(
                            swatch = s,
                            active = s.key == activeKey,
                            pressed = pressedIndex == i && !dragged,
                            lifted = dragged,
                        )
                        DropdownMenu(expanded = menuKey == s.key, onDismissRequest = { menuKey = null }) {
                            Text(
                                s.label(),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Move left") },
                                leadingIcon = { Icon(AppIcons.ChevronLeft, null) },
                                enabled = i > 0,
                                onClick = { menuKey = null; onMoveBy(s.key, -1) },
                            )
                            DropdownMenuItem(
                                text = { Text("Move right") },
                                leadingIcon = { Icon(AppIcons.ChevronRight, null) },
                                enabled = i < shown.lastIndex,
                                onClick = { menuKey = null; onMoveBy(s.key, +1) },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                leadingIcon = { Icon(AppIcons.Delete, null) },
                                onClick = { menuKey = null; onDelete(s) },
                            )
                            Text(
                                "Tip: hold and drag to move",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
            key("add") {
                PlacedCell(target = topLeft(shown.size).round(), dragged = false, dragPosition = { IntOffset.Zero }, size = cell) {
                    AddCircle(pressed = pressedIndex == shown.size)
                }
            }
        }
    }
}

private fun Offset.round() = IntOffset(x.roundToInt(), y.roundToInt())

/** One cell, sliding smoothly to [target]; follows the finger while [dragged]. */
@Composable
private fun PlacedCell(
    target: IntOffset,
    dragged: Boolean,
    dragPosition: () -> IntOffset,
    size: Dp,
    content: @Composable () -> Unit,
) {
    val position = remember { Animatable(target, IntOffset.VectorConverter) }
    LaunchedEffect(target, dragged) {
        if (!dragged && position.value != target) {
            position.animateTo(target, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    if (dragged) {
        LaunchedEffect(Unit) { snapshotFlow(dragPosition).collect { position.snapTo(it) } }
    }
    Box(
        Modifier
            .zIndex(if (dragged) 2f else if (position.isRunning) 1f else 0f)
            .offset { if (dragged) dragPosition() else position.value }
            .size(size),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun SwatchCircle(swatch: Swatch, active: Boolean, pressed: Boolean, lifted: Boolean) {
    val scale by animateFloatAsState(
        when {
            lifted -> 1.15f
            pressed -> 0.9f
            else -> 1f
        },
        spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "scale",
    )
    val ring by animateFloatAsState(if (active) 1f else 0f, label = "ring")
    val elevation by animateDpAsState(if (lifted) 12.dp else 0.dp, label = "lift")
    val ringColor = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier
            .size(CIRCLE + 14.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .semantics { contentDescription = swatch.label() + if (active) ", on now" else "" },
        contentAlignment = Alignment.Center,
    ) {
        // Selection ring around the circle.
        Box(
            Modifier
                .size(CIRCLE + 14.dp)
                .graphicsLayer { alpha = ring; scaleX = 0.9f + 0.1f * ring; scaleY = 0.9f + 0.1f * ring }
                .border(3.dp, ringColor, CircleShape),
        )
        Box(
            Modifier
                .size(CIRCLE)
                .shadow(elevation, CircleShape)
                .clip(CircleShape)
                .background(swatch.displayColor())
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (swatch is Swatch.White) {
                Text(
                    swatch.tone.shortLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = WHITE_TEXT,
                )
            }
        }
    }
}

@Composable
private fun AddCircle(pressed: Boolean) {
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, label = "scale")
    Box(
        Modifier
            .size(CIRCLE)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .semantics { contentDescription = "Add a colour" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(AppIcons.Add, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(30.dp))
    }
}
