package org.amicoscript.phase0

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/** Where an icon is during its gesture. Offsets are in dp, the turn in degrees. */
internal data class IconPose(val x: Float = 0f, val y: Float = 0f, val turn: Float = 0f, val wide: Float = 1f)

/** What a glyph does after a tap, with [t] from 0 to 1. It always ends looking as it started. */
internal fun iconPose(glyph: Glyph, t: Float): IconPose {
    if (t <= 0f || t >= 1f) return IconPose()
    val out = sin(t * PI).toFloat() // Out and back.
    val shake = sin(t * 4 * PI).toFloat() * (1 - t)
    return when (glyph) {
        Glyph.Back -> IconPose(x = -4 * out)
        Glyph.Import, Glyph.Down -> IconPose(y = 3 * out)
        Glyph.Up -> IconPose(y = -3 * out)
        Glyph.Folder -> IconPose(y = -2 * out)
        Glyph.Export -> IconPose(x = 2 * out, turn = -14 * out)
        Glyph.Search -> IconPose(turn = -18 * out)
        Glyph.Clear, Glyph.Add -> IconPose(turn = 90 * FastOutSlowInEasing.transform(t)) // A quarter turn maps these onto themselves.
        Glyph.Trash, Glyph.Tag, Glyph.Mic -> IconPose(turn = 14 * shake)
        Glyph.More -> IconPose(turn = 180 * FastOutSlowInEasing.transform(t)) // Half a turn does the same for the dots.
        Glyph.Filter -> IconPose(wide = 1 + .25f * out)
        else -> IconPose()
    }
}

/** The icon gives under the finger, springs back, and makes its own small gesture when the tap lands. */
@Composable
internal fun Modifier.iconTouch(glyph: Glyph, source: InteractionSource): Modifier {
    val press = remember { Animatable(0f) }
    val gesture = remember { Animatable(0f) }
    LaunchedEffect(source) {
        source.interactions.collect { touch ->
            when (touch) {
                is PressInteraction.Press -> launch { press.animateTo(1f, tween(80)) }
                is PressInteraction.Release -> {
                    launch {
                        if (press.value < 1f) press.animateTo(1f, tween(60)) // A quick tap still shows.
                        launch {
                            gesture.snapTo(0f)
                            gesture.animateTo(1f, tween(380, easing = LinearEasing))
                        }
                        press.animateTo(0f, spring(dampingRatio = .45f, stiffness = 600f))
                    }
                }
                is PressInteraction.Cancel -> launch { press.animateTo(0f, tween(120)) }
            }
        }
    }
    return graphicsLayer {
        val pose = iconPose(glyph, gesture.value)
        val give = 1 - .18f * press.value
        scaleX = give * pose.wide
        scaleY = give
        translationX = pose.x.dp.toPx()
        translationY = pose.y.dp.toPx()
        rotationZ = pose.turn
    }
}

// Both marks as two four-cornered halves, so each corner can travel to its place in the other.
private val playHalves = listOf(floatArrayOf(8f, 5f, 13.5f, 8.5f, 13.5f, 15.5f, 8f, 19f), floatArrayOf(13.5f, 8.5f, 19f, 12f, 19f, 12f, 13.5f, 15.5f))
private val pauseHalves = listOf(floatArrayOf(6f, 5f, 10f, 5f, 10f, 19f, 6f, 19f), floatArrayOf(14f, 5f, 18f, 5f, 18f, 19f, 14f, 19f))

/** Play and pause change into each other. */
@Composable
internal fun PlayPauseIcon(playing: Boolean, modifier: Modifier = Modifier) {
    val change by animateFloatAsState(if (playing) 1f else 0f, tween(220, easing = FastOutSlowInEasing), label = "play")
    val color = LocalContentColor.current
    val path = remember { Path() }
    Canvas(modifier.size(24.dp)) {
        val unit = size.width / 24
        path.rewind()
        playHalves.forEachIndexed { half, from ->
            val to = pauseHalves[half]
            fun at(i: Int) = (from[i] + (to[i] - from[i]) * change) * unit
            path.moveTo(at(0), at(1))
            for (i in 2..6 step 2) path.lineTo(at(i), at(i + 1))
            path.close()
        }
        drawPath(path, color)
    }
}
