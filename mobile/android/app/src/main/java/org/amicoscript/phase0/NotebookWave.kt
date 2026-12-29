package org.amicoscript.phase0

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow

private val barWidth = 3.dp
private val liveStep = 7.5.dp // One bar for each measured level.
private const val NIB = .8f

internal fun DrawScope.bar(x: Float, middle: Float, half: Float, color: Color) {
    val stroke = barWidth.toPx()
    val reach = (half - stroke / 2).coerceAtLeast(.1f)
    drawLine(color, Offset(x, middle - reach), Offset(x, middle + reach), strokeWidth = stroke, cap = StrokeCap.Round)
}
internal fun ramp(value: Float) = value.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

/** True when the person turned animations off in Android settings. */
internal suspend fun motionOff() = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f

/** Bars grow out of the red dot and glide left. Pausing settles them to a line; resuming brings them back. */
@Composable
internal fun RecordingWave(levels: LiveLevels, live: Boolean, active: Boolean, modifier: Modifier, placed: (Rect) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var shown by remember { mutableFloatStateOf(levels.count.toFloat()) }
    val ink by animateColorAsState(if (active) colors.primary else colors.outline, tween(400), label = "wave ink")
    val dot by animateColorAsState(if (live || (active && levels.count > 0)) colors.error else colors.outline, tween(400), label = "wave dot")
    val height by animateFloatAsState(if (active) 1f else 0f, tween(450), label = "wave height")
    var pulse by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(live) {
        val still = motionOff()
        var last = 0L
        while (live) withFrameNanos { now ->
            val seconds = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(.1f)
            last = now
            shown = if (still) levels.count.toFloat() else glide(minOf(shown, levels.count.toFloat()), levels.count, seconds)
            pulse += (loudness(levels[levels.count - 1] ?: 0f) - pulse) * (1 - exp(-seconds * 14))
        }
        pulse = 0f
    }
    Canvas(modifier.onGloballyPositioned { placed(it.boundsInRoot()) }) {
        val nib = size.width * NIB
        drawLine(colors.outlineVariant, Offset(nib, center.y), Offset(size.width, center.y), 2.dp.toPx(), StrokeCap.Round)
        liveBars(levels, shown, nib, liveStep.toPx(), center.y, size.height / 2 * height, ink)
        drawCircle(dot, (4 + pulse * 5).dp.toPx(), Offset(nib, center.y))
    }
}

private fun DrawScope.liveBars(levels: LiveLevels, shown: Float, nib: Float, step: Float, middle: Float, reach: Float, color: Color) {
    var index = ceil(shown).toInt() - 1
    while (index >= 0) {
        val x = nib - (shown - index) * step
        if (x < 0) break
        val level = levels[index] ?: break
        val grown = ramp((shown - index) / 2.2f) * ramp(x / 64.dp.toPx())
        bar(x, middle, loudness(level) * reach * grown, color)
        index--
    }
}

