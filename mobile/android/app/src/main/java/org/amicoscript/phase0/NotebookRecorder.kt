package org.amicoscript.phase0

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
internal fun Recorder(active: Boolean, live: Boolean, pausing: Boolean, working: Boolean, frames: Long, level: Float,
                      canResume: Boolean, back: (() -> Unit)?, pause: () -> Unit, resume: () -> Unit, discard: () -> Unit, save: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val status = when {
        pausing -> R.string.closing_mic
        live -> R.string.recording
        active -> R.string.opening_mic
        else -> R.string.recording_paused
    }
    val currentLevel by rememberUpdatedState(level)
    var history by remember { mutableStateOf(emptyList<Float>()) }
    LaunchedEffect(live, pausing) {
        while (live && !pausing) {
            history = (history + currentLevel).takeLast(MEASURED_BARS)
            delay(100)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val minimumHeight = maxHeight
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minimumHeight).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                if (back != null) NotebookIconButton(Glyph.Back, R.string.back, !working, back)
            }
            Column(Modifier.weight(1f).padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
                RecordingWave(history, if (live && !pausing) colors.primary else colors.outline, colors.outline,
                    Modifier.fillMaxWidth().height(if (minimumHeight >= 560.dp) 170.dp else 75.dp))
                Text(notebookTime(frames.toDouble() / SAMPLE_RATE), fontFamily = plexMono, fontWeight = FontWeight.Medium,
                    fontSize = 68.sp, lineHeight = 76.sp, maxLines = 1)
                val ink = if (live && !pausing) colors.error else if (active) colors.onSurfaceVariant else colors.tertiary
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (live && !pausing) Box(Modifier.size(14.dp).background(ink, CircleShape))
                    Text(stringResource(status), color = ink, fontWeight = FontWeight.Medium)
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                val enabled = !pausing && !working
                RecorderAction(Glyph.Trash, R.string.discard, Modifier.weight(1f), colors.secondaryContainer,
                    colors.onSurfaceVariant, enabled, discard)
                val stopLabel = stringResource(R.string.stop_and_save)
                Button(onClick = save, enabled = enabled && frames > 0L && (!active || live),
                    modifier = Modifier.size(88.dp).semantics { contentDescription = stopLabel }, shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = recordingRed, contentColor = Color.White), contentPadding = PaddingValues(0.dp)) {
                    NotebookIcon(Glyph.Stop, Modifier.size(32.dp))
                }
                RecorderAction(if (active) Glyph.Pause else Glyph.Play, if (active) R.string.pause else R.string.resume,
                    Modifier.weight(1f), colors.secondaryContainer, colors.onSecondaryContainer, enabled && (if (active) live else canResume),
                    if (active) pause else resume)
            }
        }
    }
}

@Composable
private fun RecorderAction(glyph: Glyph, @StringRes label: Int, modifier: Modifier, container: Color, ink: Color, enabled: Boolean, action: () -> Unit) {
    TextButton(onClick = action, enabled = enabled, modifier = modifier, contentPadding = PaddingValues(horizontal = 2.dp, vertical = 8.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = ink)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(56.dp).background(container, CircleShape), contentAlignment = Alignment.Center) { NotebookIcon(glyph) }
            Text(stringResource(label), textAlign = TextAlign.Center)
        }
    }
}

private const val WAVE_BARS = 45
private const val MEASURED_BARS = 29

/** Measured levels grow up to a fixed edge; the other slots stay neutral until there is input to draw. */
@Composable
private fun RecordingWave(history: List<Float>, measured: Color, neutral: Color, modifier: Modifier) {
    Canvas(modifier) {
        val step = size.width / WAVE_BARS
        val stroke = minOf(3.dp.toPx(), step / 2)
        val first = MEASURED_BARS - history.size
        repeat(WAVE_BARS) { slot ->
            val level = history.getOrNull(slot - first)
            val x = step * (slot + .5f)
            val half = ((level ?: 0f).coerceIn(0f, 1f) * (size.height - stroke) / 2).coerceAtLeast(.1f)
            drawLine(if (level != null) measured else neutral, Offset(x, center.y - half), Offset(x, center.y + half),
                strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

@Composable
internal fun NotebookWave(peaks: List<Float>, color: Color, fraction: Float, modifier: Modifier, barWidth: Dp) {
    Canvas(modifier) {
        if (peaks.isNotEmpty()) {
            val step = size.width / peaks.size
            val playback = fraction.coerceIn(0f, 1f)
            peaks.forEachIndexed { index, peak ->
                val x = step * (index + .5f)
                val stroke = minOf(step * .7f, barWidth.toPx())
                val half = (peak.coerceIn(0f, 1f) * (size.height - stroke) / 2).coerceAtLeast(.5.dp.toPx())
                drawLine(color.copy(alpha = if (x <= size.width * playback) 1f else .38f), Offset(x, center.y - half),
                    Offset(x, center.y + half), strokeWidth = stroke, cap = StrokeCap.Round)
            }
        }
    }
}
