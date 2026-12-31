package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class NavigationTest {
    private val library = NavigationState(loaded = true)
    private val folder = library.copy(folder = LibraryPlace("work"))
    private val recording = Selection(clip = "recording")
    private val reader = library.copy(wanted = recording, selected = recording, clipLoaded = true)
    private val working = Preparation.Working("model", online = true)
    private val running = Transcription("work", "recording", "base", run = "run")
    private val failed = Preparation.Failed("model", online = true, reason = R.string.download_failed)

    @Test fun libraryAndFoldersKeepTheirMotionKeysAndOnlyAnOpenFolderConsumesBack() {
        assertEquals(Screen(Place.Library), library.screen)
        assertNull(library.folderBack)
        assertFalse(library.handlesPredictiveBack)
        assertTrue(library.showRecord)

        assertEquals(Screen(Place.Library, "folder-work", 1), folder.screen)
        assertEquals(BackOutcome.LeaveFolder, folder.folderBack)
        assertEquals(Screen(Place.Library, "folder-null", 1), folder.copy(folder = LibraryPlace(null)).screen)
        // Unlike its toolbar arrow, the folder's system Back still works during unrelated work.
        assertEquals(BackOutcome.LeaveFolder, folder.copy(operation = operation("export")).folderBack)
    }

    @Test fun searchConsumesBackBeforeTheFolderAndKeepsItsOwnMotionKey() {
        val search = folder.copy(searching = true)
        assertEquals(Screen(Place.Library, "search", 2), search.screen)
        assertFalse(search.showRecord)
        assertNull(search.folderBack)
        assertEquals(LibraryBack.CloseSearch, libraryBack(searching = true, selecting = false, busy = false))
        assertEquals(LibraryBack.CloseSearch, libraryBack(searching = true, selecting = true, busy = true))
    }

    @Test fun selectionKeepsTheFolderScreenAndBackClearsItOnlyWhenIdle() {
        val selection = folder.copy(selecting = true)
        assertEquals(Screen(Place.Library, "folder-work", 1), selection.screen)
        assertFalse(selection.showRecord)
        assertNull(selection.folderBack)
        assertEquals(LibraryBack.ClearSelection, libraryBack(searching = false, selecting = true, busy = false))
        assertNull(libraryBack(searching = false, selecting = true, busy = true))
        assertNull(libraryBack(searching = false, selecting = false, busy = false))
    }

    @Test fun readerBackClearsTheRecordingAndCanPreviewTheLibrary() {
        assertEquals(Screen(Place.Reader, depth = 1), reader.screen)
        assertTrue(reader.handlesPredictiveBack)
        assertEquals(BackOutcome.ClearRecording, ScreenBackState().outcome())
        assertTrue(previewsLibraryOnBack(reader.screen, searching = false, busy = false, preparation = null))
        assertFalse(previewsLibraryOnBack(reader.screen, searching = true, busy = false, preparation = null))
        assertFalse(previewsLibraryOnBack(reader.screen, searching = false, busy = true, preparation = null))
        assertFalse(previewsLibraryOnBack(reader.screen, searching = false, busy = false, preparation = failed))
        assertFalse(previewsLibraryOnBack(folder.screen, searching = false, busy = false, preparation = null))
    }

    @Test fun liveRecorderTakesPriorityAndBackKeepsAudioOnceLiveOrResuming() {
        val mic = operation("mic")
        val recorder = reader.copy(operation = mic, setup = true, page = SettingsPage.Home)
        assertEquals(Screen(Place.Recorder, depth = 1), recorder.screen)
        assertFalse(recorder.handlesPredictiveBack)
        assertEquals(BackOutcome.Mic(mic.id, PAUSE), recorder.recorderBack(mic, micLive = true, resuming = false))
        assertEquals(BackOutcome.Mic(mic.id, PAUSE), recorder.recorderBack(mic, micLive = false, resuming = true))
        assertEquals(BackOutcome.Mic(mic.id, DISCARD), recorder.recorderBack(mic, micLive = false, resuming = false))
        assertEquals(BackOutcome.Stay, recorder.recorderBack(mic.copy(pausing = true), micLive = true, resuming = false))
        assertEquals(BackOutcome.Stay, recorder.recorderBack(null, micLive = true, resuming = false))
    }

    @Test fun pausedRecorderBackLeavesTheDraftInTheLibraryWithoutDiscardingIt() {
        val paused = library.copy(pausedDraft = true)
        assertEquals(Screen(Place.Recorder, depth = 1), paused.screen)
        assertFalse(paused.handlesPredictiveBack)
        assertEquals(BackOutcome.LeavePaused, paused.recorderBack(null, micLive = false, resuming = false))
        val saving = operation("save")
        assertEquals(BackOutcome.Stay, paused.copy(operation = saving).recorderBack(saving, micLive = false, resuming = false))
        assertEquals(Place.Models, paused.copy(setup = true).screen.place)
        assertEquals(Place.Settings, paused.copy(page = SettingsPage.Home).screen.place)
    }

    @Test fun savedRecordingSuppressesTheLibraryFlashAndBackClearsTheRecordingBeforeTheSheet() {
        val saved = recording.copy(review = Review.Recorded)
        val loading = NavigationState(wanted = saved, selected = saved)
        assertEquals(Screen(Place.Saved, depth = 1), loading.screen)
        assertFalse(loading.handlesPredictiveBack)
        val opened = loading.copy(loaded = true, clipLoaded = true, searching = true, folder = LibraryPlace("work"))
        assertEquals(Screen(Place.Saved, depth = 1), opened.screen)
        assertTrue(opened.handlesPredictiveBack)
        assertFalse(opened.showRecord)
        // Once visible, the modal sheet handles dismissal and saving its edits itself.
        assertEquals(BackOutcome.ClearRecording, ScreenBackState().outcome())
        assertEquals(Screen(Place.Loading), loading.copy(loadFailed = true).screen)
    }

    @Test fun importedOrSharedReviewUsesTheLibraryBehindTheSheetAndHidesSearch() {
        for (review in listOf(Review.Imported, Review.Shared)) {
            val reviewing = recording.copy(review = review)
            val state = folder.copy(wanted = reviewing, selected = reviewing, clipLoaded = true, searching = true)
            assertEquals(Screen(Place.Library, "folder-work", 1), state.screen)
            assertTrue(state.handlesPredictiveBack)
            assertNull(state.folderBack)
            assertFalse(state.showRecord)
        }
    }

    @Test fun backLeavesTheTranscriptionAndItGoesOnAlsoWhileTellingVoicesApart() {
        for (work in listOf(running, running.copy(fraction = .4f), running.copy(separating = true), running.copy(pausing = true))) {
            val transcribing = reader.copy(transcription = work)
            assertEquals(Screen(Place.Transcribing, depth = 1), transcribing.screen)
            assertTrue(transcribing.handlesPredictiveBack)
            assertFalse(transcribing.busy)
            assertEquals(BackOutcome.ClearRecording, ScreenBackState(busy = transcribing.busy).systemOutcome())
            // The library is not built under this screen, so there is nothing to preview.
            assertFalse(previewsLibraryOnBack(transcribing.screen, searching = false, busy = false, preparation = null))
        }
    }

    @Test fun aTranscriptionLeavesTheRestOfTheAppFree() {
        val free = library.copy(transcription = running)
        assertEquals(Screen(Place.Library), free.screen)
        assertTrue(free.showRecord)
        assertFalse(free.busy)
        val other = Selection("other", "other-run")
        assertEquals(Place.Reader, reader.copy(wanted = other, selected = other, transcription = running).screen.place)
        assertEquals(Place.Settings, free.copy(page = SettingsPage.Home).screen.place)
        assertEquals(Place.Models, free.copy(setup = true).screen.place)
        // The save sheet of the same recording stays open.
        val saved = recording.copy(review = Review.Recorded)
        assertEquals(Place.Saved, reader.copy(wanted = saved, selected = saved, transcription = running).screen.place)
    }

    @Test fun theMicrophoneWorksDuringATranscriptionAndComesFirst() {
        val mic = operation("mic")
        val both = reader.copy(operation = mic, transcription = running)
        assertEquals(Place.Recorder, both.screen.place)
        assertEquals(BackOutcome.Mic(mic.id, PAUSE), both.recorderBack(mic, micLive = true, resuming = false))
        assertEquals(Place.Transcribing, both.copy(operation = null).screen.place)
        for (kind in listOf("mic", "save", "discard", "export", "delete", "rename", "remove-model", "reader-remove"))
            assertTrue(kind, sharesWithTranscription(kind))
        for (kind in listOf("model", READER_SUMMARY, READER_TITLE, READER_INSTALL, "app-update", BACKUP_SAVE, BACKUP_RESTORE))
            assertFalse(kind, sharesWithTranscription(kind))
    }

    @Test fun anotherVersionOfTheSameRecordingStaysReadable() {
        val older = Selection("recording", "older")
        assertEquals(Place.Reader, reader.copy(wanted = older, selected = older, transcription = running).screen.place)
        // Even before the new version has a name.
        assertEquals(Place.Reader, reader.copy(wanted = older, selected = older, transcription = running.copy(run = null)).screen.place)
        // The new version is wanted while the older one is still on screen: no step through the reader.
        val newer = Selection("recording", "run")
        assertEquals(Place.Transcribing, reader.copy(wanted = newer, selected = older, transcription = running).screen.place)
        // Another recording is still loaded.
        assertEquals(Place.Reader, reader.copy(wanted = newer, selected = Selection("other", "other-run"), transcription = running).screen.place)
    }

    @Test fun onlyWhoeverIsWaitingOnTheRecordingFollowsItsNewVersion() {
        assertEquals(Selection("recording", "run"), recording.following("recording", "run"))
        for (elsewhere in listOf(Selection(), Selection("other"), Selection("recording", "older"), recording.copy(review = Review.Imported)))
            assertEquals(elsewhere, elsewhere.following("recording", "run"))
    }

    @Test fun openingTheRecordingFromTheLibraryShowsItsTranscriptionAgain() {
        val opened = Selection("recording", "older").onTranscription(running)
        assertEquals(Selection("recording", "run"), opened)
        assertTrue(running.shownBy(opened))
        assertEquals(Selection("other", "older"), Selection("other", "older").onTranscription(running))
        assertEquals(Selection("recording", "older"), Selection("recording", "older").onTranscription(null))
        assertEquals(Selection(), Selection().onTranscription(null))
    }

    @Test fun modelsIdleReturnsToTheScreenThatOpenedIt() {
        val home = library.copy(setup = true, page = SettingsPage.Home)
        assertEquals(Screen(Place.Models, depth = 2), home.screen)
        assertTrue(home.handlesPredictiveBack)
        assertEquals(BackOutcome.LeaveModels, ScreenBackState(setup = true, page = SettingsPage.Home).systemOutcome())
        assertEquals(Screen(Place.Settings, "Home", 1), home.copy(setup = false).screen)
        assertEquals(Screen(Place.Loading), NavigationState(setup = true).screen)
        assertEquals(Screen(Place.Models, depth = 2), NavigationState(setup = true, loadFailed = true).screen)
    }

    @Test fun backLeavesAnOnlineDownloadRunningAndRecordingStaysAvailable() {
        val models = library.copy(setup = true, preparation = working)
        assertEquals(Screen(Place.Models, "preparation", 3), models.screen)
        val back = ScreenBackState(preparation = working, setup = true)
        assertTrue(back.enabled)
        assertEquals(BackOutcome.LeaveModels, back.systemOutcome())
        assertTrue(models.copy(setup = false).showRecord)
        assertEquals(BackOutcome.ClearRecording, ScreenBackState().systemOutcome())
    }

    @Test fun backStillCancelsAZipImportWhileTheAppIsBusy() {
        val back = ScreenBackState(busy = true, preparation = working.copy(online = false), setup = true)
        assertEquals(BackOutcome.CancelPreparation, back.systemOutcome())
    }

    @Test fun failedModelPreparationReturnsToModelsOrTheIntroductionThatOpenedIt() {
        assertEquals(Screen(Place.Models, "preparation", 3), library.copy(setup = true, preparation = failed).screen)
        val back = ScreenBackState(preparation = failed, setup = true)
        assertEquals(BackOutcome.ClearPreparation, back.systemOutcome())
        assertEquals(BackOutcome.ClearPreparationAndLeaveModels, back.copy(onboardingModels = true).systemOutcome())
        assertEquals(BackOutcome.LeaveModels, ScreenBackState(setup = true, onboardingModels = true).systemOutcome())
    }

    @Test fun modelPreparationFromTranscribeAgainReturnsToTheReader() {
        val retry = reader.copy(retranscribeClip = recording.clip)
        assertEquals(Place.Reader, retry.screen.place)
        assertEquals(Place.Reader, retry.copy(preparation = working).screen.place)
        assertEquals(Screen(Place.Models, "preparation", 3), retry.copy(preparation = failed, retranscribePreparation = true).screen)
        assertEquals(BackOutcome.ClearPreparation, ScreenBackState(preparation = failed).systemOutcome())
    }

    @Test fun everySettingsPageKeepsItsDepthAndItsOwnBackDestination() {
        val pages = listOf(
            Triple(SettingsPage.Home, 1, null),
            // Welcome's walkthrough may answer first; this is the toolbar/screen destination.
            Triple(SettingsPage.Welcome, 2, SettingsPage.Home),
            Triple(SettingsPage.About, 2, SettingsPage.Home),
            Triple(SettingsPage.Licenses, 3, SettingsPage.About),
            Triple(SettingsPage.License, 4, SettingsPage.Licenses),
            Triple(SettingsPage.Diagnostics, 3, SettingsPage.About),
            Triple(SettingsPage.VoiceProfiles, 2, SettingsPage.Home),
            Triple(SettingsPage.Backup, 2, SettingsPage.Home),
            Triple(SettingsPage.LineTap, 2, SettingsPage.Home),
        )
        for ((page, depth, destination) in pages) {
            val state = library.copy(page = page)
            assertEquals(Screen(Place.Settings, page.name, depth), state.screen)
            assertTrue(state.handlesPredictiveBack)
            assertEquals(BackOutcome.Settings(destination), ScreenBackState(page = page).systemOutcome())
        }
    }

    @Test fun diagnosticsOpenedFromARecordingReturnsToThatRecording() {
        val diagnostics = reader.copy(page = SettingsPage.Diagnostics)
        assertEquals(Screen(Place.Settings, "Diagnostics", 3), diagnostics.screen)
        assertTrue(diagnostics.handlesPredictiveBack)
        assertEquals(BackOutcome.CloseRecordingDiagnostics,
            ScreenBackState(page = SettingsPage.Diagnostics, recordingDiagnostics = true).systemOutcome())
        assertEquals(Screen(Place.Reader, depth = 1), diagnostics.copy(page = null).screen)
    }

    @Test fun backLeavesBackupAndSettingsWithoutTakingTheBackupOutOfTheOperationSlot() {
        for (kind in listOf(BACKUP_SAVE, BACKUP_RESTORE)) {
            val work = operation(kind)
            assertTrue(work.isBackup())
            val open = library.copy(operation = work, page = SettingsPage.Backup)
            assertTrue(open.handlesPredictiveBack)
            assertFalse(open.showRecord)
            val back = ScreenBackState(busy = open.busy, page = open.page, backupWork = work.isBackup())
            assertEquals(BackOutcome.Settings(SettingsPage.Home), back.systemOutcome())
            assertEquals(BackOutcome.Settings(null), back.copy(page = SettingsPage.Home).systemOutcome())
            assertFalse(open.copy(page = null).showRecord)
        }
        assertFalse(operation("export").isBackup())
    }

    @Test fun busyBackIsConsumedWithoutLeavingExceptToCancelReaderOrModelWork() {
        for (state in listOf(reader, library.copy(setup = true), library.copy(page = SettingsPage.Home))) {
            assertTrue(state.copy(operation = operation("export")).handlesPredictiveBack)
        }
        val busy = ScreenBackState(busy = true, setup = true, preparation = failed)
        assertFalse(busy.enabled)
        assertEquals(BackOutcome.Stay, busy.systemOutcome())
        assertEquals(BackOutcome.Stay, busy.copy(setup = false, page = SettingsPage.Home).systemOutcome())
        assertEquals(BackOutcome.Stay, busy.copy(setup = false, preparation = null).systemOutcome())
        val cancelReader = busy.copy(readerWork = true, preparation = null)
        assertTrue(cancelReader.enabled)
        assertEquals(BackOutcome.CancelReaderWork, cancelReader.systemOutcome())
    }

    private fun operation(kind: String) = Operation("operation", kind, "")

    @Test fun anImportedAudioOpensItsSheetOnlyForWhoWaitsInTheLibrary() {
        assertTrue(library.awaitsImport(asking = false))
        assertTrue("shared while the app opens", NavigationState().awaitsImport(asking = false))
        assertTrue("the library stays free", library.copy(operation = operation("export")).awaitsImport(asking = false))
        assertFalse(library.awaitsImport(asking = true))
        for (elsewhere in listOf(reader, folder, library.copy(folder = LibraryPlace(null)), library.copy(searching = true), library.copy(selecting = true),
            library.copy(page = SettingsPage.Home), library.copy(setup = true), library.copy(operation = operation("mic")), library.copy(pausedDraft = true),
            library.copy(wanted = recording), library.copy(wanted = recording.copy(review = Review.Recorded), selected = recording.copy(review = Review.Recorded))))
            assertFalse(elsewhere.toString(), elsewhere.awaitsImport(asking = false))
    }
}
