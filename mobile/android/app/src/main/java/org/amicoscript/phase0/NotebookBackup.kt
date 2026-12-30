package org.amicoscript.phase0

import android.text.format.Formatter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.NumberFormat

@Composable
internal fun BackupPage(app: PhaseApp, recordings: Int, revision: Int, operation: Operation?, save: () -> Unit, restore: () -> Unit,
                        library: () -> Unit) {
    val bytes by produceState<Long?>(null, revision) { value = app.backupSizeEstimate() }
    val progress by app.backupProgress.collectAsStateWithLifecycle()
    val result by app.backupRestoreResult.collectAsStateWithLifecycle()
    LaunchedEffect(operation?.id) {
        if (operation != null && !operation.isBackup()) app.notice(NoticeKind.Info, R.string.backup_busy)
    }
    BackupCards(recordings, bytes, operation, progress, result, save, restore, cancel = { app.cancelBackup() }, library)
}

@Composable
internal fun BackupCards(recordings: Int, bytes: Long?, operation: Operation?, progress: BackupProgress?, result: BackupResult?,
                         save: () -> Unit, restore: () -> Unit, cancel: () -> Unit, library: () -> Unit) {
    val still by produceState(true) { value = motionOff() }
    val saving = operation?.kind == BACKUP_SAVE
    val restoring = operation?.kind == BACKUP_RESTORE
    val canCancel = operation?.pausing != true && progress?.step != BackupStep.Finishing
    val idle = operation == null
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val context = LocalContext.current
    val estimate = bytes?.let { stringResource(R.string.backup_estimate, Formatter.formatShortFileSize(context, it)) }
    SettingsColumn {
        SettingsGroup(stringResource(R.string.backup_from_here)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                BackupCardTitle(stringResource(R.string.backup_save_title))
                Text(stringResource(R.string.backup_save_detail), style = MaterialTheme.typography.bodyLarge, color = muted)
                Spacer(Modifier.height(12.dp))
                val count = pluralStringResource(R.plurals.backup_recordings, recordings, recordings)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
                    Column(Modifier.backupLayer(!saving, still)) {
                        BackupMeterRow(count, estimate)
                        Spacer(Modifier.height(4.dp))
                    }
                    BackupMeter(Modifier.backupLayer(saving, still), operation.takeIf { saving }, progress.takeIf { saving }, still, saving = true, total = recordings)
                }
                Spacer(Modifier.height(8.dp))
                if (saving) BackupButton(R.string.cancel, canCancel, filled = false, action = cancel)
                else BackupButton(R.string.backup_save, idle && recordings > 0, filled = true, action = save)
                Spacer(Modifier.height(14.dp))
                Text(stringResource(R.string.backup_privacy), color = muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
        SettingsGroup(stringResource(R.string.backup_other_phone)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (result != null && !restoring) {
                    BackupCardTitle(stringResource(R.string.backup_restored_title))
                    Text(restoreDetails(result), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyLarge, color = muted)
                    Spacer(Modifier.height(16.dp))
                    BackupButton(R.string.backup_go_library, idle, filled = false, action = library)
                } else {
                    BackupCardTitle(stringResource(R.string.backup_restore_title))
                    // The explanation and the meter use the same space; the button stays put while work starts or stops.
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
                        Text(stringResource(R.string.backup_restore_detail), Modifier.backupLayer(!restoring, still),
                            color = muted, style = MaterialTheme.typography.bodyLarge)
                        BackupMeter(Modifier.backupLayer(restoring, still), operation.takeIf { restoring }, progress.takeIf { restoring }, still, saving = false)
                    }
                    Spacer(Modifier.height(16.dp))
                    if (restoring) BackupButton(R.string.cancel, canCancel, filled = false, action = cancel)
                    else BackupButton(R.string.backup_choose, idle, filled = false, action = restore)
                }
            }
        }
    }
}

@Composable
private fun BackupCardTitle(title: String) {
    Text(title, Modifier.padding(bottom = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun BackupButton(@androidx.annotation.StringRes label: Int, enabled: Boolean, filled: Boolean, action: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    val text: @Composable RowScope.() -> Unit = {
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
    if (filled) Button(action, modifier, enabled = enabled, colors = cobaltButton(), content = text)
    else OutlinedButton(action, modifier, enabled = enabled, content = text)
}

/** Measure both layers even at large text sizes, but expose only the current one to accessibility. */
@Composable
private fun Modifier.backupLayer(visible: Boolean, still: Boolean): Modifier {
    val alpha by animateFloatAsState(if (visible) 1f else 0f, if (still) snap() else tween(180), label = "Backup layer")
    return alpha(alpha).then(if (visible) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() })
}

@Composable
private fun BackupMeter(modifier: Modifier, operation: Operation?, progress: BackupProgress?, still: Boolean, saving: Boolean, total: Int = 0) {
    val locale = LocalConfiguration.current.locales[0]
    val percent = remember(locale) { NumberFormat.getPercentInstance(locale) }
    val fraction = progress?.fraction
    val position = progress?.position
    val label = when {
        operation?.pausing == true -> operation.message
        position != null -> stringResource(if (saving) R.string.backup_saving_count else R.string.backup_restoring_count, position.current, position.total)
        saving && total > 0 -> stringResource(R.string.backup_saving_count, 1, total)
        else -> stringResource(R.string.backup_reading)
    }
    // Reserve room for the longest count on phones where the row wraps. Shorter counts cannot move the button.
    val max = position?.total ?: total
    val longest = if (max > 0) stringResource(if (saving) R.string.backup_saving_count else R.string.backup_restoring_count, max, max) else label
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
            BackupMeterRow(longest, percent.format(1), Modifier.alpha(0f).clearAndSetSemantics { hideFromAccessibility() })
            BackupMeterRow(label, fraction?.let(percent::format), Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite })
        }
        val bar = Modifier.fillMaxWidth().height(4.dp).clearAndSetSemantics { hideFromAccessibility() }
        if (operation == null) Spacer(bar)
        else if (fraction == null && !still) LinearProgressIndicator(bar)
        else LinearProgressIndicator(progress = { fraction ?: 0f }, modifier = bar)
    }
}

@Composable
private fun BackupMeterRow(label: String, detail: String?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (detail != null) Text(detail, Modifier.weight(.6f, fill = false), color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = plexMono, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
    }
}

@Composable
private fun restoreDetails(result: BackupResult): String {
    if (result.added == 0 && result.skipped == 0) return stringResource(R.string.backup_restored_empty)
    val added = if (result.added == 0) stringResource(R.string.backup_added_none)
        else pluralStringResource(R.plurals.backup_added, result.added, result.added)
    if (result.skipped == 0) return added
    return stringResource(R.string.backup_counts, added, pluralStringResource(R.plurals.backup_skipped, result.skipped, result.skipped))
}
