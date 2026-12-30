package org.amicoscript.phase0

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
}
