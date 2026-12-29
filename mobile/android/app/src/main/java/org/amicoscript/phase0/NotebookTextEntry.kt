package org.amicoscript.phase0

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

private fun entryKeyboard(multiline: Boolean, capitalization: KeyboardCapitalization) =
    KeyboardOptions(capitalization = capitalization, imeAction = if (multiline) ImeAction.Default else ImeAction.Done)

/** The one text box of the app. A single line ends with Done; more lines keep Enter. */
@Composable
internal fun NotebookTextField(value: TextFieldValue, change: (TextFieldValue) -> Unit, label: String?, modifier: Modifier = Modifier,
                               multiline: Boolean = false, capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
                               minLines: Int = 1, maxLines: Int = if (multiline) Int.MAX_VALUE else 1, textStyle: TextStyle = LocalTextStyle.current,
                               colors: TextFieldColors = OutlinedTextFieldDefaults.colors(), done: () -> Unit = {}) {
    OutlinedTextField(value, change, modifier, textStyle = textStyle, label = label?.let { { Text(it) } }, singleLine = !multiline,
        minLines = minLines, maxLines = maxLines, shape = cardShape, colors = colors,
        keyboardOptions = entryKeyboard(multiline, capitalization), keyboardActions = KeyboardActions(onDone = { done() }))
}

@Composable
internal fun NotebookTextField(value: String, change: (String) -> Unit, label: String, modifier: Modifier = Modifier,
                               capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences, done: () -> Unit = {}) {
    OutlinedTextField(value, change, modifier, label = { Text(label) }, singleLine = true, shape = cardShape,
        keyboardOptions = entryKeyboard(false, capitalization), keyboardActions = KeyboardActions(onDone = { done() }))
}

/**
 * A focused field, its error and one button. [field] must use the modifier it is given.
 * On a phone on its side the button sits beside the field, so the keyboard hides neither.
 */
@Composable
internal fun TextEntryBody(action: String, enabled: Boolean, act: () -> Unit, modifier: Modifier = Modifier, error: String? = null,
                           extra: (@Composable () -> Unit)? = null, field: @Composable (Modifier) -> Unit) {
    val landscape = phoneLandscape()
    val focus = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    LaunchedEffect(Unit) {
        snapshotFlow { window.isWindowFocused }.first { it } // A new sheet cannot open the keyboard before this.
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
    val button: @Composable (Modifier) -> Unit = { place ->
        Button(onClick = act, enabled = enabled, colors = cobaltButton(), modifier = place.heightIn(min = 52.dp)) { Text(action) }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                field(Modifier.fillMaxWidth().focusRequester(focus))
                if (error != null) Text(error, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                if (landscape) extra?.invoke()
            }
            if (landscape) button(Modifier.padding(top = 10.dp)) // Level with the box, under its floating label.
        }
        if (!landscape) {
            button(Modifier.fillMaxWidth())
            extra?.invoke()
        }
    }
}

/** A shorter handle on a phone on its side, where every line counts above the keyboard. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntryHandle() {
    BottomSheetDefaults.DragHandle(if (!phoneLandscape()) Modifier else Modifier.layout { measurable, constraints ->
        val handle = measurable.measure(constraints)
        val height = 20.dp.roundToPx()
        layout(handle.width, height) { handle.place(0, (height - handle.height) / 2) }
    })
}

@Composable
internal fun EntryHeader(title: String, close: () -> Unit, caption: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            if (caption != null) Text(caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        NotebookIconButton(Glyph.Clear, R.string.close, onClick = close)
    }
}

/** Title, X, one field and one button, in a sheet. [close] dismisses only this sheet, also above another one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TextEntrySheet(title: String, close: () -> Unit, action: String, enabled: Boolean, act: () -> Unit, caption: String? = null,
                            error: String? = null, extra: (@Composable () -> Unit)? = null, field: @Composable (Modifier) -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), dragHandle = { EntryHandle() }) {
        SheetBars()
        Column(Modifier.fillMaxWidth().imePadding()) {
            EntryHeader(title, close, caption)
            TextEntryBody(action, enabled, act, Modifier.weight(1f, fill = false)
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = if (phoneLandscape()) 12.dp else 24.dp), error, extra, field)
        }
    }
}
