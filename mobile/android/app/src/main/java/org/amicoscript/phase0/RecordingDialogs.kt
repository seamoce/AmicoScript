package org.amicoscript.phase0

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

internal class CaptureRequests(
    captureState: MutableState<String?> = mutableStateOf(null),
    controlsState: MutableState<Boolean> = mutableStateOf(false),
    micBlockedState: MutableState<Boolean> = mutableStateOf(false),
    liveDiscardState: MutableState<String?> = mutableStateOf(null),
    draftDiscardState: MutableState<String?> = mutableStateOf(null),
) {
    var captureID by captureState
    var askControls by controlsState
    var micBlocked by micBlockedState
    var discardCaptureToken by liveDiscardState
    var discardDraftID by draftDiscardState
    val discardPending get() = discardDraftID != null || discardCaptureToken != null
    val asking get() = askControls || micBlocked || discardPending

    fun canDiscard(op: Operation?, busy: Boolean): Boolean {
        val token = discardCaptureToken ?: return !busy
        return op?.let { it.kind == "mic" && it.id == token && !it.pausing } == true
    }

    fun cancelDiscard() { discardDraftID = null; discardCaptureToken = null }

    @Composable
    fun ConfirmDiscard(app: PhaseApp, op: Operation?, busy: Boolean, discardLive: (String) -> Unit) {
        if (!discardPending) return
        val canDiscard = canDiscard(op, busy)
        AlertDialog(onDismissRequest = ::cancelDiscard, title = { Text(stringResource(R.string.discard_draft)) },
            text = { Text(stringResource(R.string.discard_draft_detail)) },
            confirmButton = { TextButton(enabled = canDiscard, onClick = {
                val live = discardCaptureToken
                val draft = discardDraftID
                cancelDiscard()
                if (live != null) discardLive(live) else draft?.let(app::discardDraftWithNotice)
            }) { Text(stringResource(R.string.discard), color = if (canDiscard) MaterialTheme.colorScheme.error else Color.Unspecified) } },
            dismissButton = { TextButton(onClick = ::cancelDiscard) { Text(stringResource(R.string.keep_draft)) } })
    }
}

internal class RecordingActions(
    val requests: CaptureRequests,
    val asrControls: Boolean,
    val micControls: Boolean,
    val capture: (String?) -> Unit,
    val notifications: () -> Unit,
    /** Asks once, with the first download, so its progress can be seen from outside the app. */
    val announceDownloads: () -> Unit,
    private val captureNow: (String?) -> Unit,
    private val openMicrophoneSettings: () -> Unit,
) {
    @Composable
    fun Permissions() {
        if (requests.askControls) AlertDialog(onDismissRequest = { requests.askControls = false },
            title = { Text(stringResource(R.string.record_locked_title)) },
            text = { Text(stringResource(R.string.record_locked_detail)) },
            confirmButton = { TextButton(onClick = notifications) { Text(stringResource(R.string.record_locked_allow)) } },
            dismissButton = { TextButton(onClick = { requests.askControls = false; captureNow(requests.captureID) }) { Text(stringResource(R.string.record_locked_skip)) } })
        if (requests.micBlocked) AlertDialog(onDismissRequest = { requests.micBlocked = false },
            title = { Text(stringResource(R.string.mic_blocked_title)) },
            text = { Text(stringResource(R.string.mic_blocked_detail)) },
            confirmButton = { TextButton(onClick = {
                requests.micBlocked = false
                openMicrophoneSettings()
            }) { Text(stringResource(R.string.mic_blocked_settings)) } },
            dismissButton = { TextButton(onClick = { requests.micBlocked = false }) { Text(stringResource(R.string.not_now)) } })
    }
}

