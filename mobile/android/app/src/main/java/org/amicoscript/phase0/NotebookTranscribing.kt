package org.amicoscript.phase0

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.cos

private const val BEAT_MS = 50L // Twenty steps a second look smooth here and leave the processor to the model.

/** The player before there is anything to play: the wave fills as it is heard, and the text is written underneath. */
@Composable
internal fun TranscribingScreen(clip: Clip, waveform: List<Float>, measure: () -> List<Float>, run: Run?, lines: List<Line>, preparing: Boolean,
                               pausing: Boolean, palette: ReadingPalette, notice: NoticeParts, backEnabled: Boolean, back: () -> Unit, pause: () -> Unit) {
    val wide = phoneLandscape()
    DisposableEffect(notice) { onDispose { notice.clear() } }
    val separating = run?.done == true
    val beat = rememberBeat(!pausing)
    val bars by produceState(waveform, clip.id) {
        if (value.isEmpty()) value = withContext(Dispatchers.IO) { runCatching(measure).getOrDefault(emptyList()) }
    }
    ReaderLayout(wide) {
        Box(Modifier.drawBehind {
            // Reaches behind the rounded corners of the text and, on its side, behind the camera and the system bars.
            val corner = 28.dp.toPx()
            val reach = if (wide) fieldReach.toPx() else 0f
            drawRect(palette.field, Offset(-reach, 0f), Size(size.width + reach + if (wide) corner else 0f, size.height + maxOf(corner, reach)))
        }, contentAlignment = Alignment.Center) {
            ListeningPanel(clip, bars, run, preparing, pausing, separating, wide, beat, palette, notice, backEnabled, back, pause)
        }
        Surface(Modifier.noticePart(notice, NoticePart.Transcript), color = palette.canvas, contentColor = palette.ink, shape = RoundedCornerShape(topStart = 28.dp, topEnd = if (wide) 0.dp else 28.dp)) {
            Column(Modifier.fillMaxSize()) {
                WrittenLines(run, lines, listening = !separating, beat, palette, Modifier.weight(1f))
                Text(stringResource(R.string.transcription_background),
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), style = MaterialTheme.typography.bodySmall,
                    color = palette.muted, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Runs from 0 to 1 and starts again, or stays null when nothing should move. */
@Composable
private fun rememberBeat(running: Boolean): State<Float?> = produceState<Float?>(null, running) {
    value = null
    if (!running || motionOff()) return@produceState
    var step = 0
    while (true) {
        value = step / 40f
        step = (step + 1) % 40
        withFrameNanos { } // Stops in the background, where frames do.
        delay(BEAT_MS)
    }
}

/** Title, time, wave and button sit where the player puts them, so the finished recording opens without a jump. */
@Composable
private fun ListeningPanel(clip: Clip, bars: List<Float>, run: Run?, preparing: Boolean, pausing: Boolean, separating: Boolean, wide: Boolean,
                           beat: State<Float?>, palette: ReadingPalette, notice: NoticeParts, backEnabled: Boolean, back: () -> Unit, pause: () -> Unit) {
    val committed = run?.completedSeconds ?: 0.0
    val target = (committed / clip.duration).toFloat().coerceIn(0f, 1f)
    val heard by animateFloatAsState(target, tween(900, easing = FastOutSlowInEasing), label = "heard")
    val status = stringResource(when {
        pausing -> R.string.pausing
        separating -> R.string.speaker_separating
        preparing -> R.string.loading_model
        else -> R.string.transcribing_now
    })
    // The model reports nothing inside a window, so the wave shows which part it is listening to, not a made-up position.
    val part = when {
        separating -> 0f..1f
        preparing || run == null -> target..1f
        else -> target..(Window.at(run.cursor, clip.duration).end / clip.duration).toFloat().coerceIn(target, 1f)
    }
    val locale = LocalConfiguration.current.locales[0]
    val percent = remember(locale) { NumberFormat.getPercentInstance(locale) }
    val position = stringResource(R.string.playback_position, notebookTime(committed), notebookTime(clip.duration))
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Column(Modifier.fillMaxWidth().then(if (wide) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal = 8.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                NotebookIconButton(Glyph.Back, R.string.back, backEnabled, back)
                Column(Modifier.weight(1f).heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(recordingTitle(clip), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Text(position, color = palette.onFieldMuted, fontFamily = plexMono, fontSize = 14.sp)
                }
                Spacer(Modifier.width(48.dp)) // Where the player has its menu.
            }
            ListeningWave(bars, Color.White, { heard }, part, { beat.value }, !pausing,
                Modifier.padding(horizontal = 14.dp, vertical = 10.dp).fillMaxWidth().height(64.dp).semantics {
                    contentDescription = status
                    stateDescription = position
                    progressBarRangeInfo = if (preparing) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(target, 0f..1f)
                })
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                val label = stringResource(if (separating) R.string.cancel else R.string.pause)
                Button(onClick = pause, enabled = !pausing, modifier = Modifier.size(64.dp).noticePart(notice, NoticePart.Controls).semantics { contentDescription = label },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = cobalt,
                        disabledContainerColor = Color.White.copy(alpha = .38f), disabledContentColor = Color.White),
                    contentPadding = PaddingValues(0.dp)) {
                    NotebookIcon(if (separating) Glyph.Clear else Glyph.Pause, Modifier.size(28.dp))
                }
                Text(if (preparing || separating) "" else percent.format(heard), Modifier.weight(1f), textAlign = TextAlign.End,
                    fontFamily = plexMono, fontWeight = FontWeight.Medium, fontSize = 17.sp)
            }
            // Below the button, which stays where the player has it, and as wide as the phone.
            WaitingPhrase(status, pausing, separating, preparing, Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp))
        }
    }
}

/** Each saved line is written out in turn. Lines that were there before the screen opened are simply shown. */
@Composable
private fun WrittenLines(run: Run?, lines: List<Line>, listening: Boolean, beat: State<Float?>, palette: ReadingPalette, modifier: Modifier) {
    val list = rememberLazyListState()
    var following by remember { mutableStateOf(true) }
    val userScroll = remember { stopFollowing { following = false } }
    val latest by rememberUpdatedState(lines)
    var written by remember(run?.id) { mutableIntStateOf(lines.size) }
    val stroke = remember(run?.id) { Animatable(0f) }
    LaunchedEffect(run?.id) {
        val still = motionOff()
        while (true) {
            snapshotFlow { latest.size > written }.first { it }
            if (still) { written = latest.size; continue }
            val waiting = latest.size - written
            stroke.animateTo(1f, tween((latest[written].text.length * 14 / (1 + waiting / 4)).coerceIn(160, 1200), easing = LinearEasing))
            written++
            stroke.snapTo(0f)
        }
    }
    val shown = lines.take(written + 1)
    val count = shown.size + if (listening) 1 else 0
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(count) {
        if (!following || count == 0) return@LaunchedEffect
        if (placed) list.animateScrollToItem(count - 1) else list.scrollToItem(count - 1)
        if (shown.isNotEmpty()) placed = true
    }
    LaunchedEffect(list) { // Back at the end: follow the text again.
        snapshotFlow { !list.isScrollInProgress && !list.canScrollForward }.collect { if (it) following = true }
    }
    LazyColumn(modifier.fillMaxWidth().nestedScroll(userScroll), state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)) {
        itemsIndexed(shown, key = { _, line -> line.id }) { index, line ->
            TimedRow(line.start, palette) {
                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                Text(line.text, Modifier.fillMaxWidth().then(if (index < written) Modifier else Modifier.drawWithContent {
                    layout?.let { written(it, stroke.value, palette.accent) }
                }), fontSize = 18.sp, lineHeight = 27.sp, color = palette.ink, onTextLayout = { layout = it })
            }
        }
        if (listening) item(key = "listening") {
            TimedRow(run?.completedSeconds ?: 0.0, palette, Modifier.animateItem().clearAndSetSemantics { }) {
                Column(Modifier.padding(top = 7.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    listOf(1f, .92f, .6f).forEachIndexed { i, width ->
                        Box(Modifier.fillMaxWidth(width).height(12.dp).graphicsLayer {
                            val wave = beat.value?.let { .5f + .5f * cos((it - i * .14f) * 2 * Math.PI.toFloat()) } ?: .5f
                            alpha = (1f - i * .25f) * (.45f + .55f * wave)
                        }.background(palette.highlight, CircleShape))
                    }
                }
            }
        }
    }
}

/** The same columns as the finished transcript. */
@Composable
private fun TimedRow(seconds: Double, palette: ReadingPalette, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(notebookTime(seconds), Modifier.widthIn(min = 40.dp).padding(top = 3.dp), color = palette.muted, fontFamily = plexMono,
            fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Box(Modifier.weight(1f)) { content() }
    }
}

/** Shows the text up to the pen, which crosses the rows of a paragraph at one pace. */
private fun ContentDrawScope.written(text: TextLayoutResult, progress: Float, pen: Color) {
    if (progress <= 0f) return
    var left = progress * (0 until text.lineCount).sumOf { (text.getLineRight(it) - text.getLineLeft(it)).toDouble() }.toFloat()
    for (row in 0 until text.lineCount) {
        val start = text.getLineLeft(row)
        val end = text.getLineRight(row)
        val top = text.getLineTop(row)
        val bottom = text.getLineBottom(row)
        if (left >= end - start && row < text.lineCount - 1) {
            clipRect(0f, top, size.width, bottom) { this@written.drawContent() }
            left -= end - start
            continue
        }
        val reach = left.coerceIn(0f, end - start)
        val backwards = text.getParagraphDirection(text.getLineStart(row)) == ResolvedTextDirection.Rtl
        val x = if (backwards) end - reach else start + reach
        clipRect(if (backwards) x else 0f, top, if (backwards) size.width else x, bottom) { this@written.drawContent() }
        if (progress < 1f) drawLine(pen, Offset(x, top + 4.dp.toPx()), Offset(x, bottom - 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        return
    }
}
