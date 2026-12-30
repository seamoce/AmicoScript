package org.amicoscript.phase0

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Shorter recordings and shorter texts are quick to scroll, so they get no time handle. To be tuned on real use. */
internal const val TIMELINE_MIN_SECONDS = 5 * 60.0
internal const val TIMELINE_MIN_LINES = 40

private const val LINGER_MILLIS = 1500L
private const val HOLD_MILLIS = 150L
private val jumpInterval = 100.milliseconds
private val pillWidth = 24.dp
/** What the finger can take. The pill itself is as high as it is wide. */
private val pillHeight = 48.dp
private val reachWidth = 48.dp
/** The free space right of the words: 16 of list margin and 12 of row padding. */
private val edgeWidth = 28.dp
private val labelRoom = 22.dp
/** How far from the edge the held pill floats: a finger covers what is nearer. */
private val fingerReach = 72.dp

/** The part of a transcript row on screen, in pixels from the top of the track, and the time it stands for. */
internal data class RowSpan(val from: Double, val to: Double, val top: Float, val bottom: Float)

/** A place inside a line: 0 is its top, 1 its bottom. */
internal data class LineSpot(val index: Int, val fraction: Float)

/** A line lasts until the next one starts, so a silence belongs to the line before it. */
internal fun lineEnd(index: Int, starts: DoubleArray, duration: Double): Double =
    (if (index < starts.lastIndex) starts[index + 1] else duration).coerceIn(minOf(starts[index], duration), duration)

/** The last line that starts at or before [time], found without walking the whole text. */
internal fun lineAt(time: Double, starts: DoubleArray, duration: Double): LineSpot {
    var low = 0
    var high = starts.size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (starts[middle] <= time) low = middle + 1 else high = middle
    }
    val index = low - 1
    if (index < 0) return LineSpot(0, 0f)
    val length = lineEnd(index, starts, duration) - starts[index]
    return LineSpot(index, if (length <= 0.0) 0f else ((time - starts[index]) / length).toFloat().coerceIn(0f, 1f))
}

/**
 * The time of the text beside the handle. The handle stands at time / duration of the track, as on the wave, so this is
 * the height where the text has that same time. The text is never earlier than the track at the top nor later at the
 * bottom, so there is always one. A long silence on screen can give several: the one nearest to [near], the last reading,
 * keeps the handle from jumping. With the [opening] of the text on screen, what is above the first line stands for the
 * start of the recording, even when the first words come late. Below the last row the text stays at its end.
 */
internal fun timeBeside(rows: List<RowSpan>, track: Float, duration: Double, near: Double, opening: Boolean = false): Double {
    if (rows.isEmpty() || track <= 0f) return 0.0
    val pace = duration / track
    fun RowSpan.at(place: Double) = from + (to - from) * ((place - top) / (bottom - top)).coerceIn(0.0, 1.0)
    var y = 0.0
    var time = if (opening && rows.first().top >= 0f) 0.0 else rows.first().at(0.0)
    var best = Double.NaN
    fun walk(nextY: Double, nextTime: Double) {
        val before = time - y * pace
        val after = nextTime - nextY * pace
        val met = when {
            before == 0.0 && after == 0.0 -> near.coerceIn(time, maxOf(time, nextTime)) // The text runs along the track.
            before * after <= 0 -> (y + (nextY - y) * before / (before - after)) * pace
            else -> Double.NaN
        }
        if (!met.isNaN() && (best.isNaN() || abs(met - near) < abs(best - near))) best = met
        y = nextY
        time = nextTime
    }
    for (row in rows) {
        if (row.bottom <= 0f || row.bottom <= row.top) continue
        val top = maxOf(0.0, row.top.toDouble())
        if (top >= track) break
        if (top > y) walk(top, time)
        walk(top, row.at(top))
        val bottom = minOf(row.bottom.toDouble(), track.toDouble())
        walk(bottom, row.at(bottom))
    }
    walk(track.toDouble(), time)
    return if (best.isNaN()) near.coerceIn(0.0, duration) else best.coerceIn(0.0, duration)
}

/**
 * The finger rarely takes the pill by its middle. Each movement [by] also closes up to half its length of the [gap] between
 * them, so they end on the same line and the text never jumps. It is what to add to the movement.
 */
