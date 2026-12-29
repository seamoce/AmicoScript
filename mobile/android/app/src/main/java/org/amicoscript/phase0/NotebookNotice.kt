package org.amicoscript.phase0

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt

private class NoticeVisuals(val notice: Notice) : SnackbarVisuals {
    override val message get() = notice.message
    override val actionLabel = null
    override val withDismissAction = true
    override val duration = SnackbarDuration.Long
}

internal suspend fun SnackbarHostState.showNotice(notice: Notice) = showSnackbar(NoticeVisuals(notice))

@Composable internal fun NotebookSnackbar(data: SnackbarData, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val glyph = when ((data.visuals as? NoticeVisuals)?.notice?.kind) {
        NoticeKind.Success -> Glyph.Check
        NoticeKind.Error -> Glyph.Error
        NoticeKind.Info, null -> null
    }
    Snackbar(modifier = modifier, shape = cardShape, containerColor = colors.onSurface,
        contentColor = colors.surface, dismissActionContentColor = colors.surface,
        dismissAction = { NotebookIconButton(Glyph.Clear, R.string.close, onClick = data::dismiss) }) {
        if (glyph == null) Text(data.visuals.message)
        else {
            // Keep the 18 dp glyph centred on the first line as the text grows or wraps.
            val fontSize = LocalTextStyle.current.fontSize
            val baselineOffset = with(LocalDensity.current) { (fontSize.toPx() * 3 / 8).roundToInt() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NotebookIcon(glyph, Modifier.size(18.dp).alignBy { it.measuredHeight / 2 + baselineOffset })
                Text(data.visuals.message, Modifier.alignBy(FirstBaseline))
            }
        }
    }
}

/** The parts of the recorder and of the transcription screen that decide where a notice goes. */
internal enum class NoticePart { Controls, Back, Wave, Clock, Status, Transcript }

/** Where those parts are in the window. Empty on every other screen. */
internal typealias NoticeParts = SnapshotStateMap<NoticePart, Rect>

internal fun Modifier.noticePart(parts: NoticeParts, part: NoticePart) = onGloballyPositioned {
    val bounds = Rect(it.positionInRoot(), it.size.toSize())
    if (parts[part] != bounds) parts[part] = bounds
}

/** Leaves the notice where the Scaffold puts it, unless the screen has marked its controls. Nothing else moves for it. */
internal fun Modifier.noticePlace(parts: NoticeParts, insets: WindowInsets) = layout { measurable, constraints ->
    val controls = parts[NoticePart.Controls]
    val margin = 16.dp.toPx() // The notice has its own, so its edges line up with the wave and the buttons.
    val side = parts[NoticePart.Transcript] ?: parts[NoticePart.Wave]?.run { Rect(left - margin, top, right + margin, bottom) }
    if (controls == null || side == null) {
        val notice = measurable.measure(constraints)
        return@layout layout(notice.width, notice.height) { notice.place(0, 0) }
    }
    val notice = measurable.measure(constraints.copy(maxWidth = side.width.roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)))
    val left = insets.getLeft(this, layoutDirection).toFloat()
    val area = Rect(left, insets.getTop(this).toFloat(), left + constraints.maxWidth, constraints.maxHeight.toFloat())
    val spot = noticeSpot(Size(notice.width.toFloat(), notice.height.toFloat()), area, controls, parts[NoticePart.Back], side,
        listOfNotNull(parts[NoticePart.Clock], parts[NoticePart.Status]))
    layout(notice.width, notice.height) {
        val own = coordinates?.positionInRoot() ?: spot
        notice.place((spot - own).round())
    }
}

/**
 * The recorder has a [clock]: just above the controls, else over the wave, else at the bottom of the wave's side.
 * The transcription screen has none, and its button is in the player: at the bottom of the transcript, else above the button.
 * A place that covers a button is never taken, one that covers the clock only when no other is left.
 */
internal fun noticeSpot(notice: Size, area: Rect, controls: Rect, back: Rect?, side: Rect, clock: List<Rect>): Offset {
    fun at(center: Float, bottom: Float) = Rect(Offset(
        (center - notice.width / 2).coerceIn(area.left, maxOf(area.left, area.right - notice.width)), minOf(bottom, area.bottom) - notice.height), notice)
    val above = at(controls.center.x, controls.top)
    val low = at(side.center.x, area.bottom)
    val spots = if (clock.isEmpty()) listOf(low, above) else listOf(above, at(side.center.x, clock.minOf { it.top }), low)
    val free = spots.filter { it.top >= area.top && !it.overlaps(controls) && (back == null || !it.overlaps(back)) }
    return (free.firstOrNull { spot -> clock.none(spot::overlaps) } ?: free.firstOrNull() ?: above).topLeft
}
