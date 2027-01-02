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
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** How much of the width the player takes in landscape, beside the transcript. */
internal const val playerShare = .44f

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
    /** From 0 at the reduced player to 1 at full screen, also before the first measure. */
    val rise get() = if (full) 1f else rising(offset, stops)

    fun resize(stops: ReaderStops) { this.stops = stops }
    fun startDrag() { animation?.cancel(); reach = stops.reach(offset, position) }
    fun drag(delta: Float) { moving = (offset + delta).coerceIn(reach) }
    fun release(scope: CoroutineScope, velocity: Float) = settle(scope, stops.nearest(offset, velocity, position))
    /** The back gesture lowers the full transcript a little towards the position it returns to. */
    fun previewBack(progress: Float) { animation?.cancel(); moving = stops[beforeFull.value] * backPreview(progress) * 2 }
    fun endMotion() { animation?.cancel(); moving = Float.NaN }

    fun settle(scope: CoroutineScope, target: ReaderPosition) {
        val start = offset
        val millis = settleMillis(position, target)
        animation?.cancel()
        moving = start
        if (target == ReaderPosition.Full && position != target) beforeFull.value = position
        saved.value = target
        animation = scope.launch {
            val end = stops[target].toFloat()
            if (start != end && !motionOff()) animate(start, end, animationSpec = tween(millis)) { value, _ -> moving = value }
            moving = Float.NaN
        }
    }
}

internal val readerPlaybackSize = 56.dp

/** The parts of the player. Beside the transcript it is [Whole]; above it, the header stays while the controls change. */
internal enum class PlayerPart { Whole, Header, Large, Small }

/** Keep the same player and transcript slots on rotation. Only the placed player deck changes. */
@Composable
internal fun ReaderSheetLayout(wide: Boolean, sheet: ReaderSheet, palette: ReadingPalette, arrival: () -> Float, playbackBottom: Dp, playbackShown: State<Float>,
                               player: @Composable (PlayerPart) -> Unit, play: @Composable (floating: Boolean) -> Unit, transcript: @Composable ColumnScope.() -> Unit) {
    val statusBar = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    val part: @Composable (PlayerPart) -> Unit = { CompositionLocalProvider(LocalContentColor provides Color.White) { player(it) } }
    val deck: @Composable () -> Unit = {
        Box(if (!wide) Modifier else Modifier.graphicsLayer {
            translationX = (arrival() - 1) * (size.width + fieldReach.toPx())
        }.drawBehind {
            // Reaches behind the sheet corners, the camera and the system bars.
            val reach = fieldReach.toPx()
            drawRect(palette.field, Offset(-reach, 0f), Size(size.width + reach, size.height + reach))
            // Only beside the sheet: further down it would show next to the gesture bar.
            drawRect(palette.field, Offset(size.width, 0f), Size(28.dp.toPx(), size.height))
        }, contentAlignment = Alignment.Center) { part(if (wide) PlayerPart.Whole else PlayerPart.Large) }
    }
    val field: @Composable () -> Unit = {
        // Reaches behind the sheet corners.
        if (!wide) Spacer(Modifier.drawBehind { drawRect(palette.field, size = Size(size.width, size.height + 28.dp.toPx())) })
    }
    val surface: @Composable () -> Unit = {
        Surface(if (wide) Modifier.graphicsLayer {
            translationX = (1 - arrival()) * (size.width + fieldReach.toPx())
            shape = RoundedCornerShape(topStart = 28.dp)
            clip = true
        } else Modifier.graphicsLayer { translationY = (1 - arrival()) * size.height }.drawBehind {
            // The status bar draws the part of the sheet that climbs behind it.
            val offset = sheet.offset
            val top = sheetEdge(offset, sheet.rise, statusBar) - offset.roundToInt()
            clipRect(top = -offset.roundToInt().toFloat()) { drawSheet(palette.canvas, top, top + offset.roundToInt() + statusBar) }
        }, color = if (wide) palette.canvas else Color.Transparent, contentColor = palette.ink) {
            Column(Modifier.fillMaxSize(), content = transcript)
        }
    }
    Layout(contents = listOf(deck, field, { if (!wide) part(PlayerPart.Header) }, { if (!wide) part(PlayerPart.Small) }, surface,
        { if (!wide) play(false) }, { if (!wide) play(true) }), Modifier.fillMaxSize()) { slots, box ->
        val (deck, field, header, small, transcript) = slots
        val (white, floating) = slots.drop(5)
        if (wide) {
            val width = (box.maxWidth * playerShare).toInt()
            val player = deck.single().measure(Constraints.fixed(width, box.maxHeight))
            sheet.resize(ReaderStops(0, 0))
            return@Layout layout(box.maxWidth, box.maxHeight) {
                player.placeRelative(0, 0)
                transcript.single().measure(Constraints.fixed(box.maxWidth - width, box.maxHeight)).placeRelative(width, 0)
            }
        }
        val title = header.single().measure(Constraints(minWidth = box.maxWidth, maxWidth = box.maxWidth, maxHeight = box.maxHeight))
        val below = Constraints(minWidth = box.maxWidth, maxWidth = box.maxWidth, maxHeight = box.maxHeight - title.height)
        val large = deck.single().measure(below)
        val compact = small.single().measure(below)
        val stops = ReaderStops(title.height + minOf(compact.height, large.height), title.height + large.height)
        sheet.resize(stops)
        val ground = field.single().measure(Constraints.fixed(box.maxWidth, stops.open))
        val largeSpot = large.playGap(title.height)
        val smallSpot = compact.playGap(title.height)
        layout(box.maxWidth, box.maxHeight) {
            val offset = sheet.offset
            val y = offset.roundToInt().coerceIn(0, box.maxHeight)
            val arriving: GraphicsLayerScope.() -> Unit = { translationY = (arrival() - 1) * (stops.open + 28.dp.toPx()) }
            if (y > 0) {
                ground.placeWithLayer(0, 0, layerBlock = arriving)
                title.placeWithLayer(0, 0, layerBlock = arriving)
                // What cannot be seen is not placed, so it takes no touches and TalkBack does not find it.
                val reducing = reducing(offset, stops)
                val largeAlpha = largeControlsAlpha(reducing)
                val smallAlpha = smallControlsAlpha(reducing)
                if (largeAlpha > 0f) large.placeWithLayer(0, title.height) { arriving(); alpha = largeAlpha }
                if (smallAlpha > 0f) compact.placeWithLayer(0, title.height) { arriving(); alpha = smallAlpha }
            }
            // Read the drag in placement, not composition. Only the lazy viewport changes height;
            // its rows keep their width and measurement constraints all the way to the stop.
            transcript.single().measure(Constraints.fixed(box.maxWidth, box.maxHeight - y)).place(0, y)
            // The button is above the sheet, so it can fade where it is instead of being covered.
            val whiteShown = whiteAlpha(sheet.rise)
            if (whiteShown > 0f) {
                val spot = playSpot(offset, stops, largeSpot, smallSpot)
                val size = spot.size.roundToInt()
                white.single().measure(Constraints.fixed(size, size))
                    .placeWithLayer((spot.x - spot.size / 2).roundToInt(), (spot.y - spot.size / 2).roundToInt()) { arriving(); alpha = whiteShown }
            }
            val floatingShown = cobaltAlpha(sheet.rise, playbackShown.value)
            if (floatingShown > 0f) {
                val room = playShadowRoom.roundToPx()
                val size = readerPlaybackSize.roundToPx() + 2 * room
                floating.single().measure(Constraints.fixed(size, size))
                    .placeWithLayer(box.maxWidth - 16.dp.roundToPx() - size + room, box.maxHeight - playbackBottom.roundToPx() - size + room) {
                        translationY = (1 - arrival()) * box.maxHeight
                        alpha = floatingShown
                    }
            }
        }
    }
}

