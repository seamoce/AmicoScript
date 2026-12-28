package org.amicoscript.phase0

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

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
}
