package org.amicoscript.phase0

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal class ReleaseNotes(val versionCode: Int, val versionName: String) {
    val points get() = Tip.entries.filter { it.release == versionCode }
}

private val releaseNotes = listOf(ReleaseNotes(31, "0.31"), ReleaseNotes(30, "0.30"), ReleaseNotes(29, "0.29"), ReleaseNotes(28, "0.28"), ReleaseNotes(27, "0.27"), ReleaseNotes(26, "0.26"),
    ReleaseNotes(25, "0.25"), ReleaseNotes(24, "0.24"), ReleaseNotes(23, "0.23"))

/** All the notes up to [version], the latest first. */
internal fun notesUpTo(version: Int): List<ReleaseNotes> = releaseNotes.filter { it.versionCode <= version }

/** The latest at [version], never a later version's. */
internal fun notesFor(version: Int): ReleaseNotes? = notesUpTo(version).firstOrNull()

/** The notes to show by themselves. Up to version 22 nothing was stored as [seen], so there [welcomed] tells an update from a first install. */
internal fun unseenNotes(version: Int, seen: Int?, welcomed: Boolean): ReleaseNotes? =
    notesFor(version)?.takeIf { if (seen == null) welcomed else seen < it.versionCode }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WhatsNewSheet(notes: ReleaseNotes, tryOut: (Tip) -> Unit, earlier: () -> Unit, close: () -> Unit) {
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
            Card(shape = cardShape, colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) { GuideEntries(notes.points, tryOut) }
            TextButton(onClick = earlier, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.guide_see_earlier)) }
        }
        Button(onClick = close, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 24.dp).fillMaxWidth().heightIn(min = 52.dp),
            colors = cobaltButton()) { Text(stringResource(R.string.whats_new_close)) }
    }
}
