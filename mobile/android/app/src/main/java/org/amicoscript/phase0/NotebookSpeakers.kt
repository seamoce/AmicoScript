package org.amicoscript.phase0

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import android.text.format.Formatter
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal fun SpeakerLabels.displayName(context: Context, voice: String): String = when (val name = names[voice]) {
    "" -> context.getString(R.string.speaker_me)
    null -> context.getString(R.string.speaker_number, voices.indexOf(voice) + 1)
    else -> name
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PeopleChips(people: List<String>, change: (List<String>) -> Unit, enabled: Boolean) {
    var adding by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val me = stringResource(R.string.speaker_me)
    Surface(Modifier.fillMaxWidth(), shape = cardShape, color = colors.surfaceContainerLow) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.speaker_people), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                    Surface(shape = chipShape, color = colors.primaryContainer) {
                        Text(me, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
                    }
                }
                for (person in people) {
                    val remove = stringResource(R.string.speaker_remove_person, person)
                    InputChip(selected = true, onClick = { change(people - person) }, enabled = enabled,
                        label = { Text(person, maxLines = 1, overflow = TextOverflow.Ellipsis) }, trailingIcon = { NotebookIcon(Glyph.Clear) },
                        colors = InputChipDefaults.inputChipColors(selectedContainerColor = colors.primaryContainer),
                        modifier = Modifier.semantics { contentDescription = remove })
                }
                AssistChip(onClick = { adding = true }, enabled = enabled, label = { Text(stringResource(R.string.speaker_add_chip)) })
            }
            Text(stringResource(R.string.speaker_people_hint), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (adding) SpeakerNameDialog(R.string.speaker_add_name, "", { adding = false }) { name ->
        if (name !in people && name != me) change(people + name)
        adding = false
    }
}

@Composable
internal fun SpeakerNameDialog(title: Int, initial: String, close: () -> Unit, error: String? = null, save: (String) -> Unit) {
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    fun trimmed() = name.text.trim().replace(Regex("\\s+"), " ").take(80)
    fun submit() { trimmed().let { if (it.isNotEmpty()) save(it) } }
    TextEntrySheet(stringResource(title), close, stringResource(if (title == R.string.speaker_add_name) R.string.speaker_add else R.string.save),
        trimmed().isNotEmpty(), ::submit, error = error) { place ->
        NotebookTextField(name, { name = it }, stringResource(R.string.speaker_name), place, capitalization = KeyboardCapitalization.Words, done = ::submit)
    }
}

/** [separate] explains itself first when the model is not here yet. */
internal data class ReaderSpeakerActions(val labels: SpeakerLabels?, val people: List<String>, val modelReady: Boolean, val separate: () -> Unit)

/** Until it is [answered] once, for people who said that others were there. */
internal fun showVoicesInvite(run: Run?, hasSpeech: Boolean, labels: SpeakerLabels?, people: List<String>, answered: Boolean) =
    !answered && run?.done == true && hasSpeech && labels == null && people.isNotEmpty()

/** Asked from a transcript, and answered there: first the [asking] sheet, then the [downloading] scene over the same text. */
internal class VoicesRequest(askingState: MutableState<String?>, downloadingState: MutableState<String?>) {
    /** The recording whose sheet is open. */
    var asking by askingState
        private set
    /** The recording to separate as soon as the model is here, while the person waits. */
    var downloading by downloadingState
        private set
    val open get() = asking != null || downloading != null

    fun ask(clip: String) { asking = clip }
    fun download(clip: String) { asking = null; downloading = clip }
    fun close() { asking = null; downloading = null }
}

@Composable
internal fun rememberVoicesRequest(): VoicesRequest {
    val asking = rememberSaveable { mutableStateOf<String?>(null) }
    val downloading = rememberSaveable { mutableStateOf<String?>(null) }
    return remember { VoicesRequest(asking, downloading) }
}

