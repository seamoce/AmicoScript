package org.amicoscript.phase0

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** What the library shows of an import. A null [fraction] has no number, only a bar that moves. */
internal data class ImportRow(val title: String, @get:StringRes val step: Int, val fraction: Float?, val cancelable: Boolean)

/** Null once the recording has a row of its own among [listed]. */
internal fun ImportProgress.row(listed: Collection<String> = emptyList()): ImportRow? = if (clip != null && clip in listed) null else ImportRow(audioTitle(name), when {
    canceling -> R.string.import_canceling
    phase is ImportPhase.Copying -> R.string.import_copying
    phase is ImportPhase.Preparing -> R.string.import_preparing
    else -> R.string.import_finishing
}, fraction, cancelable = !canceling && clip == null)

/** Not a recording yet: nothing here opens, selects or swipes. TalkBack reads it as one item, and only when asked. */
@Composable
internal fun ImportingRow(row: ImportRow, cancel: () -> Unit) {
    WorkRow(row.title, stringResource(row.step), row.fraction, row.fraction, R.string.import_cancel, row.cancelable, cancel)
}

/** Work under way where its result will be, with its cancel apart. Without a [title], what it is doing takes that place. */
@Composable
internal fun WorkRow(title: String?, label: String, fraction: Float?, percent: Float?, @StringRes cancelLabel: Int, cancelable: Boolean, cancel: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.semantics(mergeDescendants = true) { }.padding(start = 16.dp, end = 16.dp, bottom = 15.dp)) {
            // As tall as the button beside it.
            Box(Modifier.heightIn(min = 48.dp).padding(end = 44.dp, top = 12.dp, bottom = 4.dp), contentAlignment = Alignment.CenterStart) {
                if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                else Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            WorkProgress(label.takeIf { title != null }, fraction, percent)
        }
        Box(Modifier.align(Alignment.TopEnd).padding(end = 4.dp)) { NotebookIconButton(Glyph.Clear, cancelLabel, cancelable, cancel) }
    }
}
