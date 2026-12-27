package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ClipTitleTest {
    private fun title(name: String) = Clip("id", name, "", 16_000, 0.0, 0, File("a"), File("b")).fileTitle

    @Test fun importedFilesKeepTheirNameWithoutTheExtension() {
        assertEquals("Riunione di prova", title("Riunione di prova.m4a"))
        assertEquals("PTT-20261227-WA0003", title("PTT-20261227-WA0003.opus"))
        assertEquals("Budget v1.2 finale", title("Budget v1.2 finale"))
        assertEquals(".mp3", title(".mp3"))
    }

    @Test fun recordingsMadeHereHaveNoFileTitle() = assertNull(title("${RECORDING_NAME}Dec 27, 2026"))
}
