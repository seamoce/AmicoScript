package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FindTextTest {
    private fun found(term: String, vararg lines: String) = findText(term, lines.map { Line(0.0, 1.0, it) }).map { it.line to lines[it.line].substring(it.range) }

    @Test fun `ignores case and accents and counts every occurrence`() {
        assertEquals(listOf(0 to "Perché", 0 to "perche", 1 to "PERCHÉ"), found(" perche ", "Perché no? perche sì", "PERCHÉ"))
        assertEquals(listOf(0 to "è"), found("È", "Lui è qua"))
    }

    @Test fun `returns source ranges when accents are separate characters or text has emoji`() {
        assertEquals(listOf(0 to "cafe\u0301"), found("café", "\uD83D\uDE00 cafe\u0301 due"))
        assertEquals(listOf(0 to "due"), found("due", "\uD83D\uDE00 cafe\u0301 due"))
    }

    @Test fun `blank terms match nothing and punctuation is literal`() {
        assertEquals(emptyList<Pair<Int, String>>(), found("  ", "some text"))
        assertEquals(listOf(0 to "(a."), found("(a.", "x (a.b) (axb)"))
    }

    @Test fun `the library finds a word typed with or without its accent`() {
        val text = "Ci vediamo giovedì alle tre"
        for (term in listOf("giovedi", "giovedì", "GIOVEDÌ", "giovedi\u0300", " giovedi ")) {
            assertTrue(term, text in TextSearch(term))
            assertEquals(term, "giovedì", TextSearch(term).first(text)?.let(text::substring))
        }
        assertEquals("perche", TextSearch("perché").first("E perche no")?.let("E perche no"::substring))
        assertNull(TextSearch("venerdi").first(text))
        assertFalse("anything" in TextSearch(" "))
    }
}
