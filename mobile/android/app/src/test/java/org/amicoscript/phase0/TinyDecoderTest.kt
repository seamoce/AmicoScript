package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class TinyDecoderTest {
    private fun packed(language: String, vararg words: Triple<String, Int, Int>, voice: Int = 0, unknown: Map<String, Pair<Int, Int>> = emptyMap()): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            fun text(value: String) = value.encodeToByteArray().let { writeInt(it.size); write(it) }
            text(language); writeInt(0); writeInt(words.size)
            for ((word, start, end) in words) { writeInt(start); writeInt(end); text(word) }
            writeInt(voice); writeInt(unknown.size)
            for ((code, millis) in unknown) { text(code); writeInt(millis.first); writeInt(millis.second) }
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
        val decoded = tinyDecoded(packed("it", voice = 20_500, unknown = mapOf("fr" to (9_250 to 4_500))))
        assertEquals(HeardVoice(20.5, mapOf("fr" to ForeignVoice(9.25, 4.5))), decoded.voice)
        assertTrue(decoded.lines.isEmpty())
    }

    @Test fun silenceHasNoLinesAndNoLanguage() = assertEquals(Decoded(emptyList(), null), tinyDecoded(packed("")))
}