internal fun catchUp(by: Float, gap: Float): Float = gap.coerceIn(-abs(by) / 2, abs(by) / 2)

/** Minutes between two labels: the smallest step that leaves [gap] between them. */
internal fun minuteStep(duration: Double, track: Float, gap: Float): Int {
    if (track <= 0f) return 30
    val perMinute = track / (duration / 60)
    listOf(1, 5, 10, 15, 30).firstOrNull { it * perMinute >= gap }?.let { return it }
    var step = 60
    while (step * perMinute < gap) step *= 2
    return step
}

/**
 * Where the reader is in a long text, and the handle that moves through it. Never touches the audio.
 * With only a part of the recording on screen, times count from [origin] and [duration] is the length of the part.
 */
@Stable
internal class TranscriptTimeline(private val list: LazyListState, private val starts: DoubleArray, val duration: Double,
                                  val origin: Double = 0.0, val total: Double = duration) {
    /** List items above the first line. */
    var header by mutableIntStateOf(0)
    var shown by mutableStateOf(false)
        private set
    var held by mutableStateOf(false)
        private set
    /** Stays after letting go, so the time above can fade out unchanged. */
    var heldTime by mutableDoubleStateOf(0.0)
        private set
    /** From the held time on the track to the finger. Stays after letting go, so the pill can go back from there. */
    var gap by mutableFloatStateOf(0f)
        private set
    private var target by mutableStateOf<Double?>(null)

    /** The list's own space without its padding. Row offsets count from its top. */
    val track get() = list.layoutInfo.let { it.viewportEndOffset - it.afterContentPadding }.toFloat()
    val inset get() = -list.layoutInfo.viewportStartOffset

    // Not a state: each reading only starts from the one before it.
    private var last = 0.0

    /** Reads only the rows on screen. */
    val time: Double get() {
        if (held) return heldTime.also { last = it }
        val visible = list.layoutInfo.visibleItemsInfo
        val rows = visible.mapNotNull { item ->
            val index = item.index - header
            if (index !in starts.indices) null
            else RowSpan(starts[index].coerceAtMost(duration), lineEnd(index, starts, duration), item.offset.toFloat(), (item.offset + item.size).toFloat())
        }
        if (rows.isEmpty()) return if ((visible.lastOrNull()?.index ?: 0) < header) 0.0 else duration
        return timeBeside(rows, track, duration, last, opening = visible.first().index <= header).also { last = it }
    }
    val seconds by derivedStateOf { time.toInt() }

    fun place(time: Double, track: Float) = (time / duration * track).toFloat()
    /** The height of a moment of the recording, or null when it is outside the part on screen. */
    fun mark(at: Double, track: Float): Float? {
        val time = at.coerceIn(0.0, total) - origin
        return if (time < 0.0 || time > duration) null else place(time, track)
    }
    /** The middle of the pill, kept inside the track: past its end it would cover the play button. */
    fun pill(time: Double, track: Float, half: Float) = place(time, track).coerceIn(half, maxOf(half, track - half))

    fun show() { shown = true }
    fun hide() { if (!held) shown = false }
    /** [finger] counts from the top of the track. */
    fun grab(finger: Float) {
        heldTime = time
        gap = finger - place(heldTime, track)
        target = null
        held = true
        shown = true
    }
    fun drag(by: Float, track: Float = this.track) {
        if (by == 0f || track <= 0f) return
        val finger = place(heldTime, track) + gap + by
        // Beyond an end the gap is travel to retrace, not a grab offset to ease away.
        val beyond = (heldTime == 0.0 && gap < 0f) || (heldTime == duration && gap > 0f)
        val offset = if (beyond) 0f else gap - catchUp(by, gap)
        val y = (finger - offset).coerceIn(0f, track)
        gap = finger - y
        heldTime = y.toDouble() / track * duration
        target = heldTime
    }
    fun release() { held = false }

    private fun visibleRow(item: Int) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == item }

    /** Puts [time] beside the height it has on the track. */
    suspend fun moveTo(time: Double) {
        last = time
        val spot = lineAt(time, starts, duration)
        val item = header + spot.index
        val y = place(time, track)
        val known = visibleRow(item)
        list.scrollToItem(item, ((known?.size ?: 0) * spot.fraction - y).roundToInt())
        // The height of a row that was off screen is known only now, still before the frame is drawn.
        if (known == null) visibleRow(item)?.let { list.dispatchRawDelta(it.offset - (y - it.size * spot.fraction)) }
    }

    suspend fun followFinger() = followFinger(TimeSource.Monotonic, { time ->
        visibleRow(header + lineAt(time, starts, duration).index) != null
    }) { time ->
        // A list caught in motion must let go before it can be moved from here.
        if (time == null) list.stopScroll(MutatePriority.PreventUserInput) else moveTo(time)
    }

    /** A null scroll target stops the list on grab. Only the list waits, never the held time. */
    suspend fun followFinger(clock: TimeSource, visible: (Double) -> Boolean, scroll: suspend (Double?) -> Unit) {
        var lastJumpEnd: TimeMark? = null
        snapshotFlow { held to target }.collectLatest { (holding, time) ->
            if (!holding && time == null) return@collectLatest
            if (time == null) lastJumpEnd = null
            // Only a new screen of text has to wait. New targets replace the wait, not its deadline;
            // a still finger gets the last move at that deadline, and lifting it skips the wait.
            val jump = holding && time != null && !visible(time)
            if (jump) lastJumpEnd?.let { delay(jumpInterval - it.elapsedNow()) }
            try {
                scroll(time)
                if (jump) lastJumpEnd = clock.markNow()
            } catch (canceled: CancellationException) {
                // Another scroll took the list. Unless the screen is gone, the next movement tries again.
                currentCoroutineContext().ensureActive()
            }
        }
    }

    suspend fun fadeWhenStill() = snapshotFlow { shown && !held && !list.isScrollInProgress }.collectLatest { still ->
        if (still) { delay(LINGER_MILLIS); shown = false }
    }

    /** Automatic scrolling has no user input, so it never shows the handle. */
    val userScroll = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput && consumed.y != 0f) show()
            return Offset.Zero
        }
    }
}

