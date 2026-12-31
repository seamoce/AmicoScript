package org.amicoscript.phase0

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Focus, rather than a list of known dialogs, also covers menus and Android permission windows. */
internal fun canShowWorkbenchNotice(focused: Boolean, page: SettingsPage?, introduction: Boolean) =
    focused && page != SettingsPage.Welcome && !introduction

internal fun libraryFreeForNews(recordVisible: Boolean, uncovered: Boolean, introducing: Boolean, asking: Boolean) =
    recordVisible && uncovered && !introducing && !asking

internal fun canOfferWhatsNew(libraryFree: Boolean, started: Boolean, splashShown: Boolean, focused: Boolean) =
    libraryFree && started && !splashShown && focused

/** It steps aside while one of its entries is tried, and comes back after. */
internal fun showWhatsNew(open: Boolean, libraryFree: Boolean, trying: Boolean) = open && libraryFree && !trying

internal class ModelDialogs(
    packState: MutableState<String?> = mutableStateOf(null),
    readerState: MutableState<Boolean> = mutableStateOf(false),
) {
    var removeModelID by packState
    var removeReaderModel by readerState
    fun showsReaderRemoval(setup: Boolean) = removeReaderModel && setup

    @Composable
    fun RemovePack(app: PhaseApp, models: List<Model>, setup: Boolean, busy: Boolean, preparing: String?, inUse: Set<String>, removed: (String) -> Unit) {
        val packToRemove = models.firstOrNull { it.id == removeModelID }
        if (packToRemove != null && setup) AlertDialog(onDismissRequest = { removeModelID = null },
            title = { Text(if (packToRemove.speakers) stringResource(R.string.speaker_remove_model) else stringResource(R.string.model_remove_title, packToRemove.displayName)) },
            text = { Text(stringResource(if (packToRemove.speakers) R.string.speaker_kept else R.string.model_remove_detail)) },
            confirmButton = {
                TextButton(enabled = !busy && preparing != packToRemove.id && packToRemove.id !in inUse, onClick = {
                    if ((app.preparation.state.value as? Preparation.Working)?.key == packToRemove.id) return@TextButton
                    removeModelID = null
                    app.local("remove-model", app.getString(R.string.model_removing), app.getString(R.string.model_remove_failed)) {
                        app.models.remove(packToRemove)
                        withContext(Dispatchers.Main.immediate) {
                            removed(packToRemove.id)
                            app.notice(NoticeKind.Success, R.string.model_removed)
                        }
                    }
                }) { Text(stringResource(R.string.model_remove), color = MaterialTheme.colorScheme.error) }
            }, dismissButton = { TextButton(onClick = { removeModelID = null }) { Text(stringResource(R.string.model_keep)) } })
    }

    @Composable
    fun RemoveReaderModel(app: PhaseApp, setup: Boolean, busy: Boolean) {
        if (showsReaderRemoval(setup)) AlertDialog(onDismissRequest = { removeReaderModel = false },
            title = { Text(stringResource(R.string.reader_model_remove_title)) }, text = { Text(stringResource(R.string.reader_model_remove_detail)) },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                removeReaderModel = false
                if ((app.preparation.state.value as? Preparation.Working)?.key == READER_MODEL) return@TextButton
                app.local("reader-remove", app.getString(R.string.model_removing), app.getString(R.string.model_remove_failed)) { app.readerModel.remove() }
            }) { Text(stringResource(R.string.model_remove), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removeReaderModel = false }) { Text(stringResource(R.string.model_keep)) } })
    }
}

@Composable
internal fun rememberModelDialogs(): ModelDialogs {
    val pack = rememberSaveable { mutableStateOf<String?>(null) }
    val reader = rememberSaveable { mutableStateOf(false) }
    return remember { ModelDialogs(pack, reader) }
}
