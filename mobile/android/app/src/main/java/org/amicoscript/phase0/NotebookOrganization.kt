package org.amicoscript.phase0

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal enum class OrganizeKind { Move, Tags, Manage, Create }
internal data class Organize(val kind: OrganizeKind, val clips: ArrayList<String> = arrayListOf()) : java.io.Serializable

@Composable
internal fun placeName(place: LibraryPlace, organization: LibraryOrganization): String =
    organization.folders.firstOrNull { it.id == place.folder }?.name ?: stringResource(R.string.no_folder)

/** Null when nothing narrows the library. */
@Composable
internal fun filterName(filter: LibraryFilter, organization: LibraryOrganization): String? =
    (listOfNotNull(filter.place?.let { placeName(it, organization) }) + filter.tags.map { "#$it" }).joinToString(" ").ifEmpty { null }

/** The active tags, under the bar. Tapping one takes it off. [trailing] stays at the end of their first line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActiveTags(tags: List<String>, shown: Int, total: Int, enabled: Boolean, remove: (String) -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = if (trailing == null) 28.dp else 16.dp)) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            tags.forEach { tag -> TagChip(tag, true, enabled, stringResource(R.string.remove_filter, tag)) { remove(tag) } }
            Text(pluralStringResource(R.plurals.filtered_count, total, shown, total), Modifier.padding(horizontal = 4.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        trailing?.invoke()
    }
}

/** Chosen tags are filled and end with a cross. */
@Composable
private fun TagChip(tag: String, chosen: Boolean, enabled: Boolean, label: String, leading: Glyph? = null, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    InputChip(selected = chosen, onClick = click, enabled = enabled, modifier = Modifier.semantics { contentDescription = label },
        label = { Text("#$tag", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = if (leading == null) null else ({ NotebookIcon(leading, Modifier.size(18.dp)) }),
        trailingIcon = if (chosen) ({ NotebookIcon(Glyph.Clear, Modifier.size(18.dp)) }) else null,
        colors = InputChipDefaults.inputChipColors(labelColor = colors.onSurface, leadingIconColor = colors.primary,
            selectedContainerColor = colors.primaryContainer, selectedLabelColor = colors.onSurface, selectedTrailingIconColor = colors.onSurface))
}

private val choiceCheck = 18.dp

/** A tag to choose. The name keeps room for the check, so choosing one moves no other chip. */
@Composable
internal fun TagChoice(tag: String, chosen: Boolean, label: String, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilterChip(selected = chosen, onClick = click, modifier = Modifier.semantics { contentDescription = label },
        label = { Row(verticalAlignment = Alignment.CenterVertically) {
            // Not the chip's own icon: that one grows from nothing, and the other chips would jump.
            if (chosen) NotebookIcon(Glyph.Check, Modifier.offset(x = (-8).dp).size(choiceCheck))
            Text("#$tag", if (chosen) Modifier.weight(1f, fill = false) else Modifier.padding(horizontal = choiceCheck / 2), maxLines = 1, overflow = TextOverflow.Ellipsis)
        } },
        shape = if (chosen) CircleShape else rowShape,
        colors = FilterChipDefaults.filterChipColors(labelColor = colors.onSurface, selectedContainerColor = colors.primaryContainer,
            selectedLabelColor = colors.onSurface),
        border = FilterChipDefaults.filterChipBorder(enabled = true, selected = chosen, borderColor = colors.onSurfaceVariant))
}

/** As low as the chips beside it. Compose widens its touch area to 48 dp by itself. */
@Composable
internal fun AddTagButton(label: String, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(onClick = click, modifier = Modifier.heightIn(min = 32.dp), shape = chipShape,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurfaceVariant), border = BorderStroke(1.dp, colors.onSurfaceVariant),
        contentPadding = PaddingValues(start = 8.dp, end = 12.dp)) {
        NotebookIcon(Glyph.Add, Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(label)
    }
}

/** [nested] is read on dismissal: Material keeps the Back callback from when the drawer opened. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrganizationDrawer(title: String, close: () -> Unit, nested: () -> Boolean = { false }, footer: (@Composable () -> Unit)? = null,
                               entry: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    // Back, a swipe or a tap outside has already hidden the drawer. One step back opens it afresh.
    var opening by remember { mutableIntStateOf(0) }
    key(opening) {
        ModalBottomSheet(onDismissRequest = { if (nested()) opening++; close() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface, shape = sheetShape, dragHandle = { EntryHandle() }) {
            SheetBars()
            Column(Modifier.fillMaxWidth().imePadding()) {
                EntryHeader(title, close)
                if (entry != null) entry() else Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp), content = content)
                footer?.invoke()
            }
        }
    }
}

@Composable
private fun DrawerHeading(text: String) {
    Text(text, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 8.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun DrawerNote(text: String) {
    Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ChoiceRow(glyph: Glyph, name: String, chosen: Boolean, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(rowShape).background(if (chosen) colors.primaryContainer else Color.Transparent)
        .clickable(onClick = choose).semantics(mergeDescendants = true) { selected = chosen }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) { NotebookIcon(glyph) }
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (chosen) CompositionLocalProvider(LocalContentColor provides colors.primary) { NotebookIcon(Glyph.Check) }
    }
}

/** Tags for the place on screen: the whole library or one folder. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterSheet(clips: List<Clip>, organization: LibraryOrganization, current: LibraryFilter, close: () -> Unit, apply: (LibraryFilter) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(current) }
    val ids = remember(clips) { clips.map(Clip::id) }
    val left = remember(ids, organization, chosen) { organization.tagChoices(chosen, ids).toMap() }
    // The rows stay as they opened, so none moves under the finger. One that would leave nothing only fades.
    val rows = remember(ids, organization) { organization.tagChoices(current, ids).map { it.first } }
    OrganizationDrawer(stringResource(R.string.filter_tags), close, footer = {
        val total = ids.count { organization.includes(chosen, it) }
        if (rows.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), itemVerticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { apply(chosen.copy(tags = emptyList())) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.clear_filter)) }
            Button(onClick = { apply(chosen) }, modifier = Modifier.heightIn(min = 48.dp), colors = cobaltButton()) {
                Text(pluralStringResource(R.plurals.show_recordings, total, total))
            }
        }
    }) {
        if (rows.isEmpty()) DrawerNote(stringResource(R.string.tags_hint))
        rows.forEach { tag ->
            val on = tag in chosen.tags
            val enabled = on || tag in left
            val colors = MaterialTheme.colorScheme
            Row(Modifier.fillMaxWidth().clip(rowShape).background(if (on) colors.primaryContainer else Color.Transparent)
                .toggleable(on, enabled, Role.Checkbox) { chosen = chosen.toggle(tag) }.alpha(if (enabled) 1f else .38f).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(on, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = cobalt, checkmarkColor = Color.White, uncheckedColor = colors.onSurfaceVariant))
                Text("#$tag", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text("${left[tag] ?: 0}", fontFamily = plexMono, fontSize = 15.sp, color = colors.onSurfaceVariant)
            }
        }
    }
}

/** In the save sheet: the recording's tags and the most used others, one tap each. Like the folder, a tag is saved at once. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagCard(app: PhaseApp, clip: Clip, organization: LibraryOrganization) {
    val colors = MaterialTheme.colorScheme
    val tags = organization.tags(clip.id)
    // Chips stay where they are when chosen.
    var offered by rememberSaveable(clip.id) { mutableStateOf(ArrayList((tags + organization.tagCounts.map { it.first }).distinct().take(maxOf(4, tags.size)))) }
    var adding by rememberSaveable { mutableStateOf(false) }
    fun change(action: Organization.() -> Unit) {
        app.main.launch { app.organize(action)?.let { app.notice(NoticeKind.Error, it) } }
    }
    Surface(Modifier.fillMaxWidth(), shape = cardShape, color = colors.surfaceContainerLow) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.tags), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (offered + tags).distinct().forEach { tag ->
                    val on = tag in tags
                    TagChoice(tag, on, stringResource(if (on) R.string.remove_tag else R.string.add_named_tag, tag)) {
                        change { if (on) removeTag(tag, listOf(clip.id)) else addTag(tag, listOf(clip.id)) }
                    }
                }
                AddTagButton(stringResource(R.string.speaker_add)) { adding = true }
            }
        }
    }
    if (adding) {
        var text by rememberSaveable { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<Int?>(null) }
        fun add() {
            val tag = cleanTag(text)
            if (tag.isEmpty() || saving) return
            saving = true
            app.main.launch {
                error = app.organize { addTag(tag, listOf(clip.id)) }
                saving = false
                if (error == null) { offered = ArrayList((offered + tag).distinct()); adding = false }
            }
        }
        TextEntrySheet(stringResource(R.string.add_tag), { adding = false }, stringResource(R.string.speaker_add), cleanTag(text).isNotEmpty() && !saving, ::add,
            error = error?.let { stringResource(it) }) { place ->
            NotebookTextField(text, { text = it }, stringResource(R.string.tag_name), place, KeyboardCapitalization.None, ::add)
        }
    }
}

/** How many tags show in one line [room] wide. The others are counted by a label as wide as [more] says. The first always shows. */
internal fun tagsThatFit(widths: List<Int>, gap: Int, room: Int, more: (Int) -> Int): Int {
    fun taken(count: Int) = widths.take(count).sum() + gap * (count - 1)
    if (widths.isEmpty() || taken(widths.size) <= room) return widths.size
    return (widths.size - 1 downTo 2).firstOrNull { taken(it) + gap + more(widths.size - it) <= room } ?: 1
}

/** Above the transcript, and scrolls away with it. Lower than a button: Compose widens its touch area to 48 dp by itself. */
@Composable
internal fun ReaderTags(tags: List<String>, palette: ReadingPalette, enabled: Boolean, modifier: Modifier = Modifier, edit: () -> Unit) {
    val action = stringResource(if (tags.isEmpty()) R.string.add_tag else R.string.edit_tags)
    val all = tags.joinToString(" ") { "#$it" }
    val style = MaterialTheme.typography.bodySmall
    val gap = 8.dp
    BoxWithConstraints(modifier.heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) {
        val measurer = rememberTextMeasurer()
        val resources = LocalResources.current
        fun more(hidden: Int) = resources.getQuantityString(R.plurals.more_tags, hidden, hidden)
        val room = with(LocalDensity.current) { (maxWidth - 16.dp - gap - 24.dp).roundToPx() }
        val gapWidth = with(LocalDensity.current) { gap.roundToPx() }
        fun width(text: String) = measurer.measure(text, style, maxLines = 1).size.width
        val shown = remember(tags, room, gapWidth, style, measurer, resources) {
            tagsThatFit(tags.map { width("#$it") }, gapWidth, room) { width(more(it)) }
        }
        Row(Modifier.clip(rowShape).clickable(enabled = enabled, onClickLabel = action, role = Role.Button, onClick = edit)
            .then(if (tags.isEmpty()) Modifier else Modifier.semantics { contentDescription = all })
            .heightIn(min = 36.dp).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            tags.take(shown).forEachIndexed { i, tag ->
                Text("#$tag", if (i == 0) Modifier.weight(1f, fill = false) else Modifier, color = palette.muted, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (shown < tags.size) Text(more(tags.size - shown), color = palette.muted, style = style, maxLines = 1)
            val shape = chipShape
            Row(Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape).heightIn(min = 24.dp).widthIn(min = 24.dp)
                .padding(start = 4.dp, end = if (tags.isEmpty()) 8.dp else 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                CompositionLocalProvider(LocalContentColor provides palette.accent) { NotebookIcon(Glyph.Add, Modifier.size(16.dp)) }
                if (tags.isEmpty()) Text(stringResource(R.string.tag), color = palette.muted, style = style, maxLines = 1)
            }
        }
    }
}

/** Every change is saved at once. [close] says whether anything changed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OrganizationSheet(app: PhaseApp, request: Organize, clips: List<Clip>, organization: LibraryOrganization, close: (Boolean) -> Unit) {
    var changed by rememberSaveable { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(request.kind == OrganizeKind.Create) }
    var text by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var deletingFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingTag by rememberSaveable { mutableStateOf<String?>(null) }
    val ids = request.clips
    fun apply(change: Organization.() -> Unit, then: () -> Unit = {}) {
        app.main.launch {
            error = app.organize(change)
            saving = false
            if (error == null) { changed = true; then() }
        }
    }
    fun nested() = creating && request.kind != OrganizeKind.Create
    fun leave() { if (nested()) { creating = false; text = ""; error = null } else close(changed) }
    fun create() {
        val name = text
        if (name.isBlank() || saving) return
        saving = true
        apply({ createFolder(name) }) { if (request.kind == OrganizeKind.Create) close(true) else { creating = false; text = "" } }
    }
    fun add() {
        val name = text
        if (cleanTag(name).isEmpty() || saving) return
        saving = true
        apply({ addTag(name, ids) }) { creating = false; text = "" }
    }
    val addingTag = request.kind == OrganizeKind.Tags
    val title = when {
        creating -> if (addingTag) R.string.add_tag else R.string.new_folder
        request.kind == OrganizeKind.Move -> R.string.move_to_folder
        request.kind == OrganizeKind.Tags -> R.string.tags
        else -> R.string.manage
    }
    val entry: (@Composable ColumnScope.() -> Unit)? = if (!creating) null else ({
        TextEntryBody(stringResource(if (addingTag) R.string.speaker_add else R.string.create_folder),
            !saving && if (addingTag) cleanTag(text).isNotEmpty() else text.isNotBlank(), { if (addingTag) add() else create() },
            Modifier.weight(1f, fill = false).padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = if (phoneLandscape()) 12.dp else 24.dp),
            error?.let { stringResource(it) }) { place ->
            NotebookTextField(text, { text = it }, stringResource(if (addingTag) R.string.tag_name else R.string.folder_name), place,
                if (addingTag) KeyboardCapitalization.None else KeyboardCapitalization.Sentences) { if (addingTag) add() else create() }
        }
    })
    OrganizationDrawer(stringResource(title), { leave() }, ::nested, entry = entry) {
        val inset = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
        error?.let { Text(stringResource(it), inset.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.error) }
        val newFolder: @Composable () -> Unit = {
            FilledTonalButton(onClick = { text = ""; error = null; creating = true }, modifier = inset.padding(top = 12.dp).heightIn(min = 48.dp)) {
                NotebookIcon(Glyph.Add)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.new_folder))
            }
        }
        when {
            request.kind == OrganizeKind.Move -> {
                ids.singleOrNull()?.let { id -> clips.firstOrNull { it.id == id } }?.let { DrawerNote(recordingTitle(it)) }
                (listOf<Folder?>(null) + organization.folders).forEach { folder ->
                    ChoiceRow(if (folder == null) Glyph.NoFolder else Glyph.Folder, folder?.name ?: stringResource(R.string.no_folder),
                        ids.all { organization.folder(it) == folder }) { apply({ move(ids, folder?.id) }) { close(true) } }
                }
                newFolder()
            }
            request.kind == OrganizeKind.Tags -> {
                val shared = ids.map { organization.tags(it) }.reduceOrNull { all, next -> all.filter(next::contains) }.orEmpty()
                if (shared.isNotEmpty()) {
                    DrawerHeading(pluralStringResource(R.plurals.on_recordings, ids.size))
                    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        shared.forEach { tag -> TagChip(tag, true, true, stringResource(R.string.remove_tag, tag)) { apply({ removeTag(tag, ids) }) } }
                    }
                }
                val others = organization.tagCounts.map { it.first }.filter { it !in shared }
                if (others.isNotEmpty()) {
                    DrawerHeading(stringResource(R.string.library_tags))
                    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        others.forEach { tag -> TagChip(tag, false, true, stringResource(R.string.add_named_tag, tag), Glyph.Add) { apply({ addTag(tag, ids) }) } }
                    }
                }
                FilledTonalButton(onClick = { text = ""; error = null; creating = true }, modifier = inset.padding(top = 12.dp).heightIn(min = 48.dp)) {
                    NotebookIcon(Glyph.Add)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.add_tag))
                }
            }
            else -> {
                newFolder()
                DrawerHeading(stringResource(R.string.folders))
                if (organization.folders.isEmpty()) DrawerNote(stringResource(R.string.no_folders))
                organization.folders.forEach { folder ->
                    ManageRow(Glyph.Folder, folder.name, stringResource(R.string.delete_folder_title, folder.name)) { deletingFolder = folder.id }
                }
                DrawerHeading(stringResource(R.string.tags))
                val tags = organization.tagCounts.map { it.first }.sorted()
                if (tags.isEmpty()) DrawerNote(stringResource(R.string.tags_hint))
                tags.forEach { tag -> ManageRow(Glyph.Tag, "#$tag", stringResource(R.string.delete_tag_title, tag)) { deletingTag = tag } }
            }
        }
    }
    val folder = organization.folders.firstOrNull { it.id == deletingFolder }
    val tag = deletingTag
    if (folder != null || tag != null) {
        val cancel = { deletingFolder = null; deletingTag = null }
        AlertDialog(onDismissRequest = cancel,
            title = { Text(if (folder != null) stringResource(R.string.delete_folder_title, folder.name) else stringResource(R.string.delete_tag_title, tag.orEmpty())) },
            text = { Text(stringResource(if (folder != null) R.string.delete_folder_detail else R.string.delete_tag_detail)) },
            confirmButton = { TextButton(onClick = {
                cancel()
                apply({ if (folder != null) deleteFolder(folder.id) else deleteTag(requireNotNull(tag)) })
            }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun ManageRow(glyph: Glyph, name: String, deleteLabel: String, delete: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) { NotebookIcon(glyph) }
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        IconButton(onClick = delete, modifier = Modifier.size(48.dp).semantics { contentDescription = deleteLabel }) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.error) { NotebookIcon(Glyph.Trash) }
        }
    }
}

/** In the save sheet, once there is a folder to choose. */
@Composable
internal fun FolderMenu(app: PhaseApp, clip: Clip, organization: LibraryOrganization) {
    if (organization.folders.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val current = organization.folder(clip.id)
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            NotebookIcon(if (current == null) Glyph.NoFolder else Glyph.Folder, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(current?.name ?: stringResource(R.string.no_folder))
            NotebookIcon(Glyph.Dropdown)
        }
        NotebookMenu(expanded = open, onDismissRequest = { open = false }) {
            (listOf<Folder?>(null) + organization.folders).forEach { folder ->
                NotebookMenuItem(folder?.name ?: stringResource(R.string.no_folder)) {
                    open = false
                    app.main.launch { app.organize { move(listOf(clip.id), folder?.id) }?.let { app.notice(NoticeKind.Error, it) } }
                }
            }
        }
    }
}
