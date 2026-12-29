package org.amicoscript.phase0

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ModelPreparationTest {
    private val ticket = DownloadTicket("token", "parakeet", "adapter-v1:hash", "Parakeet", 100L)

    @Test fun probeWaitsWhileRecordingOrTranscribingAndClaimsOnlyWhenIdle() = runBlocking {
        val slot = MutableStateFlow<String?>("recording")
        val attempt = DownloadAttempt(ticket)
        var claims = 0
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            awaitProbeSlot(slot, attempt) {
                claims++
                "probe".takeIf { slot.compareAndSet(null, it) }
            }
        }
        assertFalse(result.isCompleted)
        slot.value = "transcribing"
        assertFalse(result.isCompleted)
        assertEquals(0, claims)
        slot.value = null
        assertEquals("probe", result.await())
        assertEquals(1, claims)
        assertEquals("probe", slot.value)
    }

    @Test fun systemStopUnblocksTheProbeWaitWithoutClaimingTheSlot() = runBlocking {
        val attempt = DownloadAttempt(ticket)
        val slot = MutableStateFlow<String?>("recording")
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { awaitProbeSlot(slot, attempt) { error("Must not claim on stop") } }.isFailure
        }
        attempt.stopped.value = true
        assertTrue(result.await())
        assertEquals("recording", slot.value)
    }

    @Test fun pendingTicketCanBeRestoredAfterProcessDeath() {
        assertEquals(ticket, DownloadTicket.decode(ticket.encode()))
        val mobile = ticket.copy(mobileData = true)
        assertEquals(mobile, DownloadTicket.decode(mobile.encode()))
    }

    @Test fun aLostConnectionIsWaitedForAndProgressStartsThePatienceAgain() {
        var now = 0L
        val patience = TransferPatience { now }
        assertEquals(1500L, patience.after(IOException()))
        assertFalse(patience.stalled)
        repeat(30) { now += 15_000; assertNotNull(patience.after(IOException())) }
        assertTrue(patience.stalled)
        assertEquals(15_000L, patience.after(IOException()))
        patience.progressed()
        assertFalse(patience.stalled)
        now += 9 * 60_000
        assertEquals(1500L, patience.after(IOException()))
        now += 11 * 60_000
        assertNull(patience.after(IOException()))
    }

    @Test fun refusalsWrongFilesAndAFullPhoneDoNotWaitForTheConnection() {
        val patience = TransferPatience { 0L }
        repeat(5) { assertNotNull(patience.after(ModelRefused())) }
        assertNull(patience.after(ModelRefused()))
        assertNull(TransferPatience { 0L }.after(ModelSpace()))
        val wrong = TransferPatience { 0L }
        assertEquals(0L, wrong.after(InvalidWeights()))
        wrong.progressed()
        assertNull(wrong.after(InvalidWeights()))
    }

    @Test fun aTestThatClosesTheAppTwiceDoesNotStartAThirdTime() {
        var disk: String? = null
        fun reopened() = TestGuard({ disk }) { disk = it; true }
        assertTrue(reopened().begin("token"))
        assertTrue(reopened().begin("token"))
        assertFalse(reopened().begin("token"))
        // Retry on screen is a new request, and a test that ends leaves nothing behind.
        assertTrue(reopened().begin("retry"))
        reopened().end()
        assertTrue(reopened().begin("retry"))
        assertTrue(reopened().begin("retry"))
    }
}
