package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Test

class WaitingPhrasesTest {
    @Test fun plainStatusComesFirst() =
        assertEquals(listOf("Scrivo…", "Vado al mio ritmo."), waitingPool("Scrivo…", listOf("Vado al mio ritmo."), pausing = false))

    @Test fun pausingSaysOnlyThat() =
        assertEquals(listOf("Metto in pausa…"), waitingPool("Metto in pausa…", listOf("Vado al mio ritmo."), pausing = true))
}
