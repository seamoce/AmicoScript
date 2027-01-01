package org.amicoscript.phase0

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal class LibraryDialogs(
    pickedState: MutableState<List<String>?> = mutableStateOf(null),
    filterState: MutableState<LibraryFilter> = mutableStateOf(LibraryFilter()),
    filteringState: MutableState<Boolean> = mutableStateOf(false),
    organizationState: MutableState<Organize?> = mutableStateOf(null),
    renameState: MutableState<String?> = mutableStateOf(null),
    suggestionState: MutableState<Boolean> = mutableStateOf(false),
    deleteState: MutableState<List<String>> = mutableStateOf(emptyList()),
) {
    var picked by pickedState // Null outside selection.
    var filter by filterState
    var filtering by filteringState
    var organizing by organizationState
    private var renameID by renameState
    private var editingSuggestion by suggestionState
    var deleteIDs by deleteState
    val asking get() = filtering || organizing != null || renameID != null || deleteIDs.isNotEmpty()

    fun applyFilter(next: LibraryFilter) { filter = next; picked = null; filtering = false }
    fun closeOrganization(changed: Boolean) { organizing = null; if (changed) picked = null }
    fun rename(id: String, fromSuggestion: Boolean = false) { if (fromSuggestion) editingSuggestion = true; renameID = id }
    fun renaming(clips: List<Clip>) = clips.firstOrNull { it.id == renameID }
    fun closeRename() { renameID = null; editingSuggestion = false; picked = null }
    fun deleting(clips: List<Clip>) = clips.filter { it.id in deleteIDs }
    fun dismissDelete() { deleteIDs = emptyList() }

    @Composable
    fun OrganizeLibrary(app: PhaseApp, clips: List<Clip>, organization: LibraryOrganization, shown: LibraryFilter) {
        if (filtering) FilterSheet(clips, organization, shown, close = { filtering = false }, apply = ::applyFilter)
        organizing?.let { request -> OrganizationSheet(app, request, clips, organization, close = ::closeOrganization) }
    }

    @Composable
    fun EditRecordings(app: PhaseApp, clips: List<Clip>, suggestedTitle: String?, busy: Boolean) {
        renaming(clips)?.let {
            RenameDialog(app, it, suggested = suggestedTitle.takeIf { editingSuggestion }, close = ::closeRename)
        }
        val deleting = deleting(clips)
        if (deleting.isNotEmpty()) AlertDialog(onDismissRequest = ::dismissDelete,
            title = { Text(if (deleting.size == 1) stringResource(R.string.delete_title)
                else pluralStringResource(R.plurals.delete_title_many, deleting.size, deleting.size), Modifier.semantics { heading() }) },
            // A long name or large text scrolls, so the buttons stay in reach.
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(deleting.singleOrNull()?.let { stringResource(R.string.delete_detail, recordingTitle(it)) }
                    ?: stringResource(R.string.delete_detail_many), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.delete_exports))
            } },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                dismissDelete()
                picked = null
                app.deleteRecordings(deleting.map(Clip::id))
            }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = ::dismissDelete) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
internal fun rememberLibraryDialogs(): LibraryDialogs {
    val picked = rememberSaveable { mutableStateOf<List<String>?>(null) }
    val filter = rememberSaveable { mutableStateOf(LibraryFilter()) }
    val filtering = rememberSaveable { mutableStateOf(false) }
    val organizing = rememberSaveable { mutableStateOf<Organize?>(null) }
    val renameID = rememberSaveable { mutableStateOf<String?>(null) }
    val editingSuggestion = rememberSaveable { mutableStateOf(false) }
    val deleteIDs = rememberSaveable { mutableStateOf(listOf<String>()) }
    return remember { LibraryDialogs(picked, filter, filtering, organizing, renameID, editingSuggestion, deleteIDs) }
}
