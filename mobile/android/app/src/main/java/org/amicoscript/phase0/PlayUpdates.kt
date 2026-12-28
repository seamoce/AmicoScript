package org.amicoscript.phase0

import android.app.Activity
import android.os.Build
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import java.util.concurrent.TimeUnit

private const val PLAY_STORE = "com.android.vending"
private const val CHECKED = "updateCheckedAt"
private const val OFFER = "updateOfferedVersion"
private const val POSTPONED = "updatePostponedVersion"
private const val ACTIVE_ON = "updateActiveOnVersion"

/** Main-thread bridge to Play. A download can outlive both the activity and the process. */
internal class PlayUpdates(private val app: PhaseApp) {
    private val prefs get() = app.preferences
    private val manager by lazy { AppUpdateManagerFactory.create(app) }
    private val options = AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE)
    private var fromPlay by mutableStateOf(false)
    private var status by mutableStateOf<UpdateStatus>(UpdateStatus.None)
    private var postponed by mutableStateOf(prefs.getInt(POSTPONED, 0))
    private var listening = false
    private var lookingUp = false
    private var dialogOpen = false
    private var revision = 0
    private val tracked get() = prefs.getInt(ACTIVE_ON, 0) == BuildConfig.VERSION_CODE

    @Suppress("DEPRECATION") // Ignore the old REQUIRES_UI_INTENT status alongside UNKNOWN.
    private val listener = InstallStateUpdatedListener { install ->
        if (!fromPlay || install.packageName() != app.packageName) return@InstallStateUpdatedListener
        when (install.installStatus()) {
            InstallStatus.PENDING, InstallStatus.DOWNLOADING -> track(UpdateStatus.Downloading)
            InstallStatus.DOWNLOADED -> track(UpdateStatus.Downloaded)
            InstallStatus.INSTALLING -> track(UpdateStatus.Installing)
            InstallStatus.FAILED -> endAttempt(failed = true)
            InstallStatus.CANCELED -> endAttempt()
            InstallStatus.INSTALLED -> saveOffer(null)
            InstallStatus.UNKNOWN, InstallStatus.REQUIRES_UI_INTENT -> Unit
        }
    }

    fun card(busy: Boolean) = updateCard(fromPlay, status, postponed, busy)

    fun foreground() {
        fromPlay = installedFromPlay()
        if (!fromPlay) { stopListening(); status = UpdateStatus.None; return }
        if (!listening) listening = runCatching { manager.registerListener(listener) }.isSuccess
        if (!listening) { status = UpdateStatus.None; return }
        if (dialogOpen || lookingUp) return

        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong(CHECKED, 0)
        if (!tracked && now - lastCheck in 0 until TimeUnit.DAYS.toMillis(1)) {
            status = cachedOffer() ?: UpdateStatus.None
            return
        }
        prefs.edit { putLong(CHECKED, now) }
        lookUp { info -> if (info != null) read(info) else if (!tracked) saveOffer(null) }
    }

    fun stopListening() {
        if (listening) runCatching { manager.unregisterListener(listener) }
        listening = false
    }

    fun postpone() {
        val offer = status as? UpdateStatus.Available ?: return
        postponed = maxOf(postponed, offer.version)
        prefs.edit { putInt(POSTPONED, postponed) }
    }

    fun download(launcher: ActivityResultLauncher<IntentSenderRequest>, canLaunch: () -> Boolean) {
        if (card(false) != UpdateCard.Available || dialogOpen) return
        // Play's consent intent is single-use, so ask for a fresh one on an explicit tap.
        lookUp { info ->
            if (info == null) { saveOffer(null); return@lookUp }
            read(info)
            if (card(false) != UpdateCard.Available || !canLaunch()) return@lookUp
            // Persist before opening the dialog: Android can kill us before we get its result.
            prefs.edit { putInt(ACTIVE_ON, BuildConfig.VERSION_CODE) }
            dialogOpen = runCatching { manager.startUpdateFlowForResult(info, launcher, options) }.getOrDefault(false)
            if (!dialogOpen) endAttempt(failed = installedFromPlay())
        }
    }

    fun dialogResult(result: Int) {
        dialogOpen = false
        // The listener may already have reported a later download state.
        if (result == Activity.RESULT_OK) {
            if (tracked && (status == UpdateStatus.None || status is UpdateStatus.Available)) track(UpdateStatus.Downloading)
        } else if (status != UpdateStatus.Downloaded && status != UpdateStatus.Installing) {
            endAttempt(failed = result != Activity.RESULT_CANCELED && installedFromPlay())
        }
    }

    fun restart() {
        if (!installedFromPlay() || !app.visible || app.pausedCapture.value != null ||
            app.preparation.state.value is Preparation.Working || card(false) != UpdateCard.Ready) return
        // Guard the download separately, then reserve the slot used by recording and transcription.
        val token = app.claim("app-update", app.getString(R.string.update_installing)) ?: return
        track(UpdateStatus.Installing)
        fun rejected() {
            if (status == UpdateStatus.Installing) {
                track(UpdateStatus.Downloaded)
                reportFailure()
            }
        }
        runCatching {
            manager.completeUpdate().addOnCompleteListener { result ->
                if (!result.isSuccessful) { rejected(); app.release(token) }
                // On success the process is about to restart. Do not start new work in that gap.
            }
        }.onFailure { rejected(); app.release(token) }
    }

    private fun lookUp(receive: (AppUpdateInfo?) -> Unit) {
        if (lookingUp) return
        lookingUp = true
        val atStart = revision
        fun done(info: AppUpdateInfo?) {
            lookingUp = false
            if (fromPlay && revision == atStart) receive(info)
        }
        runCatching {
            manager.appUpdateInfo.addOnCompleteListener { task -> done(if (task.isSuccessful) task.result else null) }
        }.onFailure { done(null) }
    }

    private fun read(info: AppUpdateInfo) {
        when (info.installStatus()) {
            InstallStatus.PENDING, InstallStatus.DOWNLOADING -> track(UpdateStatus.Downloading)
            InstallStatus.DOWNLOADED -> track(UpdateStatus.Downloaded)
            InstallStatus.INSTALLING -> track(UpdateStatus.Installing)
            else -> saveOffer(info.availableVersionCode().takeIf {
                info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE && it > BuildConfig.VERSION_CODE && info.isUpdateTypeAllowed(options)
            })
        }
    }

    private fun cachedOffer() = prefs.getInt(OFFER, 0).takeIf { it > BuildConfig.VERSION_CODE }?.let(UpdateStatus::Available)

    private fun saveOffer(version: Int?) {
        prefs.edit { remove(ACTIVE_ON); if (version == null) remove(OFFER) else putInt(OFFER, version) }
        status = version?.let(UpdateStatus::Available) ?: UpdateStatus.None
        revision++
    }

    private fun endAttempt(failed: Boolean = false) {
        saveOffer(cachedOffer()?.version)
        if (failed) reportFailure()
    }

    private fun reportFailure() {
        if (fromPlay && installedFromPlay()) app.notices.value = app.getString(R.string.update_failed)
    }

    private fun track(next: UpdateStatus) {
        prefs.edit { putInt(ACTIVE_ON, BuildConfig.VERSION_CODE) }
        status = next
        revision++
    }

    @Suppress("DEPRECATION") // Android 10 does not have getInstallSourceInfo().
    private fun installedFromPlay(): Boolean = runCatching {
        val packages = app.packageManager
        val installer = if (Build.VERSION.SDK_INT >= 30) packages.getInstallSourceInfo(app.packageName).installingPackageName
            else packages.getInstallerPackageName(app.packageName)
        installer == PLAY_STORE && packages.getApplicationInfo(PLAY_STORE, 0).enabled
    }.getOrDefault(false)
}
