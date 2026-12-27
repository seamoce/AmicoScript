package org.amicoscript.phase0

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

internal enum class Place { Library, Reader, Recorder, Saved, Transcribing, Models, Settings, Loading }

/** [depth] tells a step forward from a step back. */
internal data class Screen(val place: Place, val detail: String? = null, val depth: Int = 0)

private val settle = CubicBezierEasing(.2f, 0f, 0f, 1f)
private val leave = CubicBezierEasing(.4f, 0f, .8f, .6f) // No slow tail: it would leave a blue strip at the top.

/**
 * The player comes down from the top and the transcript up from the bottom, closing over the library; going back parts them.
 * Every other screen makes one short entrance.
 */
internal class ScreenMotion {
    private var from by mutableStateOf<Screen?>(null)
    private var current by mutableStateOf<Screen?>(null)
    private val open = Animatable(0f)
    private var entrance by mutableStateOf(Animatable(1f))
    private var started = false

    fun enter(screen: Screen) {
        from = current
        current = screen
        // The launch screen uncovers the first one, which stands still.
        entrance = Animatable(if (!started || screen.place == Place.Saved || opening || closing || sameField) 1f else 0f)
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
        opening || closing -> open.value
        current?.place == Place.Reader -> 1f
        else -> 0f
    }
    /** The blue of a saved recording fades while the next screen enters. */
    val leavingSaved get() = from?.place == Place.Saved && current?.place != Place.Saved && entrance.value < 1f
    fun departing(modifier: Modifier): Modifier = entrance.let { shown -> modifier.graphicsLayer { alpha = 1 - shown.value } }

    suspend fun run() {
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

/** A phone on its side: little height, so the player and the recorder put their parts next to each other. */
@Composable
internal fun phoneLandscape(): Boolean = LocalConfiguration.current.run { screenWidthDp > screenHeightDp && screenHeightDp < 480 }

@Composable
internal fun rememberScreenMotion(screen: Screen): ScreenMotion {
    val motion = remember { ScreenMotion() }
    remember(screen) { motion.enter(screen); screen }
    LaunchedEffect(screen) { motion.run() }
    return motion
}
