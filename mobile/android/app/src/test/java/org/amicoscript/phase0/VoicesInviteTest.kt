package org.amicoscript.phase0

import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicesInviteTest {
    private val people = listOf("Maria")

    private fun run(done: Boolean = true) = Run("run", "clip", "base", "1", 1, duration = 10.0, cursor = if (done) 1 else 0, nextID = 1, processingSeconds = 1.0)

    @Test fun otherPeopleInvite() = assertTrue(showVoicesInvite(run(), true, null, people, answered = false))

    @Test fun oneAnswerIsEnough() = assertFalse(showVoicesInvite(run(), true, null, people, answered = true))

    @Test fun nothingToAskWithoutPeopleSpeechOrAFinishedText() {
        assertFalse(showVoicesInvite(run(), true, null, emptyList(), answered = false))
        assertFalse(showVoicesInvite(run(), false, null, people, answered = false))
        assertFalse(showVoicesInvite(run(done = false), true, null, people, answered = false))
        assertFalse(showVoicesInvite(null, true, null, people, answered = false))
    }

    @Test fun theDownloadTakesThePlaceOfTheSheet() {
        val request = VoicesRequest(mutableStateOf(null), mutableStateOf(null))
        assertFalse(request.open)
        request.ask("a")
        assertEquals("a", request.asking)
        request.download("a")
        assertNull(request.asking)
        assertEquals("a", request.downloading)
        assertTrue(request.open)
        request.close()
        assertFalse(request.open)
    }
}
