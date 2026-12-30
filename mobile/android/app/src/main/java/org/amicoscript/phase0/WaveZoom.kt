package org.amicoscript.phase0

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow

/**
 * The shortest part. A phone fits about fifty bars, so here each one is a fifth of a second, about a syllable. That is
 * enough to tell words from pauses, and speech this long usually fills a line or two. Any closer and the text would be empty.
 */
internal const val MIN_PART_SECONDS = 10.0
/** This close to everything is everything: nobody pinches back to the exact edge. */
private const val WHOLE = .97
private const val REST_MILLIS = 250L

/** A part of the recording, in seconds. */
internal data class TimeRange(val from: Double, val to: Double) {
    val length get() = to - from
    operator fun contains(time: Double) = time in from..to
}

internal fun canZoom(duration: Double) = duration >= MIN_PART_SECONDS * 2

/** A range of [length] from [from], moved and cut to stay inside the recording. */
internal fun rangeAt(from: Double, length: Double, duration: Double): TimeRange {
    val fits = length.coerceIn(minOf(MIN_PART_SECONDS, duration), duration)
    val start = from.coerceIn(0.0, duration - fits)
    return TimeRange(start, minOf(duration, start + fits))
}

/**
 * The range after a pinch that started on [start]. The time that was between the fingers, at [held] of the wave's width,
 * is now at [now], with the fingers [spread] times as far apart. Counting from the start of the pinch, not from the last
 * movement, keeps that time under the fingers even after they went past a limit.
 */
internal fun pinched(start: TimeRange, held: Float, now: Float, spread: Float, duration: Double): TimeRange {
    val length = (start.length / spread.coerceAtLeast(.001f)).coerceIn(minOf(MIN_PART_SECONDS, duration), duration)
    return rangeAt(start.from + held * start.length - now * length, length, duration)
}

/** Closer when [factor] is under 1. Keeps [around] where it is on the wave, or the middle when it is not on it. */
internal fun TimeRange.scaled(factor: Double, around: Double, duration: Double): TimeRange {
    val at = if (around in this) ((around - from) / length).toFloat() else .5f
    return pinched(this, at, at, (1 / factor).toFloat(), duration)
}

/** Half a view earlier or later, so half of what was on screen stays. */
internal fun TimeRange.shifted(views: Double, duration: Double) = rangeAt(from + length * views, length, duration)

/** Null when it is the whole recording. */
internal fun partOf(range: TimeRange, duration: Double) = range.takeIf { it.length < duration * WHOLE }

/** From [a] to [b] at an even pace of zoom. The point they share stays still. */
internal fun between(a: TimeRange, b: TimeRange, at: Float): TimeRange {
    if (at >= 1f) return b
    val length = a.length * (b.length / a.length).pow(at.toDouble())
    val way = if (abs(a.length - b.length) < .001) at.toDouble() else (a.length - length) / (a.length - b.length)
    val from = a.from + (b.from - a.from) * way
    return TimeRange(from, from + length)
}

internal fun Line.isIn(range: TimeRange) = start < range.to && (end > range.from || start >= range.from)

/** Finds the lines of a range without walking the text. Lines follow each other in time, so they are always one stretch. */
internal class LineTimes(private val starts: DoubleArray, ends: DoubleArray) {
    constructor(lines: List<Line>) : this(DoubleArray(lines.size) { lines[it].start }, DoubleArray(lines.size) { lines[it].end })

    // The furthest end so far. It never goes back, so it can be searched even if two lines overlap a little.
    private val reached = ends.copyOf().also { for (i in 1 until it.size) it[i] = maxOf(it[i], it[i - 1]) }
    val all get() = starts.indices

    private inline fun first(matches: (Int) -> Boolean): Int {
        var low = 0
        var high = starts.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (matches(middle)) high = middle else low = middle + 1
        }
        return low
    }

    /** The lines that overlap [range]. Empty over a silence, at the place where they would be. */
    fun inside(range: TimeRange?): IntRange {
        if (range == null) return all
        val from = first { reached[it] > range.from || starts[it] >= range.from }
        return from until maxOf(from, first { starts[it] >= range.to })
    }
}

