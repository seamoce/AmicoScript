package org.amicoscript.phase0

import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

/** Each shows by itself once. All of them can be read again from the settings. */
internal enum class Tip(val glyph: Glyph, @get:StringRes val title: Int, @get:StringRes val detail: Int) {
    Folders(Glyph.Folder, R.string.tip_folders_title, R.string.tip_folders_detail),
    Import(Glyph.Import, R.string.tip_import_title, R.string.tip_import_detail),
    Pinch(Glyph.Wave, R.string.tip_pinch_title, R.string.tip_pinch_detail);

    val preference get() = "tip$name"
}

internal const val FOLDER_TIP_RECORDINGS = 8
internal const val IMPORT_TIP_RECORDINGS = 3
/** Below this the whole wave is detailed enough. */
internal const val PINCH_TIP_SECONDS = 180.0

/** A recording made here is named by the app. Anything else came from a file, even after a rename. */
internal val Clip.imported get() = fileTitle != null

internal fun folderTipDue(recordings: Int, folders: Int) = folders == 0 && recordings >= FOLDER_TIP_RECORDINGS
internal fun importTipDue(recorded: Int, imported: Boolean) = !imported && recorded >= IMPORT_TIP_RECORDINGS
internal fun pinchTipDue(seconds: Double, transcribed: Boolean) = transcribed && seconds >= PINCH_TIP_SECONDS

/** One at most. [done] holds those already shown or made unnecessary. */
internal fun libraryTip(done: Set<Tip>, recordings: Int, recorded: Int, folders: Int): Tip? = when {
    Tip.Folders !in done && folderTipDue(recordings, folders) -> Tip.Folders
    Tip.Import !in done && importTipDue(recorded, imported = recorded < recordings) -> Tip.Import
    else -> null
}

internal fun readerTip(done: Set<Tip>, seconds: Double, transcribed: Boolean): Tip? =
    Tip.Pinch.takeIf { it !in done && pinchTipDue(seconds, transcribed) }

/** Never during the introduction or any work, and never beside another notice or question. */
internal fun tipsAllowed(introducing: Boolean, working: Boolean, interrupted: Boolean) =
    !introducing && !working && !interrupted

/** What the user has already done, so its tip has nothing left to say. */
internal fun usedTips(imported: Boolean, folders: Int): Set<Tip> =
    setOfNotNull(Tip.Import.takeIf { imported }, Tip.Folders.takeIf { folders > 0 })

internal fun SharedPreferences.doneTips(): Set<Tip> = Tip.entries.filterTo(mutableSetOf()) { getBoolean(it.preference, false) }

/** The tip will not show by itself again. Call it when the user does what it suggests, such as pinching the wave. */
internal fun SharedPreferences.markTipUsed(tip: Tip) {
    if (!getBoolean(tip.preference, false)) edit { putBoolean(tip.preference, true) }
}

internal class ShownTip(val tip: Tip, val dismiss: () -> Unit)

/**
 * The tip of one visit to [place], chosen once, as soon as the screen is [ready], so none appears while the user is reading.
 * Once shown it is spent. A null [place] ends the visit.
 */
@Composable
internal fun rememberTip(preferences: SharedPreferences, place: String?, ready: Boolean, choose: (done: Set<Tip>) -> Tip?): ShownTip? {
    var visit by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf<Tip?>(null) }
    if (place == null) { visit = null; chosen = null }
    else if (place != visit && ready) {
        visit = place
        chosen = choose(preferences.doneTips())?.also(preferences::markTipUsed)
    }
    return chosen?.takeIf { place == visit }?.let { tip -> ShownTip(tip) { chosen = null } }
}

/** Lighter than [ModelInviteCard]: the words and one way to close it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TipCard(shown: ShownTip, enabled: Boolean, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceContainerLow).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
        TipWords(shown.tip, Modifier.padding(end = 8.dp))
        FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
            action()
            TextButton(onClick = shown.dismiss, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tip_got_it)) }
        }
    }
}

@Composable
private fun TipWords(tip: Tip, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(tip.title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
        Text(stringResource(tip.detail), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
}

/** All the tips, to read again. Opening it changes nothing about the ones that show by themselves. */
@Composable
internal fun NotebookTips() {
    val colors = MaterialTheme.colorScheme
    SettingsColumn {
        Tip.entries.forEach { tip ->
            Card(Modifier.fillMaxWidth(), shape = cardShape, colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
                Row(Modifier.padding(16.dp).semantics(mergeDescendants = true) { }, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CompositionLocalProvider(LocalContentColor provides colors.primary) { NotebookIcon(tip.glyph) }
                    TipWords(tip, Modifier.weight(1f))
                }
            }
        }
    }
}
