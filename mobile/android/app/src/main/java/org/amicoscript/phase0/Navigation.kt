package org.amicoscript.phase0

/** A snapshot of the inputs that choose the Workbench's screen, not a second store for them. */
internal data class NavigationState(
    val loaded: Boolean = false,
    val loadFailed: Boolean = false,
    val wanted: Selection = Selection(),
    val selected: Selection = Selection(),
    val clipLoaded: Boolean = false,
    val operation: Operation? = null,
    val transcription: Transcription? = null,
    val pausedDraft: Boolean = false,
    val setup: Boolean = false,
    val preparation: Preparation? = null,
    val retranscribeClip: String? = null,
    val retranscribePreparation: Boolean = false,
    val page: SettingsPage? = null,
    val folder: LibraryPlace? = null,
    val searching: Boolean = false,
    val selecting: Boolean = false,
) {
    val busy = operation != null
    val readerWork = operation?.kind == "reader-generate" || operation?.kind == "reader-install"
    /** Only for whoever is looking at it. Read from [wanted], which already names the new version while the last one is still loaded. */
    val transcribing = clipLoaded && selected.clip == wanted.clip && selected.review == null && transcription?.shownBy(wanted) == true
    val activeMic = operation?.kind == "mic"
    val repeatOpen = retranscribeClip != null && retranscribeClip == wanted.clip && wanted.review == null
    val modelsOpen = setup || (repeatOpen && retranscribePreparation && preparation != null)
    val recorder = activeMic || (pausedDraft && selected.clip == null && !modelsOpen && page == null)
    val library = loaded && (selected.clip == null || selected.review != null)
    val showRecord = library && !recorder && !modelsOpen && page == null && !searching && !busy && wanted.review == null && !selecting

    val screen = when {
        recorder -> Screen(Place.Recorder, depth = 1)
        modelsOpen && (loaded || loadFailed) -> if (preparation != null) Screen(Place.Models, "preparation", 3) else Screen(Place.Models, depth = 2)
        page != null -> Screen(Place.Settings, page.name, when (page) {
            SettingsPage.Home -> 1
            SettingsPage.Licenses, SettingsPage.Diagnostics -> 3
            SettingsPage.License -> 4
            else -> 2
        })
        transcribing -> Screen(Place.Transcribing, depth = 1)
        // Also while the saved recording loads, so the library never flashes in between.
        wanted.review == Review.Recorded && !loadFailed -> Screen(Place.Saved, depth = 1)
        clipLoaded && selected.review == null && !modelsOpen -> Screen(Place.Reader, depth = 1)
        library -> when {
            searching && selected.review == null -> Screen(Place.Library, "search", 2)
            folder != null -> Screen(Place.Library, "folder-${folder.folder}", 1)
            else -> Screen(Place.Library)
        }
        else -> Screen(Place.Loading)
    }

    val handlesPredictiveBack = (clipLoaded || modelsOpen || page != null) && !recorder
    val folderBack = BackOutcome.LeaveFolder.takeIf {
        folder != null && screen.place == Place.Library && !searching && !selecting && selected.review == null
    }

    /** An audio that arrives goes on with its sheet only here, with nothing open. Anywhere else it is simply in the library. [asking] is any
     *  question or sheet over it. */
    fun awaitsImport(asking: Boolean) = (screen.place == Place.Library || screen.place == Place.Loading) &&
        wanted == Selection() && folder == null && !searching && !selecting && !asking

    // Before the microphone opens there is nothing to keep, unless this was a resumed draft.
    fun recorderBack(current: Operation?, micLive: Boolean, resuming: Boolean): BackOutcome = when {
        activeMic && current?.kind == "mic" && !current.pausing -> BackOutcome.Mic(current.id, if (micLive || resuming) PAUSE else DISCARD)
        !activeMic && !busy -> BackOutcome.LeavePaused
        else -> BackOutcome.Stay
    }
}

/** Read at the end of a gesture: preparation and the open page may change while it is held. */
internal data class ScreenBackState(
    val busy: Boolean = false,
    val readerWork: Boolean = false,
    val preparation: Preparation? = null,
    val setup: Boolean = false,
    val onboardingModels: Boolean = false,
    val page: SettingsPage? = null,
    val recordingDiagnostics: Boolean = false,
    val backupWork: Boolean = false,
) {
    val enabled = !busy || readerWork || backupWork && page != null || preparation is Preparation.Working

    fun outcome(): BackOutcome = when {
        preparation is Preparation.Working && preparation.online -> BackOutcome.LeaveModels
        readerWork -> BackOutcome.CancelReaderWork
        preparation is Preparation.Working -> BackOutcome.CancelPreparation
        preparation is Preparation.Failed && onboardingModels -> BackOutcome.ClearPreparationAndLeaveModels
        preparation is Preparation.Failed -> BackOutcome.ClearPreparation
        setup -> BackOutcome.LeaveModels
        page == SettingsPage.License -> BackOutcome.Settings(SettingsPage.Licenses)
        page == SettingsPage.Licenses -> BackOutcome.Settings(SettingsPage.About)
        page == SettingsPage.Diagnostics && recordingDiagnostics -> BackOutcome.CloseRecordingDiagnostics
        page == SettingsPage.Diagnostics -> BackOutcome.Settings(SettingsPage.About)
        page == SettingsPage.Home -> BackOutcome.Settings(null)
        page != null -> BackOutcome.Settings(SettingsPage.Home)
        else -> BackOutcome.ClearRecording
    }

    fun systemOutcome(): BackOutcome = if (enabled) outcome() else BackOutcome.Stay
}

internal sealed interface BackOutcome {
    data object Stay : BackOutcome
    data object LeaveFolder : BackOutcome
    data object ClearRecording : BackOutcome
    data object LeavePaused : BackOutcome
    data class Mic(val id: String, val command: String) : BackOutcome
    data object LeaveModels : BackOutcome
    data object CancelReaderWork : BackOutcome
    data object CancelPreparation : BackOutcome
    data object ClearPreparation : BackOutcome
    data object ClearPreparationAndLeaveModels : BackOutcome
    data object CloseRecordingDiagnostics : BackOutcome
    data class Settings(val page: SettingsPage?) : BackOutcome
}

// Preview only where the library is waiting underneath the reader.
internal fun previewsLibraryOnBack(screen: Screen, searching: Boolean, busy: Boolean, preparation: Preparation?) =
    screen.place == Place.Reader && !searching && !busy && preparation == null

// Library handlers stay in the library, above its containing screen's handlers.
internal enum class LibraryBack { CloseSearch, ClearSelection }

internal fun libraryBack(searching: Boolean, selecting: Boolean, busy: Boolean): LibraryBack? = when {
    searching -> LibraryBack.CloseSearch
    selecting && !busy -> LibraryBack.ClearSelection
    else -> null
}