/** The seconds left on the recorder zoom out into the whole recording while the player's blue opens behind them. Then the save sheet can rise. */
@Composable
internal fun RecordedWave(levels: LiveLevels, clip: Clip?, waveform: List<Float>, from: Rect?, palette: ReadingPalette, raised: Boolean,
                          onBlue: (Boolean) -> Unit = {}, raise: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val zoom = remember { Animatable(if (raised) 1f else 0f) }
    LaunchedEffect(clip?.id) {
        if (clip == null) return@LaunchedEffect
        // Building the sheet takes a moment on slower phones, so it waits for the wave to arrive.
        if (waveform.isNotEmpty()) zoom.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
        raise()
    }
    val blue by remember { derivedStateOf { zoom.value > .55f } }
    LaunchedEffect(blue) { onBlue(blue) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.boundsInRoot().topLeft }) {
            val z = zoom.value
            val edge = 24.dp.toPx()
            val start = from?.translate(-origin) ?: Rect(0f, 40.dp.toPx(), size.width, 104.dp.toPx())
            val right = lerp(start.left + start.width * NIB, size.width - edge, z)
            val middle = lerp(start.center.y, 72.dp.toPx(), z)
            val reach = lerp(start.height, 64.dp.toPx(), z) / 2
            // Past the edges of this column: under the status bar and, on wide screens, to both sides.
            val field = ramp(z / .75f)
            val side = origin.x * field
            val bottom = lerp(middle, size.height * 1.2f, field)
            val top = lerp(middle, -origin.y, field)
            if (field > 0f) drawRect(palette.field, Offset(-side, top), Size(size.width + side * 2, bottom - top))
            val ink = lerp(colors.primary, Color.White, (z * 2.5f).coerceAtMost(1f))
            val seconds = (clip?.duration ?: 1.0).toFloat().coerceAtLeast(.1f)
            val near = liveStep.toPx() * LEVELS_PER_SECOND
            val far = (size.width - edge * 2) / seconds
            val scale = near * (far / near).pow(z) // Even zoom, whatever the length.
            val old = 1 - ramp(z / .6f)
            if (old > 0f && (clip == null || levels.draft == clip.id)) {
                val step = scale / LEVELS_PER_SECOND
                if (step >= 1f) liveBars(levels, levels.count.toFloat(), right, step, middle, reach, ink.copy(alpha = old))
            }
            val fresh = ramp((z - .2f) / .5f)
            if (fresh > 0f) {
                val bars = waveBars(waveform, ((size.width - edge * 2) / 6.dp.toPx()).toInt())
                bars.forEachIndexed { i, level ->
                    val x = right - (1 - (i + .5f) / bars.size) * seconds * scale
                    if (x >= 0) bar(x, middle, level * reach, ink.copy(alpha = fresh))
                }
            }
            if (z < 1f) drawCircle(colors.error.copy(alpha = 1 - z), 4.dp.toPx() * (1 - z), Offset(right, middle))
        }
        if (clip != null) Text(notebookTime(clip.duration), Modifier.align(Alignment.TopCenter).padding(top = 116.dp).graphicsLayer { alpha = ramp((zoom.value - .8f) / .2f) },
            fontFamily = plexMono, color = palette.onFieldMuted)
    }
}

/**
 * Bars fill with [progress], swell around the playhead with [voice], and grow while [held].
 * Lambdas are read only while drawing, so playback redraws the wave without recomposing the screen.
 * With [zoom] it shows that part of the recording: bars keep their place in time and split in two as they get far apart.
 * A playhead outside the part is not drawn; the bars before it are still the bright ones.
 */
