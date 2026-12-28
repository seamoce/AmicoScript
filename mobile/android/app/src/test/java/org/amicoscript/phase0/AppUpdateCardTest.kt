package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdateCardTest {
    @Test fun availableVersionCanBeDownloaded() {
        assertEquals(UpdateCard.Available, updateCard(true, UpdateStatus.Available(23), postponed = 0, busy = false))
    }

    @Test fun postponementHidesThatVersionAndAnyOlderOne() {
        assertNull(updateCard(true, UpdateStatus.Available(23), postponed = 23, busy = false))
        assertNull(updateCard(true, UpdateStatus.Available(22), postponed = 23, busy = false))
    }

    @Test fun newerVersionCanBeOfferedAfterPostponement() {
        assertEquals(UpdateCard.Available, updateCard(true, UpdateStatus.Available(24), postponed = 23, busy = false))
    }

    @Test fun downloadingDoesNotOfferRestart() {
        assertEquals(UpdateCard.Downloading, updateCard(true, UpdateStatus.Downloading, postponed = 0, busy = false))
    }

    @Test fun downloadedWhileBusyShowsReadyWithoutRestart() {
        assertEquals(UpdateCard.ReadyWhileBusy, updateCard(true, UpdateStatus.Downloaded, postponed = 0, busy = true))
    }

    @Test fun downloadedWhileIdleOffersRestart() {
        assertEquals(UpdateCard.Ready, updateCard(true, UpdateStatus.Downloaded, postponed = 0, busy = false))
    }

    @Test fun noCardOutsidePlayOrWhenThereIsNoUpdate() {
        assertNull(updateCard(false, UpdateStatus.Available(23), postponed = 0, busy = false))
        assertNull(updateCard(false, UpdateStatus.Downloaded, postponed = 0, busy = false))
        assertNull(updateCard(true, UpdateStatus.None, postponed = 0, busy = false))
    }
}
