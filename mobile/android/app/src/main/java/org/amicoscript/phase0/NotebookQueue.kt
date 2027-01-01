package org.amicoscript.phase0

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat

@get:StringRes
internal val TranscriptionStatus.Phase.label get() = when (this) {
    TranscriptionStatus.Phase.Preparing -> R.string.loading_model
    TranscriptionStatus.Phase.Writing -> R.string.queue_writing
    TranscriptionStatus.Phase.Separating -> R.string.speaker_separating
    TranscriptionStatus.Phase.Pausing -> R.string.pausing
    TranscriptionStatus.Phase.Paused -> R.string.queue_paused
}

/** The first three have their own words. The others take their number. */
@StringRes
internal fun placeLabel(place: Int) = when (place) {
    0 -> R.string.queue_place_first
    1 -> R.string.queue_place_second
    2 -> R.string.queue_place_third
    else -> R.string.queue_place_number
}
internal fun Resources.placeInLine(place: Int) = getString(placeLabel(place), place + 1)

/** What a recording says about the line, in place of its button. IDs of recordings. */
internal sealed interface LineOffer {
    /** Another one is being written, or [running] is null because the line is paused. */
    data class Join(val running: String?) : LineOffer
    /** [after] is the one right before it. Null when the line is paused, or between one recording and the next. */
    data class Joined(val place: Int, val after: String?, val paused: Boolean) : LineOffer
}

/** Null keeps what the recording shows by itself. [fresh] has no transcript yet, and [modelReady] is about the preferred model. */
internal fun TranscriptionStatus.offer(clip: String, fresh: Boolean, modelReady: Boolean): LineOffer? {
    place(clip)?.let { return LineOffer.Joined(it, if (paused) null else if (it == 0) current?.clip else waiting[it - 1].clip, paused) }
    if (!fresh || !modelReady || current?.clip == clip) return null
    return if (paused) LineOffer.Join(null) else current?.let { LineOffer.Join(it.clip) }
}

private const val TITLE_IN_SENTENCE = 60
/** Fits inside a sentence that goes on after it. */
internal fun titleInSentence(title: String): String {
    val plain = title.trim().trimEnd('.')
    if (plain.length <= TITLE_IN_SENTENCE) return plain
    val cut = plain.take(TITLE_IN_SENTENCE)
    return cut.substringBeforeLast(' ', cut).trimEnd(' ', ',', ';', ':', '-', '.') + "…"
}

/** The progress bar of everything but transcriptions, which have [TranscriptionProgress]. As in Material: a gap after what is done and a dot at the end. Unknown, a piece runs along it, or stays still when animations are off. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotebookProgress(fraction: Float?, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val track = MaterialTheme.colorScheme.primaryContainer
    val still by produceState(true) { value = motionOff() }
    val bar = modifier.fillMaxWidth().height(4.dp)
    if (fraction != null) {
        val done by animateFloatAsState(fraction, if (still) snap() else tween(900, easing = FastOutSlowInEasing), label = "done")
        LinearProgressIndicator(progress = { done }, modifier = bar, color = color, trackColor = track, drawStopIndicator = {
            ProgressIndicatorDefaults.drawStopIndicator(this, ProgressIndicatorDefaults.LinearTrackStopIndicatorSize, color, StrokeCap.Round)
        })
    } else if (!still) LinearProgressIndicator(bar, color = color, trackColor = track)
    else Row(bar, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (part in listOf(track, color, track)) Spacer(Modifier.weight(1f).fillMaxHeight().background(part, CircleShape))
    }
}

/** The step, how much is written and a thin bar. Nothing here is announced by itself: TalkBack reads it with its recording. */
@Composable
internal fun WorkProgress(work: TranscriptionStatus.Current, modifier: Modifier = Modifier) {
    // With the 10 dp of the wave, as high as the other bars with their margins.
    WorkProgress(stringResource(work.phase.label), work.percent, modifier, work.phase == TranscriptionStatus.Phase.Paused, gap = 6.dp) { TranscriptionProgress(work.bar, it) }
}

