package org.amicoscript.phase0

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun NotebookModels(models: List<Model>, packs: Map<String, PackStorage>, paces: Map<String, TranscriptionPace>, free: Long?, enabled: Boolean, chosen: String,
                            download: (Model) -> Unit, install: (Model) -> Unit, select: (Model) -> Unit, remove: (Model) -> Unit,
                            later: (() -> Unit)?, readerModel: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val firstDownload = models.none { !it.speakers && packs[it.id]?.ready == true }
    val (installed, missing) = models.partition { packs[it.id]?.ready == true }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (firstDownload) item(key = "choice") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.models_first_choice), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.models_download_hint), color = colors.onSurfaceVariant)
                later?.let { TextButton(onClick = it) { Text(stringResource(R.string.later)) } }
            }
        }
        if (installed.isNotEmpty()) item(key = "installed") {
            SettingsGroup(stringResource(R.string.models_on_phone)) {
                Column(Modifier.selectableGroup()) {
                    installed.forEachIndexed { index, model ->
                        if (index > 0) SettingsRule()
                        InstalledModel(model, packs[model.id]?.bytes ?: model.bytes, model.id == chosen, enabled, { select(model) }) { remove(model) }
                    }
                }
            }
        }
        if (missing.isNotEmpty()) item(key = "missing") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsGroup(stringResource(R.string.models_to_download)) {
                    missing.forEachIndexed { index, model ->
                        if (index > 0) SettingsRule()
                        MissingModel(model, packs[model.id], paces[model.id], firstDownload && model.guide == ModelGuide.Base, enabled,
                            { download(model) }, { install(model) }) { remove(model) }
                    }
                }
                if (missing.any { it.guide != null && paces[it.id] == null }) Text(stringResource(R.string.guide_time_note),
                    Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        if (readerModel != null) item(key = "reader-model") { readerModel() }
        item(key = "notes") {
            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                free?.let { Text(stringResource(R.string.models_free, Formatter.formatFileSize(context, it)), style = MaterialTheme.typography.bodySmall) }
                Text(stringResource(R.string.models_attribution), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Model.title() = if (speakers) stringResource(R.string.speaker_model) else displayName

/** Speaker labels work alongside the transcription model, so they are never the one chosen. */
@Composable
private fun InstalledModel(model: Model, bytes: Long, chosen: Boolean, enabled: Boolean, select: () -> Unit, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val size = Formatter.formatFileSize(LocalContext.current, bytes)
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).then(if (model.speakers) Modifier else Modifier.selectable(chosen, enabled = enabled, role = Role.RadioButton, onClick = select))
            .heightIn(min = 64.dp).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (model.speakers) Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) { NotebookIcon(Glyph.Check, Modifier.size(20.dp)) }
            else RadioButton(selected = chosen, onClick = null, enabled = enabled)
            Column(Modifier.weight(1f)) {
                Text(model.title(), style = MaterialTheme.typography.titleMedium)
                model.guide?.let { Text(stringResource(it.useCase), style = MaterialTheme.typography.bodySmall) }
                Text(stringResource(R.string.model_with_size, stringResource(R.string.model_ready), size),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        ModelMenu(enabled, remove = remove)
    }
}

@Composable
private fun MissingModel(model: Model, pack: PackStorage?, pace: TranscriptionPace?, highlight: Boolean, enabled: Boolean,
                         download: () -> Unit, install: () -> Unit, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val guide = model.guide
    val stored = pack?.hasFiles == true
    Column(Modifier.fillMaxWidth().background(if (highlight) colors.primaryContainer else Color.Transparent)
        .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (highlight) Text(stringResource(R.string.guide_start), style = MaterialTheme.typography.titleSmall, color = colors.primary)
                Text(model.title(), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            }
            Text(Formatter.formatFileSize(context, model.bytes), Modifier.padding(start = 12.dp), fontFamily = plexMono, fontWeight = FontWeight.Medium,
                fontSize = 14.sp, color = colors.onSurfaceVariant)
            ModelMenu(enabled, install = install, remove = if (stored) remove else null)
        }
        Column(Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (guide == null) Text(stringResource(R.string.speaker_optional), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            else {
                val measured = pace?.estimate(60.0)
                Text(stringResource(guide.useCase), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(guide.limit), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Text(if (measured == null) stringResource(guide.time) else stringResource(R.string.guide_time_here, notebookTime(measured)),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (pack != null && stored) Text(stringResource(R.string.model_with_size,
                stringResource(if (pack.removalPending) R.string.model_removal_pending else R.string.model_needs_install),
                stringResource(R.string.model_storage_size, Formatter.formatFileSize(context, pack.bytes))), style = MaterialTheme.typography.bodyMedium)
            if (highlight) Button(onClick = download, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp), colors = cobaltButton()) { Text(stringResource(R.string.model_download)) }
            else FilledTonalButton(onClick = download, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.model_download)) }
        }
    }
}

/** The actions rarely needed: installing from a file and removing. */
@Composable
internal fun ModelMenu(enabled: Boolean, @StringRes installLabel: Int = R.string.model_install, install: (() -> Unit)? = null, remove: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        NotebookIconButton(Glyph.More, R.string.more, enabled) { open = true }
        NotebookMenu(expanded = open, onDismissRequest = { open = false }) {
            install?.let { NotebookMenuItem(stringResource(installLabel)) { open = false; it() } }
            remove?.let {
                NotebookMenuItem(stringResource(R.string.model_remove), color = MaterialTheme.colorScheme.error) { open = false; it() }
            }
        }
    }
}

@Composable
internal fun ModelPreparationScreen(model: Model, state: Preparation, cancel: () -> Unit, retry: () -> Unit, later: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    SettingsColumn {
        Card(Modifier.fillMaxWidth(), shape = cardShape, colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(if (model.speakers) stringResource(R.string.speaker_model) else model.displayName, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                when (state) {
                    is Preparation.Working -> {
                        val fraction = (state.bytes.toDouble() / model.bytes).toFloat().coerceIn(0f, 1f)
                        val title = when {
                            state.canceling -> stringResource(R.string.download_canceling)
                            state.loading -> stringResource(R.string.model_testing)
                            state.bytes == 0L && state.online -> stringResource(R.string.model_connecting)
                            else -> stringResource(if (state.online) R.string.model_downloading else R.string.model_verifying,
                                (fraction * 100).toInt(), Formatter.formatFileSize(context, state.bytes), Formatter.formatFileSize(context, model.bytes))
                        }
                        Text(title, style = MaterialTheme.typography.titleMedium, color = colors.primary)
                        if (state.loading || state.canceling) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(when {
                            state.loading -> R.string.model_testing_detail
                            state.online -> R.string.download_privacy
                            else -> R.string.pack_privacy
                        }), color = colors.onSurfaceVariant)
                    }
                    is Preparation.Failed -> {
                        Text(stringResource(R.string.model_preparation_failed), style = MaterialTheme.typography.titleMedium, color = colors.error)
                        Text(stringResource(state.reason), color = colors.onSurfaceVariant)
                    }
                    is Preparation.Ready -> Text(stringResource(R.string.model_ready), color = colors.primary)
                }
            }
        }
        when (state) {
            is Preparation.Working -> FilledTonalButton(onClick = cancel, enabled = !state.canceling, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.cancel))
            }
            is Preparation.Failed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = retry, modifier = Modifier.heightIn(min = 48.dp), colors = cobaltButton()) { Text(stringResource(R.string.retry)) }
                FilledTonalButton(onClick = later, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.later)) }
            }
            is Preparation.Ready -> Unit
        }
    }
}
