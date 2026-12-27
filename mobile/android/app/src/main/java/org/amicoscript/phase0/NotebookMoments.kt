package org.amicoscript.phase0

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** All, Bookmarks and notes ‹N›, and the voices chip while names are still to confirm. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderFilterRow(marked: Boolean, choose: (Boolean) -> Unit, count: Int, voices: Int?, enabled: Boolean, review: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterOption(!marked, stringResource(R.string.moments_filter_all)) { choose(false) }
            FilterOption(marked, stringResource(R.string.moments_filter_count, stringResource(R.string.moments_title), count)) { choose(true) }
        }
        if (voices != null) {
            Spacer(Modifier.weight(1f))
            AssistChip(onClick = review, enabled = enabled,
                label = { Text(pluralStringResource(R.plurals.voices_count, voices, voices), maxLines = 1) },
                leadingIcon = { NotebookIcon(Glyph.Person, Modifier.size(18.dp)) }, shape = RoundedCornerShape(8.dp),
                colors = AssistChipDefaults.assistChipColors(labelColor = colors.onSurface, leadingIconContentColor = colors.primary),
                border = AssistChipDefaults.assistChipBorder(enabled, borderColor = colors.outline))
        }
    }
}

@Composable
private fun FilterOption(selected: Boolean, label: String, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilterChip(selected = selected, onClick = click, label = { Text(label, maxLines = 1) },
        leadingIcon = if (selected) ({ NotebookIcon(Glyph.Check, Modifier.size(18.dp)) }) else null,
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = colors.primaryContainer, selectedLabelColor = colors.onSurface,
            selectedLeadingIconColor = colors.onSurface, labelColor = colors.onSurface),
        border = FilterChipDefaults.filterChipBorder(true, selected, borderColor = colors.outline))
}

/** One bookmark or note in the filtered list. Tap plays from its line; long press edits it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MomentCard(moment: Moment, line: Line?, speaker: String?, palette: ReadingPalette, enabled: Boolean, open: () -> Unit, edit: () -> Unit) {
    val time = notebookTime(line?.start ?: moment.at)
    val tint = if (moment.bookmarked) palette.accent else palette.muted
    Column(Modifier.fillMaxWidth().clip(cardShape).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .combinedClickable(enabled = enabled, role = Role.Button, onClickLabel = stringResource(R.string.play_from, time),
            onLongClickLabel = stringResource(R.string.line_actions), onLongClick = edit, onClick = open)
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(androidx.compose.ui.graphics.vector.rememberVectorPainter((if (moment.bookmarked) Glyph.Bookmark else Glyph.Edit).vector),
                null, Modifier.size(14.dp), tint = tint)
            Text(stringResource(if (moment.bookmarked) R.string.bookmark else R.string.note), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = tint)
            Text(speaker?.let { "· $it" }.orEmpty(), Modifier.weight(1f), fontSize = 13.sp, color = palette.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(time, fontFamily = plexMono, fontSize = 13.sp, color = palette.accent)
        }
        if (moment.bookmarked) {
            Text(moment.name ?: stringResource(R.string.bookmark_at, time), fontSize = 16.sp, lineHeight = 23.sp, color = palette.ink)
            line?.text?.takeIf(String::isNotBlank)?.let { quote ->
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(palette.highlight))
                    Text("“$quote”", Modifier.padding(start = 8.dp), fontSize = 15.sp, lineHeight = 21.sp, color = palette.ink)
                }
            }
            moment.note?.let { note ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(androidx.compose.ui.graphics.vector.rememberVectorPainter(Glyph.Edit.vector), null,
                        Modifier.padding(top = 3.dp).size(14.dp), tint = palette.muted)
                    Text(note, fontSize = 14.sp, lineHeight = 20.sp, color = palette.muted)
                }
            }
        } else moment.note?.let { Text(it, fontSize = 16.sp, lineHeight = 23.sp, color = palette.ink) }
    }
}

@Composable
internal fun MomentsEmpty(palette: ReadingPalette) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(androidx.compose.ui.graphics.vector.rememberVectorPainter(Glyph.BookmarkOutline.vector), null, Modifier.size(36.dp), tint = palette.accent)
        Text(stringResource(R.string.moments_empty), style = MaterialTheme.typography.titleLarge, color = palette.ink,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(stringResource(R.string.moments_empty_hint), color = palette.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
internal fun MomentsExportButton(modifier: Modifier, enabled: Boolean, click: () -> Unit) {
    ExtendedFloatingActionButton(onClick = { if (enabled) click() }, modifier = modifier, shape = RoundedCornerShape(16.dp),
        containerColor = cobalt, contentColor = Color.White,
        icon = { NotebookIcon(Glyph.Export) },
        text = { Text(stringResource(R.string.moments_export, stringResource(R.string.moments_title).lowercase()), fontWeight = FontWeight.Bold) })
}

/** One action in a sheet: icon and label, at least 56 high. */
@Composable
internal fun SheetAction(glyph: Glyph, label: String, color: Color = MaterialTheme.colorScheme.onSurface, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = click).heightIn(min = 56.dp).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(androidx.compose.ui.graphics.vector.rememberVectorPainter(glyph.vector), null, Modifier.size(24.dp), tint = color)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

/** The actions of a long press, on a line or on a card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MomentActionsSheet(caption: String, text: String?, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        SheetBars()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(caption, Modifier.padding(horizontal = 24.dp).semantics { heading() }, fontFamily = plexMono, fontSize = 14.sp, color = colors.primary)
            if (text != null) Text(text, Modifier.padding(horizontal = 24.dp, vertical = 4.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

/** Write, edit or delete the note of one moment, or name a bookmark. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MomentTextSheet(title: String, caption: String, initial: String, label: String, multiline: Boolean, allowEmpty: Boolean,
                             delete: (() -> Unit)?, save: (String) -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var text by rememberSaveable { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(300); focus.requestFocus() }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        SheetBars()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(caption, color = colors.onSurfaceVariant)
            }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus).then(if (multiline) Modifier.heightIn(min = 120.dp) else Modifier),
                label = { Text(label) }, singleLine = !multiline, minLines = if (multiline) 4 else 1, maxLines = if (multiline) 10 else 1)
            Button(onClick = { save(text) }, enabled = allowEmpty || text.isNotBlank(), colors = cobaltButton(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.save)) }
            if (delete != null) TextButton(onClick = delete, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) { Text(stringResource(R.string.note_delete)) }
        }
    }
}
