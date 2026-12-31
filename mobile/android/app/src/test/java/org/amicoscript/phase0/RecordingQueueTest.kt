package org.amicoscript.phase0

import org.amicoscript.phase0.Waiting.Kind
import org.junit.Assert.*
import org.junit.Test

class RecordingQueueTest {
    private var disk = Triple<String?, Set<String>, Boolean>(null, emptySet(), false)
    private var stopped: String? = null
    private var full = false
    private fun open() = RecordingQueue(QueueState.decode(disk.first, disk.second, disk.third, stopped)) {
        if (!full) { disk = Triple(it.encode(), emptySet(), it.paused); stopped = it.pausedClip }
        !full
    }
    private fun RecordingQueue.next(ready: (String) -> Boolean = { true }) = next({ true }, ready)
    private val RecordingQueue.clips get() = state.value.waiting.map(Waiting::clip)
    private fun new(clip: String, model: String = "base", language: String? = null) = Waiting(clip, model, Kind.New, language = language)

    /** What the service does with the line when a recording stops for [reason]. */
    private fun RecordingQueue.after(reason: String?, unfinished: Waiting? = null): Waiting? {
        if (stopsQueue(reason)) pause(unfinished)
        return next()
    }

    @Test fun entriesSavedByOlderVersionsAreStillRead() {
        disk = Triple(null, setOf("first/parakeet-v3-int8", "broken", "/base", "second/base"), false)
        val queue = open()
        assertEquals(setOf(Waiting("first", "parakeet-v3-int8"), Waiting("second", "base")), queue.state.value.waiting.toSet())
        assertTrue(queue.state.value.waiting.all { it.kind == Kind.First })
        queue.add(new("third"))
        assertEquals("third", open().clips.last())
        assertEquals(3, open().clips.size)
    }

    @Test fun everyRequestSurvivesARestartInOrderWithItsModelLanguageAndVersion() {
        val asked = listOf(new("c", "cohere", "it"), Waiting("a", "base", Kind.Resume, "run-a"), Waiting("b", SPEAKER_MODEL, Kind.Voices, "run-b"), Waiting("d", "tiny"))
        open().run { asked.forEach { assertTrue(add(it)) } }
        assertEquals(asked, open().state.value.waiting)
        assertNull(Waiting.decode("clip/base/Unknown//"))
        assertNull(Waiting.decode("clip/base/Resume//"))
        assertNull(Waiting.decode(""))
    }

    @Test fun askingAgainKeepsThePlaceAndTheLatestRequest() {
        val queue = open()
        queue.add(new("a")); queue.add(new("b")); queue.add(new("a", "cohere", "en"))
        assertEquals(listOf(new("a", "cohere", "en"), new("b")), queue.state.value.waiting)
        // Its transcription will tell the voices apart too.
        queue.add(Waiting("b", SPEAKER_MODEL, Kind.Voices, "older"))
        assertEquals(new("b"), queue.state.value.waiting[1])
    }

    @Test fun theNextOneStartsAfterASuccess() {
        val queue = open()
        queue.add(new("a")); queue.add(new("b"))
        val a = requireNotNull(queue.next())
        assertEquals("a", a.clip)
        queue.started(a)
        assertEquals("b", queue.after(reason = null)?.clip)
        assertEquals(listOf("b"), open().clips)
    }

    @Test fun aFailureNeitherBlocksTheOthersNorLoops() {
        val queue = open()
        queue.add(new("a")); queue.add(new("b"))
        queue.tried += "a" // It could not even start, so it is still in line.
        assertEquals("b", queue.next()?.clip)
        queue.started(new("b"))
        assertNull(queue.next())
        assertEquals("the next visit tries again", "a", open().next()?.clip)
        queue.add(new("a", "cohere"))
        assertEquals("so does asking again", "a", queue.next()?.clip)
    }

    @Test fun aRecordingThatCannotBeReadStaysInLineWithoutStoppingTheOthers() {
        val queue = open()
        queue.add(new("unreadable")); queue.add(new("b"))
        assertEquals("b", queue.next({ if (it.clip == "unreadable") null else true }, { true })?.clip)
        assertEquals(listOf("unreadable", "b"), queue.clips)
    }

    @Test fun aPauseStopsTheWholeLineAndSurvivesClosingTheApp() {
        val queue = open()
        listOf("a", "b", "c").forEach { queue.add(new(it)) }
        queue.started(new("a"))
        val rest = Waiting("a", "base", Kind.Resume, "run-a")
        assertNull(queue.after(USER_PAUSE, rest))
        val reopened = open()
        assertTrue(reopened.state.value.paused)
        assertEquals(listOf("a", "b", "c"), reopened.clips)
        assertNull(reopened.next())
        // Another request goes in line. Only the paused one, or an explicit resume, starts the line again.
        assertEquals(rest, reopened.state.value.unfinished)
        assertFalse(reopened.state.value.startsNow("d", running = false))
        assertTrue(reopened.state.value.startsNow("a", running = false))
        reopened.add(new("d"))
        assertNull(reopened.next())
        assertTrue(reopened.resume())
        assertEquals(rest, open().next())
        assertEquals(listOf("a", "b", "c", "d"), open().clips)
    }

    @Test fun aPauseHoldsEvenWithAFullDisk() {
        val queue = open()
        queue.add(new("b"))
        full = true
        queue.pause(Waiting("a", "base", Kind.Resume, "run-a"))
        assertEquals(listOf("a", "b"), queue.clips)
        assertNull(queue.next())
        assertFalse(queue.add(new("c")))
    }

