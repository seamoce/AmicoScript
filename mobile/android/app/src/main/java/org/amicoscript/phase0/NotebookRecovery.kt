package org.amicoscript.phase0

import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DraftCard(draft: PendingDraft, enabled: Boolean, resume: () -> Unit, save: () -> Unit, discard: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val duration = draft.duration
    Card(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { NotebookIcon(Glyph.Mic, Modifier.size(22.dp)) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.recover_draft), style = MaterialTheme.typography.titleMedium)
                    draft.createdAt?.let {
                        val date = Date(it)
                        Text("${DateFormat.getMediumDateFormat(context).format(date)} · ${DateFormat.getTimeFormat(context).format(date)}",
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text(if (duration != null) stringResource(R.string.draft_details, notebookTime(duration)) else stringResource(R.string.draft_incomplete),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draft.canResume) Button(onClick = resume, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.resume))
                }
                if (duration != null) FilledTonalButton(onClick = save, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.save_draft))
                }
                TextButton(onClick = discard, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) {
                    Text(stringResource(R.string.discard))
                }
            }
        }
    }
}
