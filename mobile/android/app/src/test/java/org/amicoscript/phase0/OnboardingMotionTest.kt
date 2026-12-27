package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingMotionTest {
    private fun Introduction.play(millis: Int) = repeat(millis / 10) { timeline.advance(10f) }
    private fun Introduction.assertResting(told: Boolean) =
        resting(step, told).forEach { (part, value) -> assertEquals("$part in step $step", value, timeline[part], .001f) }

    @Test fun everyStepEndsAtItsRestingPlace() {
        val intro = Introduction()
        for (step in Step.Welcome..Step.Model) { intro.go(step); intro.play(8000); intro.assertResting(told = true); assertFalse(intro.timeline.moving) }
        intro.go(Step.Download); intro.play(8000); intro.assertResting(told = false)
        intro.go(Step.Model); intro.play(8000); intro.assertResting(told = true)
    }

    @Test fun tappingThroughNeverJumpsAndStillArrives() {
        val intro = Introduction()
        for (step in listOf(1, 2, 3, 4, 5, 4, 3, 4, 5)) {
            val before = Part.entries.associateWith { intro.timeline[it] }
            intro.go(step)
            for ((part, value) in before) assertEquals("$part entering $step", value, intro.timeline[part], 0f)
            intro.play(170)
        }
        intro.play(8000)
        intro.assertResting(told = true)
    }

    @Test fun aSceneAlreadySeenDoesNotReplay() {
        val intro = Introduction(Step.Welcome)
        intro.go(Step.Record); intro.play(5000)
        intro.go(Step.Write); intro.play(300)
        intro.go(Step.Record); intro.play(1000)
        assertFalse(intro.timeline.moving)
        intro.assertResting(told = true)
    }

    @Test fun withoutAnimationsEveryStepIsCompleteAtOnce() {
        val intro = Introduction(Step.Welcome).apply { still = true }
        for (step in Step.Record..Step.Model) { intro.go(step); assertFalse(intro.timeline.moving); intro.assertResting(told = true) }
    }

    @Test fun theWaveFollowsTheDownload() {
        val intro = Introduction(Step.Model)
        intro.go(Step.Download); intro.play(1500)
        intro.downloaded(.4f); intro.play(100); intro.downloaded(.6f); intro.play(300)
        assertEquals(.6f, intro.timeline[Part.Heard], .001f)
    }

    @Test fun anInterruptedLeaveResumesAtTheModel() {
        assertEquals(Step.Model, Introduction.Saver.restore(Step.Leave)?.step)
        assertTrue(Introduction(Step.Reread).timeline[Part.Words] == 1f)
    }
}
