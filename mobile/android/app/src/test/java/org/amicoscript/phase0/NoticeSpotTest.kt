package org.amicoscript.phase0

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class NoticeSpotTest {
    private val portrait = Rect(0f, 24f, 360f, 752f)
    private val buttons = Rect(16f, 612f, 344f, 716f)
    private val column = Rect(0f, 40f, 360f, 604f)
    private val back = Rect(16f, 40f, 64f, 88f)

    @Test fun floatsJustAboveTheControls() {
        val clock = listOf(Rect(100f, 357f, 260f, 433f), Rect(90f, 451f, 270f, 475f))
        assertEquals(Offset(0f, 528f), noticeSpot(Size(360f, 84f), portrait, buttons, back, column, clock))
        assertEquals(Offset(0f, 548f), noticeSpot(Size(360f, 64f), portrait, buttons, back, column, clock))
    }

    @Test fun coversTheWaveRatherThanTheClock() {
        val clock = listOf(Rect(100f, 420f, 260f, 496f), Rect(90f, 514f, 270f, 560f))
        assertEquals(Offset(0f, 336f), noticeSpot(Size(360f, 84f), portrait, buttons, back, column, clock))
    }

    @Test fun coversTheClockRatherThanAButton() {
        val clock = listOf(Rect(100f, 120f, 260f, 260f), Rect(90f, 270f, 270f, 560f))
        assertEquals(Offset(0f, 528f), noticeSpot(Size(360f, 84f), portrait, buttons, back, column, clock))
    }

    private val landscape = Rect(0f, 24f, 800f, 336f)
    private val waveSide = Rect(0f, 60f, 404f, 300f)
    private val clock = listOf(Rect(120f, 190f, 284f, 266f), Rect(110f, 276f, 294f, 300f))

    @Test fun staysOnTheSideOfTheControlsInLandscape() {
        val controls = Rect(412f, 128f, 784f, 232f)
        assertEquals(Offset(396f, 44f), noticeSpot(Size(404f, 84f), landscape, controls, null, waveSide, clock))
    }

    @Test fun movesToTheWaveWhenLandscapeHasNoRoomAboveTheControls() {
        val controls = Rect(412f, 90f, 784f, 270f)
        assertEquals(Offset(0f, 106f), noticeSpot(Size(404f, 84f), landscape, controls, Rect(0f, 24f, 48f, 72f), waveSide, clock))
        // Too tall for the wave as well: over the clock, still off every button.
        assertEquals(Offset(0f, 176f), noticeSpot(Size(404f, 160f), landscape, controls, Rect(0f, 24f, 48f, 72f), waveSide, clock))
    }

    @Test fun staysAtTheBottomOfTheTranscript() {
        assertEquals(Offset(0f, 668f), noticeSpot(Size(360f, 84f), portrait, Rect(148f, 190f, 212f, 254f), null, Rect(0f, 264f, 360f, 752f), emptyList()))
        assertEquals(Offset(352f, 252f), noticeSpot(Size(448f, 84f), landscape, Rect(144f, 210f, 208f, 274f), null, Rect(352f, 24f, 800f, 336f), emptyList()))
    }
}
