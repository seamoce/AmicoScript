package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptExportTest {
    private val lines = listOf(Line(.18, .91, "Ciao, perché?"), Line(26.02, 26.67, "Hello again."))

    @Test fun `plain text can include original timestamps or omit them`() {
        assertEquals("Ciao, perché?\nHello again.", TranscriptFormat.TXT.render(lines, false, "Meeting"))
        assertEquals("[00:00:00,180] Ciao, perché?\n[00:00:26,020] Hello again.",
            TranscriptFormat.TXT.render(lines, true, "Meeting"))
    }

    @Test fun `subtitle cues always carry original times and sequential numbers`() {
        assertEquals("1\n00:00:00,180 --> 00:00:00,910\nCiao, perché?\n\n2\n00:00:26,020 --> 00:00:26,670\nHello again.\n",
            TranscriptFormat.SRT.render(lines, false, "Meeting"))
    }

    @Test fun `file names keep the title but not characters other systems refuse`() {
        assertEquals("Budget- Q1-Q2.txt", exportName("Budget: Q1/Q2.", true, TranscriptFormat.TXT))
        assertEquals("Perché no-partial.srt", exportName("Perché no", false, TranscriptFormat.SRT))
        assertEquals("December 17.txt", exportName("December\u00A017", true, TranscriptFormat.TXT))
        assertEquals("transcript.md", exportName("...", true, TranscriptFormat.MARKDOWN))
    }

    @Test fun `markdown keeps spoken markup literal and flattens line breaks`() {
        assertEquals("# Work \\[draft\\]\n\n`00:00:26.020` 1\\. \\*keep\\* \\<details\\>\n",
            TranscriptFormat.MARKDOWN.render(listOf(Line(26.02, 26.67, "1. *keep*\r\n<details>")), true, "Work [draft]"))
    }
}
