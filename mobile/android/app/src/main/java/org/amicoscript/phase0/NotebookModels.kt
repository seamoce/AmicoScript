package org.amicoscript.phase0

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotebookModels(models: List<Model>, packs: Map<String, PackStorage>, free: Long?, enabled: Boolean,
                            install: (Model) -> Unit, select: (Model) -> Unit, remove: (Model) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.models_offline), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.models_picker_hint), color = colors.onSurfaceVariant)
                free?.let {
                    Text(stringResource(R.string.models_free, Formatter.formatFileSize(context, it)),
                        style = MaterialTheme.typography.titleSmall, color = colors.primary)
                }
            }
        }
        items(models, key = { it.id }) { model ->
            val pack = packs[model.id]
            val ready = pack?.ready == true
            val stored = pack?.hasFiles == true
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(model.label, style = MaterialTheme.typography.titleMedium)
                    val status = when {
                        ready -> R.string.model_ready
                        pack?.removalPending == true -> R.string.model_removal_pending
                        stored -> R.string.model_needs_install
                        else -> R.string.model_missing
                    }
                    Text(stringResource(status), color = if (ready) colors.primary else colors.onSurfaceVariant)
                    if (pack != null && stored) Text(stringResource(R.string.model_storage_size, Formatter.formatFileSize(context, pack.bytes)), style = MaterialTheme.typography.bodyMedium)
                    if (!ready) Text(stringResource(R.string.model_pack_size, Formatter.formatFileSize(context, model.bytes)), style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { if (ready) select(model) else install(model) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(if (ready) R.string.model_select else R.string.model_install))
                        }
                        if (stored) TextButton(onClick = { remove(model) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) { Text(stringResource(R.string.model_remove)) }
                    }
                }
            }
        }
        item { Text("Parakeet: NVIDIA / csukuangfj, INT8 conversion, CC BY 4.0. Whisper: OpenAI / whisper.cpp, MIT.", style = MaterialTheme.typography.bodySmall) }
    }
}
