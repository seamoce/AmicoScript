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

    @Test fun onlyAnOnlineDownloadCanContinueBehindTheQuestion() {
        val download = Preparation.Working("transcription", online = true)
        assertTrue(firstLibrary.due(preparation = download))
        assertTrue(firstLibrary.due(preparation = download.copy(waitingForWifi = true)))
        assertFalse(firstLibrary.due(preparation = download.copy(online = false)))
        assertFalse(firstLibrary.due(preparation = download.copy(loading = true)))
        assertFalse(firstLibrary.due(preparation = download.copy(canceling = true)))
    }
}
