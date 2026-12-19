package org.amicoscript.phase0

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun TitleField(value: TextFieldValue, modifier: Modifier = Modifier, done: () -> Unit, change: (TextFieldValue) -> Unit) {
    OutlinedTextField(value, change, modifier.fillMaxWidth(), label = { Text(stringResource(R.string.title)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { done() }))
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
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun canSave() = title.text.isNotBlank() && !saving // Read state when called, not when composed.
    fun save() {
        if (!canSave()) return
        if (title.text.trim() == current) return close() // Keep an automatic title automatic.
        saving = true
        app.main.launch {
            if (app.rename(clip.id, title.text)) close() else { saving = false; failed = true }
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.rename)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TitleField(title, Modifier.focusRequester(focus), done = { save() }) { title = it }
                if (failed) Text(stringResource(R.string.rename_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { save() }, enabled = canSave()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } })
}