/** The sheet from [top] down. Its corners flatten as it nears the top of the screen, [toScreenTop] away. */
internal fun DrawScope.drawSheet(color: Color, top: Float, toScreenTop: Float) {
    val corner = minOf(28.dp.toPx(), toScreenTop).coerceAtLeast(0f)
    clipRect(top = minOf(top, 0f)) {
        drawRoundRect(color, Offset(0f, top), Size(size.width, size.height - top + corner), CornerRadius(corner))
    }
}

/** The handle and the [tabs] under it. The handle is low, so the sheet can be dragged by the tabs too. */
@Composable
internal fun SheetTop(wide: Boolean, sheet: ReaderSheet, palette: ReadingPalette, tips: TipTargets?, tabs: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val drag = rememberDraggableState(sheet::drag)
    // Shared, so the small line answers wherever the drag starts.
    val touch = remember { MutableInteractionSource() }
    val dragging = Modifier.draggable(drag, Orientation.Vertical, enabled = !wide, interactionSource = touch,
        onDragStarted = { sheet.startDrag() }, onDragStopped = { sheet.release(scope, it) })
    if (wide) Spacer(Modifier.height(12.dp)) else DrawerHandle(sheet, palette, touch, dragging, tips)
    Box(dragging) { tabs() }
}

@Composable
private fun DrawerHandle(sheet: ReaderSheet, palette: ReadingPalette, touch: MutableInteractionSource, dragging: Modifier, tips: TipTargets?) {
    val scope = rememberCoroutineScope()
    val position = sheet.position
    val label = stringResource(if (position == ReaderPosition.Full) R.string.leave_full_transcript else R.string.full_transcript)
    val raise = stringResource(R.string.raise_transcript)
    val lower = stringResource(R.string.lower_transcript)
    // Only the small line answers the finger: the whole touch area would look like a large button.
    val pressed by touch.collectIsPressedAsState()
    val dragged by touch.collectIsDraggedAsState()
    val focused by touch.collectIsFocusedAsState()
    val held by animateFloatAsState(if (pressed || dragged || focused) 1f else 0f, tween(200), label = "handle")
    Box(Modifier.fillMaxWidth().height(28.dp).then(dragging)
        .clickable(touch, indication = null, role = Role.Button, onClickLabel = label) { sheet.settle(scope, sheet.tapTarget) }
        .semantics {
            contentDescription = label
            // The same single steps as a drag, for those who cannot drag.
            customActions = listOfNotNull(
                position.up?.let { CustomAccessibilityAction(raise) { sheet.settle(scope, it); true } },
                position.down?.let { CustomAccessibilityAction(lower) { sheet.settle(scope, it); true } },
            )
        }, contentAlignment = Alignment.TopCenter) {
        Spacer(Modifier.size(96.dp, 28.dp).tipTarget(tips, Tip.Full, label) { sheet.settle(scope, sheet.tapTarget) })
        Box(Modifier.padding(top = 12.dp).size(48.dp, 4.dp).drawBehind {
            val line = Size(lerp(32.dp, 48.dp, held).toPx(), size.height)
            drawRoundRect(lerp(palette.muted, palette.accent, held), Offset((size.width - line.width) / 2, 0f), line, CornerRadius(size.height / 2))
        })
    }
}
