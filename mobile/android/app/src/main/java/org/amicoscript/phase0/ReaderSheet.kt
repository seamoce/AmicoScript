package org.amicoscript.phase0

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class ReaderPosition {
    Open, Reduced, Full;

    val up get() = entries.getOrNull(ordinal + 1)
    val down get() = entries.getOrNull(ordinal - 1)
    /** Full screen opens and closes the same way: leaving it returns to the position it was opened from. */
    fun onTap(before: ReaderPosition) = if (this == Full) before else Full
    fun onBack(before: ReaderPosition) = before.takeIf { this == Full }
}

internal data class ReaderStops(val reduced: Int, val open: Int) {
    operator fun get(position: ReaderPosition) = when (position) {
        ReaderPosition.Full -> 0
        ReaderPosition.Reduced -> reduced
        ReaderPosition.Open -> open
    }

    /** One drag stops at the next position, however far the finger goes. A sheet caught while moving starts where it is. */
    fun reach(offset: Float, from: ReaderPosition) =
        minOf(offset, this[from.up ?: from].toFloat())..maxOf(offset, this[from.down ?: from].toFloat())

    fun nearest(offset: Float, velocity: Float, from: ReaderPosition): ReaderPosition {
        val projected = offset + velocity * .12f
        // If stops coincide in a small window or tie at the midpoint, prefer the current one.
        return listOfNotNull(from.down, from, from.up).minWith(compareBy({ abs(projected - this[it]) }, { it != from }))
    }
}

internal class ReaderSheet(private val saved: MutableState<ReaderPosition>, private val beforeFull: MutableState<ReaderPosition>) {
    val position get() = saved.value
    val tapTarget get() = position.onTap(beforeFull.value)
    val backTarget get() = position.onBack(beforeFull.value)
    var displayed by mutableStateOf(false)
    var controlsHeight by mutableIntStateOf(0)
    private var stops by mutableStateOf(ReaderStops(0, 0))
    private var moving by mutableFloatStateOf(Float.NaN)
    private var animation: Job? = null
    private var reach = 0f..0f

    val offset get() = offsetAt(stops)
    private fun offsetAt(stops: ReaderStops) = if (moving.isNaN()) stops[position].toFloat() else moving.coerceIn(0f, stops.open.toFloat())
    val full get() = position == ReaderPosition.Full && offset == 0f

    fun resize(stops: ReaderStops) { this.stops = stops }
    fun startDrag() { animation?.cancel(); reach = stops.reach(offset, position) }
    fun drag(delta: Float) { moving = (offset + delta).coerceIn(reach) }
    fun release(scope: CoroutineScope, velocity: Float) = settle(scope, stops.nearest(offset, velocity, position))
    /** The back gesture lowers the full transcript a little towards the position it returns to. */
    fun previewBack(progress: Float) { animation?.cancel(); moving = stops[beforeFull.value] * backPreview(progress) * 2 }
    fun endMotion() { animation?.cancel(); moving = Float.NaN }

    fun settle(scope: CoroutineScope, target: ReaderPosition) {
        val start = offset
        animation?.cancel()
        moving = start
        if (target == ReaderPosition.Full && position != target) beforeFull.value = position
        saved.value = target
        animation = scope.launch {
            val end = stops[target].toFloat()
            if (start != end && !motionOff()) animate(start, end, animationSpec = tween(220)) { value, _ -> moving = value }
            moving = Float.NaN
        }
    }
}

internal val readerPlaybackSize = 56.dp

