package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidePlaybackTest {
    @Test fun everyPlayStartsStillAndFinishesOnceAfterTwoToFourSeconds() {
        for (play in GuideTiming.entries) {
            assertEquals(GuideStep(0f, false, 0f, 0f, false, false), play.at(0))
            assertTrue(play.name, play.end in 2000L..4000L)
            assertFalse(play.at(play.end - 1).finished)
            assertEquals(GuideStep(0f, false, 1f, 1f, true, true), play.at(play.end))
            assertEquals(play.at(play.end), play.at(play.end + 4000))
        }
    }

    @Test fun tappingLiftsBeforeTheResponseAndListeningThenAdvances() {
        val play = GuideTiming.Listen
        assertTrue(play.at(play.lift - 1).down)
        assertFalse(play.at(play.lift - 1).released)
        assertEquals(0f, play.at(play.lift).after, 0f)
        assertTrue(play.at(play.lift).released)
        assertTrue(play.at(play.lift + 800).after in .3f..0.7f)
        assertEquals(0f, play.at(play.lift + 800).alpha, 0f)
    }

    @Test fun theLineExampleContinuesStopsOrMovesUsingTheRealTapRequest() {
        val tapped = Line(2.0, 3.6, "An example line")
        val next = Line(4.0, 5.6, "The next line")
        fun frame(tap: LineTap, elapsed: Long = GUIDE_LISTEN_MILLIS, wasPlaying: Boolean = false) =
            guideLineFrame(lineSeek(tapped, tap, 0), elapsed, wasPlaying)

        val continued = frame(LineTap.Continue)
        assertTrue(continued.playing)
        assertEquals(1, activeLine(listOf(tapped, next), continued.position))
        assertEquals(GuideLineFrame(2600, true), frame(LineTap.OnlyLine, 600))
        assertEquals(GuideLineFrame(3600, false), frame(LineTap.OnlyLine))
        assertEquals(GuideLineFrame(2000, false), frame(LineTap.MoveOnly))
        assertEquals(continued, frame(LineTap.MoveOnly, wasPlaying = true))
    }

    @Test fun swipingDraggingSpreadingAndHoldingProgressWithTheVisibleFinger() {
        for (play in listOf(GuideTiming.Swipe, GuideTiming.Minutes, GuideTiming.Pinch, GuideTiming.Select)) {
            val down = play.at(640)
            val moving = play.at((720 + play.lift) / 2)
            assertTrue(down.down)
            assertEquals(1f, down.alpha, 0f)
            assertEquals(0f, down.travel, 0f)
            assertTrue(moving.down)
            assertEquals(.5f, moving.travel, .01f)
            assertEquals(1f, play.at(play.lift).travel, 0f)
            assertFalse(play.at(play.lift).down)
        }
    }
}
