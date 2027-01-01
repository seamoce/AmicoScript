package org.amicoscript.phase0

import org.amicoscript.phase0.TranscriptionStatus.Phase
import org.amicoscript.phase0.Waiting.Kind
import org.junit.Assert.*
import org.junit.Test

class NotebookQueueTest {
    private val line = QueueState(listOf(new("b"), new("c")))
    private val current = Transcription("work", "a", "base", "run", fraction = .38f)
    private val stopped = QueueState(listOf(Waiting("a", "base", Kind.Resume, "run")) + line.waiting, paused = true, pausedClip = "a")

    private fun new(clip: String) = Waiting(clip, "base", Kind.New)
    private fun saved(windows: Int) = Run("run", "a", "base", "r", CHECKPOINT_VERSION, 10 * OWNED.toDouble(), windows, 1, 1.0)
    private fun status(work: Transcription? = current, queue: QueueState = line, saved: Run? = null, ready: Set<String> = setOf("base"),
                       known: Set<String> = setOf("a", "b", "c", "d")) =
        transcriptionStatus(work, queue, ready, known, saved)

    @Test fun theRowAtWorkSaysItsStepAndANumberOnlyWhenItMeansSomething() {
        fun row(work: Transcription) = requireNotNull(status(work).current)
        assertEquals(R.string.queue_writing, row(current).phase.label)
        assertEquals(.38f, row(current).percent)
        assertEquals(R.string.pausing, row(current.copy(pausing = true)).phase.label)
        val preparing = requireNotNull(status(current.copy(fraction = null), saved = saved(4)).current)
        assertEquals(R.string.loading_model, preparing.phase.label)
        assertEquals("resuming keeps the bar where it was", .4f, preparing.fraction)
        assertNull(preparing.percent)
        val voices = requireNotNull(status(current.copy(fraction = null, separating = true), saved = saved(10)).current)
        assertEquals(R.string.speaker_separating, voices.phase.label)
        assertEquals(1f, voices.fraction)
        assertNull(voices.percent)
    }

    @Test fun theBarMovesOnlyAtWorkAndNeverTakesAMissingMeasureForZero() {
        fun bar(work: Transcription?, queue: QueueState = line, saved: Run? = null) = requireNotNull(status(work, queue, saved).current).bar
        assertEquals(WorkBar(.38f, moving = true), bar(current))
        assertEquals("a measured zero", WorkBar(0f, moving = true), bar(current.copy(fraction = 0f)))
        assertEquals("the model loads", WorkBar(null, moving = true), bar(current.copy(fraction = null)))
        assertEquals("resuming", WorkBar(.4f, moving = true), bar(current.copy(fraction = null), saved = saved(4)))
        assertEquals("nobody measures the voices", WorkBar(null, moving = true), bar(current.copy(fraction = null, separating = true), saved = saved(10)))
        assertEquals(WorkBar(.38f, moving = false), bar(current.copy(pausing = true)))
        assertEquals("the last known value", WorkBar(.4f, moving = false), bar(null, stopped, saved(4)))
        val unread = requireNotNull(status(null, stopped).current)
        assertEquals(WorkBar(null, moving = false), unread.bar)
        assertNull(unread.percent)
    }

    @Test fun placesHaveTheirWords() {
        assertEquals(listOf(R.string.queue_place_first, R.string.queue_place_second, R.string.queue_place_third, R.string.queue_place_number, R.string.queue_place_number),
            (0..4).map(::placeLabel))
        assertEquals(listOf(0, 1, null, null), listOf("b", "c", "a", "elsewhere").map(status()::place))
        assertEquals(3, status().size)
        assertEquals(0, status(work = null, queue = QueueState()).size)
    }

    @Test fun thePausedRecordingShowsWhatIsSavedAndTheOthersKeepTheirPlace() {
        val paused = status(work = null, queue = stopped, saved = saved(4))
        assertEquals(TranscriptionStatus.Current("a", "run", .4f, Phase.Paused), paused.current)
        assertEquals(.4f, paused.current?.percent)
        assertEquals(listOf(0, 1), listOf("b", "c").map(paused::place))
        assertEquals(3, paused.size)
        assertTrue(paused.paused)
        // While it stops it is on disk already, but it is not shown twice.
        val stopping = status(current.copy(pausing = true), stopped)
        assertEquals(Phase.Pausing, stopping.current?.phase)
        assertEquals(line.waiting, stopping.waiting)
        // While it begins again, the pause is over for the screens.
        val again = status(current.copy(fraction = null), stopped)
        assertEquals(Phase.Preparing, again.current?.phase)
        assertFalse(again.paused)
        assertEquals(line.waiting, again.waiting)
        // Taken out: only the others are left.
        val left = status(work = null, queue = line.copy(paused = true))
        assertNull(left.current)
        assertEquals(line.waiting, left.waiting)
        assertTrue(left.paused)
    }

