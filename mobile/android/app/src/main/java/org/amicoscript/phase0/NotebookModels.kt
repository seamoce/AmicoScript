package org.amicoscript.phase0

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotebookModels(models: List<Model>, packs: Map<String, PackStorage>, free: Long?, enabled: Boolean, chosen: String,
                            download: (Model) -> Unit, install: (Model) -> Unit, select: (Model) -> Unit, remove: (Model) -> Unit,
                            later: (() -> Unit)?, readerModel: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val firstDownload = models.none { !it.speakers && packs[it.id]?.ready == true }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (firstDownload) R.string.models_first_choice else R.string.models_offline),
                    Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.models_download_hint), color = colors.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    free?.let {
                        Text(stringResource(R.string.models_free, Formatter.formatFileSize(context, it)),
                            Modifier.align(Alignment.CenterVertically),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    later?.let { TextButton(onClick = it) { Text(stringResource(R.string.later)) } }
                }
            }
        }
        items(models, key = { it.id }) { model ->
            val pack = packs[model.id]
            val ready = pack?.ready == true
            val stored = pack?.hasFiles == true
            val guide = model.guide
            val highlight = firstDownload && guide == ModelGuide.Base
            Card(Modifier.fillMaxWidth(), shape = cardShape, colors = CardDefaults.cardColors(
                containerColor = if (highlight) colors.primaryContainer else colors.surfaceContainerLow,
                contentColor = colors.onSurface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (guide != null) Text(stringResource(guide.useCase), style = MaterialTheme.typography.titleSmall, color = colors.primary)
                    val name = if (model.speakers) stringResource(R.string.speaker_model) else model.displayName
                    Text(if (ready) name else stringResource(R.string.model_with_size, name, Formatter.formatFileSize(context, model.bytes)),
                        Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    if (guide != null) Text(stringResource(guide.detail), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    if (model.speakers) Text(stringResource(R.string.speaker_optional), color = colors.onSurfaceVariant)
                    val status = when {
                        ready && model.id == chosen -> R.string.model_selected_ready
                        ready -> R.string.model_ready
                        pack?.removalPending == true -> R.string.model_removal_pending
                        stored -> R.string.model_needs_install
                        else -> null
                    }
                    if (status != null) Text(stringResource(status), color = if (ready) colors.primary else colors.onSurfaceVariant)
                    if (pack != null && stored) Text(stringResource(R.string.model_storage_size, Formatter.formatFileSize(context, pack.bytes)), style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (ready && !model.speakers) {
                            TextButton(onClick = { select(model) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.model_select))
                            }
                        } else if (!ready) {
                            Button(onClick = { download(model) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp), colors = cobaltButton()) {
                                Text(stringResource(R.string.model_download))
                            }
                            TextButton(onClick = { install(model) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.model_install))
                            }
                        }
                        if (stored) TextButton(onClick = { remove(model) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) { Text(stringResource(R.string.model_remove)) }
                    }
                }
            }
        }
        if (readerModel != null) item(key = "reader-model") { readerModel() }
        item { Text(stringResource(R.string.models_attribution), style = MaterialTheme.typography.bodySmall) }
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
