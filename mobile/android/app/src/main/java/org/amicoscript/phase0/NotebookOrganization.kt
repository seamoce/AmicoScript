package org.amicoscript.phase0

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal enum class OrganizeKind { Move, Tags, Manage }
internal data class Organize(val kind: OrganizeKind, val clips: ArrayList<String> = arrayListOf()) : java.io.Serializable

@Composable
internal fun filterName(filter: LibraryFilter, organization: LibraryOrganization): String =
    filter.tag?.let { "#$it" } ?: organization.folders.firstOrNull { it.id == filter.folder }?.name ?: stringResource(R.string.no_folder)

internal val LibraryFilter.glyph get() = if (tag != null) Glyph.Tag else if (folder != null) Glyph.Folder else Glyph.NoFolder

/** The active filter, inside the search bar. Tapping it returns to all recordings. */
@Composable
internal fun ActiveFilterChip(filter: LibraryFilter, organization: LibraryOrganization, enabled: Boolean, modifier: Modifier = Modifier, clear: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = filterName(filter, organization)
    val label = stringResource(R.string.remove_filter, name)
    AssistChip(onClick = clear, enabled = enabled, modifier = modifier.semantics { contentDescription = label },
        label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall) },
        leadingIcon = { NotebookIcon(filter.glyph, Modifier.size(18.dp)) }, trailingIcon = { NotebookIcon(Glyph.Clear, Modifier.size(18.dp)) },
        border = null, colors = AssistChipDefaults.assistChipColors(containerColor = colors.primaryContainer, labelColor = colors.onSurface,
            leadingIconContentColor = colors.onSurface, trailingIconContentColor = colors.onSurface))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrganizationDrawer(title: String, close: () -> Unit, footer: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        SheetBars()
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            NotebookIconButton(Glyph.Clear, R.string.close, onClick = close)
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp), content = content)
        footer?.invoke()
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
private fun ChoiceRow(glyph: Glyph, name: String, chosen: Boolean, count: Int? = null, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (chosen) colors.primaryContainer else Color.Transparent)
        .clickable(onClick = choose).semantics(mergeDescendants = true) { selected = chosen }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) { NotebookIcon(glyph) }
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (chosen) CompositionLocalProvider(LocalContentColor provides colors.primary) { NotebookIcon(Glyph.Check) }
        count?.let { Text("$it", fontFamily = plexMono, fontSize = 15.sp, color = colors.onSurfaceVariant) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterSheet(clips: List<Clip>, organization: LibraryOrganization, current: LibraryFilter?, close: () -> Unit, apply: (LibraryFilter?) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(current) }
    var allTags by rememberSaveable { mutableStateOf(false) }
    fun count(filter: LibraryFilter?) = clips.count { organization.includes(filter, it.id) }
    OrganizationDrawer(stringResource(R.string.filter), close, footer = {
        val total = count(chosen)
        FlowRow(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), itemVerticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { apply(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.clear_filter)) }
            Button(onClick = { apply(chosen) }, modifier = Modifier.heightIn(min = 48.dp), colors = cobaltButton()) {
                Text(pluralStringResource(R.plurals.show_recordings, total, total))
            }
        }
    }) {
        DrawerHeading(stringResource(R.string.folders))
        ChoiceRow(Glyph.Audio, stringResource(R.string.all_recordings), chosen == null, clips.size) { chosen = null }
        (organization.folders.map { LibraryFilter(folder = it.id) } + LibraryFilter()).forEach { option ->
            ChoiceRow(option.glyph, filterName(option, organization), chosen == option, count(option)) { chosen = option }
        }
        DrawerHeading(stringResource(R.string.tags))
        val tags = organization.tagCounts
        if (tags.isEmpty()) DrawerNote(stringResource(R.string.tags_hint))
        FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tags.filterIndexed { index, tag -> allTags || index < 8 || chosen?.tag == tag.first }.forEach { (tag, uses) ->
                val option = LibraryFilter(tag = tag)
                FilterChip(selected = chosen == option, onClick = { chosen = option }, label = { Text("#$tag  $uses") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer))
            }
            if (!allTags && tags.size > 8) TextButton(onClick = { allTags = true }) { Text(stringResource(R.string.all_tags)) }
        }
    }
}

