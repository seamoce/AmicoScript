package org.amicoscript.phase0

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderModelCard(unsupportedReason: Int?, installed: Boolean, removable: Boolean, enabled: Boolean, download: () -> Unit, install: () -> Unit, remove: () -> Unit, linkFailed: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    SettingsGroup(stringResource(R.string.reader_model_group)) {
        if (unsupportedReason != null) {
            Text(stringResource(unsupportedReason), Modifier.padding(16.dp), color = colors.onSurfaceVariant)
            if (removable) TextButton(onClick = remove, enabled = enabled, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp).heightIn(min = 48.dp)) {
                Text(stringResource(R.string.model_remove), color = colors.error)
            }
            return@SettingsGroup
        }
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Gemma 4 E2B · LiteRT-LM", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            ModelMenu(enabled, R.string.reader_model_install, install.takeIf { !installed }, remove.takeIf { removable })
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.reader_model_detail), color = colors.onSurfaceVariant)
            Text(stringResource(R.string.reader_model_ram), color = colors.onSurfaceVariant)
            val size = Formatter.formatFileSize(LocalContext.current, ReaderModel.BYTES)
            Text(stringResource(if (installed) R.string.reader_model_ready else R.string.model_pack_size, size),
                color = if (installed) colors.primary else colors.onSurfaceVariant)
            if (!installed) FilledTonalButton(onClick = download, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.model_download))
            }
        }
        SettingsRule()
        ExternalLink(stringResource(R.string.reader_model_source), ReaderModel.SOURCE, linkFailed)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SuggestedTitleCard(title: String, enabled: Boolean, use: () -> Unit, change: () -> Unit, dismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = cardShape, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f).padding(top = 5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.title_suggested), Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(title, style = MaterialTheme.typography.titleLarge)
                }
                NotebookIconButton(Glyph.Clear, R.string.title_suggestion_dismiss, enabled, dismiss)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = use, enabled = enabled, colors = cobaltButton(), modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.title_suggestion_use))
                }
                TextButton(onClick = change, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.title_suggestion_edit)) }
            }
        }
    }
}

/** The Summary tab: saved notes, each playing from its time, then generation or model setup. */
@Composable
internal fun ReaderSummary(actions: ReaderNoteActions, list: LazyListState, enabled: Boolean, play: (SummaryPoint) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val notes = actions.notes.summary
    var reporting by rememberSaveable { mutableStateOf(false) }
    if (reporting && notes != null) SummaryReportDialog(notes) { reporting = false }
    LazyColumn(Modifier.fillMaxSize(), state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (notes != null) {
            items(notes.points) { point ->
                val time = notebookTime(point.start)
                Surface(shape = cardShape, color = colors.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button,
                        onClickLabel = stringResource(R.string.summary_play_source, time)) { play(point) }
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(if (point.excerpt) stringResource(R.string.summary_excerpt, time) else time,
                            color = colors.primary, style = MaterialTheme.typography.labelMedium, fontFamily = plexMono)
                        Text(point.text, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            if (notes.partial) item {
                Text(stringResource(R.string.summary_partial), color = colors.onSurfaceVariant)
            }
            item {
                Text(stringResource(R.string.summary_local_hint), color = colors.onSurfaceVariant)
            }
        }
        if (actions.notes.summaryDeclined) item {
            Text(stringResource(R.string.summary_declined), color = colors.onSurfaceVariant)
        }
        if (notes != null) item {
            TextButton(onClick = { reporting = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.report_summary))
            }
        }
        val generate = actions.summarize
        when {
            generate != null -> item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (notes == null) Text(stringResource(R.string.summary_generate_hint), color = colors.onSurfaceVariant)
                    FilledTonalButton(onClick = generate, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(if (notes == null) R.string.summary_generate else R.string.summary_regenerate))
                    }
                }
            }
            !actions.modelReady && !actions.notes.summaryDeclined -> item {
                if (actions.modelUnsupported == null) {
                    val context = LocalContext.current
                    val downloadSize = Formatter.formatFileSize(context, ReaderModel.BYTES)
                    val freeSpace = Formatter.formatFileSize(context, ReaderModel.INSTALL_BYTES)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Gemma 4 E2B", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        Text(if (actions.downloading == null) stringResource(R.string.summary_model_setup, downloadSize, freeSpace)
                            else stringResource(R.string.download_notice_progress, actions.downloading), color = colors.onSurfaceVariant)
                        // While it arrives, this opens the download.
                        FilledTonalButton(onClick = actions.download, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(if (actions.downloading == null) R.string.model_download else R.string.summary_model_arriving))
                        }
                        if (actions.downloading == null) OutlinedButton(onClick = actions.install, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.reader_model_install))
                        }
                    }
                } else {
                    Text(stringResource(actions.modelUnsupported), color = colors.onSurfaceVariant)
                }
            }
        }
    }
}
