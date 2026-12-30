package org.amicoscript.phase0

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

internal enum class GuideTab(@get:StringRes val title: Int) { Do(R.string.guide_do), News(R.string.whats_new) }

/** Everything in [Tip]: by topic, or by the version that brought it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotebookGuide(version: Int, tab: GuideTab, choose: (GuideTab) -> Unit, tryOut: (Tip) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(tab.ordinal) {
            GuideTab.entries.forEach { Tab(it == tab, { choose(it) }, text = { Text(stringResource(it.title)) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        key(tab) {
            SettingsColumn {
                if (tab == GuideTab.Do) GuideTopic.entries.forEach { topic ->
                    SettingsGroup(stringResource(topic.title)) { GuideEntries(Tip.entries.filter { it.topic == topic }, tryOut) }
                } else {
                    val notes = notesUpTo(version)
                    notes.firstOrNull()?.let { SettingsGroup(stringResource(R.string.whats_new_title, it.versionName)) { GuideEntries(it.points, tryOut) } }
                    if (notes.size > 1) SettingsGroup(stringResource(R.string.guide_earlier)) {
                        notes.drop(1).forEachIndexed { index, it ->
                            if (index > 0) SettingsRule()
                            EarlierVersion(it, tryOut)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EarlierVersion(notes: ReleaseNotes, tryOut: (Tip) -> Unit) {
    var open by rememberSaveable(notes.versionCode) { mutableStateOf(false) }
    val state = stringResource(if (open) R.string.guide_open else R.string.guide_closed)
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = state }
        .heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(notes.versionName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        NotebookIcon(Glyph.Down, Modifier.size(20.dp).rotate(if (open) 180f else 0f))
    }
    AnimatedVisibility(open) { Column { GuideEntries(notes.points, tryOut) } }
}

/** The rows of a card. A tap on one with an example opens it, the others are only to read. */
@Composable
internal fun GuideEntries(tips: List<Tip>, tryOut: (Tip) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val wide = phoneLandscape()
    tips.forEachIndexed { index, tip ->
        if (index > 0) SettingsRule()
        val playable = tip.playable(wide)
        Row(Modifier.fillMaxWidth()
            .then(if (playable) Modifier.clickable(onClickLabel = stringResource(R.string.guide_show), role = Role.Button) { tryOut(tip) } else Modifier.semantics(mergeDescendants = true) { })
            .heightIn(min = 54.dp).padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CompositionLocalProvider(LocalContentColor provides colors.primary) { NotebookIcon(tip.glyph, Modifier.size(24.dp)) }
            Column(Modifier.weight(1f)) {
                Text(stringResource(tip.title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(tip.detail), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            if (playable) NotebookIcon(Glyph.Chevron, Modifier.size(20.dp))
        }
    }
}