    @Test fun aPauseWithNothingLeftDoesNotHoldBackTheNextRequest() {
        val queue = open()
        queue.pause(null)
        assertFalse(queue.state.value.paused)
        queue.pause(Waiting("a", "base", Kind.Resume, "run-a"))
        queue.drop("a")
        assertFalse(queue.state.value.paused)
        assertTrue(queue.state.value.startsNow("b", running = false))
        assertFalse(queue.state.value.startsNow("b", running = true))
    }

    @Test fun onlyAPauseOrAStopByAndroidStopsTheLine() {
        for (reason in listOf(USER_PAUSE, "foreground_service_timeout", "service_destroyed")) assertTrue(reason, stopsQueue(reason))
        for (reason in listOf(null, RECORDING_DELETED, VOICES_CANCELED)) assertFalse("$reason", stopsQueue(reason))
        val queue = open()
        queue.add(new("b"))
        assertEquals("b", queue.after(RECORDING_DELETED)?.clip)
        assertEquals("b", queue.after(VOICES_CANCELED)?.clip)
    }

    @Test fun deletingRecordingsInLineLeavesTheOthersInOrder() {
        val queue = open()
        listOf("a", "b", "c").forEach { queue.add(new(it)) }
        queue.drop("b")
        assertEquals(listOf("a", "c"), open().clips)
        // Gone from the library, but not yet from the line.
        assertEquals("c", queue.next({ it.clip != "a" }, { true })?.clip)
        assertEquals(listOf("c"), open().clips)
    }

    @Test fun onlyWhatIsStillNeededIsDone() {
        fun run(id: String, done: Boolean, revision: String = "r") = Run(id, "clip", "base", revision, CHECKPOINT_VERSION, 10.0, if (done) 1 else 0, 1, 1.0)
        val part = listOf(run("part", false))
        val whole = listOf(run("whole", true))
        assertEquals(true, Waiting("clip", "base").useful(true, emptyList(), "r"))
        assertEquals(false, Waiting("clip", "base").useful(true, whole, "r"))
        assertEquals(true, new("clip").useful(true, whole, "r"))
        assertEquals(false, new("clip").useful(false, whole, "r"))
        assertEquals(true, Waiting("clip", "base", Kind.Resume, "part").useful(true, part, "r"))
        assertEquals("an update changed the model setup", false, Waiting("clip", "base", Kind.Resume, "part").useful(true, part, "newer"))
        assertEquals(false, Waiting("clip", "base", Kind.Resume, "whole").useful(true, whole, "r"))
        assertEquals(true, Waiting("clip", SPEAKER_MODEL, Kind.Voices, "whole").useful(true, whole, null))
        assertEquals(false, Waiting("clip", SPEAKER_MODEL, Kind.Voices, "part").useful(true, part, null))
    }

    @Test fun aRecordingStillBeingSavedKeepsItsPlaceAndADiscardedOneLeaves() {
        var draft = true
        var clip = false
        val queue = open()
        queue.add(Waiting("saving", "base")); queue.add(new("b"))
        fun next() = queue.next({ if (it.clip != "saving") true else it.useful(recordingExists({ draft }, { clip }), emptyList(), "r") }, { true })?.clip
        assertEquals("the others go on", "b", next())
        assertEquals(listOf("saving", "b"), open().clips)
        // The save can end between the two reads: the recording is there before its draft goes away.
        assertEquals(true, recordingExists({ true.also { clip = true; draft = false } }, { clip }))
        assertEquals("saving", next())
        clip = false // Deleted, or its draft discarded.
        assertEquals("b", next())
        assertEquals(listOf("b"), open().clips)
    }

    @Test fun aRecordingWaitsForItsModelWithoutHoldingBackTheOnesThatAreReady() {
        val queue = open()
        queue.choose("parakeet", "first")
        queue.add(new("second", "base"))
        assertEquals("second", queue.next { it == "base" }?.clip)
        // Parakeet was canceled for a smaller model: whatever waited for one follows, an explicit choice does not.
        queue.add(new("third", "cohere"))
        assertTrue(queue.choose("tiny"))
        assertEquals(listOf("tiny", "base", "cohere"), open().state.value.waiting.map(Waiting::model))
        assertEquals("first", open().next { it == "tiny" }?.clip)
    }

    @Test fun onlyTranscriptionModelsCanBeWaitedFor() {
        assertTrue(transcribes("parakeet-v3-int8"))
        assertFalse(transcribes(SPEAKER_MODEL))
        assertFalse(transcribes(READER_MODEL))
    }

    @Test fun modelsAtWorkOrAboutToWorkCannotBeRemoved() {
        val current = Transcription("work", "a", "base")
        val line = QueueState(listOf(new("b", "cohere"), Waiting("c", "parakeet"), Waiting("d", SPEAKER_MODEL, Kind.Voices, "run")))
        assertEquals(setOf("base", "cohere", SPEAKER_MODEL), modelsInUse(current, line))
        assertEquals(setOf("base", SPEAKER_MODEL), modelsInUse(current.copy(separating = true), QueueState()))
        // Resuming would otherwise find nothing to work with.
        assertEquals(setOf("cohere", SPEAKER_MODEL), modelsInUse(null, line.copy(paused = true)))
    }

    @Test fun takingOutThePausedRecordingLeavesTheOthersPaused() {
        val queue = open()
        listOf("b", "c").forEach { queue.add(new(it)) }
        queue.pause(Waiting("a", "base", Kind.Resume, "run-a"))
        queue.drop("a")
        val left = open().state.value
        assertTrue(left.paused)
        assertNull(left.unfinished)
        assertFalse("only Resume starts the line again", left.startsNow("b", running = false))
        assertTrue(queue.resume())
        assertEquals("b", queue.next()?.clip)
        // A pause that came once the transcript was complete stops the line, but names no recording.
        queue.pause(null)
        assertTrue(queue.state.value.paused)
        assertNull(queue.state.value.unfinished)
    }
}
