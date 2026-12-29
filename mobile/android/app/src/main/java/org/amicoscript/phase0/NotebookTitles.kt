package org.amicoscript.phase0

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.launch

@Composable
internal fun TitleField(value: TextFieldValue, modifier: Modifier = Modifier, done: () -> Unit, change: (TextFieldValue) -> Unit) {
    NotebookTextField(value, change, stringResource(R.string.title), modifier.fillMaxWidth(), done = done)
}

@Composable
internal fun RenameDialog(app: PhaseApp, clip: Clip, suggested: String? = null, close: () -> Unit) {
    val current = recordingTitle(clip)
    val initial = suggested ?: current
    var title by rememberSaveable(clip.id, initial, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
    }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun canSave() = title.text.isNotBlank() && !saving // Read state when called, not when composed.
    fun save() {
        if (!canSave()) return
        if (title.text.trim() == current) return close() // Keep an automatic title automatic.
        saving = true
        app.main.launch {
            if (app.rename(clip.id, title.text)) close() else { saving = false; failed = true }
        }
    }
    TextEntrySheet(stringResource(R.string.rename), close, stringResource(R.string.save), canSave(), ::save,
        error = if (failed) stringResource(R.string.rename_failed) else null) { place ->
        TitleField(title, place, done = { save() }) { title = it }
    }
}