/** What the line under a transcription shows. A null [fraction] was never measured, which is not the same as nothing done. */
internal data class WorkBar(val fraction: Float?, /** Only at work, never while it stops or is paused. */ val moving: Boolean)

/** Telling the voices apart has no measure: the saved text says nothing about it. */
internal val TranscriptionStatus.Current.bar get() = when (phase) {
    TranscriptionStatus.Phase.Preparing, TranscriptionStatus.Phase.Writing -> WorkBar(fraction, moving = true)
    TranscriptionStatus.Phase.Separating -> WorkBar(null, moving = true)
    TranscriptionStatus.Phase.Pausing, TranscriptionStatus.Phase.Paused -> WorkBar(fraction, moving = false)
}

private val flat: (Float) -> Float = { 0f }

/** A small wave only while a transcription is at work. It takes the same room in every state, and lies flat when it stops or animations are off. */
@Composable
internal fun TranscriptionProgress(bar: WorkBar, color: Color, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.primaryContainer
    val still by produceState(true) { value = motionOff() }
    val line = modifier.fillMaxWidth().height(WavyProgressIndicatorDefaults.LinearContainerHeight)
    val wavy = bar.moving && !still
    when {
        bar.fraction == null && wavy -> LinearWavyProgressIndicator(line, color = color, trackColor = track)
        bar.fraction == null && bar.moving -> Box(line, contentAlignment = Alignment.Center) { NotebookProgress(null, color = color) }
        else -> {
            // Stopped before anything was measured: only the track, and no number beside it.
            val measured = bar.fraction ?: 0f
            val eased by animateFloatAsState(measured, if (wavy) tween(900, easing = FastOutSlowInEasing) else snap(), label = "written")
            // A tween already under way would go on after a stop, so a still bar reads the measure itself.
            LinearWavyProgressIndicator(progress = { if (wavy) eased else measured }, modifier = line, color = color, trackColor = track,
                amplitude = if (wavy) WavyProgressIndicatorDefaults.indicatorAmplitude else flat,
                waveSpeed = if (wavy) WavyProgressIndicatorDefaults.LinearDeterminateWavelength else 0.dp)
        }
    }
}

/** A null [fraction] is not known: a piece of the bar runs along it, or stays in the middle when animations are off. */
@Composable
internal fun WorkProgress(label: String?, fraction: Float?, percent: Float?, modifier: Modifier = Modifier) {
    WorkProgress(label, percent, modifier) { NotebookProgress(fraction, Modifier.padding(bottom = 4.dp), it) }
}

/** The words above already say it all, so TalkBack skips the [bar]. */
@Composable
private fun WorkProgress(label: String?, percent: Float?, modifier: Modifier, paused: Boolean = false, gap: Dp = 8.dp, bar: @Composable (Color) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val color = if (paused) colors.tertiary else colors.primary
    val locale = LocalConfiguration.current.locales[0]
    val number = remember(locale) { NumberFormat.getPercentInstance(locale) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
        if (label != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f).alignByBaseline(), color = color, style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            percent?.let {
                Text(number.format(it), Modifier.alignByBaseline(), color = color, fontFamily = plexMono, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            }
        }
        Box(Modifier.clearAndSetSemantics { hideFromAccessibility() }) { bar(color) }
    }
}