@Composable
internal fun PlaybackWave(waveform: List<Float>, color: Color, progress: () -> Float, modifier: Modifier,
                          voice: () -> Float = { 0f }, ready: Boolean = true, risen: Boolean = false, held: Boolean = false, heldLabel: () -> String = { "" },
                          zoom: WaveZoom? = null, detail: WaveDetail? = null) {
    val rise = remember { Animatable(if (risen) 1f else 0f) } // Already up when the transcription screen showed it.
    LaunchedEffect(waveform.isNotEmpty(), ready) { if (waveform.isNotEmpty() && ready) rise.animateTo(1f, tween(500, easing = LinearEasing)) }
    val lens by animateFloatAsState(if (held) 1f else 0f, tween(180), label = "wave held")
    val pinching by animateFloatAsState(if (zoom?.touching == true) 1f else 0f, tween(180), label = "wave pinched")
    val target by remember(zoom) { derivedStateOf { if (zoom == null) 0 else barDepth(zoom.duration, zoom.live.length) } }
    val depth by animateFloatAsState(target.toFloat(), tween(180), label = "wave bars")
    val sums = remember(waveform, zoom != null) { if (zoom != null) WaveSums(waveform) else null }
    var width by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    if (zoom != null && detail != null) LaunchedEffect(zoom, detail, width, density) {
        val whole = minOf(waveform.size, with(density) { floor(width / 6.dp.toPx()).toInt() })
        if (whole > 0) snapshotFlow { zoom.live }.collectLatest { range ->
            delay(180) // The audio is read only once the view rests.
            val count = whole shl barDepth(zoom.duration, range.length)
            detail.load(barsIn(range, zoom.duration, count), count)
        }
    }
    val measurer = rememberTextMeasurer()
    val label = TextStyle(color = cobalt, fontFamily = plexMono, fontWeight = FontWeight.Medium, fontSize = 14.sp)
    Spacer(modifier.onSizeChanged { width = it.width }.drawWithCache {
        val bars = waveBars(waveform, floor(size.width / 6.dp.toPx()).toInt())
        onDrawBehind {
            val part = zoom?.takeIf { !it.whole || depth > 0f }
            val at = progress().coerceIn(0f, 1f)
            val head = if (part == null) at * size.width else part.place(at.toDouble() * part.duration) * size.width
            val swell = voice()
            fun one(x: Float, level: Float, alpha: Float, edge: Float = 1f) {
                val near = (x - head) / 20.dp.toPx()
                val up = ramp(rise.value * 1.6f - .6f * x / size.width)
                bar(x, center.y, level * size.height / 2 * .8f * up * edge * (1 + .2f * lens + swell * .5f * exp(-near * near)), color.copy(alpha = alpha))
            }
            fun bars(alpha: Float) {
                if (part == null || sums == null) return bars.forEachIndexed { i, level -> one((i + .5f) / bars.size * size.width, level, alpha) }
                // Zooming out fast must not draw the many bars of a level that is no longer needed.
                val now = minOf(depth, target + 1f)
                val deep = ceil(now).toInt()
                val split = if (deep == 0) 1f else now - (deep - 1)
                val count = bars.size shl deep
                fun level(i: Int, count: Int) = sums.level(i, count).let { detail?.level(i, count, it) ?: it }
                for (i in barsIn(part.live, part.duration, count)) {
                    var x = part.place((i + .5) / count * part.duration)
                    var level = level(i, count)
                    if (split < 1f) {
                        x = lerp(part.place((i / 2 + .5) / (count / 2) * part.duration), x, split)
                        level = lerp(level(i / 2, count / 2), level, split)
                    }
                    x *= size.width
                    // Bars shrink into the ends instead of being cut.
                    one(x, level, alpha, ramp(minOf(x, size.width - x) / 6.dp.toPx() + .5f))
                }
            }
            val heard = head.coerceIn(0f, size.width)
            if (heard > 0f) clipRect(right = heard, top = -size.height, bottom = size.height * 2) { bars(1f) }
            if (heard < size.width) clipRect(left = heard, top = -size.height, bottom = size.height * 2) { bars(.38f) }
            if (bars.isNotEmpty() && head in 0f..size.width) {
                val reach = size.height / 2 * lerp(.62f, 1f, lens)
                drawRoundRect(color, Offset(head - 1.25.dp.toPx(), center.y - reach), Size(2.5.dp.toPx(), reach * 2), CornerRadius(2.dp.toPx()))
            }
            fun pill(text: String, center: Float, alpha: Float) {
                if (alpha <= .01f) return
                val text = measurer.measure(text, label)
                val pill = Size(text.size.width + 20.dp.toPx(), 26.dp.toPx())
                val left = (center - pill.width / 2).coerceIn(0f, maxOf(0f, size.width - pill.width))
                val top = -pill.height - 2.dp.toPx() // Above the finger.
                drawRoundRect(color, Offset(left, top), pill, CornerRadius(pill.height / 2), alpha = alpha)
                drawText(text, topLeft = Offset(left + 10.dp.toPx(), top + (pill.height - text.size.height) / 2), alpha = alpha)
            }
            if (lens > .01f) pill(heldLabel(), head, lens)
            if (zoom != null && pinching > .01f) pill(rangeLabel(zoom.live), size.width / 2, pinching)
        }
    })
}

/** Bars turn solid once they are [heard]. A glow passes over [part], the stretch being listened to, on every [beat]. */
@Composable
internal fun ListeningWave(waveform: List<Float>, color: Color, heard: () -> Float, part: ClosedFloatingPointRange<Float>, beat: () -> Float?,
                           active: Boolean, modifier: Modifier) {
    val glow by animateFloatAsState(if (active) 1f else 0f, tween(400), label = "listening")
    Spacer(modifier.drawWithCache {
        val bars = waveBars(waveform, floor(size.width / 6.dp.toPx()).toInt())
        // In a long recording one part is thinner than a bar; keep the glow wide enough to see.
        val span = maxOf(part.endInclusive - part.start, 7f / bars.size.coerceAtLeast(1))
        onDrawBehind {
            val done = heard()
            val at = beat()
            bars.forEachIndexed { i, level ->
                val x = (i + .5f) / bars.size
                val solid = ramp((done - x) * bars.size + .5f)
                val inside = x >= part.start && x <= part.start + span
                val near = if (at == null) 1f else (x - part.start - span * (at * 1.6f - .3f)) / (span * .16f)
                val lit = if (inside) glow * exp(-near * near) else 0f
                bar(x * size.width, center.y, level * size.height / 2 * .8f * (1 + .25f * lit), color.copy(alpha = lerp(lerp(.38f, 1f, solid), 1f, lit)))
            }
        }
    })
}