@Composable
internal fun rememberRecordingActions(activity: ComponentActivity, app: PhaseApp, revision: Int, folder: () -> String?): RecordingActions {
    val captureID = rememberSaveable { mutableStateOf<String?>(null) }
    val askControls = rememberSaveable { mutableStateOf(false) }
    val micBlocked = rememberSaveable { mutableStateOf(false) }
    val discardCaptureToken = rememberSaveable { mutableStateOf<String?>(null) }
    val discardDraftID = rememberSaveable { mutableStateOf<String?>(null) }
    val requests = remember { CaptureRequests(captureID, askControls, micBlocked, discardCaptureToken, discardDraftID) }
    var notificationRefresh by remember { mutableIntStateOf(0) }
    val asrControls = remember(revision, notificationRefresh) { app.controls(ASR_CHANNEL) }
    val micControls = remember(revision, notificationRefresh) { app.controls(MIC_CHANNEL) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watcher = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationRefresh++
                // Back from system settings with controls enabled: let the user press Record again.
                if (app.controls(MIC_CHANNEL)) requests.askControls = false
                if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) requests.micBlocked = false
            }
        }
        lifecycle.addObserver(watcher)
        onDispose { lifecycle.removeObserver(watcher) }
    }
    fun captureNow(draft: String?) {
        if (app.operation.value != null) return
        app.notifications.cancel(MIC_NOTIFICATION)
        val id = app.claim("mic", app.getString(R.string.opening_mic)) ?: return
        // A new recording made inside a folder belongs there.
        if (!app.serviceStart(CaptureService::class.java, id, AppError.RecordingStart) {
            if (draft != null) putExtra("draft", draft) else folder()?.let { putExtra("folder", it) }
        }) app.release(id)
    }
    // Without notification controls the service pauses as soon as the screen locks, so say it before recording.
    fun captureOrAsk(draft: String?) { if (app.controls(MIC_CHANNEL)) captureNow(draft) else requests.askControls = true }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationRefresh++
        app.announceDownload()
        if (requests.askControls && app.controls(MIC_CHANNEL)) { requests.askControls = false; captureNow(requests.captureID) }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) captureOrAsk(requests.captureID)
        // Android no longer asks, so only its settings can turn the microphone back on.
        else if (!activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) requests.micBlocked = true
        else app.notice(NoticeKind.Error, R.string.microphone_permission_denied)
    }
    fun capture(draft: String?) {
        requests.captureID = draft
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) captureOrAsk(draft)
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun notifications() {
        val preferences = app.preferences
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!preferences.getBoolean("askedNotifications", false) || activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            preferences.edit { putBoolean("askedNotifications", true) }
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
    }
    fun announceDownloads() {
        if (Build.VERSION.SDK_INT < 33 || app.preparation.state.value !is Preparation.Working || app.preferences.getBoolean("askedNotifications", false) ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        app.preferences.edit { putBoolean("askedNotifications", true) }
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    return RecordingActions(requests, asrControls, micControls, ::capture, ::notifications, ::announceDownloads, ::captureNow) {
        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
    }
}

private fun PhaseApp.clearPaused(draft: String) {
    pausedCapture.value?.takeIf { it.id == draft }?.let { pausedCapture.compareAndSet(it, null) }
}

/** [now] for a recording that was only in pause, not for one left from another time. */
internal fun PhaseApp.saveDraft(draft: String, now: Boolean = false) {
    local("save", getString(R.string.saving_draft), getString(R.string.save_draft_failed)) {
        levels.forget() // Paused bars have already settled; there is nothing to zoom out from.
        val saved = saveRecording(draft)
        clearPaused(draft)
        notifications.cancel(MIC_NOTIFICATION)
        select(saved, Review.Recorded)
        if (now) transcribeNow(saved)
    }
}

private fun PhaseApp.discardDraftWithNotice(draft: String) {
    local("discard", getString(R.string.discarding_draft), getString(R.string.discard_draft_failed)) {
        try { discardDraft(draft) }
        finally {
            // A failed unlink may still have durably hidden the draft.
            if (drafts.getPending(draft) == null) {
                clearPaused(draft)
                notifications.cancel(MIC_NOTIFICATION)
            }
        }
    }
}
