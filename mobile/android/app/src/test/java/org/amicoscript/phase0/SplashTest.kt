package org.amicoscript.phase0

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashTest {
    private val button = Rect(620f, 2110f, 1036f, 2264f)

    @Test fun startsOverTheWholeWindowAndEndsOnTheButton() {
        val start = splashShape(1080f, 2400f, button, 0f)
        for (corner in listOf(Offset(0f, 0f), Offset(1080f, 0f), Offset(0f, 2400f), Offset(1080f, 2400f)))
            assertTrue((corner - start.center).getDistance() <= start.width / 2 + .5f)
        assertEquals(button, splashShape(1080f, 2400f, button, 1f))
    }

    @Test fun staysCentredOnTheButton() {
        val half = splashShape(1080f, 2400f, button, .5f)
        assertEquals(button.center.x, half.center.x, .5f)
        assertEquals(button.center.y, half.center.y, .5f)
    }
}
