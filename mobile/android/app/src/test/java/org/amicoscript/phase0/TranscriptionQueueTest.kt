package org.amicoscript.phase0

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.amicoscript.phase0.TranscriptionQueue.Answer
import org.amicoscript.phase0.Waiting.Kind
import org.junit.Assert.*
import org.junit.Test

/** The line from the app and from the service, with an invented library and no Android. */
@OptIn(ExperimentalCoroutinesApi::class)
class TranscriptionQueueTest {
    private var disk = QueueState()
    private val gone = mutableSetOf<String>()
    private val over = mutableSetOf<String>()

    /** One life of the app. What is on [disk] passes to the next one. */
    private inner class Life(scope: TestScope) : TurnChanges {
        val now = UnconfinedTestDispatcher(scope.testScheduler)
        val slots = WorkSlots()
        val visible = MutableStateFlow(true)
        val changes = MutableStateFlow(0)
        val testing = MutableStateFlow(false)
        val ready = mutableSetOf("base")
        var refuse = false
        val starts = mutableListOf<String>()
        val rests = mutableListOf<Long>()
        val turns = mutableListOf<Turn>()
        val queue = TranscriptionQueue(RecordingQueue(QueueState.decode(disk.encode(), emptySet(), disk.paused, disk.pausedClip)) { disk = it; true }, slots,
            object : QueueFacts {
                override fun useful(entry: Waiting) = entry.clip !in gone && entry.clip !in over
                override fun ready(model: String) = model in this@Life.ready
                override fun deleted(clip: String) = clip in gone
            }, start = { id -> starts += id; !refuse }, testing = { testing }, freed = { changes.value++ }, main = now, disk = now)

        init { scope.backgroundScope.launch(now) { queue.watch(visible, changes) } }

        /** What Android does a moment after a start. */
        fun service() = requireNotNull(queue.take(starts.last()))
        override fun resting(limitMs: Long) { rests += limitMs }
        override fun took(turn: Turn) { turns += turn }
        val clips get() = queue.state.value.waiting.map(Waiting::clip)
        val current get() = slots.transcription.value
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher(), testBody = body)
    private fun new(clip: String, model: String = "base") = Waiting(clip, model, Kind.New)
    private fun version(clip: String) = Waiting(clip, "base", Kind.Resume, "run-$clip")

    @Test fun aVisibleStartGoesOnInTheBackgroundWithoutAnotherStart() = test {
        val app = Life(this)
        assertEquals(Answer.Started, app.queue.ask(new("a"), visible = true))
        assertEquals(Answer.InLine, app.queue.ask(new("b"), visible = true))
        val service = app.service()
        service.started("run-a")
        assertEquals("run-a", app.current?.run)
        app.visible.value = false
        service.completed()
        val b = requireNotNull(service.next(app))
        assertEquals(new("b"), b.request)
        assertEquals(listOf(b), app.turns)
        assertEquals(b.id, app.current?.id)
        service.started("run-b")
        service.completed()
        assertNull(service.next(app))
        service.end()
        assertNull(app.current)
        assertEquals("Android refuses a start from the background", 1, app.starts.size)
        assertEquals(QueueState(), disk)
    }

    @Test fun nothingStartsUntilTheAppIsSeen() = test {
        val app = Life(this)
        app.visible.value = false
        assertEquals(Answer.InLine, app.queue.ask(new("a"), visible = false))
        assertTrue(app.starts.isEmpty())
        app.visible.value = true
        assertEquals(new("a"), app.service().turn.request)
    }

