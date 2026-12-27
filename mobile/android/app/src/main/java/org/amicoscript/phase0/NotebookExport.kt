package org.amicoscript.phase0

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExportSheet(app: PhaseApp, run: Run, format: TranscriptFormat, includeTimes: Boolean, onFormat: (TranscriptFormat) -> Unit,
                         onTimes: (Boolean) -> Unit, save: () -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var working by remember { mutableStateOf(false) }
    var copied by remember(run.id, format, includeTimes) { mutableStateOf(false) }
    var error by remember(format, includeTimes) { mutableStateOf<Int?>(null) }
    fun work(action: suspend () -> Unit) {
        if (working) return
        working = true
        app.main.launch { try { action() } finally { working = false } }
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        SheetBars()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.export_transcript), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            if (!run.done) Text(stringResource(R.string.export_partial, notebookTime(run.completedSeconds)), color = colors.tertiary)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TranscriptFormat.entries.forEach { option ->
                    val (name, detail) = when (option) {
                        TranscriptFormat.TXT -> R.string.format_text to R.string.format_text_detail
                        TranscriptFormat.MARKDOWN -> R.string.format_markdown to R.string.format_markdown_detail
                        TranscriptFormat.SRT -> R.string.format_subtitles to R.string.format_subtitles_detail
                    }
                    Row(Modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceContainerLow)
                        .selectable(selected = format == option, role = Role.RadioButton, onClick = { onFormat(option) }).padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(name), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(detail), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        RadioButton(selected = format == option, onClick = null)
                    }
                }
            }
            if (format != TranscriptFormat.SRT) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = includeTimes, role = Role.Switch, onValueChange = onTimes), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.include_times), Modifier.weight(1f))
                Switch(checked = includeTimes, onCheckedChange = null)
            }
            error?.let { Text(stringResource(it), color = colors.error) }
            Text(stringResource(R.string.export_privacy), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val button = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                Button(enabled = !working, modifier = button, colors = cobaltButton(), onClick = { work {
                    val intent = app.shareTranscript(run.id, format, includeTimes)
                    if (intent != null && runCatching { context.startActivity(intent) }.isSuccess) close() else error = R.string.share_failed
                } }) { Text(stringResource(R.string.share)) }
                FilledTonalButton(enabled = !working, modifier = button, onClick = save) { Text(stringResource(R.string.save_file)) }
                FilledTonalButton(enabled = !working, modifier = button, onClick = { work {
                    if (app.copyTranscript(run.id, includeTimes && format != TranscriptFormat.SRT)) { copied = true; error = null } else error = R.string.copy_failed
                } }) { Text(stringResource(if (copied) R.string.text_copied else R.string.copy_text)) }
            }
        }
    }
}
