package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WorkSlotsTest {
    private val slots = WorkSlots()
    private val short = listOf("mic", "save", "discard", "export", "delete", "remove-model", "reader-remove", "voice-identity")
    private val heavy = listOf("model", READER_SUMMARY, READER_TITLE, READER_INSTALL)
    private val whole = listOf("app-update", BACKUP_SAVE, BACKUP_RESTORE)

    private fun work(kind: String) = slots.claim(kind, "")
    private fun import() = slots.claimImport { }

    @Test fun duringAnImportOnlyWhatNeedsTheWholeLibraryOrRestartsTheAppWaits() {
        val id = requireNotNull(import())
        for (kind in short + heavy) {
            assertTrue(kind, sharesWithImport(kind))
            assertNotNull(kind, work(kind))
            slots.operation.value = null
        }
        for (kind in whole) assertNull(kind, work(kind))
        slots.releaseImport(id)
        for (kind in whole) { assertNotNull(kind, work(kind)); slots.operation.value = null }
    }

    @Test fun anImportWaitsForTheSameWorkAndForAnOpenMicrophone() {
        for (kind in whole + "mic") {
            assertNotNull(work(kind))
            assertNull(kind, import())
            slots.operation.value = null
        }
        for (kind in short - "mic" + heavy) {
            assertNotNull(work(kind))
            slots.releaseImport(requireNotNull(import()) { kind })
            slots.operation.value = null
        }
    }

    @Test fun oneImportAtATimeBesideATranscription() {
        assertNotNull(slots.claimTranscription(Waiting("a", "base")))
        val first = requireNotNull(import())
        assertNull(import())
        slots.releaseImport("another")
        assertNull("only its own id gives the slot back", import())
        slots.releaseImport(first)
        assertNotNull(import())
        assertNotNull(slots.transcription.value)
    }

    @Test fun aTranscriptionStartsDuringAnImport() {
        assertNotNull(import())
        assertTrue(slots.canTranscribe)
        assertNotNull(slots.claimTranscription(Waiting("a", "base")))
    }

    @Test fun aCancelAfterTheRecordingIsSavedReachesNobody() {
        var canceled = 0
        val first = requireNotNull(slots.claimImport { canceled++ })
        assertTrue(slots.cancelImport())
        assertEquals(1, canceled)
        slots.releaseImport(first)
        assertFalse(slots.cancelImport())
        assertEquals(1, canceled)
    }

    @Test fun ofTwoThatExcludeEachOtherOnlyOneWins() {
        val threads = Executors.newFixedThreadPool(3)
        try {
            repeat(2_000) { round ->
                val slots = WorkSlots()
                val start = CyclicBarrier(3)
                fun racing(claim: () -> String?) = threads.submit<Boolean> { start.await(); claim() != null }
                val kind = whole[round % whole.size]
                val won = listOf(racing { slots.claimImport { } }, racing { slots.claimImport { } }, racing { slots.claim(kind, "") })
                    .count { it.get(10, TimeUnit.SECONDS) }
                assertEquals(kind, 1, won)
            }
        } finally { threads.shutdownNow() }
    }
}
