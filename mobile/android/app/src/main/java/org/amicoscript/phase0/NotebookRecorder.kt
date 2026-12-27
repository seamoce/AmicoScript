package org.amicoscript.phase0

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun Recorder(active: Boolean, live: Boolean, pausing: Boolean, working: Boolean, frames: () -> Long, levels: LiveLevels, placed: (Rect) -> Unit,
                      canResume: Boolean, back: (() -> Unit)?, pause: () -> Unit, resume: () -> Unit, discard: () -> Unit, save: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val status = when {
        pausing -> R.string.closing_mic
        live -> R.string.recording
        active -> R.string.opening_mic
        else -> R.string.recording_paused
    }
    // Read here, not in the caller: ten updates a second should only touch the clock.
    val time by remember { derivedStateOf { notebookTime((frames() / SAMPLE_RATE).toDouble()) } }
    val started by remember { derivedStateOf { frames() > 0L } }
    val wave: @Composable (Dp) -> Unit = { height ->
        RecordingWave(levels, live && !pausing, active, Modifier.fillMaxWidth().height(height), placed)
        Text(time, fontFamily = plexMono, fontWeight = FontWeight.Medium,
            fontSize = 68.sp, lineHeight = 76.sp, maxLines = 1)
        val ink = if (live && !pausing) colors.error else if (active) colors.onSurfaceVariant else colors.tertiary
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (live && !pausing) Box(Modifier.size(14.dp).background(ink, CircleShape))
            Text(stringResource(status), color = ink, fontWeight = FontWeight.Medium)
        }
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            val enabled = !pausing && !working
            RecorderAction(Glyph.Trash, R.string.discard, Modifier.weight(1f), colors.secondaryContainer,
                colors.onSurfaceVariant, enabled, discard)
            val stopLabel = stringResource(R.string.stop_and_save)
            Button(onClick = save, enabled = enabled && started && (!active || live),
                modifier = Modifier.size(88.dp).semantics { contentDescription = stopLabel }, shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = recordingRed, contentColor = Color.White), contentPadding = PaddingValues(0.dp)) {
                NotebookIcon(Glyph.Stop, Modifier.size(32.dp))
            }
            RecorderAction(if (active) Glyph.Pause else Glyph.Play, if (active) R.string.pause else R.string.resume,
                Modifier.weight(1f), colors.secondaryContainer, colors.onSecondaryContainer, enabled && (if (active) live else canResume),
                if (active) pause else resume)
        }
    }
    val wide = phoneLandscape()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val minimumHeight = maxHeight
        if (wide) {
            Row(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minimumHeight).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1.3f).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) { wave(120.dp) }
                controls(Modifier.weight(1f))
            }
            if (back != null) NotebookIconButton(Glyph.Back, R.string.back, !working, back)
        } else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minimumHeight).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                if (back != null) NotebookIconButton(Glyph.Back, R.string.back, !working, back)
            }
            Column(Modifier.weight(1f).padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) { wave(if (minimumHeight >= 560.dp) 170.dp else 75.dp) }
            controls(Modifier.fillMaxWidth().padding(bottom = 20.dp))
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