/** Keep the same player and transcript slots on rotation. Only the placed player deck changes. */
@Composable
internal fun ReaderSheetLayout(wide: Boolean, sheet: ReaderSheet, palette: ReadingPalette, arrival: () -> Float,
                               player: @Composable (Boolean) -> Unit, transcript: @Composable ColumnScope.() -> Unit) {
    val deck: @Composable (Boolean) -> Unit = { reduced ->
        Box(Modifier.graphicsLayer {
            val away = arrival() - 1
            if (wide) translationX = away * (size.width + fieldReach.toPx()) else translationY = away * (size.height + 28.dp.toPx())
        }.drawBehind {
            // Reaches behind the sheet corners and, in landscape, behind the camera and system bars.
            val corner = 28.dp.toPx()
            val reach = if (wide) fieldReach.toPx() else 0f
            drawRect(palette.field, Offset(-reach, 0f), Size(size.width + reach, size.height + maxOf(corner, reach)))
            // Only beside the sheet: further down it would show next to the gesture bar.
            if (wide) drawRect(palette.field, Offset(size.width, 0f), Size(corner, size.height))
        }, contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides Color.White) { player(reduced) }
        }
    }
    val surface: @Composable () -> Unit = {
        Surface(Modifier.graphicsLayer {
            val away = 1 - arrival()
            if (wide) translationX = away * (size.width + fieldReach.toPx()) else translationY = away * size.height
            val corner = if (wide) 28.dp else minOf(28.dp, sheet.offset.toDp())
            shape = RoundedCornerShape(topStart = corner, topEnd = if (wide) 0.dp else corner)
            clip = true
        }, color = palette.canvas, contentColor = palette.ink) {
            Column(Modifier.fillMaxSize(), content = transcript)
        }
    }
    Layout(contents = listOf({ deck(false) }, { if (!wide) deck(true) }, surface), Modifier.fillMaxSize()) { (open, reduced, transcript), box ->
        val width = if (wide) (box.maxWidth * .44f).toInt() else box.maxWidth
        val playerBounds = Constraints(minWidth = width, maxWidth = width, minHeight = if (wide) box.maxHeight else 0, maxHeight = box.maxHeight)
        val expanded = open.single().measure(playerBounds)
        val compact = reduced.singleOrNull()?.measure(playerBounds)
        val stops = ReaderStops(minOf(compact?.height ?: 0, expanded.height), if (wide) 0 else expanded.height)
        sheet.resize(stops)
        val x = if (wide) width else 0
        layout(box.maxWidth, box.maxHeight) {
            val y = if (wide) 0 else sheet.offset.roundToInt().coerceIn(0, box.maxHeight)
            if (wide || y > stops.reduced) expanded.placeRelative(0, 0)
            // Between the two stops the small controls fade over the large ones; the title behind them stays still.
            if (!wide && y > 0 && y < stops.open) compact?.placeRelativeWithLayer(0, 0) {
                alpha = if (y <= stops.reduced) 1f else (stops.open - y).toFloat() / (stops.open - stops.reduced)
            }
            // Read the drag in placement, not composition. Only the lazy viewport changes height;
            // its rows keep their width and measurement constraints all the way to the stop.
            transcript.single().measure(Constraints.fixed(box.maxWidth - x, box.maxHeight - y)).placeRelative(x, y)
        }
    }
}

@Composable
internal fun DrawerHandle(sheet: ReaderSheet, palette: ReadingPalette) {
    val scope = rememberCoroutineScope()
    val position = sheet.position
    val label = stringResource(if (position == ReaderPosition.Full) R.string.leave_full_transcript else R.string.full_transcript)
    val raise = stringResource(R.string.raise_transcript)
    val lower = stringResource(R.string.lower_transcript)
    val drag = rememberDraggableState(sheet::drag)
    // Only the small line answers the finger: the whole touch area would look like a large button.
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val dragged by touch.collectIsDraggedAsState()
    val focused by touch.collectIsFocusedAsState()
    val held by animateFloatAsState(if (pressed || dragged || focused) 1f else 0f, tween(200), label = "handle")
    Box(Modifier.fillMaxWidth().height(48.dp)
        .draggable(drag, Orientation.Vertical, interactionSource = touch, onDragStarted = { sheet.startDrag() }, onDragStopped = { sheet.release(scope, it) })
        .clickable(touch, indication = null, role = Role.Button, onClickLabel = label) { sheet.settle(scope, sheet.tapTarget) }
        .semantics {
            contentDescription = label
            // The same single steps as a drag, for those who cannot drag.
            customActions = listOfNotNull(
                position.up?.let { CustomAccessibilityAction(raise) { sheet.settle(scope, it); true } },
                position.down?.let { CustomAccessibilityAction(lower) { sheet.settle(scope, it); true } },
            )
        }, contentAlignment = Alignment.TopCenter) {
        Box(Modifier.padding(top = 12.dp).size(48.dp, 4.dp).drawBehind {
            val line = Size(lerp(32.dp, 48.dp, held).toPx(), size.height)
            drawRoundRect(lerp(palette.muted, palette.accent, held), Offset((size.width - line.width) / 2, 0f), line, CornerRadius(size.height / 2))
        })
    }
}
