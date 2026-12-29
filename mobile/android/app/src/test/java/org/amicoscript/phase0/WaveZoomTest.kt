package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveZoomTest {
    private val duration = 2832.0 // 47:12
    private val all = TimeRange(0.0, duration)

    private fun assertRange(from: Double, to: Double, range: TimeRange) {
        assertEquals(from, range.from, .01)
        assertEquals(to, range.to, .01)
    }

    @Test fun theTimeBetweenTheFingersStaysThere() {
        for (held in listOf(.2f, .5f, .8f)) for (now in listOf(.3f, .5f, .7f)) {
            val range = pinched(all, held, now, 6f, duration)
            assertEquals(duration / 6, range.length, .01)
            if (range.from > 0 && range.to < duration) assertEquals(held * duration, range.from + now * range.length, .01)
        }
    }

    @Test fun twoFingersAtTheSameDistancePan() =
        assertRange(400.0, 700.0, pinched(TimeRange(500.0, 800.0), .5f, .5f + 1 / 3f, 1f, duration))

    @Test fun theRangeStopsAtBothEnds() {
        assertRange(0.0, 300.0, pinched(TimeRange(100.0, 400.0), .1f, 1f, 1f, duration))
        assertRange(duration - 300, duration, pinched(TimeRange(2400.0, 2700.0), 1f, 0f, 1f, duration))
        assertEquals(all, pinched(TimeRange(100.0, 400.0), .5f, .5f, .01f, duration))
    }

    @Test fun goingPastTheClosestZoomKeepsTheTimeUnderTheFingers() {
        val range = pinched(TimeRange(600.0, 660.0), .25f, .25f, 1000f, duration)
        assertEquals(MIN_PART_SECONDS, range.length, .001)
        assertEquals(615.0, range.from + .25 * range.length, .01)
    }

    @Test fun shortRecordingsStayWhole() {
        assertFalse(canZoom(4.0))
        assertRange(0.0, 4.0, pinched(TimeRange(0.0, 4.0), .5f, .5f, 8f, 4.0))
        assertTrue(canZoom(20.0))
        assertEquals(MIN_PART_SECONDS, pinched(TimeRange(0.0, 20.0), .5f, .5f, 8f, 20.0).length, .001)
    }

    @Test fun fourHoursReachTheClosestZoom() {
        val hours = 4 * 3600.0
        val range = pinched(TimeRange(0.0, hours), .9f, .9f, 5000f, hours)
        assertEquals(MIN_PART_SECONDS, range.length, .001)
        assertEquals(.9 * hours, range.from + .9 * range.length, .01)
    }

    @Test fun almostEverythingIsEverything() {
        assertNull(partOf(all, duration))
        assertNull(partOf(TimeRange(10.0, duration), duration))
        assertEquals(TimeRange(130.0, 520.0), partOf(TimeRange(130.0, 520.0), duration))
    }

    @Test fun stepsZoomAroundThePlayheadAndMoveByHalf() {
        assertRange(750.0, 1050.0, TimeRange(600.0, 1200.0).scaled(.5, 900.0, duration))
        assertRange(750.0, 1050.0, TimeRange(600.0, 1200.0).scaled(.5, 5.0, duration)) // Not on screen: the middle.
        assertRange(300.0, 1500.0, TimeRange(600.0, 1200.0).scaled(2.0, 900.0, duration))
        assertRange(900.0, 1500.0, TimeRange(600.0, 1200.0).shifted(.5, duration))
        assertRange(0.0, 600.0, TimeRange(100.0, 700.0).shifted(-.5, duration))
    }

    @Test fun theWayBetweenTwoRangesKeepsWhatTheyShare() {
        val near = TimeRange(600.0, 700.0)
        assertEquals(all.from, between(all, near, 0f).from, .001)
        assertEquals(near, between(all, near, 1f))
        for (step in 1..9) between(all, near, step / 10f).let { assertTrue(it.from <= near.from && it.to >= near.to) }
        assertRange(650.0, 750.0, between(near, TimeRange(700.0, 800.0), .5f))
    }

    private fun lines(vararg times: Pair<Double, Double>) = LineTimes(times.mapIndexed { i, (from, to) -> Line(from, to, "text", id = i) })

    @Test fun linesThatOverlapTheRangeAreIn() {
        val times = lines(4.0 to 9.0, 10.0 to 20.0, 20.0 to 30.0, 300.0 to 310.0)
        assertEquals(0..3, times.inside(null))
        assertEquals(1..2, times.inside(TimeRange(15.0, 25.0)))
        assertEquals(2..2, times.inside(TimeRange(20.0, 300.0))) // Touching an edge is not overlapping.
        assertEquals(0..3, times.inside(TimeRange(0.0, 400.0)))
    }

    @Test fun aSilenceHasNoLinesButHasAPlace() {
        val times = lines(4.0 to 9.0, 10.0 to 20.0, 300.0 to 310.0)
        assertEquals(2, times.inside(TimeRange(100.0, 200.0)).first)
        assertTrue(times.inside(TimeRange(100.0, 200.0)).isEmpty())
        assertTrue(times.inside(TimeRange(0.0, 3.0)).isEmpty())
        assertEquals(3, times.inside(TimeRange(400.0, 500.0)).first)
        assertTrue(LineTimes(emptyList()).inside(TimeRange(0.0, 3.0)).isEmpty())
        assertTrue(LineTimes(emptyList()).inside(null).isEmpty())
    }

    @Test fun theSearchAgreesWithEveryLine() {
        val all = List(4000) { Line(it * 3.6, it * 3.6 + 3.1, "text", id = it) }
        val times = LineTimes(all)
        for (from in 0..14_000 step 611) {
            val range = TimeRange(from.toDouble(), from + 97.0)
            assertEquals(all.indices.filter { all[it].isIn(range) }, times.inside(range).toList())
        }
    }

    @Test fun aLineWithoutLengthIsStillFound() =
        assertEquals(0..0, lines(12.0 to 12.0, 40.0 to 41.0).inside(TimeRange(12.0, 22.0)))
}
