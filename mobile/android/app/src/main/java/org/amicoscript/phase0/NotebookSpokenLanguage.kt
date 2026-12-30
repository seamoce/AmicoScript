package org.amicoscript.phase0

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun spokenLanguageLabel(code: String?): String = if (code == null) stringResource(R.string.spoken_language_auto)
    else spokenLanguageName(code, LocalConfiguration.current.locales[0])

@Composable
internal fun SpokenLanguageChoice(model: Model?, language: String?, enabled: Boolean, choose: (String?) -> Unit, row: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val modelId = model?.id
    val options = remember(modelId, locale) { orderedSpokenLanguages(supportedSpokenLanguages(modelId), locale) }
    var open by remember(modelId) { mutableStateOf(false) }
    val canChoose = options.isNotEmpty()
    val value = spokenLanguageFor(modelId, language)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box {
            Row(row.fillMaxWidth().clip(cardShape).background(colors.surfaceContainerLow)
                .then(if (canChoose) Modifier.clickable(enabled = enabled, role = Role.Button) { open = true } else Modifier)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.spoken_language), style = MaterialTheme.typography.titleMedium)
                    Text(spokenLanguageLabel(value), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (canChoose) NotebookIcon(Glyph.Down, Modifier.size(20.dp))
            }
            NotebookMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
                (listOf(null) + options).forEach { code ->
                    val isSelected = code == value
                    NotebookMenuItem(spokenLanguageLabel(code), Modifier.heightIn(min = 48.dp).semantics { selected = isSelected },
                        bold = isSelected, trailingIcon = if (isSelected) ({ NotebookIcon(Glyph.Check) }) else null) {
                        open = false
                        choose(code)
                    }
                }
            }
        }
        if (model != null && !canChoose) Text(stringResource(R.string.spoken_language_automatic_only),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (canChoose) Text(stringResource(R.string.spoken_language_hint),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Text(stringResource(R.string.spoken_language_mixed), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}