/** Null when the recording, or the [part] on screen, is too short to need a handle. */
@Composable
internal fun rememberTranscriptTimeline(list: LazyListState, lines: List<Line>, duration: Double, header: Int, part: TimeRange? = null): TranscriptTimeline? {
    val origin = part?.from ?: 0.0
    val length = part?.length ?: duration
    if (length < TIMELINE_MIN_SECONDS || lines.size < TIMELINE_MIN_LINES) return null
    // A line that began before the part counts from its edge.
    val timeline = remember(list, lines, duration, part) {
        TranscriptTimeline(list, DoubleArray(lines.size) { (lines[it].start - origin).coerceAtLeast(0.0) }, length, origin, duration)
    }
    SideEffect { timeline.header = header }
    LaunchedEffect(timeline) {
        launch { timeline.followFinger() }
        timeline.fadeWhenStill()
    }
    return timeline
}

/**
 * Goes on the box around the list. It watches before the list does and takes only a vertical drag or a short hold on the
 * pill: a quick tap still reaches the line, a sideways move the row or Android's back gesture.
 */
internal fun Modifier.timelineTouch(timeline: TranscriptTimeline, enabled: Boolean, onGrab: () -> Unit) =
    nestedScroll(timeline.userScroll).pointerInput(timeline, enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val half = pillHeight.toPx() / 2
            val track = timeline.track
            if (!timeline.shown || track < half * 2 || down.position.x < size.width - reachWidth.toPx() ||
                abs(down.position.y - timeline.inset - timeline.pill(timeline.time, track, half)) > half) return@awaitEachGesture
            var y = down.position.y
            val taken = withTimeoutOrNull(HOLD_MILLIS) {
                var decision: Boolean? = null
                while (decision == null) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val finger = event.changes.firstOrNull { it.id == down.id }
                    if (finger == null || !finger.pressed || event.changes.size > 1) { decision = false; break }
                    y = finger.position.y
                    val moved = finger.position - down.position
                    if (maxOf(abs(moved.x), abs(moved.y)) > viewConfiguration.touchSlop) {
                        decision = abs(moved.y) > abs(moved.x)
                        if (decision) finger.consume()
                    }
                }
                decision
            } ?: true // Held still.
            if (!taken) return@awaitEachGesture
            onGrab()
            timeline.grab(y - timeline.inset)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                    val finger = event.changes.firstOrNull { it.id == down.id }
                    if (finger == null || !finger.pressed) break
                    timeline.drag(finger.position.y - y)
                    y = finger.position.y
                }
            } finally {
                timeline.release()
            }
        }
    }

