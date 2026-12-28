package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class ReaderStopsTest {
    private val stops = ReaderStops(reduced = 160, open = 240)

    @Test fun dragSettlesAtTheClosestStop() {
        assertEquals(ReaderPosition.Full, stops.nearest(35f, 0f, ReaderPosition.Reduced))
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

    @Test fun oneDragMovesOneLevelHoweverFarOrFast() {
        assertEquals(ReaderPosition.Reduced, stops.nearest(0f, -5000f, ReaderPosition.Open))
        assertEquals(ReaderPosition.Reduced, stops.nearest(240f, 5000f, ReaderPosition.Full))
        assertEquals(160f..240f, stops.reach(240f, ReaderPosition.Open))
        assertEquals(0f..240f, stops.reach(160f, ReaderPosition.Reduced))
        assertEquals(0f..160f, stops.reach(0f, ReaderPosition.Full))
    }

    @Test fun catchingAMovingSheetDoesNotMakeItJump() {
        assertEquals(40f..240f, stops.reach(40f, ReaderPosition.Open))
        assertEquals(0f..200f, stops.reach(200f, ReaderPosition.Full))
    }

    @Test fun tapAndBackLeaveFullScreenForThePositionItWasOpenedFrom() {
        for (before in listOf(ReaderPosition.Open, ReaderPosition.Reduced)) {
            assertEquals(ReaderPosition.Full, before.onTap(before))
            assertEquals(before, ReaderPosition.Full.onTap(before))
            assertEquals(before, ReaderPosition.Full.onBack(before))
            assertNull(before.onBack(before))
        }
    }

    @Test fun backGestureOnlyPartsTheScreenALittle() {
        assertEquals(0f, backPreview(0f), .001f)
        assertEquals(.2f, backPreview(1f), .001f)
        assertEquals(.2f, backPreview(2f), .001f)
        assertTrue(backPreview(.3f) > backPreview(.1f))
    }
}
