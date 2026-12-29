package org.amicoscript.phase0

import android.os.VibrationEffect
import org.junit.Assert.assertEquals
import org.junit.Test

class WaveHapticsTest {
    private val felt = mutableListOf<Float>()
    private val ticks = BarTicks(listOf(.1f, .4f, .9f, .3f, .2f), felt::add)

    @Test fun eachNewBarIsFeltOnceAsStrongAsItIsTall() {
        ticks.press(0, 1000)
        ticks.move(0, 1050)
        ticks.move(1, 1100)
        ticks.move(1, 1200)
        ticks.move(2, 1300)
        ticks.move(1, 1400)
        assertEquals(listOf(.4f, .9f, .4f), felt)
    }

    @Test fun aFastFingerFeelsTheTallestBarItSkipped() {
        ticks.press(0, 1000)
        ticks.move(4, 1010)
        ticks.press(4, 2000)
        ticks.move(0, 2010)
        assertEquals(listOf(.9f, .9f), felt)
    }

    @Test fun ticksTooCloseTogetherWaitWithoutLosingTheTallBar() {
        ticks.press(0, 1000)
        ticks.move(1, 1010)
        ticks.move(2, 1020)
        ticks.move(3, 1030)
        ticks.move(4, 1060)
        assertEquals(listOf(.4f, .9f), felt)
    }

    @Test fun aTapFeelsItsOwnBar() {
        ticks.tap(2)
        assertEquals(listOf(.9f), felt)
    }

    @Test fun plainMotorsGetThreeStrengths() = assertEquals(
        listOf(VibrationEffect.EFFECT_TICK, VibrationEffect.EFFECT_CLICK, VibrationEffect.EFFECT_HEAVY_CLICK), listOf(.1f, .3f, .8f).map(::presetTick))
}