internal fun rangeLabel(range: TimeRange) = "${notebookTime(range.from)} – ${notebookTime(range.to)}"

/**
 * The part of the recording on screen, shared by the wave and the transcript. Only a view: audio, text and exports never
 * read it. The wave draws [live] at once. The text waits for the fingers to rest and then shows [part].
 */
@Stable
internal class WaveZoom(val duration: Double, private val saved: MutableState<TimeRange?>, private val scope: CoroutineScope) {
    private val everything = TimeRange(0.0, duration)
    val possible = canZoom(duration)
    /** What the text shows. Null is the whole recording. */
    val part get() = saved.value
    var live by mutableStateOf(saved.value ?: everything)
        private set
    var touching by mutableStateOf(false)
        private set
    val whole get() = live == everything
    private var wanted by mutableStateOf(saved.value)
    private var motion: Job? = null

    /** The text fades out, changes and fades in: lines never slide under the eyes. */
    val veil = Animatable(1f)
    private var switching by mutableStateOf(false)
    /** The row with the times comes and goes with the text, so its space opens while nothing is visible. */
    val stripAlpha get() = if (switching) veil.value else 1f

    fun at(place: Float) = live.from + place.coerceIn(0f, 1f) * live.length
    fun place(time: Double) = ((time - live.from) / live.length).toFloat()

    fun hold() { motion?.cancel(); touching = true }
    fun pinch(range: TimeRange) { live = range }
    /** True when the pinch left a part of the recording on screen. */
    fun release(): Boolean {
        touching = false
        go(live)
        return wanted != null
    }

    /** Null is the whole recording. */
    fun go(range: TimeRange?) {
        wanted = range?.let { partOf(it, duration) }
        val start = live
        val target = wanted ?: everything
        motion?.cancel()
        if (start != target) motion = scope.launch {
            animate(0f, 1f, animationSpec = tween(220, easing = FastOutSlowInEasing)) { at, _ -> live = between(start, target, at) }
        }
    }

    /** For what points at a line outside the part: the whole text is there from the next frame, without a fade. */
    fun showAll() {
        saved.value = null
        go(null)
    }

    private val aim get() = wanted ?: everything
    val canCloseIn get() = possible && aim.length > MIN_PART_SECONDS + .01
    val canGoBack get() = wanted != null && aim.from > 0.0
    val canGoOn get() = wanted != null && aim.to < duration
    fun closer(around: Double) = go(aim.scaled(.5, around, duration))
    fun wider(around: Double) = go(aim.scaled(2.0, around, duration))
    fun earlier() = go(aim.shifted(-.5, duration))
    fun later() = go(aim.shifted(.5, duration))

    suspend fun settleAtRest() = snapshotFlow { live.takeIf { touching } }.collectLatest { range ->
        if (range != null) { delay(REST_MILLIS); wanted = partOf(range, duration) }
    }

    /** [prepare] places the list for the next part and tells whether the lines on screen stay as they are. */
    suspend fun updateText(stays: (TimeRange?) -> Boolean, prepare: (TimeRange?) -> Unit) = snapshotFlow { wanted }.collectLatest { next ->
        if (next != part) {
            switching = (next == null) != (part == null)
            if (switching || !stays(next)) veil.animateTo(0f, tween(90))
            prepare(next)
            saved.value = next
        }
        veil.animateTo(1f, tween(140))
        switching = false
    }
}

private val rangeSaver = listSaver<MutableState<TimeRange?>, Double>(
    save = { state -> state.value?.let { listOf(it.from, it.to) }.orEmpty() },
    restore = { mutableStateOf(if (it.size == 2) TimeRange(it[0], it[1]) else null) })

@Composable
internal fun rememberWaveZoom(clip: Clip): WaveZoom {
    val saved = rememberSaveable(clip.id, saver = rangeSaver) { mutableStateOf(null) }
    val scope = rememberCoroutineScope()
    val zoom = remember(clip.id, clip.duration, saved) { WaveZoom(clip.duration, saved, scope) }
    LaunchedEffect(zoom) { zoom.settleAtRest() }
    return zoom
}

