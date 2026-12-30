package org.amicoscript.phase0

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TranscriptTimelineTest {
    private val duration = 600.0
    private val track = 600f
    // Uneven rows, a silence of five minutes after the third line, and a late first line.
    private val starts = doubleArrayOf(4.0, 10.0, 12.0, 312.0, 330.0, 480.0, 590.0)
    private val heights = floatArrayOf(60f, 300f, 48f, 90f, 700f, 48f, 120f)

    /** The rows around [index] when its [fraction] is at [y], as the list would lay them out. */
    private fun rows(index: Int, fraction: Float, y: Float): List<RowSpan> {
        var top = y - heights[index] * fraction
        for (i in 0 until index) top -= heights[i]
        return starts.indices.map { i ->
            RowSpan(starts[i], lineEnd(i, starts, duration), top, top + heights[i]).also { top += heights[i] }
        }.filter { it.bottom > 0 && it.top < track }
    }

    @Test fun findsTheLineAndThePlaceInsideIt() {
        assertEquals(LineSpot(0, 0f), lineAt(4.0, starts, duration))
        assertEquals(LineSpot(0, .5f), lineAt(7.0, starts, duration))
        assertEquals(LineSpot(1, 0f), lineAt(10.0, starts, duration))
        assertEquals(LineSpot(5, .5f), lineAt(535.0, starts, duration))
    }

    @Test fun firstAndLastLineTakeTheEnds() {
        assertEquals(LineSpot(0, 0f), lineAt(0.0, starts, duration))
        assertEquals(LineSpot(6, 1f), lineAt(duration, starts, duration))
        assertEquals(duration, lineEnd(6, starts, duration), 0.0)
    }

    @Test fun aSilenceBelongsToTheLineBefore() {
        assertEquals(LineSpot(2, .5f), lineAt(162.0, starts, duration))
        assertEquals(312.0, lineEnd(2, starts, duration), 0.0)
    }

    @Test fun linesWithTheSameStartAndLinesPastTheEndStayInRange() {
        val odd = doubleArrayOf(0.0, 5.0, 5.0, 5.0, 700.0)
        assertEquals(3, lineAt(5.0, odd, duration).index)
        assertEquals(5.0, lineEnd(1, odd, duration), 0.0)
        assertEquals(duration, lineEnd(3, odd, duration), 0.0)
        assertEquals(duration, lineEnd(4, odd, duration), 0.0)
    }

    @Test fun draggingAndReadingAgree() {
        // Also inside the silence, where the same screen answers to more than one time.
        for (second in 0..600) {
            val time = second.toDouble()
            val spot = lineAt(time, starts, duration)
            val y = (time / duration * track).toFloat()
            assertEquals("at $second", time, timeBeside(rows(spot.index, spot.fraction, y), track, duration, time, spot.index == 0), .01)
        }
    }

    @Test fun scrollingPastASilenceKeepsTheNearestReading() {
        // Row 2, the silence, is on screen: the handle fits both before and after it.
        val rows = rows(3, 0f, 312f)
        assertEquals(312.0, timeBeside(rows, track, duration, 320.0), .01)
        assertTrue(timeBeside(rows, track, duration, 0.0) < 13.0)
    }

    @Test fun headerItemsAboveTheFirstLineReadAsTheStart() {
        // The text starts 200 px down: tags, voices and the suggested title are above it.
        val rows = listOf(RowSpan(0.0, 6.0, 200f, 260f), RowSpan(6.0, 9.0, 260f, 600f))
        assertEquals(0.0, timeBeside(rows, track, duration, 0.0, opening = true), 0.0)
    }

    @Test fun aLateFirstLineLeavesTheTimeBeforeItReachable() {
        val late = { top: Float -> listOf(RowSpan(300.0, 360.0, top, 600f)) }
        assertEquals(0.0, timeBeside(late(0f), track, duration, 0.0, opening = true), 0.001)
        assertEquals(120.0, timeBeside(late(120f), track, duration, 120.0, opening = true), 0.001)
    }

    @Test fun theEndOfTheTextIsTheEndOfTheTrack() {
        assertEquals(duration, timeBeside(listOf(RowSpan(580.0, 590.0, 0f, 500f), RowSpan(590.0, 600.0, 500f, 600f)), track, duration, 0.0), 0.001)
        // A card below the last line leaves the rest of the track empty.
        assertEquals(duration, timeBeside(listOf(RowSpan(590.0, 600.0, 0f, 400f)), track, duration, 0.0), 0.001)
    }

    @Test fun aRowTallerThanTheScreenStillMoves() {
        val early = timeBeside(listOf(RowSpan(300.0, 360.0, -100f, 1900f)), track, duration, 0.0)
        val later = timeBeside(listOf(RowSpan(300.0, 360.0, -900f, 1100f)), track, duration, 0.0)
        assertTrue(early in 300.0..360.0 && later in 300.0..360.0 && later > early)
    }

    @Test fun nothingToReadIsTheStart() {
        assertEquals(0.0, timeBeside(emptyList(), track, duration, 0.0), 0.0)
        assertEquals(0.0, timeBeside(listOf(RowSpan(1.0, 2.0, 0f, 10f)), 0f, duration, 0.0), 0.0)
    }

    @Test fun theHandleReachesTheFingerWithoutAJump() {
        assertEquals(0f, catchUp(0f, 20f), 0f) // Held still, nothing moves.
        assertEquals(4f, catchUp(8f, 20f), 0f)
        assertEquals(-4f, catchUp(8f, -20f), 0f) // Slower, but never backwards.
        assertEquals(1f, catchUp(-8f, 1f), 0f)
        var gap = 20f
        repeat(10) { gap -= catchUp(-6f, gap) }
        assertEquals(0f, gap, 0f)
    }

    // An unmeasured list reads as the end. Grab there, then use a track of one pixel per second.
    private fun grabbed() = TranscriptTimeline(LazyListState(), starts, duration).apply { grab(0f) }

    @Test fun draggingPastEitherEndKeepsTheTimePinnedUntilTheFingerReturns() {
        for (direction in listOf(-1f, 1f)) {
            val timeline = grabbed()
            timeline.drag(-300f, track)
            val end = if (direction < 0) 0.0 else duration
            timeline.drag(direction * 340f, track)
            assertEquals(end, timeline.heldTime, .001)
            assertEquals(direction * 40f, timeline.gap, .001f)
            timeline.drag(-direction * 30f, track)
            assertEquals(end, timeline.heldTime, .001)
            assertEquals(direction * 10f, timeline.gap, .001f)
            timeline.drag(-direction * 15f, track)
            assertEquals(end - direction * 5, timeline.heldTime, .001)
            assertEquals(0f, timeline.gap, .001f)
        }
    }

    private fun TestScope.frame() {
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    @Test fun fastDragKeepsThePillLiveAndMovesToTheLatestTargetEvenWhenTheFingerStops() = runTest {
        val timeline = grabbed()
        val moves = mutableListOf<Double?>()
        backgroundScope.launch { timeline.followFinger(testScheduler.timeSource, { false }) { moves += it } }
        frame()
        repeat(5) { step ->
            timeline.drag(-75f, track)
            frame()
            assertEquals(duration - (step + 1) * 75, timeline.time, .001)
            advanceTimeBy(20)
        }
        assertEquals(listOf(null, 525.0), moves)
        frame()
        assertEquals(listOf(null, 525.0, 225.0), moves)
    }

    @Test fun evenASlowJumpLeavesTheFullIntervalForThePill() = runTest {
        val timeline = grabbed()
        val jumpStarts = mutableListOf<Long>()
        backgroundScope.launch {
            timeline.followFinger(testScheduler.timeSource, { false }) { time ->
                if (time != null) {
                    jumpStarts += testScheduler.currentTime
                    delay(150)
                }
            }
        }
        frame()
        timeline.drag(-150f, track)
        frame()
        advanceTimeBy(160) // The first jump finished 10 ms ago.
        timeline.drag(-150f, track)
        frame()
        advanceTimeBy(90)
        frame()
        assertEquals(listOf(0L, 250L), jumpStarts)
    }

    @Test fun visibleRowsAndReleaseBypassTheWaitAndReplacePendingJumps() = runTest {
        val timeline = grabbed()
        val moves = mutableListOf<Double?>()
        backgroundScope.launch { timeline.followFinger(testScheduler.timeSource, { it >= 500 }) { moves += it } }
        frame()
        for (by in listOf(-150f, -150f, 225f, 37.5f, -262.5f, -150f)) {
            timeline.drag(by, track)
            frame()
        }
        assertEquals(listOf(null, 450.0, 525.0, 562.5), moves)
        timeline.release()
        frame()
        assertEquals(listOf(null, 450.0, 525.0, 562.5, 150.0), moves)
        advanceTimeBy(200)
        frame()
        assertEquals(5, moves.size)
    }

    @Test fun anotherScrollCanInterruptAMoveWithoutLosingTheNextDrag() = runTest {
        val timeline = grabbed()
        val moves = mutableListOf<Double>()
        backgroundScope.launch {
            timeline.followFinger(testScheduler.timeSource, { true }) { time ->
                if (time == 450.0) throw CancellationException()
                if (time != null) moves += time
            }
        }
        frame()
        timeline.drag(-150f, track)
        frame()
        timeline.drag(-150f, track)
        frame()
        assertEquals(listOf(300.0), moves)
    }

    @Test fun labelsUseTheSmallestStepThatFits() {
        assertEquals(5, minuteStep(2832.0, 564f, 40f)) // 47:12 on a phone, as designed.
        assertEquals(10, minuteStep(2832.0, 208f, 40f)) // The same on its side.
        assertEquals(1, minuteStep(300.0, 564f, 40f))
        assertEquals(15, minuteStep(3600 * 3.0, 564f, 40f))
        assertEquals(30, minuteStep(3600 * 6.0, 564f, 40f))
        assertEquals(60, minuteStep(3600 * 5.0, 208f, 40f))
    }

    @Test fun aPartMarksOnlyWhatIsInside() {
        val part = TranscriptTimeline(LazyListState(), doubleArrayOf(0.0, 100.0), duration = 600.0, origin = 1200.0, total = 2832.0)
        assertEquals(300f, part.mark(1500.0, track))
        assertEquals(0f, part.mark(1200.0, track))
        assertNull(part.mark(1100.0, track))
        assertNull(part.mark(2000.0, track))
    }
}
