package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveTouchTest {
    private fun WaveTouch.play(millis: Int) = repeat(millis / 10) { advance(.01f) }
    private fun WaveTouch.heights(rest: Float = .4f) = (0 until 39).map { height(it, rest) }

    @Test fun untouchedBarsKeepTheirHeight() {
        val touch = WaveTouch()
        assertFalse(touch.moving)
        assertEquals(.4f, touch.height(13, .4f), 0f)
    }

    @Test fun barsRiseUnderTheFingerFollowItAndTheOthersGetLower() {
        val touch = WaveTouch()
        touch.press(13f); touch.play(400)
        assertTrue(touch.height(13, .4f) > .9f)
        assertTrue(touch.height(30, .4f) < .25f)
        touch.move(30f); touch.play(400)
        assertTrue(touch.height(30, .4f) > .9f)
        assertTrue(touch.height(13, .4f) < .25f)
    }

    @Test fun lettingGoSettlesInAboutHalfASecondAndThenStops() {
        val touch = WaveTouch()
        touch.press(13f); touch.play(400); touch.release(); touch.play(500)
        touch.heights().forEach { assertEquals(.4f, it, .02f) }
        touch.play(500)
        assertFalse(touch.moving)
        assertEquals(.4f, touch.height(13, .4f), 0f)
    }

    @Test fun aTapSendsTwoCrestsAwayFromThePoint() {
        val touch = WaveTouch()
        touch.tap(19f); touch.play(250)
        val wave = touch.heights()
        assertEquals(wave[12], wave[26], .001f)
        assertTrue(wave[12] > .7f && wave[19] < .3f)
        touch.play(150)
        val later = touch.heights()
        assertTrue(later.take(19).indexOf(later.take(19).max()) < 12)
        touch.play(400)
        assertFalse(touch.moving)
    }

    @Test fun theWaveNeverGrowsPastItsTallestBarOrJumps() {
        val touch = WaveTouch()
        var last = touch.heights(1f)
        touch.press(5f)
        for (step in 0 until 120) {
            if (step == 10) { touch.release(); touch.tap(5f) }
            if (step == 30) touch.press(30f)
            if (step == 60) touch.release()
            touch.advance(.01f)
            val now = touch.heights(1f)
            now.zip(last).forEach { (a, b) -> assertTrue(a <= 1f && kotlin.math.abs(a - b) < .3f) }
            last = now
        }
    }
}
