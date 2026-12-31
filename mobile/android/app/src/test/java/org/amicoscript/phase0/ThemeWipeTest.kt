package org.amicoscript.phase0

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class ThemeWipeTest {
    private val portrait = 1080f to 2400f // Phone upright: width, height.
    private val landscape = 2400f to 1080f // The same phone turned aside.

    private fun diagonalOf(size: Pair<Float, Float>) = hypot(size.first.toDouble(), size.second.toDouble()).toFloat()

    private fun along(size: Pair<Float, Float>, point: Offset): Float {
        val diagonal = diagonalOf(size)
        return (point.x * size.first + point.y * size.second) / (diagonal * diagonal) * diagonal
    }

    @Test fun progressZeroRevealsNothing() {
        for (size in listOf(portrait, landscape)) {
            val (from, to) = wipeEdge(0f, size.first, size.second)
            assertEquals("$size: the fade ends at the very corner", 0f, along(size, to), .01f)
            assertTrue("$size: the band is not on the screen yet", along(size, from) <= 0f)
        }
    }

    @Test fun progressHalfSplitsTheScreen() {
        for (size in listOf(portrait, landscape)) {
            val (from, to) = wipeEdge(.5f, size.first, size.second)
            val diagonal = diagonalOf(size)
            val middle = (along(size, from) + along(size, to)) / 2f
            assertEquals("$size: the middle of the band crosses the middle of the screen", diagonal / 2f, middle, .01f)
            assertTrue("$size: some new theme is already seen", along(size, to) > 0f)
            assertTrue("$size: some old picture still stands", along(size, from) < diagonal)
        }
    }

    @Test fun progressOneRevealsEverything() {
        for (size in listOf(portrait, landscape)) {
            val (from, _) = wipeEdge(1f, size.first, size.second)
            val diagonal = diagonalOf(size)
            assertEquals("$size: the band has left the far corner behind", diagonal, along(size, from), .01f)
        }
    }

    @Test fun theEdgeGrowsWithProgress() {
        for (size in listOf(portrait, landscape)) {
            var last = -Float.MAX_VALUE
            for (step in 0..10) {
                val (_, to) = wipeEdge(step / 10f, size.first, size.second)
                val at = along(size, to)
                assertTrue("$size at $step: the fade never walks back", at >= last)
                last = at
            }
        }
    }

    @Test fun theBandIsAQuarterOfTheDiagonal() {
        for (size in listOf(portrait, landscape)) {
            val (from, to) = wipeEdge(.4f, size.first, size.second)
            assertEquals("soft band", diagonalOf(size) * .25f, along(size, to) - along(size, from), .01f)
        }
    }

    @Test fun emptyScreenGivesNoEdge() {
        val (from, to) = wipeEdge(.5f, 0f, 0f)
        assertEquals(Offset.Zero, from)
        assertEquals(Offset.Zero, to)
    }

    @Test fun aWipeRunsOnlyWhenTheColoursFlip() {
        assertTrue(wipeNeeded(Appearance.Dark, dark = false, systemDark = false))
        assertTrue(wipeNeeded(Appearance.Light, dark = true, systemDark = true))
        assertFalse("System to Dark on a dark phone shows nothing", wipeNeeded(Appearance.Dark, dark = true, systemDark = true))
        assertTrue("System to Light on a dark phone flips the colours", wipeNeeded(Appearance.Light, dark = true, systemDark = true))
        assertFalse(wipeNeeded(Appearance.System, dark = true, systemDark = true))
        assertTrue(wipeNeeded(Appearance.System, dark = false, systemDark = true))
        assertFalse("Choosing what is already chosen moves nothing", wipeNeeded(Appearance.Dark, dark = true, systemDark = false))
    }
}