    @Test fun aRecordingThatWaitsForAModelToArriveIsNotInLineYet() {
        val waiting = QueueState(listOf(Waiting("b", "parakeet"), new("c")))
        assertNull(status(queue = waiting).place("b"))
        assertEquals(0, status(queue = waiting).place("c"))
        assertEquals(0, status(queue = waiting, ready = setOf("base", "parakeet")).place("b"))
    }

    @Test fun aRecordingStillBeingSavedIsNotCounted() {
        val saving = status(known = setOf("a", "c"))
        assertEquals(2, saving.size)
        assertEquals(0, saving.place("c"))
    }

    @Test fun aRecordingWithoutTranscriptOffersTheLineOnlyWhenItWouldWait() {
        fun offer(status: TranscriptionStatus, clip: String = "d", fresh: Boolean = true, modelReady: Boolean = true) = status.offer(clip, fresh, modelReady)
        assertEquals(LineOffer.Join("a"), offer(status()))
        assertNull("choose a model first", offer(status(), modelReady = false))
        assertNull("a transcript keeps its own buttons", offer(status(), fresh = false))
        assertNull(offer(status(work = null, queue = QueueState())))
        val paused = status(work = null, queue = stopped)
        assertEquals(LineOffer.Join(null), offer(paused))
        assertEquals(LineOffer.Join(null), offer(status(current.copy(pausing = true), stopped)))
        assertNull("the paused one keeps Resume", offer(paused, clip = "a", fresh = false))
        assertNull("also when it stopped before the first line", offer(paused, clip = "a"))
        assertEquals(LineOffer.Join(null), offer(status(work = null, queue = line.copy(paused = true))))
    }

    @Test fun aRecordingInLineSaysWhichOneComesBeforeIt() {
        assertEquals(LineOffer.Joined(0, "a", paused = false), status().offer("b", fresh = true, modelReady = true))
        assertEquals(LineOffer.Joined(1, "b", paused = false), status().offer("c", fresh = false, modelReady = false))
        assertEquals(LineOffer.Joined(0, null, paused = true), status(work = null, queue = stopped).offer("b", fresh = true, modelReady = true))
        assertEquals("between two recordings", LineOffer.Joined(0, null, paused = false), status(work = null).offer("b", fresh = true, modelReady = true))
    }

    @Test fun aPausedVersionOpensWithItsButton() {
        val paused = status(work = null, queue = stopped)
        assertEquals(Selection("a", "run"), paused.opening(Selection("a", "newer")))
        assertEquals(Selection("b", "newer"), paused.opening(Selection("b", "newer")))
        assertEquals("a line found by the search stays", Selection("a", "newer", line = 3), paused.opening(Selection("a", "newer", line = 3)))
        assertEquals(Selection("a", "newer"), status().opening(Selection("a", "newer")))
    }

    @Test fun longTitlesFitInASentence() {
        assertEquals("Storia moderna, lezione 7", titleInSentence(" Storia moderna, lezione 7. "))
        val long = titleInSentence("Riunione del comitato per la revisione del regolamento interno, seconda parte")
        assertEquals("Riunione del comitato per la revisione del regolamento…", long)
        assertEquals(61, titleInSentence("a".repeat(200)).length)
    }

    @Test fun rightAwayOnlyWhatIsNewAndOnlyWithAModelReady() {
        fun action(chosen: Boolean = true, modelReady: Boolean = true, hasTurn: Boolean = false, versions: Int = 0) = rightAway(chosen, modelReady, hasTurn, versions)
        assertEquals(RightAway.Start, action())
        assertEquals(RightAway.Leave, action(chosen = false))
        assertEquals(RightAway.Leave, action(chosen = false, hasTurn = true))
        assertEquals(RightAway.Leave, action(modelReady = false))
        assertEquals("imported again, with a transcript", RightAway.Leave, action(versions = 1))
        assertEquals("imported again, already in line or at work", RightAway.Show, action(hasTurn = true, versions = 1))
    }

    @Test fun rightAwayMovesOnlyWhoeverIsStillOnTheSavedRecording() {
        for (review in Review.entries) assertEquals(Selection("a"), Selection("a", review = review).leavingReview("a"))
        for (elsewhere in listOf(Selection(), Selection("b"), Selection("b", review = Review.Imported), Selection("a", "run")))
            assertEquals(elsewhere, elsewhere.leavingReview("a"))
    }
}