/** Where the wave on screen is inside the reader, which takes the pinch. */
internal class WavePlace {
    private var reader: LayoutCoordinates? = null
    private val waves = mutableMapOf<PlayerPart, LayoutCoordinates>()
    /** The controls on screen. Null when the text covers them all. */
    var shown: PlayerPart? = null
    fun wave(part: PlayerPart) = Modifier.onGloballyPositioned { waves[part] = it }
    val around = Modifier.onGloballyPositioned { reader = it }
    val bounds: Rect? get() {
        val outer = reader?.takeIf { it.isAttached } ?: return null
        return waves[shown]?.takeIf { it.isAttached }?.let { outer.localBoundingBoxOf(it, clipBounds = false) }?.takeIf { it.width > 0f }
    }
}

/**
 * Goes on the whole reader: fingers rest at a slant and the wave is low, so one is on it and the other wherever it falls,
 * even on the title or the text.
 * It watches before everything inside and takes all touches once there are two, until the last finger lifts. That cancels
 * a drag on the wave, a press on a button and any scrolling.
 */
internal fun Modifier.pinchToZoom(zoom: WaveZoom, place: WavePlace, onPinched: () -> Unit) =
    if (!zoom.possible) this else then(place.around).pointerInput(zoom, place) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var event = currentEvent
            while (event.changes.any { it.pressed }) {
                val fingers = event.changes.filter { it.pressed }
                val bounds = if (fingers.size > 1) place.bounds else null
                if (bounds != null && fingers.any { bounds.contains(it.position) }) {
                    pinch(zoom, bounds, event, onPinched)
                    break
                }
                event = awaitPointerEvent(PointerEventPass.Initial)
            }
        }
    }

private suspend fun AwaitPointerEventScope.pinch(zoom: WaveZoom, wave: Rect, first: PointerEvent, onPinched: () -> Unit) {
    var event = first
    var fingers: Pair<PointerId, PointerId>? = null
    var start = zoom.live
    var startX = 0f
    var startSpread = 1f
    var moving = false
    try {
        while (true) {
            event.changes.forEach { it.consume() }
            val down = event.changes.filter { it.pressed }
            if (down.isEmpty()) break
            if (down.size > 1) {
                val (a, b) = down
                val x = (a.position.x + b.position.x) / 2
                val spread = (a.position - b.position).getDistance().coerceAtLeast(24.dp.toPx())
                val same = fingers == a.id to b.id
                val begins = same && !moving && maxOf(abs(x - startX), abs(spread - startSpread)) > viewConfiguration.touchSlop
                if (begins) { moving = true; zoom.hold() }
                if (!same || begins) {
                    // Starting again from here, a new finger or the first movement makes no jump.
                    fingers = a.id to b.id
                    start = zoom.live
                    startX = x
                    startSpread = spread
                } else if (moving) zoom.pinch(pinched(start, (startX - wave.left) / wave.width, (x - wave.left) / wave.width, spread / startSpread, zoom.duration))
            } else fingers = null
            event = awaitPointerEvent(PointerEventPass.Initial)
        }
    } finally {
        if (moving && zoom.release()) onPinched()
    }
}

