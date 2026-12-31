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

    private fun Introduction.pose() = Part.entries.associateWith { timeline[it] }
    private fun Introduction.release(velocity: Float = 0f) = releaseSwipe(velocity, flick = 3f, stillDistance = .3f)
    private fun Introduction.grab(last: Int = Step.Model) = assertTrue(beginSwipe(last))

    @Test fun theFingerDissolvesTheWordsAndMovesOneScene() {
        val intro = Introduction(Step.Welcome)
        intro.grab()
        intro.dragBy(.5f)
        assertEquals(Step.Welcome, intro.step)
        assertEquals(.5f, intro.swipeProgress, 0f)
        assertEquals(1.5f, intro.timeline[Part.Message1], 0f)
        assertEquals(.5f, intro.timeline[Part.Message2], 0f)
        assertEquals(.5f, intro.timeline[Part.Segments], 0f)
        assertTrue(intro.messageShift(Step.Welcome) < 0f)
        assertTrue(intro.messageShift(Step.Record) > 0f)
        assertTrue(intro.timeline[Part.MarkGather] > .8f)
        assertEquals(0f, intro.timeline[Part.Line], 0f)
        intro.dragBy(.5f)
        assertEquals(Step.Welcome, intro.step)
        assertEquals(resting(Step.Record, false), intro.pose())
    }

    @Test fun theCardOpensAfterTheLinesLeaveAndThePathCanRunBackwards() {
        val intro = Introduction(Step.Reread)
        intro.grab()
        intro.dragBy(.3f)
        assertEquals(0f, intro.timeline[Part.Lines], 0f)
        assertTrue(intro.timeline[Part.Open] < 1f)
        assertTrue(intro.timeline[Part.Model] < 1f)
        assertEquals(1f, intro.timeline[Part.Card], 0f)
        val halfway = intro.pose()
        intro.dragBy(.7f)
        intro.release()
        intro.assertResting(told = true)
        intro.grab()
        intro.dragBy(-.7f)
        halfway.forEach { (part, at) -> assertEquals(part.name, at, intro.timeline[part], .0001f) }
        intro.release()
        intro.play(500)
        intro.assertResting(told = true)
        assertEquals(Step.Reread, intro.step)
    }

    @Test fun aShortDragReturnsAndDoesNotTellThePreviewedScene() {
        val intro = Introduction(Step.Welcome)
        intro.grab()
        intro.dragBy(.25f)
        val lifted = intro.pose()
        intro.release()
        assertEquals(lifted, intro.pose())
        intro.play(500)
        assertEquals(Step.Welcome, intro.step)
        intro.assertResting(told = false)
        intro.grab()
        intro.dragBy(.6f)
        intro.release()
        intro.play(200)
        assertEquals(Step.Welcome, intro.step)
        intro.play(50)
        assertEquals(Step.Record, intro.step)
        intro.assertResting(told = false)
        intro.play(4000)
        intro.assertResting(told = true)
        intro.grab(); intro.dragBy(-1f); intro.release()
        intro.grab(); intro.dragBy(1f)
        assertEquals(7f, intro.timeline[Part.Seconds], 0f)
        intro.release()
        assertFalse(intro.timeline.moving)
        intro.assertResting(told = true)
    }

    @Test fun aReturningSwipeResumesAnUnfinishedSceneAtTheSameFrame() {
        val intro = Introduction(Step.Welcome)
        intro.go(Step.Record)
        intro.play(2000)
        val before = intro.pose()
        assertTrue(intro.timeline[Part.Shown] in .1f..0.9f)
        intro.grab(); intro.dragBy(.25f)
        val preview = intro.pose()
        intro.play(4000)
        assertEquals(preview, intro.pose())
        intro.release(); intro.play(230)
        assertEquals(before, intro.pose())
        intro.play(200); assertTrue(intro.timeline[Part.Shown] > before.getValue(Part.Shown))
        intro.play(3000); intro.assertResting(told = true)
    }

    @Test fun aFlickCompletesAShortDragAndCarriesItsSpeed() {
        val flick = Introduction(Step.Write)
        val slow = Introduction(Step.Write)
        for (intro in listOf(flick, slow)) { intro.grab(); intro.dragBy(.14f) }
        flick.release(velocity = 4f)
        slow.release(velocity = 0f)
        flick.play(30); slow.play(30)
        assertTrue(flick.swipeProgress > .14f)
        assertTrue(slow.swipeProgress < .14f)
        flick.play(500); slow.play(500)
        assertEquals(Step.Reread, flick.step)
        assertEquals(Step.Write, slow.step)
    }

    @Test fun aDragCanReverseThroughItsStartingPoint() {
        val intro = Introduction(Step.Write)
        val atRest = intro.pose()
        intro.grab(); intro.dragBy(.5f); intro.dragBy(-.5f)
        assertEquals(atRest, intro.pose())
        intro.dragBy(-.5f)
        assertEquals(1.5f, intro.timeline[Part.Message2], 0f)
        assertEquals(0f, intro.timeline[Part.Message4], 0f)
        intro.release(velocity = -2f); intro.play(500)
        assertEquals(Step.Record, intro.step)
        intro.assertResting(told = true)
    }

    @Test fun settlingCanBeGrabbedAndReversedWithoutAJump() {
        val intro = Introduction(Step.Write)
        intro.grab(); intro.dragBy(.45f); intro.release(velocity = 2f); intro.play(40)
        val before = intro.pose()
        val progress = intro.swipeProgress
        intro.grab()
        assertEquals(before, intro.pose())
        intro.play(400)
        assertEquals(before, intro.pose())
        intro.dragBy(-progress - .55f)
        intro.release(); intro.play(500)
        assertEquals(Step.Record, intro.step)
        intro.assertResting(told = true)
    }

    @Test fun theTimedPassageCanBeGrabbedWithoutMovingOrCommittingIt() {
        val intro = Introduction(Step.Welcome)
        intro.go(Step.Record); intro.play(450)
        assertEquals(Step.Record, intro.navigationStep)
        assertEquals(Step.Welcome, intro.step)
        val before = intro.pose()
        intro.grab()
        assertEquals(before, intro.pose())
        assertEquals(0f, intro.messageShift(Step.Welcome), 0f)
        assertEquals(1f - before.getValue(Part.Message1), intro.messageVertical(Step.Welcome), 0f)
        intro.dragBy(-intro.swipeProgress)
        intro.release(); intro.assertResting(told = false)
        assertEquals(Step.Welcome, intro.step)
    }

    @Test fun aSwipeRespectsAllEdgesAndTheReplayLimit() {
        val welcome = Introduction(Step.Welcome)
        welcome.grab(); welcome.dragBy(-1f)
        assertTrue(welcome.edgePull in -.3f..-0.01f)
        welcome.release(velocity = -5f); welcome.play(500)
        assertEquals(0f, welcome.edgePull, 0f)
        assertEquals(Step.Welcome, welcome.step)
        for ((last, step) in listOf(Step.Reread to Step.Reread, Step.Model to Step.Model)) {
            val intro = Introduction(step)
            intro.grab(last); intro.dragBy(1f)
            assertTrue(intro.edgePull in .01f..0.3f)
            intro.release(velocity = 5f); intro.play(500)
            assertEquals(step, intro.step)
            intro.assertResting(told = true)
            intro.grab(last); intro.dragBy(-1f); intro.release()
            assertEquals(step - 1, intro.step)
        }
        for (step in listOf(Step.Launch, Step.Download, Step.Ready, Step.Leave)) assertFalse(Introduction(step).beginSwipe(Step.Model))
    }

    @Test fun withoutAnimationsASwipeOnlyChangesTheStepAfterTheOldReleaseDistance() {
        val intro = Introduction(Step.Welcome).apply { still = true }
        intro.grab(); intro.dragBy(.25f); intro.release(velocity = 6f)
        assertEquals(Step.Welcome, intro.step)
        intro.grab(); intro.dragBy(.6f)
        assertFalse(intro.swiping)
        assertEquals(0f, intro.swipeProgress, 0f)
        intro.assertResting(told = false)
        intro.release()
        assertEquals(Step.Record, intro.step)
        intro.assertResting(told = true)
        assertFalse(intro.timeline.moving)
    }

    @Test fun backgroundingAndRotationKeepACommittedStep() {
        val intro = Introduction(Step.Reread)
        intro.grab(); intro.dragBy(.6f); intro.release(); intro.play(50)
        val saved = Introduction.Saver.run { SaverScope { true }.save(intro) }
        val restored = requireNotNull(Introduction.Saver.restore(requireNotNull(saved)))
        assertEquals(Step.Reread, restored.step)
        restored.assertResting(told = true)
        intro.cancelPassage(); intro.play(500)
        intro.assertResting(told = true)
        assertEquals(Step.Reread, intro.step)
    }

    @Test fun anInterruptedLeaveResumesAtTheModel() {
        assertEquals(Step.Model, Introduction.Saver.restore(Step.Leave)?.step)
        assertTrue(Introduction(Step.Reread).timeline[Part.Words] == 1f)
    }
}
