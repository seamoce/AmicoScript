package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class RecordingQueueTest {
    private var disk = emptySet<String>()
    private fun open() = RecordingQueue(disk) { disk = it; true }

    @Test fun queuedSaveSurvivesRestartAndWaitsForItsModel() {
        open().add("new-clip", "parakeet")
        val reopened = open()
        assertNull(reopened.next({ true }, { false }, { false }, emptySet()))
        assertEquals("new-clip" to "parakeet", reopened.next({ true }, { false }, { it == "parakeet" }, emptySet()))
    }

    @Test fun deletedAndAlreadyTranscribedRecordingsAreDroppedDurably() {
        val queue = open()
        queue.add("deleted", "parakeet")
        queue.add("manual", "parakeet")
        assertNull(queue.next({ it != "deleted" }, { it == "manual" }, { true }, emptySet()))
        assertTrue(open().pending.value.isEmpty())
    }

    @Test fun anOlderRecordingIsNotDiscoveredOrQueuedWhenAModelIsReady() {
        val queue = open()
        val savedClips = setOf("older", "newly-saved")
        queue.add("newly-saved", "cohere")
        val read = mutableListOf<String>()
        assertEquals("newly-saved" to "cohere", queue.next({ read.add(it); it in savedClips }, { false }, { true }, emptySet()))
        assertEquals(listOf("newly-saved"), read)
        assertFalse(queue.pending.value.containsKey("older"))
    }

    @Test fun foregroundStartFailureLeavesTheEntryForTheNextVisit() {
        open().add("unsent", "cohere")
        assertNull(open().next({ true }, { false }, { true }, setOf("unsent")))
        assertEquals("unsent" to "cohere", open().next({ true }, { false }, { true }, emptySet()))
    }

    @Test fun onlyTranscriptionModelsCanBeWaitedFor() {
        assertTrue(transcribes("parakeet-v3-int8"))
        assertFalse(transcribes(SPEAKER_MODEL))
        assertFalse(transcribes(READER_MODEL))
    }

    @Test fun aRecordingMadeBeforeAnyModelIsWrittenWithTheOneChosenLater() {
        val queue = open()
        assertTrue(queue.choose("parakeet", "first"))
        assertNull(open().next({ true }, { false }, { false }, emptySet()))
        // Parakeet was canceled for a smaller model: whatever waited follows the new choice.
        assertTrue(queue.choose("base"))
        assertEquals("first" to "base", open().next({ true }, { false }, { it == "base" }, emptySet()))
    }
}