/**
 * The pill with the minute. Held, the same pill widens to the full time and floats out from under the finger, on its line, tied to
 * the time it stands for on the track, which shows the minutes of the whole recording. Everything that moves is only drawn.
 */
@Composable
internal fun TimelineHandle(timeline: TranscriptTimeline, moments: List<Moment>, playback: () -> Long, enabled: Boolean, onMove: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val label = stringResource(R.string.timeline_position)
    val shown = animateFloatAsState(if (timeline.shown) 1f else 0f, tween(200), label = "timeline")
    val open = animateFloatAsState(if (timeline.held) 1f else 0f, tween(200), label = "timeline held")
    val style = remember { TextStyle(fontFamily = plexMono, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium) }
    val heldStyle = remember { TextStyle(fontFamily = plexMono, fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold) }
    val tie = remember { Path() }
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val minutes = ceil(timeline.duration / 60).toInt()
    val density = LocalDensity.current
    // At the largest text sizes the numbers would cover the words. The time above the list grows instead.
    val end = timeline.origin + timeline.duration
    val numbers = remember(measurer, end, density) {
        measurer.measure((end / 60).toInt().toString(), style).size.width <= with(density) { labelRoom.toPx() }
    }
    Spacer(modifier.width(reachWidth).fillMaxHeight().semantics {
        contentDescription = label
        stateDescription = resources.getString(R.string.playback_position, notebookTime(timeline.origin + timeline.seconds), notebookTime(timeline.total))
        // One step is one minute.
        progressBarRangeInfo = ProgressBarRangeInfo((timeline.seconds / 60f).coerceIn(0f, minutes.toFloat()), 0f..minutes.toFloat(), minutes - 1)
        if (enabled) setProgress { minute ->
            onMove()
            timeline.show()
            scope.launch { timeline.moveTo((minute * 60.0).coerceIn(0.0, timeline.duration)) }
            true
        } else disabled()
    }.drawBehind {
        val alpha = shown.value
        val track = timeline.track
        val half = pillHeight.toPx() / 2
        if (alpha == 0f || track < half * 2) return@drawBehind
        val right = size.width
        val time = timeline.time
        val middle = timeline.pill(time, track, half)
        val line = open.value * alpha
        if (line > 0f) {
            drawRoundRect(colors.outline, Offset(right - 4.dp.toPx(), 0f), Size(2.dp.toPx(), track), CornerRadius(1.dp.toPx()), alpha = line)
            if (numbers) {
                val step = minuteStep(timeline.duration, track, 40.dp.toPx())
                for (minute in ceil(timeline.origin / 60 / step).toInt() * step..(end / 60).toInt() step step) {
                    val text = measurer.measure(minute.toString(), style)
                    val y = timeline.place(minute * 60.0 - timeline.origin, track)
                    if (abs(y - middle) < half + text.size.height / 2f) continue
                    val x = maxOf(right - 8.dp.toPx() - text.size.width, right - edgeWidth.toPx())
                    drawText(text, colors.onSurfaceVariant, Offset(x, y - text.size.height / 2f), alpha = line)
                }
            }
            for (moment in moments) timeline.mark(moment.at, track)?.let { y ->
                drawRoundRect(colors.primary, Offset(right - 5.dp.toPx(), y - 5.dp.toPx()), Size(4.dp.toPx(), 10.dp.toPx()), CornerRadius(2.dp.toPx()), alpha = line)
            }
            timeline.mark(playback() / 1000.0, track)?.let { drawCircle(colors.primary, 4.dp.toPx(), Offset(right - 3.dp.toPx(), it), alpha = line) }
        }
        val out = open.value
        // The longest time decides the size, so it never changes under the finger.
        val longest = measurer.measure(notebookTime(end), heldStyle).size
        val rest = pillWidth.toPx()
        val restWide = if (numbers) maxOf(rest, measurer.measure((end / 60).toInt().toString(), style).size.width + 6.dp.toPx()) else rest
        val pill = Size(lerp(restWide, longest.width + 26.dp.toPx(), out), lerp(rest, longest.height + 16.dp.toPx(), out))
        val side = right - lerp(2.dp, fingerReach, out).toPx()
        val finger = (timeline.place(timeline.heldTime, track) + timeline.gap).coerceIn(pill.height / 2, maxOf(pill.height / 2, track - pill.height / 2))
        val center = Offset(side - pill.width / 2, lerp(middle, finger, out))
        val color = lerp(colors.onSurfaceVariant, colors.primary, out)
        if (line > 0f) {
            // A thin string, a little wider at the pill. On the track it points at the exact time.
            val knot = Offset(right - 3.dp.toPx(), timeline.place(time, track))
            val thin = 1.25.dp.toPx()
            val neck = pill.height * .12f
            val from = side - 3.dp.toPx()
            val bend = lerp(from, knot.x, .45f)
            tie.rewind()
            tie.moveTo(from, center.y - neck)
            tie.cubicTo(bend, center.y - thin, bend, knot.y - thin, knot.x, knot.y - thin)
            tie.lineTo(knot.x, knot.y + thin)
            tie.cubicTo(bend, knot.y + thin, bend, center.y + thin, from, center.y + neck)
            tie.close()
            drawPath(tie, color, alpha = line)
            drawCircle(color, 4.dp.toPx(), knot, alpha = line)
        }
        drawRoundRect(color, Offset(center.x - pill.width / 2, center.y - pill.height / 2), pill, CornerRadius(pill.height / 2), alpha = alpha)
        val at = timeline.origin + time
        // One number leaves before the other comes.
        if (numbers && out < .4f) {
            val text = measurer.measure((at / 60).toInt().toString(), style)
            drawText(text, colors.onPrimary, center - Offset(text.size.width / 2f, text.size.height / 2f), alpha = alpha * (1 - out / .4f))
        }
        if (out > .4f) {
            val text = measurer.measure(notebookTime(at), heldStyle)
            drawText(text, colors.onPrimary, center - Offset(text.size.width / 2f, text.size.height / 2f), alpha = alpha * (out - .4f) / .6f)
        }
    })
}

