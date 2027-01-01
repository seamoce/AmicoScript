package org.amicoscript.phase0

import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class IconMotionTest {
    @Test fun everyIconHasADrawingForBothSizes() {
        for (glyph in Glyph.entries) for (drawing in listOf(glyph.vector, glyph.small)) {
            val paths = (drawing.root.first() as VectorGroup).filterIsInstance<VectorPath>()
            assertTrue("$glyph", paths.single().pathData.size > 3)
        }
    }

    @Test fun everyGestureStartsAndEndsAtRest() {
        for (glyph in Glyph.entries) {
            assertEquals(IconPose(), iconPose(glyph, 0f))
            assertEquals(IconPose(), iconPose(glyph, 1f))
            val last = iconPose(glyph, .999f)
            assertTrue("$glyph jumps at the end", abs(last.x) < .1f && abs(last.y) < .1f && abs(last.wide - 1) < .01f)
            // These look the same after a quarter or half turn, so they may stop there.
            val same = when (glyph) { Glyph.Clear, Glyph.Add -> 90f; Glyph.More -> 180f; else -> 0f }
            assertTrue("$glyph turns at the end", abs(last.turn - same) < .5f)
        }
    }
}
