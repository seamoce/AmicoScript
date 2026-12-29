package org.amicoscript.phase0

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Everything below follows the sheet offset alone, so a drag, its reversal and a tap all show the same picture.

/** The centre and size of the play button. */
internal data class PlaySpot(val x: Float, val y: Float, val size: Float)

/** 0 with the sheet open, 1 from the reduced player on. */
internal fun reducing(offset: Float, stops: ReaderStops): Float {
    val travel = stops.open - stops.reduced
    return if (travel <= 0) 1f else ((stops.open - offset) / travel).coerceIn(0f, 1f)
}

/** 0 up to the reduced player, 1 at full screen. */
internal fun rising(offset: Float, stops: ReaderStops) =
    if (stops.reduced <= 0) 0f else (1 - offset / stops.reduced).coerceIn(0f, 1f)

/** The white button moves only between open and reduced: sideways late, to stay clear of +15. Above, it fades in place. */
internal fun playSpot(offset: Float, stops: ReaderStops, open: PlaySpot, reduced: PlaySpot): PlaySpot {
    val p = reducing(offset, stops)
    fun between(from: Float, to: Float, at: Float) = from * (1 - at) + to * at
    return PlaySpot(between(open.x, reduced.x, p * p), between(open.y, reduced.y, p), between(open.size, reduced.size, p))
}

// Each fade takes most of the way up. They cross at a sixth, so there is never quite nothing and never two buttons.
internal const val COBALT_STARTS = .4f
internal fun whiteAlpha(rise: Float) = (1 - rise / .6f).coerceIn(0f, 1f)

/** [scroll] is 0 when scrolling the full transcript has hidden the button; pulling the sheet down brings it back. */
internal fun cobaltAlpha(rise: Float, scroll: Float) =
    ((rise - COBALT_STARTS) / .6f).coerceIn(0f, 1f) * maxOf(scroll, (1 - rise) / .3f).coerceIn(0f, 1f)

/** A button this faint takes no touches. */
internal fun takesTouches(alpha: Float) = alpha >= .5f

internal fun largeControlsAlpha(reducing: Float) = (1 - reducing / .6f).coerceIn(0f, 1f)
internal fun smallControlsAlpha(reducing: Float) = ((reducing - .4f) / .6f).coerceIn(0f, 1f)

/** Where the sheet is drawn from. It climbs through the status bar and reaches the top of the screen at full. */
internal fun sheetEdge(offset: Float, rise: Float, statusBar: Float) = offset - statusBar * rise

/** To and from full screen is a longer way. */
internal fun settleMillis(from: ReaderPosition, to: ReaderPosition) =
    if (from == ReaderPosition.Full || to == ReaderPosition.Full) 360 else 220

private val playLeft = VerticalAlignmentLine(::minOf)
private val playRight = VerticalAlignmentLine(::maxOf)
private val playTop = HorizontalAlignmentLine(::minOf)

/** The place the controls keep for the button, which is drawn above the sheet. */
@Composable
internal fun PlayGap(size: Dp) = Spacer(Modifier.layout { measurable, constraints ->
    val space = measurable.measure(constraints)
    layout(space.width, space.height, mapOf(playLeft to 0, playRight to space.width, playTop to 0)) { space.place(0, 0) }
}.size(size))

/** Where the gap is, with these controls placed at [top]. */
internal fun Placeable.playGap(top: Int): PlaySpot {
    val size = (this[playRight] - this[playLeft]).toFloat()
    return PlaySpot(this[playLeft] + size / 2, top + this[playTop] + size / 2, size)
}

/** Room for the shadow, which a fading layer would cut. */
internal val playShadowRoom = 8.dp

/** One of the two looks of the button: white in the player, or cobalt over the full transcript. The layout places and fades it. */
@Composable
internal fun ReaderPlayButton(playing: Boolean, enabled: Boolean, floating: Boolean, sheet: ReaderSheet, scroll: State<Float>, click: () -> Unit) {
    // While they cross, TalkBack still finds one button.
    val current by remember(sheet, floating) { derivedStateOf { (sheet.rise >= .5f) == floating } }
    val touchable by remember(sheet, floating, scroll) { derivedStateOf {
        takesTouches(if (floating) cobaltAlpha(sheet.rise, scroll.value) else whiteAlpha(sheet.rise))
    } }
    val label = stringResource(if (playing) R.string.pause else R.string.play)
    val touch = remember { MutableInteractionSource() }
    val colors = if (floating) cobaltButton() else ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = cobalt)
    CompositionLocalProvider(LocalContentColor provides if (enabled) colors.contentColor else colors.disabledContentColor) {
        Box(Modifier.padding(if (floating) playShadowRoom else 0.dp).fillMaxSize()
            .then(if (current) Modifier.semantics(mergeDescendants = true) {
                contentDescription = label
                role = Role.Button
                if (enabled) onClick { click(); true } else disabled()
            } else Modifier.clearAndSetSemantics { })
            .shadow(if (floating && enabled) 4.dp else 0.dp, CircleShape).clip(CircleShape)
            .background(if (enabled) colors.containerColor else colors.disabledContainerColor)
            // Without the modifier, not just disabled: a faint button must let touches through to the text.
            .then(if (touchable) Modifier.clickable(touch, ripple(), enabled = enabled, role = Role.Button, onClick = click) else Modifier),
            contentAlignment = Alignment.Center) {
            NotebookIcon(if (playing) Glyph.Pause else Glyph.Play, Modifier.iconTouch(Glyph.Play, touch).size(if (floating) 24.dp else 28.dp))
        }
    }
}
