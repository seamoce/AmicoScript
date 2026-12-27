package org.amicoscript.phase0

import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Date

@Composable
internal fun DraftCard(draft: PendingDraft, enabled: Boolean, resume: () -> Unit, save: () -> Unit, discard: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val duration = draft.duration
    Card(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.recover_draft), style = MaterialTheme.typography.titleMedium, color = colors.tertiary)
                    draft.createdAt?.let {
                        val date = Date(it)
                        Text("${DateFormat.getMediumDateFormat(context).format(date)} · ${DateFormat.getTimeFormat(context).format(date)}",
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text(if (duration != null) stringResource(R.string.draft_details, notebookTime(duration)) else stringResource(R.string.draft_incomplete),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                CompositionLocalProvider(LocalContentColor provides colors.error) {
                    // The touch area reaches past the glyph, which lines up with the title and the buttons.
                    Box(Modifier.offset(x = 12.dp, y = (-12).dp)) { NotebookIconButton(Glyph.Trash, R.string.discard, enabled, discard) }
                }
            }
            if (draft.canResume || duration != null) SideBySide {
                if (duration != null) FilledTonalButton(onClick = save, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.save_draft))
                }
                if (draft.canResume) Button(onClick = resume, enabled = enabled, colors = cobaltButton(), modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.resume))
                }
            }
        }
    }
}
