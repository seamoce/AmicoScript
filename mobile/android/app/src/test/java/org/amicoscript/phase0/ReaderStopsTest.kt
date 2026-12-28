package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class ReaderStopsTest {
    private val stops = ReaderStops(reduced = 160, open = 240)

    @Test fun dragSettlesAtTheClosestStop() {
        assertEquals(ReaderPosition.Full, stops.nearest(35f, 0f, ReaderPosition.Open))
        assertEquals(ReaderPosition.Reduced, stops.nearest(170f, 0f, ReaderPosition.Full))
        assertEquals(ReaderPosition.Open, stops.nearest(218f, 0f, ReaderPosition.Reduced))
    }

    @Test fun flingProjectsInTheDirectionOfTheGesture() {
        assertEquals(ReaderPosition.Full, stops.nearest(150f, -700f, ReaderPosition.Reduced))
        assertEquals(ReaderPosition.Reduced, stops.nearest(50f, 700f, ReaderPosition.Full))
        assertEquals(ReaderPosition.Open, stops.nearest(190f, 700f, ReaderPosition.Reduced))
    }

    @Test fun aTieKeepsTheCurrentStop() {
        assertEquals(ReaderPosition.Reduced, stops.nearest(80f, 0f, ReaderPosition.Reduced))
        assertEquals(ReaderPosition.Full, stops.nearest(80f, 0f, ReaderPosition.Full))
        assertEquals(ReaderPosition.Reduced, ReaderStops(120, 120).nearest(120f, 0f, ReaderPosition.Reduced))
    }

    @Test fun tapTogglesTheTwoPlayerSizesAndLeavesFullScreen() {
        assertEquals(ReaderPosition.Reduced, ReaderPosition.Open.onTap())
        assertEquals(ReaderPosition.Open, ReaderPosition.Reduced.onTap())
        assertEquals(ReaderPosition.Reduced, ReaderPosition.Full.onTap())
    }

    @Test fun onlyFullScreenConsumesBack() {
        assertEquals(ReaderPosition.Reduced, ReaderPosition.Full.onBack())
        assertNull(ReaderPosition.Reduced.onBack())
        assertNull(ReaderPosition.Open.onBack())
    }

    @Test fun backGestureOnlyPartsTheScreenALittle() {
        assertEquals(0f, backPreview(0f), .001f)
        assertEquals(.2f, backPreview(1f), .001f)
        assertEquals(.2f, backPreview(2f), .001f)
        assertTrue(backPreview(.3f) > backPreview(.1f))
    }
}