    @Test fun whoAsksIsThereBeforeTheServiceStarts() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true) { assertTrue(app.starts.isEmpty()) }
        assertEquals(1, app.starts.size)
        app.queue.ask(new("b"), visible = true) { fail("It only went in line") }
    }

    @Test fun aRefusedStartGivesTheSlotBackAndWaitsForTheNextVisit() = test {
        val app = Life(this)
        app.refuse = true
        app.queue.add(new("a"))
        assertEquals(1, app.starts.size)
        assertNull(app.current)
        app.changes.value++
        assertEquals("no loop", 1, app.starts.size)
        assertEquals(listOf("a"), app.clips)
        app.refuse = false
        app.visible.value = false
        app.visible.value = true
        assertEquals(new("a"), app.service().turn.request)
    }

    @Test fun aTurnIsTakenOnceAndOnlyWithItsOwnId() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        assertNull(app.queue.take("another"))
        assertNotNull(app.queue.take(app.starts.last()))
        assertNull(app.queue.take(app.starts.last()))
    }

    @Test fun theLineRestsWhileAModelIsTestedAndThenGoesOn() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        app.queue.add(new("c", "fresh"))
        val service = app.service()
        service.started("run-a")
        service.completed()
        app.testing.value = true
        app.visible.value = false
        val next = async { service.next(app) }
        assertEquals(listOf(MODEL_TEST_MS), app.rests)
        assertFalse(next.isCompleted)
        assertNull("the test needs the memory", app.current)
        assertFalse("but nothing else gets in between", app.slots.canTranscribe)
        assertNull(app.slots.claim(READER_SUMMARY, ""))
        assertEquals(Answer.InLine, app.queue.ask(new("b"), visible = true))
        assertNotNull(app.slots.claim("model", ""))
        app.ready += "fresh"
        app.slots.operation.value = null
        app.testing.value = false
        assertEquals(new("c", "fresh"), next.await()?.request)
        assertEquals(1, app.starts.size)
    }

    @Test fun aPauseDuringTheTestResumesTheSameVersionAfterARestart() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        app.queue.add(version("b"))
        app.queue.add(new("c"))
        val service = app.service()
        service.started("run-a")
        service.completed()
        app.testing.value = true
        val next = async { service.next(app) }
        assertTrue(service.stop(USER_PAUSE))
        assertNull(next.await())
        service.end()
        assertTrue(app.slots.canTranscribe)
        assertEquals("only Resume starts the line again", 1, app.starts.size)

        val reopened = Life(this)
        assertTrue(reopened.queue.state.value.paused)
        assertTrue(reopened.starts.isEmpty())
        reopened.queue.resume()
        assertEquals(version("b"), reopened.service().turn.request)
        assertEquals(listOf("b", "c"), reopened.clips)
    }

    @Test fun aPauseIsSavedBeforeTheDecoderLetsGo() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        app.queue.add(new("b"))
        val service = app.service()
        service.started("run-a")
        service.stop(USER_PAUSE)
        // Android closes the app here: next and end never come.
        val reopened = Life(this)
        assertEquals(version("a"), reopened.queue.state.value.unfinished)
        reopened.queue.resume()
        val resumed = reopened.service()
        assertEquals(version("a"), resumed.turn.request)
        resumed.started("run-a")
        assertEquals(listOf("b"), reopened.clips)
        assertFalse(disk.paused)
    }

    @Test fun aPauseBeforeTheVersionExistsKeepsTheLatestTruth() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        app.queue.add(new("b"))
        val service = app.service()
        service.stop(USER_PAUSE)
        assertEquals(new("a"), disk.unfinished)
        service.started("run-a") // It was already on its way.
        assertNull(service.next(app))
        assertEquals(version("a"), disk.unfinished)
        assertEquals(listOf("a", "b"), app.clips)
    }

    @Test fun aTranscriptCompletedDuringThePauseIsNotDoneAgain() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        app.queue.add(new("b"))
        val service = app.service()
        service.started("run-a")
        service.stop(USER_PAUSE)
        service.completed()
        assertNull(service.next(app))
        service.end()
        assertEquals(listOf("b"), app.clips)
        assertTrue(disk.paused)
        assertNull(disk.unfinished)
    }

    @Test fun deletingOrLeavingTheVoicesOutConcernsOnlyThatRecording() = test {
        for (reason in listOf(RECORDING_DELETED, VOICES_CANCELED)) {
            disk = QueueState()
            val app = Life(this)
            app.queue.ask(new("a"), visible = true)
            app.queue.add(new("b"))
            val service = app.service()
            service.started("run-a")
            assertTrue(service.stop(reason))
            assertFalse(service.stop(reason))
            assertEquals(reason, new("b"), service.next(app)?.request)
            assertNull("the next one begins clean", service.stopped)
        }
    }

    @Test fun aPauseWinsOverADeletionAndForgetsTheDeletedRecording() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        app.queue.add(new("b"))
        val service = app.service()
        service.started("run-a")
        gone += "a"
        service.stop(RECORDING_DELETED)
        assertTrue(service.stop(USER_PAUSE))
        assertNull(service.next(app))
        assertEquals(listOf("b"), app.clips)
        assertTrue(disk.paused)
    }

    @Test fun aFailureLeavesTheOthersAndIsNotTriedAgainInTheSameVisit() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        app.queue.add(new("b"))
        val service = app.service()
        app.queue.add(new("a")) // Asked again while at work.
        service.failed()
        assertEquals(new("b"), service.next(app)?.request)
        service.started("run-b")
        service.completed()
        assertNull(service.next(app))
        service.end()
        assertEquals(1, app.starts.size)
        assertEquals(listOf("a"), app.clips)
    }

    @Test fun aTestThatNeverEndsDoesNotHoldTheServiceForever() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        app.queue.add(new("b"))
        val service = app.service()
        service.started("run-a")
        service.completed()
        app.testing.value = true
        val next = async { service.next(app) }
        assertNotNull(app.slots.claim("model", ""))
        advanceTimeBy(MODEL_TEST_MS + 1)
        assertNull("the test still has the memory", next.await())
        service.end()
        assertEquals(1, app.starts.size)
        app.testing.value = false
        app.slots.operation.value = null
        assertEquals("the visible app takes over", new("b"), app.service().turn.request)
    }

    @Test fun anOldServiceCannotTouchTheTurnOfANewOne() = test {
        val app = Life(this)
        app.queue.ask(new("a"), visible = true)
        val old = app.service()
        old.started("run-a")
        old.stop("foreground_service_timeout")
        assertNull(old.next(app))
        old.end()
        app.queue.resume()
        val fresh = app.service()
        old.end()
        old.update { copy(pausing = true) }
        assertEquals(fresh.turn.id, app.current?.id)
        assertEquals(false, app.current?.pausing)
    }
}
