package org.amicoscript.phase0

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

internal enum class Place { Library, Reader, Recorder, Saved, Transcribing, Models, Settings, Loading }

/** [depth] tells a step forward from a step back. */
internal data class Screen(val place: Place, val detail: String? = null, val depth: Int = 0)

private val settle = CubicBezierEasing(.2f, 0f, 0f, 1f)
private val spreadOut = CubicBezierEasing(.4f, 0f, .2f, 1f)
private val leave = CubicBezierEasing(.4f, 0f, .8f, .6f) // No slow tail: it would leave a blue strip at the top.

/**
 * The player comes down from the top and the transcript up from the bottom, closing over the library; going back parts them.
 * Record spreads its blue over the library, which then clears from the recorder: the launch screen in reverse.
 * Every other screen makes one short entrance.
 */
internal class ScreenMotion {
    private var from by mutableStateOf<Screen?>(null)
    private var current by mutableStateOf<Screen?>(null)
    private val open = Animatable(0f)
    /** The back gesture is parting the reader, or closing it again after letting go. */
    private var previewing by mutableStateOf(false)
    private var entrance by mutableStateOf(Animatable(1f))
    private var started = false

    /** The Record button the blue spreads from, until the recorder is clear of it. */
    var record by mutableStateOf<Rect?>(null)
        private set
    /** The blue hides the library, so the recorder can take its place. */
    var spread by mutableStateOf(false)
        private set
    private var spreading by mutableStateOf(Animatable(0f))
    private var clearing by mutableStateOf(Animatable(0f))

    fun enter(screen: Screen, button: Rect?) {
        from = current
        current = screen
        previewing = false
        record = button.takeIf { screen.place == Place.Recorder && from?.place == Place.Library }
        spread = false
        spreading = Animatable(0f)
        clearing = Animatable(0f)
        // The launch screen uncovers the first one, which stands still.
        entrance = Animatable(if (!started || screen.place == Place.Saved || record != null || opening || closing || sameField) 1f else 0f)
        if (screen.place != Place.Loading) started = true
    }
    val opening get() = current?.place == Place.Reader && from?.place == Place.Library
    val closing get() = current?.place == Place.Library && from?.place == Place.Reader
    /** The reader and the transcription screen share their blue field, so one replaces the other in place. */
    private val sameField get() = setOf(current?.place, from?.place) == setOf(Place.Reader, Place.Transcribing)
    val continued get() = current?.place == Place.Reader && from?.place == Place.Transcribing
    /** The transcription screen's blue behind the status bar. */
    val listening get() = if (current?.place == Place.Transcribing) entrance.value else 0f
    /** How far the reader covers the library. */
    val cover get() = when {
        opening || closing || previewing -> open.value
        current?.place == Place.Reader -> 1f
        else -> 0f
    }
    /** Nothing is on its way in or out. */
    val still get() = record == null && !previewing && entrance.value >= 1f && cover == if (current?.place == Place.Reader) 1f else 0f
    /** The back gesture parts the reader a little and shows the library waiting under it. */
    suspend fun previewBack(progress: Float) {
        if (!previewing) {
            if (current?.place != Place.Reader || cover < 1f) return
            open.snapTo(1f)
            previewing = true
        }
        open.snapTo(1 - backPreview(progress))
    }
    suspend fun cancelBack() {
        if (!previewing) return
        open.animateTo(1f, tween(200, easing = settle))
        previewing = false
    }
    /** The blue of a saved recording fades while the next screen enters. */
    val leavingSaved get() = from?.place == Place.Saved && current?.place != Place.Saved && entrance.value < 1f
    fun departing(modifier: Modifier): Modifier = entrance.let { shown -> modifier.graphicsLayer { alpha = 1 - shown.value } }

    /** The library stays in view while the blue spreads over it. */
    val spreadingOverLibrary get() = record != null && !spread
    val blueAtTop get() = record != null && spreading.value > .85f && clearing.value < .5f
    val blueAtBottom get() = record != null && spreading.value > .1f && clearing.value < .5f

    /** Drawn over the whole window, in the coordinates of [record]. */
    fun DrawScope.drawSpread(end: Color) {
        val button = record ?: return
        val shape = splashShape(size.width, size.height, button, 1 - spreading.value)
        drawRoundRect(lerp(cobalt, end, spreading.value), shape.topLeft, shape.size, CornerRadius(shape.minDimension / 2), alpha = 1 - clearing.value)
    }

    suspend fun run() {
        if (record != null) {
            repeat(2) { withFrameNanos { } } // Build the recorder first, then move.
            spreading.animateTo(1f, tween(320, easing = spreadOut))
            spread = true
            clearing.animateTo(1f, tween(220))
            record = null
        }
        when {
            opening -> {
                repeat(2) { withFrameNanos { } } // Build the reader first, then move it.
                open.animateTo(1f, tween(420, easing = settle))
            }
            closing -> open.animateTo(0f, tween(280, easing = leave))
            current?.place == Place.Reader -> open.snapTo(1f)
            current?.place == Place.Library -> open.snapTo(0f)
        }
        entrance.animateTo(1f, tween(220, easing = settle))
    }

    fun entrance(modifier: Modifier): Modifier {
        val shown = entrance
        val step = if ((current?.depth ?: 0) < (from?.depth ?: 0)) -1 else 1
        return modifier.graphicsLayer {
            alpha = shown.value
            translationX = (1 - shown.value) * 24.dp.toPx() * step
        }
    }
}

/** How far a screen gives way to the back gesture: quickly at first, never more than a fifth. */
internal fun backPreview(progress: Float) = .2f * backEasing.transform(progress.coerceIn(0f, 1f))
private val backEasing = CubicBezierEasing(.1f, .1f, 0f, 1f)

/** A phone on its side: little height, so the player and the recorder put their parts next to each other. */
@Composable
internal fun phoneLandscape(): Boolean = LocalConfiguration.current.run { screenWidthDp > screenHeightDp && screenHeightDp < 480 }

@Composable
internal fun rememberScreenMotion(screen: Screen, recordButton: () -> Rect?): ScreenMotion {
    val motion = remember { ScreenMotion() }
    remember(screen) { motion.enter(screen, recordButton()); screen }
    LaunchedEffect(screen) { motion.run() }
    return motion
}
