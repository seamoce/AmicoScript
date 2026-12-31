package org.amicoscript.phase0

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal class RetranscribeRequest(clipState: MutableState<String?>, modelState: MutableState<String?>,
                                   languageState: MutableState<String?>) {
    var clip by clipState
        private set
    var model by modelState
        private set
    var language by languageState
        private set

    fun open(clipID: String, modelID: String?) { clip = clipID; model = modelID; language = null }
    fun close() { clip = null; model = null; language = null }
    fun chooseModel(modelID: String) { model = modelID; chooseLanguage(language) }
    fun chooseLanguage(code: String?) { language = spokenLanguageFor(model, code) }
}

@Composable
internal fun rememberRetranscribeRequest(): RetranscribeRequest {
    val clip = rememberSaveable { mutableStateOf<String?>(null) }
    val model = rememberSaveable { mutableStateOf<String?>(null) }
    val language = rememberSaveable { mutableStateOf<String?>(null) }
    return remember { RetranscribeRequest(clip, model, language) }
}

internal class ReaderInvite(val title: String, val detail: String, val action: String, val refusal: String, val accept: () -> Unit, val dismiss: () -> Unit)

/** Until it is [answered] once, for people who have not made a second version of this transcript. */
internal fun showModelInvite(run: Run?, versions: Int, hasSpeech: Boolean, models: List<String>, answered: Boolean) =
    !answered && run != null && !run.isExample && run.done && hasSpeech && versions == 1 && models.any { it != run.model }

/** An invite comes after the last line, where it moves nothing and the text has been read. A notice about the text comes before it. */
@Composable
internal fun ReaderInviteCard(invite: ReaderInvite, enabled: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceContainerLow).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
        Text(invite.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
        Text(invite.detail, Modifier.padding(top = 4.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        FilledTonalButton(onClick = invite.accept, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.primaryContainer, contentColor = colors.primary)) { Text(invite.action) }
        TextButton(onClick = invite.dismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(invite.refusal) }
    }
}

internal fun showRetranscribe(place: Place, repeatOpen: Boolean) = place == Place.Reader && repeatOpen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RetranscribeSheet(clip: Clip, models: List<Model>, candidate: Model?, ready: Set<String>, pace: TranscriptionPace?, enabled: Boolean,
                               language: String?, chooseLanguage: (String?) -> Unit, close: () -> Unit, select: (Model) -> Unit,
                               transcribe: (Model) -> Unit, download: (Model) -> Unit, install: (Model) -> Unit, /** It goes in line. */ waits: Boolean) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface, scrimColor = colors.scrim.copy(alpha = .32f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        SheetBars()
        RetranscribeChoices(clip, models, candidate, ready, pace, enabled, language, chooseLanguage, close, select, transcribe, download, install, waits)
    }
}

/** What the sheet holds. The guide shows the same over an example. */
@Composable
private fun RetranscribeChoices(clip: Clip, models: List<Model>, candidate: Model?, ready: Set<String>, pace: TranscriptionPace?, enabled: Boolean,
                                 language: String?, chooseLanguage: (String?) -> Unit, close: () -> Unit, select: (Model) -> Unit,
                                 transcribe: (Model) -> Unit, download: (Model) -> Unit, install: (Model) -> Unit, waits: Boolean) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val installed = candidate?.id in ready
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.transcribe_again), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        Text(recordingTitle(clip), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.keep_transcription_versions), color = colors.onSurfaceVariant)
        Column(Modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceContainerLow).selectableGroup()) {
            models.forEachIndexed { index, model ->
                if (index > 0) SettingsRule()
                val isReady = model.id in ready
                val selected = model.id == candidate?.id
                Row(Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = { select(model) })
                    .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RadioButton(selected, onClick = null, enabled = enabled)
                    Column(Modifier.weight(1f)) {
                        Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                        model.guide?.let {
                            Text(stringResource(it.useCase), style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(it.limit), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        Text(stringResource(if (isReady) R.string.model_ready else R.string.model_missing),
                            style = MaterialTheme.typography.bodyMedium, color = if (isReady) colors.primary else colors.onSurfaceVariant)
                        if (!isReady) Text(stringResource(R.string.model_pack_size, Formatter.formatFileSize(context, model.bytes)),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
        SpokenLanguageChoice(candidate, language, enabled, chooseLanguage)
        if (installed) TranscriptionEstimate(pace, clip.duration)
        Button(enabled = enabled && candidate != null, onClick = {
            candidate?.let { if (installed) transcribe(it) else download(it) }
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = cobaltButton()) {
            Text(when {
                installed -> stringResource(if (waits) R.string.queue_add else R.string.transcribe)
                candidate != null -> stringResource(R.string.download_model_named, candidate.displayName)
                else -> stringResource(R.string.choose_model)
            })
        }
        if (candidate != null && !installed) TextButton(enabled = enabled, onClick = { install(candidate) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.model_install)) }
        FilledTonalButton(onClick = close, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(R.string.cancel))
        }
    }
}

@Composable
internal fun TranscriptionEstimate(pace: TranscriptionPace?, remainingSeconds: Double) {
    val estimate = pace?.estimate(remainingSeconds)
    Text(if (estimate == null) stringResource(R.string.asr_estimate_unavailable)
        else stringResource(R.string.asr_estimate, notebookTime(estimate)),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
