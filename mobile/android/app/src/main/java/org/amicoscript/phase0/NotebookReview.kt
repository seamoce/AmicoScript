package org.amicoscript.phase0

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal fun showSaveReview(review: Review, busy: Boolean, modelsOpen: Boolean, page: SettingsPage?, raised: Boolean) =
    !busy && !modelsOpen && page == null && (review != Review.Recorded || raised)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SaveReviewSheet(app: PhaseApp, clip: Clip, organization: LibraryOrganization, savedPeople: List<String>?,
                             review: Review, close: () -> Unit, ready: Boolean, /** It goes in line. */ waits: Boolean, arriving: Boolean, pace: TranscriptionPace?, remaining: Double, transcribe: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val current = recordingTitle(clip)
    var title by rememberSaveable(clip.id, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(current, TextRange(current.length))) }
    var people by rememberSaveable(clip.id) { mutableStateOf(ArrayList(savedPeople.orEmpty())) }
    var peopleEdited by rememberSaveable(clip.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Read state when called: the sheet can hold a callback from an earlier composition.
    fun canSave() = title.text.isNotBlank() && !saving
    fun saveThen(next: () -> Unit, dismissing: Boolean = false) {
        if (saving || (!dismissing && !canSave())) return
        saving = true
        app.main.launch {
            val keepPeople = peopleEdited || review == Review.Recorded
            val peopleOk = !keepPeople || app.savePeople(clip.id, people.toList())
            // An untouched title stays automatic. An empty field cannot erase an existing title.
            val titleOk = title.text.isBlank() || title.text.trim() == current || app.rename(clip.id, title.text)
            saving = false
            if (peopleOk && titleOk) next() else failed = true
        }
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { saveThen(close, dismissing = true) }, sheetState = sheet, containerColor = colors.surface, scrimColor = if (review == Review.Recorded) Color.Transparent else colors.scrim.copy(alpha = .32f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        val barHeight = WindowInsets.statusBars.getTop(LocalDensity.current)
        // A tall sheet, or one lifted by the keyboard, covers the blue behind the status bar.
        val covered by remember(barHeight) { derivedStateOf { runCatching { sheet.requireOffset() }.getOrDefault(Float.MAX_VALUE) < barHeight / 2f } }
        SheetBars(blueTop = review == Review.Recorded && !covered)
        val details: @Composable () -> Unit = {
            val heading = when (review) {
                Review.Imported -> R.string.new_transcription
                Review.Shared -> R.string.shared_audio
                Review.Recorded -> R.string.recording_saved
            }
            Text(stringResource(heading), style = MaterialTheme.typography.headlineSmall)
            if (review == Review.Recorded) Text(stringResource(R.string.speaker_audio_safe), color = colors.onSurfaceVariant)
            if (review != Review.Recorded) Surface(color = colors.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompositionLocalProvider(LocalContentColor provides colors.primary) { NotebookIcon(Glyph.Audio) }
                    Text(clip.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(notebookTime(clip.duration), fontFamily = plexMono, color = colors.onSurfaceVariant)
                }
            }
            val keyboard = LocalSoftwareKeyboardController.current
            TitleField(title, done = { keyboard?.hide() }) { title = it }
            if (failed) Text(stringResource(R.string.speaker_save_failed), color = colors.error)
            FolderMenu(app, clip, organization)
            TagCard(app, clip, organization)
            PeopleChips(people, { people = ArrayList(it); peopleEdited = true }, enabled = !saving)
            if (review != Review.Recorded) Text(stringResource(R.string.saved_on_phone), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        val actions: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ready) pace?.estimate(remaining)?.let {
                    Text(stringResource(R.string.asr_estimate_short, notebookTime(it)), Modifier.fillMaxWidth(), color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
                SideBySide {
                    FilledTonalButton(onClick = { saveThen(close) }, enabled = canSave(), modifier = Modifier.heightIn(min = 52.dp)) {
                        Text(stringResource(R.string.not_now))
                    }
                    Button(onClick = { saveThen(transcribe) }, enabled = canSave(), modifier = Modifier.heightIn(min = 52.dp), colors = cobaltButton()) {
                        Text(stringResource(if (ready && waits) R.string.queue_add else if (ready) R.string.transcribe else if (arriving) R.string.summary_model_arriving else R.string.choose_model))
                    }
                }
            }
        }
        // On its side the phone is too short for one column: the buttons would start below the edge.
        if (phoneLandscape()) Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1.2f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { details() }
            actions(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp))
        } else Column(Modifier.fillMaxWidth()) {
            // The buttons stay in reach; only the details scroll.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) { details() }
            HorizontalDivider(color = colors.outlineVariant)
            actions(Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 16.dp))
        }
    }
}
