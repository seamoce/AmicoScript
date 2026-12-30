package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class WorkbenchDialogsTest {
    @Test fun snackbarWaitsForFocusAndBothIntroductionSurfacesNotForAnUnrenderedRequest() {
        assertTrue(canShowWorkbenchNotice(focused = true, page = null, introduction = false))
        assertFalse(canShowWorkbenchNotice(focused = false, page = null, introduction = false))
        assertFalse(canShowWorkbenchNotice(focused = true, page = SettingsPage.Welcome, introduction = false))
        assertFalse(canShowWorkbenchNotice(focused = true, page = null, introduction = true))
    }

    @Test fun restoreSuccessIsRedundantOnlyWhereItsSummaryIsAlreadyShown() {
        val success = Notice("I added 4 recordings.", NoticeKind.Success, summarizedOn = SettingsPage.Backup)
        assertTrue(success.duplicates(SettingsPage.Backup))
        assertFalse(success.duplicates(SettingsPage.Home))
        assertFalse(success.duplicates(null))
        val error = Notice("This backup is damaged.", NoticeKind.Error)
        assertFalse(error.duplicates(SettingsPage.Backup))
    }

    @Test fun automaticNewsNeedsTheLibraryAndItsWindowToBeReady() {
        assertTrue(libraryFreeForNews(recordVisible = true, uncovered = true, introducing = false, asking = false))
        assertFalse(libraryFreeForNews(recordVisible = false, uncovered = true, introducing = false, asking = false))
        assertFalse(libraryFreeForNews(recordVisible = true, uncovered = false, introducing = false, asking = false))
        assertFalse(libraryFreeForNews(recordVisible = true, uncovered = true, introducing = true, asking = false))
        assertFalse(libraryFreeForNews(recordVisible = true, uncovered = true, introducing = false, asking = true))
        assertTrue(canOfferWhatsNew(libraryFree = true, started = true, splashShown = false, focused = true))
        assertFalse(canOfferWhatsNew(libraryFree = false, started = true, splashShown = false, focused = true))
        assertFalse(canOfferWhatsNew(libraryFree = true, started = false, splashShown = false, focused = true))
        assertFalse(canOfferWhatsNew(libraryFree = true, started = true, splashShown = true, focused = true))
        assertFalse(canOfferWhatsNew(libraryFree = true, started = true, splashShown = false, focused = false))
    }

    @Test fun newsStepAsideWhileOneIsTriedAndComeBack() {
        assertTrue(showWhatsNew(open = true, libraryFree = true, trying = false))
        assertFalse(showWhatsNew(open = true, libraryFree = true, trying = true))
        assertFalse(showWhatsNew(open = true, libraryFree = false, trying = false))
        assertFalse(showWhatsNew(open = false, libraryFree = true, trying = false))
    }

    @Test fun aRecordedReviewWaitsForItsWaveButImportedAndSharedDoNot() {
        assertFalse(showSaveReview(Review.Recorded, busy = false, modelsOpen = false, page = null, raised = false))
        assertTrue(showSaveReview(Review.Recorded, busy = false, modelsOpen = false, page = null, raised = true))
        for (review in listOf(Review.Imported, Review.Shared)) {
            assertTrue(showSaveReview(review, busy = false, modelsOpen = false, page = null, raised = false))
            assertFalse(showSaveReview(review, busy = true, modelsOpen = false, page = null, raised = false))
            assertFalse(showSaveReview(review, busy = false, modelsOpen = true, page = null, raised = false))
            assertFalse(showSaveReview(review, busy = false, modelsOpen = false, page = SettingsPage.Home, raised = false))
        }
    }

    @Test fun libraryRequestsCountAsAskingEvenWhenTheirRecordingCannotBeFound() {
        val library = LibraryDialogs()
        assertFalse(library.asking)
        library.filtering = true
        assertTrue(library.asking)
        library.filtering = false
        library.organizing = Organize(OrganizeKind.Manage)
        assertTrue(library.asking)
        library.closeOrganization(changed = false)
        library.rename("not-loaded", fromSuggestion = true)
        assertTrue(library.asking)
        assertNull(library.renaming(emptyList()))
        library.closeRename()
        library.deleteIDs = listOf("not-loaded")
        assertTrue(library.asking)
        assertTrue(library.deleting(emptyList()).isEmpty())
    }

    @Test fun dismissalClearsSelectionOnlyForTheOriginalLibraryActions() {
        val library = LibraryDialogs()
        val picked = listOf("selected")
        library.picked = picked
        library.filtering = true
        library.filtering = false
        assertEquals(picked, library.picked)
        library.applyFilter(LibraryFilter(LibraryPlace("folder")))
        assertNull(library.picked)
        assertEquals(LibraryPlace("folder"), library.filter.place)
        library.picked = picked
        library.closeOrganization(changed = false)
        assertEquals(picked, library.picked)
        library.closeOrganization(changed = true)
        assertNull(library.picked)
        library.picked = picked
        library.deleteIDs = picked
        library.dismissDelete()
        assertEquals(picked, library.picked)
        library.closeRename()
        assertNull(library.picked)
    }

    @Test fun anOldLiveDiscardCannotConfirmAgainstANewMicOrFallbackDraft() {
        val requests = CaptureRequests()
        requests.discardDraftID = "draft"
        assertTrue(requests.asking)
        assertTrue(requests.canDiscard(op = null, busy = false))
        assertFalse(requests.canDiscard(op = null, busy = true))
        requests.discardCaptureToken = "live"
        assertFalse(requests.canDiscard(op = null, busy = false))
        assertFalse(requests.canDiscard(op = Operation("new", "mic", ""), busy = true))
        assertFalse(requests.canDiscard(op = Operation("live", "mic", "", pausing = true), busy = true))
        assertTrue(requests.canDiscard(op = Operation("live", "mic", ""), busy = true))
        requests.cancelDiscard()
        assertFalse(requests.asking)
        requests.askControls = true
        assertTrue(requests.asking)
        requests.askControls = false
        requests.micBlocked = true
        assertTrue(requests.asking)
    }

    @Test fun transcriptOptionsOnlyAppearForTheMatchingRunWhenIdle() {
        val export = ExportRequests()
        assertFalse(export.showsTranscript(runID = "run", busy = false))
        export.openTranscript("run")
        assertTrue(export.showsTranscript(runID = "run", busy = false))
        assertFalse(export.showsTranscript(runID = "other", busy = false))
        assertFalse(export.showsTranscript(runID = null, busy = false))
        assertFalse(export.showsTranscript(runID = "run", busy = true))
        export.closeTranscript()
        assertFalse(export.showsTranscript(runID = "run", busy = false))
    }

    @Test fun transcribeAgainSheetStaysWithTheReaderNotTheModelsScreen() {
        assertTrue(showRetranscribe(Place.Reader, repeatOpen = true))
        assertFalse(showRetranscribe(Place.Reader, repeatOpen = false))
        assertFalse(showRetranscribe(Place.Models, repeatOpen = true))
    }

    @Test fun readerModelRemovalWaitsForSetupEvenIfTheRequestWasRestored() {
        val dialogs = ModelDialogs()
        assertFalse(dialogs.showsReaderRemoval(setup = true))
        dialogs.removeReaderModel = true
        assertFalse(dialogs.showsReaderRemoval(setup = false))
        assertTrue(dialogs.showsReaderRemoval(setup = true))
    }
}
