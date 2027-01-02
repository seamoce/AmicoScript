package org.amicoscript.phase0

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** The queue's button goes before [record], which never moves for it. With large text on a narrow screen the two would cover too much of the
 *  list: then [onRoom] says so, and the queue stays in the ⋮ menu. */
@Composable
internal fun RecordControls(shown: Boolean, status: TranscriptionStatus, room: Boolean, onRoom: (Boolean) -> Unit, onQueue: () -> Unit, modifier: Modifier = Modifier, record: @Composable () -> Unit) {
    var row by remember { mutableIntStateOf(0) }
    var button by remember { mutableIntStateOf(0) }
    val shortcut = with(LocalDensity.current) { 56.dp.roundToPx() } // The touch area and its gap.
    val fits = (button + shortcut) * 4 <= row * 3
    LaunchedEffect(row, button, fits) { if (row > 0 && button > 0) onRoom(fits) }
    Box(modifier.fillMaxWidth().onSizeChanged { row = it.width }, contentAlignment = Alignment.CenterEnd) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val open = shown && room && status.size > 0
            // It leaves a little before the record button, or it would slide into its place.
            AnimatedVisibility(open, enter = fadeIn(tween(180)) + scaleIn(tween(220), .8f), exit = fadeOut(tween(80)) + scaleOut(tween(80), .9f)) {
                QueueShortcut(status, Modifier.padding(end = 8.dp)) { if (open) onQueue() }
            }
            Box(Modifier.onSizeChanged { if (it.width > 0) button = it.width }) { record() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueShortcut(status: TranscriptionStatus, modifier: Modifier, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(R.string.queue_open)
    val count = pluralStringResource(R.plurals.queue_transcriptions, status.size, status.size)
    val state = if (status.paused) stringResource(R.string.queue_count_paused, count) else count
    val touch = remember { MutableInteractionSource() }
    TooltipBox(TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above), tooltip = {
        PlainTooltip(containerColor = colors.onSurface, contentColor = colors.surface) { Text(stringResource(R.string.queue)) }
    }, state = rememberTooltipState(), modifier = modifier) {
        FilledTonalIconButton(open, Modifier.semantics { contentDescription = name; stateDescription = state }, shape = CircleShape,
            colors = IconButtonDefaults.filledTonalIconButtonColors(colors.primaryContainer, colors.onSurface), interactionSource = touch) {
            NotebookIcon(Glyph.List, Modifier.iconTouch(Glyph.List, touch))
        }
    }
}
