package org.amicoscript.phase0

import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.*
import org.junit.Test
import java.text.Collator
import java.util.Locale

class SpokenLanguageTest {
    private val base = ModelGuide.Base.id
    private val small = ModelGuide.Small.id
    private val cohere = ModelGuide.Cohere.id
    private val parakeet = ModelGuide.Parakeet.id

    @Test fun whisperOffersOnlyTheLanguagesInThePinnedBaseAndSmallVocabularies() {
        val supported = supportedSpokenLanguages(base)
        assertEquals(99, supported.toSet().size)
        assertEquals(supported, supportedSpokenLanguages(small))
        assertEquals("en", supported.first())
        assertEquals("su", supported.last())
        assertEquals("yue belongs to the newer vocabulary", null, spokenLanguageFor(base, "yue"))
        assertNull(spokenLanguageFor(base, "xx"))
        assertTrue(supportedSpokenLanguages(parakeet).isEmpty())
        assertTrue(supportedSpokenLanguages(SPEAKER_MODEL).isEmpty())
    }

    @Test fun cohereChangesOnlyTheFinalPromptTokenForAllFourteenLanguages() {
        val pinnedTokens = mapOf("ar" to 28, "de" to 76, "el" to 77, "en" to 62, "es" to 169, "fr" to 69,
            "it" to 97, "ja" to 98, "ko" to 110, "nl" to 60, "pl" to 148, "pt" to 149, "vi" to 194, "zh" to 50)
        assertEquals(pinnedTokens.keys, supportedSpokenLanguages(cohere).toSet())
        val previousPrompt = intArrayOf(13764, 7, 4, 5, 221, 21)
        assertArrayEquals(previousPrompt, coherePrompt(null))
        for ((language, token) in pinnedTokens) {
            assertArrayEquals(previousPrompt.copyOf().apply { this[lastIndex] = token }, coherePrompt(language))
        }
        assertArrayEquals(previousPrompt, coherePrompt(null))
        assertNull(spokenLanguageFor(cohere, "sv"))
    }

    @Test fun tinyOffersOnlyTheLanguagesOfItsWeights() {
        assertEquals(setOf("en", "it", "es", "pt"), supportedSpokenLanguages(ModelGuide.Tiny.id).toSet())
        assertNull(spokenLanguageFor(ModelGuide.Tiny.id, "fr"))
    }

    @Test fun modelChangesKeepAValidChoiceAndDiscardAnInvalidOne() {
        val clip = mutableStateOf<String?>(null)
        val model = mutableStateOf<String?>(null)
        val language = mutableStateOf<String?>(null)
        val request = RetranscribeRequest(clip, model, language)
        request.open("clip", base)
        assertNull(request.language)
        request.chooseLanguage("it")
        request.chooseModel(small)
        request.chooseModel(cohere)
        // A re-created request (for example after a download) gets the original draft back.
        val restored = RetranscribeRequest(clip, model, language)
        restored.chooseModel(cohere)
        assertEquals("it", restored.language)
        restored.chooseModel(parakeet)
        assertNull(restored.language)
        restored.chooseModel(small)
        assertNull(restored.language)
        restored.chooseLanguage("sv")
        restored.chooseModel(cohere)
        assertNull(restored.language)
        restored.chooseLanguage("en")
        restored.close()
        restored.open("clip", cohere)
        assertNull(restored.language)
    }

    @Test fun sortingUsesTheAppLanguageThenItalianAndEnglishThenLocalNames() {
        val codes = supportedSpokenLanguages(cohere)
        for ((locale, preferred) in listOf(Locale.FRENCH to listOf("fr", "it", "en"),
            Locale.ITALIAN to listOf("it", "en"), Locale.ENGLISH to listOf("en", "it"))) {
            val sorted = orderedSpokenLanguages(codes, locale)
            assertEquals(codes.toSet(), sorted.toSet())
            assertEquals(preferred, sorted.take(preferred.size))
            val order = Collator.getInstance(locale)
            assertTrue(sorted.drop(preferred.size).map { spokenLanguageName(it, locale) }.zipWithNext().all { (a, b) -> order.compare(a, b) <= 0 })
        }
        assertEquals("Tedesco", spokenLanguageName("de", Locale.ITALIAN))
        assertEquals("Javanese", spokenLanguageName("jw", Locale.ENGLISH))
    }
}
