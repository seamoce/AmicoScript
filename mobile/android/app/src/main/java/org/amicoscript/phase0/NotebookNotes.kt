package org.amicoscript.phase0

import android.content.Intent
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
import androidx.core.net.toUri

@Composable
internal fun ReaderModelRow(unsupportedReason: Int?, installed: Boolean, removable: Boolean, enabled: Boolean, download: () -> Unit, install: () -> Unit, remove: () -> Unit, linkFailed: () -> Unit) {
    val context = LocalContext.current
    val title = stringResource(R.string.reader_model_title)
    val source = { if (!runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, ReaderModel.SOURCE.toUri())) }.isSuccess) linkFailed() }
    when {
        unsupportedReason != null -> ModelRow(title, null, stringResource(R.string.reader_model_unavailable),
            menu = if (removable) ({ ModelMenu(enabled, remove = remove) }) else null)
        installed -> ModelRow(title, ReaderModel.BYTES, stringResource(R.string.model_ready), menu = { ModelMenu(enabled, source = source, remove = remove) })
        else -> ModelRow(title, ReaderModel.BYTES, stringResource(R.string.reader_model_brief)) {
            ModelDetails(enabled, download, menu = { ModelMenu(enabled, R.string.reader_model_install, install, source, remove.takeIf { removable }) }) {
                Text(stringResource(R.string.reader_model_detail), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.reader_model_space_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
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

/** Work of the model that reads transcripts, shown where its result will be. [summary] is the kind being written. */
internal data class ReaderWork(val label: String, val fraction: Float?, val cancelable: Boolean, val summary: SummaryKind? = null, val cancel: () -> Unit)

@Composable
internal fun ReaderWorkRow(work: ReaderWork, title: String?) =
    WorkRow(title, work.label, work.fraction, work.fraction.takeIf { work.summary == null }, R.string.cancel, work.cancelable, work.cancel)

@Composable
internal fun ReaderWorkCard(work: ReaderWork, title: String?, modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth(), shape = cardShape, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) { ReaderWorkRow(work, title) }
}

internal val SummaryKind.title get() = when (this) {
    SummaryKind.Brief -> R.string.summary_brief
    SummaryKind.Points -> R.string.summary_points
    SummaryKind.Tasks -> R.string.summary_tasks
    SummaryKind.Minutes -> R.string.summary_minutes
}
private val SummaryKind.detail get() = when (this) {
    SummaryKind.Brief -> R.string.summary_brief_detail
    SummaryKind.Points -> R.string.summary_points_detail
    SummaryKind.Tasks -> R.string.summary_tasks_detail
    SummaryKind.Minutes -> R.string.summary_minutes_detail
}
private val SummaryKind.hint get() = when (this) {
    SummaryKind.Brief -> R.string.summary_brief_hint
    SummaryKind.Points -> R.string.summary_local_hint
    SummaryKind.Tasks, SummaryKind.Minutes -> R.string.summary_tap_hint
}

/** Before the first summary: what each kind is for. A tap writes it. */
@Composable
private fun SummaryChoice(enabled: Boolean, choose: (SummaryKind) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.summary_choose), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Card(Modifier.fillMaxWidth(), shape = cardShape, colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
            SummaryKind.entries.forEachIndexed { i, kind ->
                if (i > 0) SettingsRule()
                Column(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClickLabel = stringResource(R.string.summary_generate)) { choose(kind) }
                    .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(kind.title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(kind.detail), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text(stringResource(R.string.summary_choose_hint), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

/** Without [play] the text is about the whole recording and has no time. */
@Composable
private fun SummaryCard(point: SummaryPoint, enabled: Boolean, play: ((SummaryPoint) -> Unit)?) {
    val time = notebookTime(point.start)
    Surface(shape = cardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column((if (play == null) Modifier else Modifier.clickable(enabled = enabled, role = Role.Button,
            onClickLabel = stringResource(R.string.summary_play_source, time)) { play(point) }).fillMaxWidth()
            .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (play != null) Text(when {
                point.excerpt -> stringResource(R.string.summary_excerpt, time)
                point.end != null -> stringResource(R.string.summary_stretch, time, notebookTime(point.end))
                else -> time
            }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium, fontFamily = plexMono)
            Text(point.text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** The Summary tab: the [kind] on screen, with each note playing from its time, or the choice of kinds, or model setup. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderSummary(actions: ReaderNoteActions, kind: SummaryKind?, choose: (SummaryKind) -> Unit, list: LazyListState, enabled: Boolean, play: (SummaryPoint) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val saved = actions.notes.summaries
    val notes = saved[kind]
    val generate = actions.summarize
    var reporting by rememberSaveable { mutableStateOf(false) }
    if (reporting && notes != null) SummaryReportDialog(notes) { reporting = false }
    // It can be asked for from the end of a summary.
    LaunchedEffect(actions.work != null) { if (actions.work != null) list.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = if (notes == null) 16.dp else 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        actions.work?.let { item(key = "work") {
            val name = stringResource(it.summary?.title ?: R.string.reader_model_title)
            ReaderWorkCard(it, if (it.summary in saved) stringResource(R.string.summary_again, name) else name)
        } }
        if (kind != null && notes != null) {
            item {
                SmallDropdown(stringResource(kind.title), stringResource(R.string.summary_choose_kind), colors.primary) { close ->
                    for (other in SummaryKind.entries) NotebookMenuItem(stringResource(other.title), enabled = other in saved || enabled && generate != null,
                        trailingIcon = when (other) {
                            kind -> ({ NotebookIcon(Glyph.Check) })
                            in saved -> null
                            else -> ({ Text(stringResource(R.string.summary_create), style = MaterialTheme.typography.bodySmall) })
                        }) { close(); if (other != kind) choose(other) }
                }
            }
            val (firm, others) = if (kind == SummaryKind.Tasks) notes.points.partition { it.firm } else emptyList<SummaryPoint>() to notes.points
            if (firm.isNotEmpty()) {
                item { SummaryPart(R.string.summary_tasks_firm) }
                items(firm) { SummaryCard(it, enabled, play) }
            }
            if (kind == SummaryKind.Tasks && others.isNotEmpty()) item { SummaryPart(if (firm.isEmpty()) R.string.summary_tasks_possible else R.string.summary_tasks_others) }
            items(others) { SummaryCard(it, enabled, play.takeIf { kind != SummaryKind.Brief }) }
            if (notes.points.isEmpty()) item { Text(stringResource(R.string.summary_tasks_none), style = MaterialTheme.typography.bodyLarge) }
            if (notes.partial) item {
                Text(stringResource(R.string.summary_partial), color = colors.onSurfaceVariant)
            }
            if (notes.points.isNotEmpty()) item {
                Text(stringResource(kind.hint), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (actions.notes.summaryDeclined) item {
            Text(stringResource(R.string.summary_declined), color = colors.onSurfaceVariant)
        }
        if (kind != null && notes != null) item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (generate != null) FilledTonalButton(onClick = { generate(kind) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.summary_regenerate))
                }
                TextButton(onClick = { reporting = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.summary_report)) }
            }
        }
        when {
            actions.work != null -> { }
            generate != null -> if (notes == null) item { SummaryChoice(enabled, choose) }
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

@Composable
private fun SummaryPart(title: Int) = Text(stringResource(title), Modifier.padding(horizontal = 8.dp).semantics { heading() },
    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
