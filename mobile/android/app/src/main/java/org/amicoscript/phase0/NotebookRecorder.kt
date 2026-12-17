package org.amicoscript.phase0

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
    var bars by remember { mutableStateOf(List(22) { 0f }) }
    LaunchedEffect(live, pausing) {
        while (live && !pausing) {
            bars = bars.drop(1) + currentLevel
            delay(100)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val minimumHeight = maxHeight
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minimumHeight).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.align(Alignment.Start), verticalAlignment = Alignment.CenterVertically) {
                if (back != null) NotebookIconButton(Glyph.Back, R.string.back, !working, back)
                Surface(shape = RoundedCornerShape(8.dp),
                    color = if (live && !pausing) colors.errorContainer else colors.secondaryContainer,
                    contentColor = if (live && !pausing) colors.onErrorContainer else colors.onSecondaryContainer) {
                    Row(Modifier.heightIn(min = 32.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (live && !pausing) Box(Modifier.size(8.dp).background(colors.error, CircleShape))
                        Text(stringResource(status), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Column(Modifier.weight(1f).padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(34.dp, Alignment.CenterVertically)) {
                Text(notebookTime(frames.toDouble() / SAMPLE_RATE),
                    fontFamily = robotoMono, fontSize = 57.sp, lineHeight = 64.sp)
                NotebookWave(bars, colors.primary, 1f, Modifier.widthIn(max = 176.dp).fillMaxWidth().height(80.dp), 4.dp)
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                val enabled = !pausing && !working
                RecorderAction(Glyph.Trash, R.string.discard, Modifier.weight(1f), colors.surfaceContainerHigh,
                    colors.onSurfaceVariant, enabled, discard)
                val stopLabel = stringResource(R.string.stop_and_save)
                Button(onClick = save, enabled = enabled && frames > 0L && (!active || live),
                    modifier = Modifier.size(96.dp).semantics { contentDescription = stopLabel }, shape = RoundedCornerShape(28.dp),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp), contentPadding = PaddingValues(0.dp)) {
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