/** Every change is saved at once. [close] says whether anything changed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OrganizationSheet(app: PhaseApp, request: Organize, clips: List<Clip>, organization: LibraryOrganization, close: (Boolean) -> Unit) {
    var changed by rememberSaveable { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var deletingFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingTag by rememberSaveable { mutableStateOf<String?>(null) }
    val ids = request.clips
    fun apply(change: Organization.() -> Unit, then: () -> Unit = {}) {
        app.main.launch {
            error = app.organize(change)
            if (error == null) { changed = true; then() }
        }
    }
    fun leave() { if (creating) { creating = false; text = ""; error = null } else close(changed) }
    fun create() {
        val name = text
        if (name.isNotBlank()) apply({ createFolder(name) }) { creating = false; text = "" }
    }
    fun add() {
        val name = text
        if (cleanTag(name).isNotEmpty()) apply({ addTag(name, ids) }) { text = "" }
    }
    val title = when {
        creating -> R.string.new_folder
        request.kind == OrganizeKind.Move -> R.string.move_to_folder
        request.kind == OrganizeKind.Tags -> R.string.tags
        else -> R.string.manage
    }
    OrganizationDrawer(stringResource(title), { leave() }) {
        val inset = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
        error?.let { Text(stringResource(it), inset.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.error) }
        val newFolder: @Composable () -> Unit = {
            FilledTonalButton(onClick = { text = ""; error = null; creating = true }, modifier = inset.padding(top = 12.dp).heightIn(min = 52.dp)) {
                NotebookIcon(Glyph.Add)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.new_folder))
            }
        }
        when {
            creating -> {
                NameField(text, R.string.folder_name, KeyboardCapitalization.Sentences, inset, { create() }) { text = it }
                Button(onClick = { create() }, enabled = text.isNotBlank(), modifier = inset.padding(top = 16.dp).heightIn(min = 52.dp), colors = cobaltButton()) {
                    Text(stringResource(R.string.create_folder))
                }
            }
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
                        shared.forEach { tag ->
                            val label = stringResource(R.string.remove_tag, tag)
                            AssistChip(onClick = { apply({ removeTag(tag, ids) }) }, modifier = Modifier.semantics { contentDescription = label },
                                label = { Text("#$tag") }, trailingIcon = { NotebookIcon(Glyph.Clear, Modifier.size(18.dp)) }, border = null,
                                colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.primaryContainer))
                        }
                    }
                }
                NameField(text, R.string.add_tag, KeyboardCapitalization.None, inset.padding(top = 8.dp), { add() }) { text = it }
                Button(onClick = { add() }, enabled = cleanTag(text).isNotEmpty(), modifier = inset.padding(top = 12.dp).heightIn(min = 52.dp), colors = cobaltButton()) {
                    Text(stringResource(R.string.add_tag))
                }
                val others = organization.tagCounts.map { it.first }.filter { it !in shared }
                if (others.isNotEmpty()) {
                    DrawerHeading(stringResource(R.string.library_tags))
                    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        others.forEach { tag ->
                            val label = stringResource(R.string.add_named_tag, tag)
                            AssistChip(onClick = { apply({ addTag(tag, ids) }) }, modifier = Modifier.semantics { contentDescription = label },
                                label = { Text("#$tag") }, leadingIcon = { NotebookIcon(Glyph.Add, Modifier.size(18.dp)) })
                        }
                    }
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

@Composable
private fun NameField(value: String, label: Int, capitalization: KeyboardCapitalization, modifier: Modifier, done: () -> Unit, change: (String) -> Unit) {
    OutlinedTextField(value, change, modifier, label = { Text(stringResource(label)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = capitalization, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }))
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
            Text("${current?.name ?: stringResource(R.string.no_folder)} ▾")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (listOf<Folder?>(null) + organization.folders).forEach { folder ->
                DropdownMenuItem(text = { Text(folder?.name ?: stringResource(R.string.no_folder)) }, onClick = {
                    open = false
                    app.main.launch { app.organize { move(listOf(clip.id), folder?.id) }?.let { app.notices.value = app.getString(it) } }
                })
            }
        }
    }
}
