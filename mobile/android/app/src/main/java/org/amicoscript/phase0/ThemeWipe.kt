package org.amicoscript.phase0

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.toIntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** Time the old look takes to slide off the screen. */
private const val wipeMillis = 480

/** The curve the app already travels with: travel in OnboardingMotion.kt, spreadOut in ScreenMotion.kt. */
private val wipeEase = CubicBezierEasing(.4f, 0f, .2f, 1f)

/** Width of the soft edge, a quarter of the screen diagonal: it reads as a fade, not as a line. */
private const val wipeBand = .25f

/** The wipe has crossed the navigation bar here, so its icons may switch. */
private const val wipeBarsAt = .75f

/**
 * The ends of the soft edge on a screen of [width] by [height], along the diagonal from the
 * top-left corner to the bottom-right one, as points of that diagonal. Before the first point
 * the picture is gone, after the second it stands whole: progress 0 reveals nothing, 1 reveals all.
 */
internal fun wipeEdge(progress: Float, width: Float, height: Float): Pair<Offset, Offset> {
    if (width <= 0f || height <= 0f) return Offset.Zero to Offset.Zero
    val diagonal = hypot(width.toDouble(), height.toDouble()).toFloat()
    val band = diagonal * wipeBand
    val from = (diagonal + band) * progress.coerceIn(0f, 1f) - band
    val to = from + band
    return Offset(from * width / diagonal, from * height / diagonal) to
        Offset(to * width / diagonal, to * height / diagonal)
}

/** The wipe only runs when the change really flips the colours on the screen. */
internal fun wipeNeeded(next: Appearance, dark: Boolean, systemDark: Boolean): Boolean = when (next) {
    Appearance.System -> systemDark
    Appearance.Light -> false
    Appearance.Dark -> true
} != dark

/**
 * Carries a theme change across the screen on a slant: the content is photographed just before
 * the colours swap, and the still picture of the old look is wiped away towards the bottom-right
 * corner, revealing the live new theme below. Idle it costs nothing: the picture is only taken
 * when a change is asked for, and the drawing stays a plain draw pass, open to no touch and
 * invisible to TalkBack.
 */
@Stable
internal class ThemeWipe internal constructor(
    private val scope: CoroutineScope,
    internal val layer: GraphicsLayer,
) {
    /** Asks the draw pass to photograph the screen. Read while drawing: a redraw, never a recomposition. */
    internal var capturing by mutableStateOf(false)
        private set

    /** The still picture of the old look, drawn over the screen while the edge crosses it. */
    internal var shot: ImageBitmap? by mutableStateOf(null)
        private set
    internal var progress by mutableFloatStateOf(0f)
        private set

    /** The bottom of the screen still wears the old colours: the navigation bar waits for the edge. */
    var coveringBottom by mutableStateOf(false)
        private set

    /** Set by the draw pass once the screen is photographed; the wait for it happens between frames. */
    @Volatile internal var photographed = false
        private set
    private var job: Job? = null

    /** Runs [change] behind the slanted wipe, or at once when no wipe can run. */
    fun wipe(next: Appearance, dark: Boolean, systemDark: Boolean, change: () -> Unit) {
        job?.cancel()
        finish()
        if (!wipeNeeded(next, dark, systemDark)) {
            change()
            return
        }
        job = scope.launch {
            if (motionOff()) {
                change() // animations off in Android: the theme changes at once, without a picture
                return@launch
            }
            photographed = false
            capturing = true
            // The picture is taken by a draw pass: wait for it, up to half a second of frames.
            var frames = 0
            while (!photographed && frames < 30) { withFrameNanos { }; frames++ }
            capturing = false
            val picture = if (photographed) runCatching { layer.toImageBitmap() }.getOrNull() else null
            if (picture == null) {
                change() // the screen could not be photographed: change at once, never crash
                return@launch
            }
            change()
            shot = picture
            coveringBottom = true
            val edge = Animatable(0f)
            edge.animateTo(1f, tween(wipeMillis, easing = wipeEase)) {
                progress = value
                if (value >= wipeBarsAt) coveringBottom = false
            }
            finish() // the picture is dropped, the new theme stands whole
        }
    }

    /** Called by the draw pass right after it recorded the screen. */
    internal fun onPhotographed() {
        photographed = true
    }

    private fun finish() {
        capturing = false
        photographed = false
        shot = null
        progress = 0f
        coveringBottom = false
    }
}

@Composable
internal fun rememberThemeWipe(): ThemeWipe {
    val layer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    return remember(layer, scope) { ThemeWipe(scope, layer) }
}

/** Records the screen when the wipe asks for it, then paints the still picture over the content. */
internal fun Modifier.themeWipe(wipe: ThemeWipe): Modifier = drawWithContent {
    if (wipe.capturing) {
        wipe.layer.record(size.toIntSize()) { this@drawWithContent.drawContent() }
        wipe.onPhotographed()
    }
    drawContent()
    wipe.shot?.let { drawWiped(it, wipe.progress) }
}

/** The old look, erased along the diagonal: everything before the edge has faded into the new theme. */
private fun DrawScope.drawWiped(shot: ImageBitmap, progress: Float) {
    val width = size.width
    val height = size.height
    if (width <= 0f || height <= 0f) return
    if (shot.width != width.toInt() || shot.height != height.toInt()) return // rotated mid-wipe: end on the new theme
    val (from, to) = wipeEdge(progress, width, height)
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(Offset.Zero, size), Paint())
        drawImage(shot)
        drawRect(brush = Brush.linearGradient(listOf(Color.Transparent, Color.White), from, to), blendMode = BlendMode.DstIn)
        canvas.restore()
    }
}