/** Lies over the pill, for the light of a tip. The pill itself is only drawn. */
@Composable
internal fun TimelinePillSpot(timeline: TranscriptTimeline, modifier: Modifier, target: Modifier) {
    Spacer(modifier.offset {
        val half = pillHeight.toPx() / 2
        IntOffset(0, (timeline.inset + timeline.pill(timeline.time, timeline.track, half) - half).roundToInt())
    }.size(pillWidth + 4.dp, pillHeight).then(target))
}

/** While the handle is held the exact time takes the place of the tabs, whose height stays. */
@Composable
internal fun TimelineTabs(timeline: TranscriptTimeline?, palette: ReadingPalette, tabs: @Composable () -> Unit) {
    val open = animateFloatAsState(if (timeline?.held == true) 1f else 0f, tween(200), label = "held time")
    Box {
        Box(Modifier.graphicsLayer { alpha = 1 - open.value }) { tabs() }
        if (timeline != null) AnimatedVisibility(timeline.held, Modifier.matchParentSize(), enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { HeldTime(timeline, palette) }
        }
    }
}

@Composable
private fun HeldTime(timeline: TranscriptTimeline, palette: ReadingPalette) {
    val second by remember(timeline) { derivedStateOf { (timeline.origin + timeline.heldTime).toInt() } }
    val now = notebookTime(second.toDouble())
    val text = stringResource(R.string.playback_position, now, notebookTime(timeline.total))
    Text(buildAnnotatedString {
        append(text)
        val at = text.indexOf(now)
        if (at >= 0) addStyle(SpanStyle(color = palette.accent, fontSize = 20.sp, fontWeight = FontWeight.Bold), at, at + now.length)
    }, color = palette.muted, fontFamily = plexMono, fontSize = 14.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
}
