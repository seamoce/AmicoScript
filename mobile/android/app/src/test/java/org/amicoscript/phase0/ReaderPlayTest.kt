package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ReaderPlayTest {
    private val stops = ReaderStops(reduced = 116, open = 216)
    private val open = PlaySpot(180f, 174f, 64f)
    private val reduced = PlaySpot(328f, 82f, 48f)
    private val offsets = (0..2160).map { it / 10f }
    private fun spot(offset: Float) = playSpot(offset, stops, open, reduced)
    private fun rise(offset: Float) = rising(offset, stops)

    @Test fun whiteButtonIsExactAtTheStops() {
        assertEquals(open, spot(216f))
        assertEquals(reduced, spot(116f))
        assertEquals(PlaySpot(217f, 128f, 56f), spot(166f))
    }

    @Test fun whiteButtonStaysInPlaceAboveReduced() {
        offsets.filter { it <= 116f }.forEach { assertEquals(reduced, spot(it)) }
    }

    @Test fun nothingJumps() {
        offsets.zipWithNext { a, b ->
            assertTrue(abs(spot(a).x - spot(b).x) < .5f)
            assertTrue(abs(spot(a).y - spot(b).y) < .5f)
            assertTrue(abs(whiteAlpha(rise(a)) - whiteAlpha(rise(b))) < .01f)
            for (scroll in listOf(0f, 1f)) assertTrue(abs(cobaltAlpha(rise(a), scroll) - cobaltAlpha(rise(b), scroll)) < .01f)
            assertTrue(abs(largeControlsAlpha(reducing(a, stops)) - largeControlsAlpha(reducing(b, stops))) < .01f)
            assertTrue(abs(smallControlsAlpha(reducing(a, stops)) - smallControlsAlpha(reducing(b, stops))) < .01f)
            assertTrue(abs(sheetEdge(a, rise(a), 36f) - sheetEdge(b, rise(b), 36f)) < .5f)
        }
    }

    @Test fun buttonIsNeverUnder48() = offsets.forEach { assertTrue(spot(it).size >= 48f) }

    @Test fun tallerControlsForLargeTextMoveTheButtonWithThem() {
        val tall = ReaderStops(170, 300)
        val low = PlaySpot(176f, 250f, 64f)
        val high = PlaySpot(328f, 136f, 48f)
        assertEquals(low, playSpot(300f, tall, low, high))
        assertEquals(high, playSpot(170f, tall, low, high))
        assertEquals(high, playSpot(0f, tall, low, high))
    }

    @Test fun equalOrZeroStopsStayFinite() {
        for (stops in listOf(ReaderStops(0, 0), ReaderStops(120, 120), ReaderStops(0, 216))) for (offset in listOf(0f, 60f, 120f, 216f)) {
            assertTrue(reducing(offset, stops) in 0f..1f)
            assertTrue(rising(offset, stops) in 0f..1f)
            val spot = playSpot(offset, stops, open, reduced)
            assertTrue(spot.x.isFinite() && spot.y.isFinite() && spot.size in 48f..64f)
        }
        assertEquals(reduced, playSpot(120f, ReaderStops(120, 120), open, reduced))
        assertEquals(1f, rising(0f, ReaderStops(120, 120)), 0f)
    }

    @Test fun eachStopShowsOneButton() {
        for (offset in listOf(216f, 116f)) {
            assertEquals(1f, whiteAlpha(rise(offset)), 0f)
            assertEquals(0f, cobaltAlpha(rise(offset), 1f), 0f)
        }
        assertEquals(0f, whiteAlpha(rise(0f)), 0f)
        assertEquals(1f, cobaltAlpha(rise(0f), 1f), .0001f)
    }

    @Test fun fadesAreSlowBarelyOverlapAndLeaveNoLongGap() {
        val pairs = offsets.map { whiteAlpha(rise(it)) to cobaltAlpha(rise(it), 1f) }
        pairs.forEach { (white, cobalt) ->
            assertTrue("two buttons: $white $cobalt", minOf(white, cobalt) < .2f)
            assertTrue("no button: $white $cobalt", maxOf(white, cobalt) > .16f)
            assertFalse(takesTouches(white) && takesTouches(cobalt))
        }
        // Faint for less than a fifth of the way.
        assertTrue(pairs.count { maxOf(it.first, it.second) < .3f } < 1160 / 5)
        // Each fade takes more than half of the way.
        assertTrue(pairs.count { it.first > 0f && it.first < 1f } > 580)
        assertTrue(pairs.count { it.second > 0f && it.second < 1f } > 580)
    }

    @Test fun pullingTheSheetBringsBackAButtonHiddenByScrolling() {
        assertEquals(0f, cobaltAlpha(1f, 0f), 0f)
        assertTrue(cobaltAlpha(.9f, 0f) > 0f)
        for (rise in listOf(.7f, .6f, .5f)) assertEquals(cobaltAlpha(rise, 1f), cobaltAlpha(rise, 0f), .0001f)
    }

    @Test fun sheetEdgeMeetsTheReducedPlayerAndTheTopOfTheScreen() {
        assertEquals(216f, sheetEdge(216f, rise(216f), 36f), 0f)
        assertEquals(116f, sheetEdge(116f, rise(116f), 36f), 0f)
        assertEquals(-36f, sheetEdge(0f, rise(0f), 36f), 0f)
        assertEquals(0f, sheetEdge(0f, rise(0f), 0f), 0f)
    }

    @Test fun onlyFullScreenTakesLonger() {
        assertEquals(220, settleMillis(ReaderPosition.Open, ReaderPosition.Reduced))
        for (other in ReaderPosition.entries) {
            assertEquals(360, settleMillis(ReaderPosition.Full, other))
            assertEquals(360, settleMillis(other, ReaderPosition.Full))
        }
    }
}
