package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class TinyDecoderTest {
    private fun packed(language: String, vararg words: Triple<String, Int, Int>, heard: List<HeardPhrase> = emptyList()): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            fun text(value: String) = value.encodeToByteArray().let { writeInt(it.size); write(it) }
            text(language); writeInt(0); writeInt(words.size)
            for ((word, start, end) in words) { writeInt(start); writeInt(end); text(word) }
            writeInt(heard.size)
            for (it in heard) {
                for (seconds in listOf(it.start, it.end, it.voice)) writeInt((seconds * 1000).toInt())
                text(it.unknown.orEmpty()); writeInt(if (it.sure) 1 else 0)
            }
        }
        return bytes.toByteArray()
    }

    @Test fun readsWordsAndBreaksLinesAtLongPauses() {
        val decoded = tinyDecoded(packed("it", Triple("Perché", 200, 760), Triple("no?", 760, 800), Triple("Certo.", 2300, 2700)))
        assertEquals("it", decoded.language)
        assertEquals(listOf("Perché no?", "Certo."), decoded.lines.map { it.text })
        assertEquals(Word("Certo.", 2.3, 2.7), decoded.lines[1].words.single())
    }

    @Test fun readsTheVoiceInLanguagesTheModelDoesNotHave() {
        val heard = listOf(HeardPhrase(0.5, 6.5, 5.25), HeardPhrase(8.0, 13.0, 4.5, "fr", sure = true), HeardPhrase(14.0, 18.0, 3.5, "de"))
        val decoded = tinyDecoded(packed("it", heard = heard))
        assertEquals(heard, decoded.heard)
        assertTrue(decoded.lines.isEmpty())
    }

    @Test fun silenceHasNoLinesAndNoLanguage() = assertEquals(Decoded(emptyList(), null), tinyDecoded(packed("")))
}