/** What it does, how long it takes and how much it weighs, before anything is downloaded. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoicesSheet(modelBytes: Long, waitingForAnother: Boolean, close: () -> Unit, download: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface, scrimColor = colors.scrim.copy(alpha = .32f), shape = sheetShape) {
        SheetBars()
        // Only the words scroll, so the buttons stay in reach with large text and in landscape.
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            Text(stringResource(R.string.speaker_separate), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.voices_detail), Modifier.padding(top = 4.dp, bottom = 20.dp), style = MaterialTheme.typography.bodyLarge)
            Column(Modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceContainerLow)) {
                VoicesFact(R.string.voices_time, stringResource(R.string.voices_time_detail))
                SettingsRule()
                VoicesFact(R.string.voices_limit, stringResource(R.string.voices_limit_detail))
                SettingsRule()
                VoicesFact(R.string.voices_model, stringResource(R.string.voices_model_detail, Formatter.formatShortFileSize(LocalContext.current, modelBytes)))
            }
            if (waitingForAnother) Text(stringResource(R.string.voices_other_download), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        val wide = phoneLandscape()
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = if (wide) 12.dp else 20.dp, bottom = if (wide) 8.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val later: @Composable (Modifier) -> Unit = { TextButton(onClick = close, modifier = it.heightIn(min = 48.dp)) { Text(stringResource(R.string.not_now)) } }
            val start: @Composable (Modifier) -> Unit = {
                Button(onClick = download, enabled = !waitingForAnother, modifier = it.mainButton(), colors = cobaltButton()) {
                    Text(stringResource(R.string.voices_download))
                }
            }
            if (wide) SideBySide { later(Modifier); start(Modifier) }
            else { start(Modifier.fillMaxWidth()); later(Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun VoicesFact(@StringRes title: Int, detail: String) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) { }) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
    Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private data class IdentityRequest(val voice: String, val rememberVoice: Boolean)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ReviewSpeakers(initial: SpeakerLabels, people: List<String>, lines: List<Line>, close: () -> Unit,
                            playing: String?, sample: (VoiceTurn?) -> Unit, save: suspend (SpeakerLabels) -> Boolean,
                            identity: LocalVoiceIdentity?, clip: Clip, enabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var draft by remember { mutableStateOf(initial) }
    var custom by rememberSaveable { mutableStateOf<String?>(null) }
    var merging by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf<IdentityRequest?>(null) }
    var identityResult by remember { mutableStateOf<Pair<String, LocalVoiceIdentity.Result>?>(null) }
    var comparing by remember { mutableStateOf(false) }
    val interactive = !saving && !comparing
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = { if (!saving && !comparing) close() }, containerColor = colors.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = sheetShape) {
        SheetBars()
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(stringResource(R.string.speaker_who), style = MaterialTheme.typography.headlineSmall)
                Text(pluralStringResource(R.plurals.speaker_explain, draft.voices.size, draft.voices.size), color = colors.onSurfaceVariant)
                if (identity != null) Text(stringResource(R.string.identity_review_hint),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            itemsIndexed(draft.voices, key = { _, voice -> voice }) { index, voice ->
                val turn = remember(draft.turns, voice) { draft.sample(voice) }
                val label = selectedVoiceLabel(draft, voice)
                val choices = (listOf("") + people + listOfNotNull(draft.names[voice])).distinct()
                Surface(Modifier.fillMaxWidth(), shape = cardShape, color = colors.surfaceContainerLow) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val touch = remember { MutableInteractionSource() }
                            FilledTonalIconButton(interactionSource = touch, onClick = { sample(if (playing == voice) null else turn) }, enabled = turn != null && interactive,
                                modifier = Modifier.size(48.dp)) {
                                val description = stringResource(if (playing == voice) R.string.pause else R.string.speaker_play)
                                Box(Modifier.semantics { contentDescription = description }) { NotebookIcon(if (playing == voice) Glyph.Pause else Glyph.Play, Modifier.iconTouch(Glyph.Play, touch)) }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.speaker_share, index + 1, draft.percent(voice)), style = MaterialTheme.typography.titleSmall)
                                val quote = remember(turn, lines) { turn?.let { draft.quote(it, lines) } }
                                if (quote != null) Text(stringResource(R.string.speaker_sample_quote, quote), maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                                else if (turn == null) Text(stringResource(R.string.speaker_no_sample), color = colors.onSurfaceVariant)
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (choice in choices) {
                                val chosen = draft.names[voice] == choice
                                FilterChip(selected = chosen, onClick = { identityResult = null; draft = draft.name(voice, choice) }, enabled = interactive,
                                    label = { Text(if (chosen) label else if (choice.isEmpty()) stringResource(R.string.speaker_me) else choice,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    leadingIcon = if (chosen) ({ NotebookIcon(Glyph.Check) }) else null,
                                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = cobalt,
                                        selectedLabelColor = Color.White, selectedLeadingIconColor = Color.White))
                            }
                            AssistChip(onClick = { custom = voice }, enabled = interactive, label = { Text(stringResource(R.string.speaker_other)) })
                        }
                        if (identity != null && voice !in draft.merged && turn != null) {
                            when (draft.names[voice]) {
                                null -> TextButton(enabled = enabled && interactive, onClick = { consent = IdentityRequest(voice, false) }) {
                                    Text(stringResource(R.string.identity_compare))
                                }
                                "" -> Unit // Require a typed name for a reusable profile; “Me” is a recording-local label.
                                else -> TextButton(enabled = enabled && interactive, onClick = { consent = IdentityRequest(voice, true) }) {
                                    Text(stringResource(R.string.identity_remember))
                                }
                            }
                            val result = identityResult?.takeIf { it.first == voice }?.second
                            when (result) {
                                LocalVoiceIdentity.Result.Failed -> Text(stringResource(R.string.identity_failed), color = colors.error)
                                LocalVoiceIdentity.Result.Neutral -> Text(stringResource(R.string.identity_no_match))
                                LocalVoiceIdentity.Result.Remembered -> Text(stringResource(R.string.identity_remembered))
                                is LocalVoiceIdentity.Result.Suggested -> {
                                    val accepted = draft.acceptIdentity(voice, result.profile)
                                    if (accepted !== draft) {
                                        Text(stringResource(R.string.identity_suggestion, result.profile.name))
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TextButton(enabled = interactive, onClick = { draft = accepted; identityResult = null }) {
                                                Text(stringResource(R.string.identity_accept))
                                            }
                                            TextButton(enabled = interactive, onClick = { identityResult = null }) {
                                                Text(stringResource(R.string.identity_ignore))
                                            }
                                        }
                                    }
                                }
                                null -> Unit
                            }
                        }
                    }
                }
            }
            if (draft.voices.size > 1) item {
                FilledTonalButton(onClick = { source = null; merging = true }, enabled = interactive, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.speaker_merge))
                }
            }
            item { Text(stringResource(R.string.speaker_caveat), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp)) {
            if (failed) Text(stringResource(R.string.speaker_save_failed), color = colors.error)
            if (comparing) Text(stringResource(R.string.identity_working))
            Button(onClick = {
                saving = true
                scope.launch {
                    if (save(draft.copy(confirmed = true))) close() else { failed = true; saving = false }
                }
            }, enabled = interactive, colors = cobaltButton(), modifier = Modifier.fillMaxWidth().mainButton()) {
                Text(stringResource(R.string.speaker_use_names))
            }
            TextButton(onClick = close, enabled = interactive, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.later)) }
        }
    }
    if (identity != null) consent?.let { action ->
        AlertDialog(onDismissRequest = { consent = null }, title = {
            Text(stringResource(if (action.rememberVoice) R.string.identity_remember else R.string.identity_compare))
        }, text = {
            Text(if (action.rememberVoice) stringResource(R.string.identity_enroll_consent, draft.names[action.voice].orEmpty())
                else stringResource(R.string.identity_compare_consent))
        }, confirmButton = {
            TextButton(enabled = enabled, onClick = {
                consent = null
                sample(null)
                identityResult = null
                comparing = true
                scope.launch {
                    try {
                        val result = if (action.rememberVoice) identity.remember(clip, draft, action.voice)
                            else identity.compare(clip, draft, action.voice)
                        identityResult = action.voice to result
                    } finally { comparing = false }
                }
            }) { Text(stringResource(if (action.rememberVoice) R.string.identity_confirm_enroll else R.string.identity_confirm_compare)) }
        }, dismissButton = { TextButton(onClick = { consent = null }) { Text(stringResource(R.string.cancel)) } })
    }
    custom?.let { voice ->
        val me = stringResource(R.string.speaker_me)
        SpeakerNameDialog(R.string.speaker_other, draft.names[voice].orEmpty(), { custom = null }) { name ->
            identityResult = null
            draft = draft.name(voice, if (name == me) "" else name)
            custom = null
        }
    }
    if (merging) {
        val first = source
        AlertDialog(onDismissRequest = { merging = false }, title = {
            Text(stringResource(if (first == null) R.string.speaker_merge_source else R.string.speaker_merge_target))
        }, text = {
            LazyColumn(Modifier.heightIn(max = 300.dp).selectableGroup()) {
                itemsIndexed(draft.voices.filter { it != first }) { _, candidate ->
                    VoiceChoice(draft.displayName(context, candidate), selected = false) {
                        if (first == null) source = candidate
                        else { sample(null); identityResult = null; draft = draft.merge(first, candidate); merging = false }
                    }
                }
            }
        }, confirmButton = {}, dismissButton = { TextButton(onClick = { merging = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

/** One voice in a dialog. Choosing it is the answer, so there is nothing to confirm. */
@Composable
internal fun VoiceChoice(name: String, selected: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(rowShape).selectable(selected, role = Role.RadioButton, onClick = choose).heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        RadioButton(selected = selected, onClick = null)
        Text(name, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable private fun selectedVoiceLabel(labels: SpeakerLabels, voice: String): String = labels.displayName(LocalContext.current, voice)
