package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class ExampleOfferWindowTest {
    private val firstLibrary = ExampleOfferWindow(eligible = true, welcomed = true, empty = true, library = true, interrupted = false)
    private fun ExampleOfferWindow.due(free: Boolean = true, calm: Boolean = true, preparation: Preparation? = null) =
        ready(libraryFree = free, calm = calm, preparation = preparation)

    @Test fun onlyAnUnansweredNewInstallGetsAskedAfterTheIntroductionInAnEmptyLibrary() {
        assertTrue(firstLibrary.due())
        assertFalse(firstLibrary.copy(eligible = false).due())
        assertFalse(firstLibrary.copy(welcomed = false).due())
        assertFalse(firstLibrary.copy(empty = false).due())
        assertFalse(firstLibrary.copy(library = false).due())
    }

    @Test fun waitsForTheLibraryToBeStillAndForOtherWorkOrDialogs() {
        assertFalse(firstLibrary.due(free = false))
        assertFalse(firstLibrary.due(calm = false))
        assertFalse(firstLibrary.copy(interrupted = true).due())
        // Losing root window focus to the offer itself doesn't make an already-open sheet unavailable.
        assertTrue(firstLibrary.available)
    }

    @Test fun publishingTheExampleDoesNotUncoverTheEmptyLibraryBeforeTheReaderLoads() {
        val selected = Selection(EXAMPLE_CLIP, "example-run")
        val opening = ExampleAnswer.Opening(selected)
        val noLongerOffered = firstLibrary.copy(eligible = false, library = false)
        assertEquals(ExampleOfferPresentation.Waiting, noLongerOffered.presentation(opened = false, ExampleAnswer.Saving))
        val loading = opening.readerLoad(Selection(), null, null, loadFailed = false)
        assertEquals(ExampleOfferPresentation.Waiting, noLongerOffered.presentation(opened = true, opening, loading))
        val ready = opening.readerLoad(selected, selected.clip, selected.run, loadFailed = false)
        assertEquals(ExampleOfferPresentation.Closing, noLongerOffered.presentation(opened = false, opening, ready))
        assertEquals(ExampleOfferPresentation.Hidden, noLongerOffered.presentation(opened = false, ExampleAnswer.Answered))
    }

    @Test fun incompleteOrFailedSelectionDoesNotKeepTheSheetAround() {
        val selected = Selection(EXAMPLE_CLIP, "example-run")
        val opening = ExampleAnswer.Opening(selected)
        val noLongerOffered = firstLibrary.copy(eligible = false, library = false)
        val staleFailure = opening.readerLoad(Selection(), null, null, loadFailed = true)
        val failed = opening.readerLoad(selected, null, null, loadFailed = true)
        val missingRun = opening.readerLoad(selected, selected.clip, null, loadFailed = false)
        val switchedAway = opening.readerLoad(selected, selected.clip, selected.run, loadFailed = false, replaced = true)
        assertEquals(ExampleReaderLoad.Loading, staleFailure)
        assertEquals(ExampleReaderLoad.Failed, failed)
        assertEquals(ExampleReaderLoad.Failed, missingRun)
        assertEquals(ExampleReaderLoad.Replaced, switchedAway)
        for (result in listOf(failed, missingRun, switchedAway)) {
            assertEquals(ExampleOfferPresentation.Closing, noLongerOffered.presentation(opened = true, opening, result))
        }
    }

    @Test fun declineKeepsTheSheetMountedUntilTheClosingAnimationFinishes() {
        val declined = firstLibrary.copy(eligible = false)
        assertEquals(ExampleOfferPresentation.Closing, declined.presentation(opened = true, ExampleAnswer.Declined))
        assertEquals(ExampleOfferPresentation.Hidden, declined.presentation(opened = true, ExampleAnswer.Answered))
    }

    @Test fun onlyAnOnlineDownloadCanContinueBehindTheQuestion() {
        val download = Preparation.Working("transcription", online = true)
        assertTrue(firstLibrary.due(preparation = download))
        assertTrue(firstLibrary.due(preparation = download.copy(waitingForWifi = true)))
        assertFalse(firstLibrary.due(preparation = download.copy(online = false)))
        assertFalse(firstLibrary.due(preparation = download.copy(loading = true)))
        assertFalse(firstLibrary.due(preparation = download.copy(canceling = true)))
    }
}
