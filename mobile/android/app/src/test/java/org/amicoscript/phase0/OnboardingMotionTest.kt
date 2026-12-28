package org.amicoscript.phase0

import androidx.compose.runtime.saveable.SaverScope
import kotlinx.coroutines.runBlocking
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

    @Test fun aCompletedDownloadStaysOnTheFullWaveAndCheck() {
        val intro = Introduction(Step.Download)
        intro.downloaded(.85f); intro.play(300)
        intro.modelReady()
        assertEquals(.85f, intro.timeline[Part.Heard], .001f)
        intro.play(8000)
        assertEquals(Step.Ready, intro.step)
        assertEquals(1f, intro.timeline[Part.Heard], .001f)
        assertEquals(1f, intro.timeline[Part.Check], .001f)
        assertEquals(0f, intro.timeline[Part.Percent], .001f)
        assertEquals(1f, intro.timeline[Part.Message7], .001f)
        assertFalse(intro.timeline.moving)
        intro.downloaded(.9f); intro.play(300)
        assertEquals(1f, intro.timeline[Part.Heard], .001f)
    }

    @Test fun theFinalStepRestoresWithoutReplayingTheDownload() {
        val intro = Introduction(Step.Model)
        intro.modelReady() // First model installed from the list.
        val saved = Introduction.Saver.run { SaverScope { true }.save(intro) }
        val restored = requireNotNull(Introduction.Saver.restore(requireNotNull(saved)))
        assertEquals(Step.Ready, restored.step)
        restored.assertResting(told = true)
        assertFalse(restored.timeline.moving)
    }

    @Test fun theFinalStepAndLeaveRespectReducedMotion() {
        val intro = Introduction(Step.Download).apply { still = true }
        intro.modelReady()
        assertEquals(Step.Ready, intro.step)
        assertEquals(1f, intro.timeline[Part.Check], .001f)
        assertFalse(intro.timeline.moving)
        runBlocking { intro.leave { true } }
        assertEquals(Step.Leave, intro.step)
        assertEquals(1f, intro.timeline[Part.Gone], .001f)
        assertFalse(intro.timeline.moving)
    }

    @Test fun anInterruptedLeaveResumesAtTheModel() {
        assertEquals(Step.Model, Introduction.Saver.restore(Step.Leave)?.step)
        assertTrue(Introduction(Step.Reread).timeline[Part.Words] == 1f)
    }
}
