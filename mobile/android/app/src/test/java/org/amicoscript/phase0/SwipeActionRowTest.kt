package org.amicoscript.phase0

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Test

class SwipeActionRowTest {
    private fun settle(velocity: Float, travel: Float) = settleVelocity(velocity, travel, minVelocity = 400f, minTravel = 24f)

    @Test fun aClearFlickKeepsItsSpeedBothWays() {
        assertEquals(900f, settle(900f, 30f), 0f)
        assertEquals(-900f, settle(-900f, -30f), 0f)
    }

    @Test fun aSlowReleaseGoesToTheNearestPlace() = assertEquals(0f, settle(200f, 70f), 0f)

    @Test fun aFastButTinyBrushDoesNotCount() = assertEquals(0f, settle(-2_000f, -10f), 0f)

    @Test fun aLabelOnlyShowsIfTheWholeStackFits() = with(Density(1f)) {
        assertEquals(SwipeActionFit(44, true), swipeActionFit(rowHeight = 66, labelHeight = 18))
        assertEquals(SwipeActionFit(44, false), swipeActionFit(rowHeight = 65, labelHeight = 18))
        assertEquals(SwipeActionFit(44, false), swipeActionFit(rowHeight = 66, labelHeight = 24))
    }

    @Test fun aLowRowKeepsAMarginAroundAnUnlabelledCircle() = with(Density(1f)) {
        assertEquals(SwipeActionFit(39, false), swipeActionFit(rowHeight = 47, labelHeight = 18))
        assertEquals(SwipeActionFit(40, false), swipeActionFit(rowHeight = 48, labelHeight = null))
        assertEquals(SwipeActionFit(44, false), swipeActionFit(rowHeight = 100, labelHeight = null))
    }
}
