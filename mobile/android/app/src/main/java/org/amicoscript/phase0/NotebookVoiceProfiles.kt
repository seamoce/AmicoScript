package org.amicoscript.phase0

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun NotebookVoiceProfiles(identity: LocalVoiceIdentity) {
    if (!BuildConfig.VOICE_IDENTITY_PROTOTYPE) return
    val scope = rememberCoroutineScope()
    var roster by remember { mutableStateOf<List<VoiceProfile>?>(null) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<VoiceProfile?>(null) }
    var renameFailed by remember { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf<VoiceProfile?>(null) }
    suspend fun refresh() {
        roster = identity.roster()
        error = roster == null
        busy = false
    }
    fun change(action: suspend () -> Boolean) {
        busy = true
        scope.launch {
            val result = action()
            refresh()
            if (!result) error = true
        }
    }
    LaunchedEffect(identity) { refresh() }
    SettingsColumn {
        Text(stringResource(R.string.identity_profiles_detail), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (error) Text(stringResource(R.string.identity_failed), color = MaterialTheme.colorScheme.error)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (roster?.isEmpty() == true) Text(stringResource(R.string.identity_profiles_empty))
        for (profile in roster.orEmpty()) key(profile.id) {
            SettingsGroup(profile.name) {
                if (!identity.compatible(profile)) Text(stringResource(R.string.identity_incompatible), Modifier.padding(horizontal = 16.dp))
                Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = { renaming = profile }, enabled = !busy) { Text(stringResource(R.string.identity_rename)) }
                    TextButton(onClick = { forgetting = profile }, enabled = !busy) { Text(stringResource(R.string.identity_forget)) }
                }
            }
        }
    }
    renaming?.let { profile ->
        SpeakerNameDialog(R.string.identity_rename, profile.name, close = { renaming = null; renameFailed = false },
            error = if (renameFailed) stringResource(R.string.identity_failed) else null) { name ->
            if (!busy) {
                busy = true
                scope.launch {
                    val renamed = identity.rename(profile, name)
                    refresh()
                    if (renamed) renaming = null
                    renameFailed = !renamed
                }
            }
        }
    }
    forgetting?.let { profile ->
        AlertDialog(onDismissRequest = { forgetting = null }, title = { Text(stringResource(R.string.identity_forget)) },
            text = { Text(stringResource(R.string.identity_forget_confirm, profile.name)) },
            confirmButton = { TextButton(onClick = { forgetting = null; change { identity.forget(profile) } }) {
                Text(stringResource(R.string.identity_confirm_forget))
            } }, dismissButton = { TextButton(onClick = { forgetting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
