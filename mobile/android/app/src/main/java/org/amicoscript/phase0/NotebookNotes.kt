package org.amicoscript.phase0

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderModelCard(supported: Boolean, ready: Boolean, enabled: Boolean, download: () -> Unit, install: () -> Unit, remove: () -> Unit, linkFailed: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    SettingsGroup(stringResource(R.string.reader_model_group)) {
        if (!supported) {
            Text(stringResource(R.string.reader_model_ram_unsupported), Modifier.padding(16.dp), color = colors.onSurfaceVariant)
            return@SettingsGroup
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Gemma 4 E2B · LiteRT-LM", style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.reader_model_detail), color = colors.onSurfaceVariant)
            Text(stringResource(R.string.reader_model_ram), color = colors.onSurfaceVariant)
            val size = Formatter.formatFileSize(LocalContext.current, ReaderModel.BYTES)
            Text(stringResource(if (ready) R.string.reader_model_ready else R.string.model_pack_size, size),
                color = if (ready) colors.primary else colors.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ready) TextButton(onClick = remove, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) { Text(stringResource(R.string.model_remove)) }
                else {
                    Button(onClick = download, enabled = enabled, colors = cobaltButton(), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.model_download))
                    }
                    TextButton(onClick = install, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.reader_model_install))
                    }
                }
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

/** Collapsed to two lines until "Show all"; expanded, every point plays from its time. */
@Composable
internal fun ReaderSummaryCard(notes: SummaryNotes?, declined: Boolean, generate: (() -> Unit)?, enabled: Boolean, expanded: Boolean,
                               expand: (Boolean) -> Unit, play: (SummaryPoint) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val showAll = stringResource(R.string.summary_show_all)
    var reporting by rememberSaveable { mutableStateOf(false) }
    if (reporting && notes != null) SummaryReportDialog(notes) { reporting = false }
    // Collapsed, the whole card opens it, so the link itself can stay small.
    Card(Modifier.fillMaxWidth().then(if (notes != null && !expanded) Modifier.clickable(role = Role.Button, onClickLabel = showAll) { expand(true) }
        else Modifier), shape = cardShape, colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
        Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.summary_heading).uppercase(), Modifier.weight(1f).semantics { heading() },
                    fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.26.sp, color = colors.onSurfaceVariant)
                if (notes != null) Text(stringResource(R.string.summary_made_on_phone), fontSize = 12.sp, color = colors.onSurfaceVariant)
            }
            if (notes != null && !expanded) {
                Text(notes.points.joinToString(" ") { it.text }, Modifier.padding(horizontal = 16.dp), fontSize = 15.sp, lineHeight = 21.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else if (notes != null) {
                Text(stringResource(R.string.summary_local_hint), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                notes.points.forEach { point ->
                    SettingsRule()
                    Column(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button,
                        onClickLabel = stringResource(R.string.summary_play_source, notebookTime(point.start))) { play(point) }
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val time = notebookTime(point.start)
                        Text(if (point.excerpt) stringResource(R.string.summary_excerpt, time) else time, color = colors.primary,
                            style = MaterialTheme.typography.labelMedium, fontFamily = plexMono)
                        Text(point.text, fontSize = 15.sp, lineHeight = 21.sp)
                    }
                }
                if (notes.partial) Text(stringResource(R.string.summary_partial), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (declined) Text(stringResource(R.string.summary_declined), Modifier.padding(horizontal = 16.dp), color = colors.onSurfaceVariant)
            if (generate != null && (notes == null || expanded)) {
                Text(stringResource(R.string.summary_estimate_unavailable), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                TextButton(onClick = generate, enabled = enabled, modifier = Modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp)) {
                    Text(stringResource(if (notes == null) R.string.summary_generate else R.string.summary_regenerate))
                }
            }
            if (notes != null && expanded) TextButton(onClick = { reporting = true }, modifier = Modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp)) {
                Text(stringResource(R.string.report_summary))
            }
            if (notes != null && !expanded) Text(showAll, Modifier.padding(horizontal = 16.dp).clearAndSetSemantics {},
                fontSize = 15.sp, fontWeight = FontWeight.Bold, color = colors.primary)
            if (notes != null && expanded) Text(stringResource(R.string.summary_show_less),
                Modifier.clickable(role = Role.Button) { expand(false) }.heightIn(min = 48.dp).padding(horizontal = 16.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
                fontSize = 15.sp, fontWeight = FontWeight.Bold, color = colors.primary)
        }
    }
}