/** In the reader, where the button to transcribe would be. [title] gives the name of a recording. */
@Composable
internal fun LineOfferPanel(offer: LineOffer, title: (String) -> String?, enabled: Boolean, join: () -> Unit, leave: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = when (offer) {
        is LineOffer.Join -> offer.running
        is LineOffer.Joined -> offer.after
    }?.let(title)?.let(::titleInSentence)
    val (headline, detail) = when (offer) {
        is LineOffer.Join -> if (offer.running == null) stringResource(R.string.queue_paused_title) to stringResource(R.string.queue_paused_detail)
            else stringResource(R.string.queue_other_title) to name?.let { stringResource(R.string.queue_other_detail, it) }
        is LineOffer.Joined -> LocalResources.current.placeInLine(offer.place) to
            if (offer.paused) stringResource(R.string.queue_starts_on_resume) else name?.let { stringResource(R.string.queue_starts_after, it) }
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(headline, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        if (detail != null) Text(detail, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        val wide = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp)
        if (offer is LineOffer.Join) Button(onClick = join, enabled = enabled, modifier = wide, colors = cobaltButton()) { Text(stringResource(R.string.queue_add)) }
        else OutlinedButton(onClick = leave, enabled = enabled, modifier = wide, border = BorderStroke(1.dp, colors.primary),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.primary)) { Text(stringResource(R.string.queue_remove)) }
    }
}

/** It closes when nothing is left. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QueueSheet(status: TranscriptionStatus, clips: List<Clip>, close: () -> Unit, pause: () -> Unit, resume: () -> Unit, remove: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val empty = status.size == 0
    LaunchedEffect(empty) { if (empty) { sheet.hide(); close() } }
    ModalBottomSheet(onDismissRequest = close, sheetState = sheet, containerColor = colors.surface, scrimColor = colors.scrim.copy(alpha = .32f),
        shape = sheetShape) {
        SheetBars()
        QueueList(status, clips, pause, resume, remove, Modifier.weight(1f, fill = false))
    }
}

@Composable
internal fun QueueList(status: TranscriptionStatus, clips: List<Clip>, pause: () -> Unit, resume: () -> Unit, remove: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val known = remember(clips) { clips.associateBy(Clip::id) }
    val work = status.current?.let { now -> known[now.clip]?.let { it to now } }
    val waiting = status.waiting.mapNotNull { entry -> known[entry.clip]?.let { it to entry } }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        item(key = "title") {
            Text(stringResource(R.string.queue), Modifier.padding(horizontal = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        }
        if (work != null) {
            item(key = "now") { QueueHeading(R.string.queue_now, Modifier.animateItem()) }
            item(key = "work") {
                val (clip, now) = work
                LibraryCard(0, 0, Modifier.animateItem()) {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(recordingTitle(clip), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            WorkProgress(now)
                        }
                        when (now.phase) {
                            TranscriptionStatus.Phase.Paused -> NotebookIconButton(Glyph.Play, R.string.resume, onClick = resume)
                            // The transcript is complete: only this last step can be left out.
                            TranscriptionStatus.Phase.Separating -> NotebookIconButton(Glyph.Clear, R.string.cancel, onClick = pause)
                            else -> NotebookIconButton(Glyph.Pause, R.string.pause, now.phase != TranscriptionStatus.Phase.Pausing, pause)
                        }
                    }
                }
            }
        }
        if (waiting.isNotEmpty()) {
            item(key = "next") {
                QueueHeading(R.string.queue_next, Modifier.animateItem(), resume.takeIf { status.paused && status.current == null })
            }
            itemsIndexed(waiting, key = { _, row -> "${row.second.clip}/${row.second.run}" }) { index, (clip, entry) ->
                LibraryCard(index, waiting.lastIndex, Modifier.animateItem()) {
                    Row(Modifier.heightIn(min = 64.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
                            Text(recordingTitle(clip), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(notebookTime(clip.duration), color = colors.onSurfaceVariant, fontFamily = plexMono, fontSize = 14.sp)
                        }
                        NotebookIconButton(Glyph.Clear, R.string.queue_remove) { remove(entry.clip) }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueHeading(@StringRes title: Int, modifier: Modifier, resume: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(start = 12.dp, top = if (resume == null) 20.dp else 8.dp, bottom = if (resume == null) 8.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f).semantics { heading() }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
        if (resume != null) TextButton(onClick = resume, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.resume)) }
    }
}
