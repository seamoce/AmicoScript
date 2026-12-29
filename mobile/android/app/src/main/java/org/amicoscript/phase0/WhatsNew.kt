package org.amicoscript.phase0

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal class ReleasePoint(val glyph: Glyph, @get:StringRes val title: Int, @get:StringRes val detail: Int)
internal class ReleaseNotes(val versionCode: Int, val versionName: String, val points: List<ReleasePoint>)

private val releaseNotes = listOf(
    ReleaseNotes(27, "0.27", listOf(
        ReleasePoint(Glyph.Edit, R.string.whats_new_27_report, R.string.whats_new_27_report_detail),
        ReleasePoint(Glyph.Lock, R.string.whats_new_27_choice, R.string.whats_new_27_choice_detail))),
    ReleaseNotes(26, "0.26", listOf(
        ReleasePoint(Glyph.Pinch, R.string.whats_new_26_zoom, R.string.whats_new_26_zoom_detail),
        ReleasePoint(Glyph.Edit, R.string.whats_new_26_swipe, R.string.whats_new_26_swipe_detail),
        ReleasePoint(Glyph.List, R.string.whats_new_26_minutes, R.string.whats_new_26_minutes_detail),
        ReleasePoint(Glyph.Text, R.string.whats_new_26_language, R.string.whats_new_26_language_detail))),
    ReleaseNotes(25, "0.25", listOf(
        ReleasePoint(Glyph.Import, R.string.whats_new_25_download, R.string.whats_new_25_download_detail),
        ReleasePoint(Glyph.Wave, R.string.whats_new_25_record, R.string.whats_new_25_record_detail),
        ReleasePoint(Glyph.Check, R.string.whats_new_25_wifi, R.string.whats_new_25_wifi_detail))),
    ReleaseNotes(24, "0.24", listOf(
        ReleasePoint(Glyph.Text, R.string.whats_new_24_full, R.string.whats_new_24_full_detail),
        ReleasePoint(Glyph.Wave, R.string.whats_new_24_model, R.string.whats_new_24_model_detail),
        ReleasePoint(Glyph.Back, R.string.whats_new_24_back, R.string.whats_new_24_back_detail))),
    ReleaseNotes(23, "0.23", listOf(
        ReleasePoint(Glyph.Wave, R.string.whats_new_23_models, R.string.whats_new_23_models_detail),
        ReleasePoint(Glyph.Check, R.string.whats_new_23_selection, R.string.whats_new_23_selection_detail),
        ReleasePoint(Glyph.Pause, R.string.whats_new_23_recorder, R.string.whats_new_23_recorder_detail))),
)

/** The only notes the app can show at [version]: the latest, never a later version's. */
internal fun notesFor(version: Int): ReleaseNotes? = releaseNotes.filter { it.versionCode <= version }.maxByOrNull { it.versionCode }

/** The notes to show by themselves. Up to version 22 nothing was stored as [seen], so there [welcomed] tells an update from a first install. */
internal fun unseenNotes(version: Int, seen: Int?, welcomed: Boolean): ReleaseNotes? =
    notesFor(version)?.takeIf { if (seen == null) welcomed else seen < it.versionCode }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WhatsNewSheet(notes: ReleaseNotes, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        SheetBars()
        // Only the notes scroll, so the button stays in reach with large text and in landscape.
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column {
                Text(stringResource(R.string.whats_new_title, notes.versionName), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.whats_new_subtitle), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            notes.points.forEach { point ->
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CompositionLocalProvider(LocalContentColor provides colors.primary) { NotebookIcon(point.glyph, Modifier.size(24.dp)) }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(point.title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(point.detail), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
        Button(onClick = close, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 24.dp).fillMaxWidth().heightIn(min = 52.dp),
            colors = cobaltButton()) { Text(stringResource(R.string.whats_new_close)) }
    }
}
