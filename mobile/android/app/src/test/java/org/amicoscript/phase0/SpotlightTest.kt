package org.amicoscript.phase0

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotlightTest {
    private val phone = Rect(0f, 0f, 360f, 800f)
    private val turned = Rect(0f, 0f, 740f, 320f)

    @Test fun onlyAnExampleCanPointAtTheVisiblePartOfAClippedRow() {
        val row = IntSize(320, 80)
        val whole = Rect(0f, 600f, 320f, 680f)
        val clipped = Rect(0f, 600f, 320f, 650f)
        assertTrue(visibleTipControl(whole, row))
        assertFalse(visibleTipControl(clipped, row))
        assertTrue(visibleTipControl(clipped, row, allowClipped = true))
        assertFalse(visibleTipControl(Rect.Zero, row, allowClipped = true))
    }

    @Test fun wordsGoUnderAControlAtTheTopAndOverOneAtTheBottom() {
        val top = Rect(300f, 60f, 348f, 108f)
        assertEquals(Rect(0f, 148f, 360f, 800f), roomForWords(roomsBeside(phone, top, 40f, 200f)) { 200f })
        val bottom = Rect(300f, 740f, 348f, 788f)
        assertEquals(Rect(0f, 0f, 360f, 700f), roomForWords(roomsBeside(phone, bottom, 40f, 200f)) { 200f })
    }

    @Test fun wordsGoToTheSideWhenTheScreenIsLow() {
        val control = Rect(660f, 80f, 708f, 128f)
        assertEquals(Rect(0f, 0f, 620f, 320f), roomForWords(roomsBeside(turned, control, 40f, 200f)) { 260f })
    }

    @Test fun noRoomEverCoversTheLight() {
        for (screen in listOf(phone, turned)) for (x in 0..300 step 60) for (y in 0..260 step 52) {
            val lit = Rect(x.toFloat(), y.toFloat(), x + 48f, y + 48f)
            for (room in roomsBeside(screen, lit, 8f, 100f)) assertFalse(room.overlaps(lit))
        }
    }

    @Test fun aNarrowSideIsLeftOut() {
        assertTrue(roomsBeside(phone, Rect(160f, 0f, 208f, 800f), 8f, 200f).isEmpty())
    }

    @Test fun wordsThatFitNowhereScrollInTheLargestRoom() {
        val control = Rect(300f, 60f, 348f, 108f)
        assertEquals(Rect(0f, 148f, 360f, 800f), roomForWords(roomsBeside(phone, control, 40f, 200f)) { 2000f })
        assertNull(roomForWords(emptyList()) { 10f })
    }
}
