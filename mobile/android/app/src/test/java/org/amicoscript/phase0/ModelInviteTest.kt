package org.amicoscript.phase0

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelInviteTest {
    private val models = listOf("base", "parakeet")
    private fun run(done: Boolean = true) = Run("run", "clip", "base", "1", 1, duration = 10.0, cursor = if (done) 1 else 0, nextID = 1, processingSeconds = 1.0)

    @Test fun aFinishedTranscriptInvites() = assertTrue(showModelInvite(run(), 1, true, models, answered = false))

    @Test fun oneAnswerIsEnough() = assertFalse(showModelInvite(run(), 1, true, models, answered = true))

    @Test fun nothingToReadOrCompareShowsNothing() {
        assertFalse(showModelInvite(null, 0, false, models, answered = false))
        assertFalse(showModelInvite(run(done = false), 1, true, models, answered = false))
        assertFalse(showModelInvite(run(), 1, false, models, answered = false))
        assertFalse(showModelInvite(run(), 2, true, models, answered = false))
        assertFalse(showModelInvite(run(), 1, true, listOf("base"), answered = false))
    }
}