/** One finger on the wave: a tap or a sideways drag moves the playback inside the part on screen. A drag is felt as it moves. A pinch puts it back. */
internal fun Modifier.waveSeek(zoom: WaveZoom, playback: ReaderPlayback, enabled: Boolean, feel: WaveHaptics, onSeek: () -> Unit) = pointerInput(zoom, playback, enabled, feel) {
    val pulses = DragPulses(2.dp.toPx()) { _, _ -> feel.pulse() }
    fun inside(x: Float) = x.coerceIn(0f, size.width.toFloat()) // Past the ends the playhead stops, and so do the pulses.
    fun target(x: Float) = (zoom.at(x / size.width) * 1000).toLong()
    if (enabled) awaitEachGesture {
        val down = awaitFirstDown()
        var dragging = false
        try {
            while (true) {
                val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (finger.isConsumed) break // The pinch or the scrolling took it.
                val x = finger.position.x
                if (!finger.pressed) {
                    finger.consume()
                    if (dragging) { dragging = false; playback.finishScrub(); onSeek() }
                    else if (x in 0f..size.width.toFloat() && finger.position.y in 0f..size.height.toFloat()) { playback.seek(target(x)); onSeek() }
                    break
                }
                if (!dragging && abs(x - down.position.x) > viewConfiguration.touchSlop) {
                    dragging = true
                    playback.startScrub(target(x))
                    pulses.press(inside(x), finger.uptimeMillis)
                } else if (dragging) {
                    playback.scrubTo(target(x))
                    pulses.move(inside(x), finger.uptimeMillis)
                }
                if (dragging) finger.consume()
            }
        } finally {
            if (dragging) playback.cancelScrub()
        }
    }
}

/** While the fingers move, the lines that will leave step back. Nothing moves until they rest. */
@Composable
internal fun Modifier.fadeOutside(zoom: WaveZoom, line: Line): Modifier {
    val leaving by remember(zoom, line) { derivedStateOf { zoom.touching && !line.isIn(zoom.live) } }
    val shown = animateFloatAsState(if (leaving) .38f else 1f, tween(160), label = "line in part")
    return graphicsLayer { alpha = shown.value }
}

/** The same steps as the pinch, for one hand and for TalkBack. */
@Composable
internal fun zoomActions(zoom: WaveZoom, head: () -> Double): List<Pair<String, () -> Unit>> = listOfNotNull(
    (stringResource(R.string.zoom_in) to { zoom.closer(head()) }).takeIf { zoom.canCloseIn },
    (stringResource(R.string.zoom_out) to { zoom.wider(head()) }).takeIf { zoom.part != null },
    (stringResource(R.string.zoom_earlier) to { zoom.earlier() }).takeIf { zoom.canGoBack },
    (stringResource(R.string.zoom_later) to { zoom.later() }).takeIf { zoom.canGoOn },
    (stringResource(R.string.zoom_whole) to { zoom.go(null) }).takeIf { zoom.part != null },
)

/** Which part is on screen, and the way back to the whole recording. The times open the steps for one hand. */
@Composable
internal fun ZoomStrip(zoom: WaveZoom, part: TimeRange, waveOnly: Boolean, palette: ReadingPalette, head: () -> Double) {
    val resources = LocalResources.current
    val total = notebookTime(zoom.duration)
    fun label(range: TimeRange) = resources.getString(R.string.playback_position, rangeLabel(range), total)
        .let { if (waveOnly) resources.getString(R.string.zoom_wave_only, it) else it }
    val now by remember(zoom, waveOnly, resources) { derivedStateOf { label(zoom.live) } }
    val settled = stringResource(R.string.zoom_shown, label(part))
    val options = stringResource(R.string.zoom_options)
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().graphicsLayer { alpha = zoom.stripAlpha }.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            // Round for one line, and still clear of the times when large text wraps them.
            Row(Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClickLabel = options) { open = true }
                .semantics { contentDescription = settled; liveRegion = LiveRegionMode.Polite }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(now, Modifier.weight(1f, fill = false).clearAndSetSemantics { }, color = palette.muted, fontFamily = plexMono, fontSize = 14.sp)
                CompositionLocalProvider(LocalContentColor provides palette.muted) { NotebookIcon(Glyph.Down, Modifier.size(18.dp)) }
            }
            // Stays open, to take more than one step.
            NotebookMenu(expanded = open, onDismissRequest = { open = false }) {
                zoomActions(zoom, head).forEach { (name, act) -> NotebookMenuItem(name, onClick = act) }
            }
        }
        CompositionLocalProvider(LocalContentColor provides palette.accent) { NotebookIconButton(Glyph.ShowAll, R.string.zoom_show_all) { zoom.go(null) } }
    }
}

@Composable
internal fun NoWordsHere(palette: ReadingPalette) {
    Text(stringResource(R.string.zoom_silence), Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
        color = palette.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
}
