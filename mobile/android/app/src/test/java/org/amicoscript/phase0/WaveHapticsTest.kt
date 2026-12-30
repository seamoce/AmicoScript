package org.amicoscript.phase0

import android.os.VibrationEffect
import org.junit.Assert.assertEquals
import org.junit.Test

class WaveHapticsTest {
    private val felt = mutableListOf<Pair<Float, Float>>()
    private val pulses = DragPulses(2f) { from, to -> felt += from to to }

    @Test fun everyStepIsFeltAndARestingFingerIsNot() {
        pulses.press(10f, 1000)
        pulses.move(11f, 1016)
        pulses.move(12f, 1032)
        pulses.move(12f, 1048)
        pulses.move(9f, 1064)
        assertEquals(listOf(10f to 12f, 12f to 9f), felt)
    }

    @Test fun aMovingFingerIsFeltOnEveryFrame() {
        pulses.press(0f, 1000)
        for (frame in 1..10) pulses.move(frame * 5f, 1000 + frame * 16L)
        assertEquals(10, felt.size)
    }

    @Test fun pulsesTooCloseTogetherWaitWithoutLosingGround() {
        pulses.press(0f, 1000)
        pulses.move(5f, 1004)
        pulses.move(10f, 1008)
        pulses.move(15f, 1012)
        pulses.move(20f, 1020)
        assertEquals(listOf(0f to 5f, 5f to 20f), felt)
    }

    @Test fun aFastFingerFeelsTheTallestBarItSkipped() {
        val levels = listOf(.1f, .4f, .9f, .3f, .2f)
        assertEquals(.9f, levels.tallest(0f, 4f))
        assertEquals(.9f, levels.tallest(4f, 0f))
        assertEquals(.4f, levels.tallest(.8f, 1.2f))
    }

    @Test fun plainMotorsRunLongerOnTallBars() = assertEquals(listOf(2L, 3L, 4L), listOf(0f, .5f, 1f).map(::pulseLength))

    @Test fun plainMotorsGetThreeStrengths() = assertEquals(
        listOf(VibrationEffect.EFFECT_TICK, VibrationEffect.EFFECT_CLICK, VibrationEffect.EFFECT_HEAVY_CLICK), listOf(.1f, .3f, .8f).map(::presetTick))
}
