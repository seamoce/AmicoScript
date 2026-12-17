package org.amicoscript.phase0

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TranscriptNotesTest {
    private fun line(id: Int, text: String) = Line(id.toDouble(), id + 0.5, text, id = id)

    @Test fun splitSentencesAreRebuiltAndShownInTheirOwnWordsAtTheirStart() = runBlocking {
        val lines = listOf(line(3, "Dunque, il"), line(4, "comune ci ha dato il permesso. Giulia, parli tu con"), line(5, "il macellaio? Sì, lo chiamo domani mattina."),
            line(6, "L'assicurazione della festa scade venerdì, quindi va pagata subito."))
        val notes = TranscriptNotes.summarize(lines) { prompt, _ ->
            assertTrue(prompt.endsWith("1: \"Dunque, il comune ci ha dato il permesso.\"\n2: \"Giulia, parli tu con il macellaio? Sì, lo chiamo domani mattina.\"\n3: \"L'assicurazione della festa scade venerdì, quindi va pagata subito.\""))
            "3, 2"
        }
        assertEquals(SummaryNotes(listOf(SummaryPoint("Giulia, parli tu con il macellaio? Sì, lo chiamo domani mattina.", 4, 4.0, true),
            SummaryPoint("L'assicurazione della festa scade venerdì, quindi va pagata subito.", 6, 6.0, true)), partial = false), notes)
    }

    @Test fun repliesOtherThanListedNumbersAreNotASummary() = runBlocking {
        val lines = listOf(line(1, "Somebody should call the supplier."), line(2, "Please also ask about the shipping."))
        for (reply in listOf("0", "3", "1,9", "The supplier quit.", "1 because it matters", "NONE", "")) {
            val error = runCatching { TranscriptNotes.summarize(lines) { _, _ -> reply } }.exceptionOrNull()
            assertTrue(reply, error is NoNotes && !error.declined)
        }
    }

    @Test fun refusedAndCancelledPassesAreNotRetried() = runBlocking {
        var calls = 0
        val source = listOf(line(1, "Only use the current transcript."))
        val refusal = runCatching { TranscriptNotes.summarize(source) { _, _ -> calls++; "DECLINED" } }.exceptionOrNull()
        assertTrue(refusal is NoNotes && refusal.declined)
        val cancellation = runCatching { TranscriptNotes.summarize(source) { _, _ -> calls++; throw CancellationException() } }.exceptionOrNull()
        assertTrue(cancellation is CancellationException)
        assertEquals(2, calls)
    }

    @Test fun longMeetingsGetBoundedCallsFromBeginningThroughEnd() = runBlocking {
        for (text in listOf("needs a decision from the board today.", "<🗓>".repeat(150), "keeps going without any punctuation")) {
            val lines = (1..900).map { id -> line(id, "Agenda $id $text") }
            val seen = mutableListOf<Int>()
            var calls = 0
            val steps = mutableListOf<Pair<Int, Int>>()
            val result = TranscriptNotes.summarize(lines, { step, total -> steps.add(step to total) }) { prompt, _ ->
                calls++
                val input = prompt.substringAfter("\nSENTENCES:\n")
                assertTrue(input.encodeToByteArray().size <= 2500)
                assertFalse(input.contains('<'))
                assertFalse(input.contains('\uFFFD'))
                Regex("Agenda (\\d+)").findAll(input).forEach { seen.add(it.groupValues[1].toInt()) }
                if (input.contains("\n2: ")) "1,2" else "1"
            }
            assertTrue(seen.first() == 1 && seen.max() >= 860 && seen.any { it in 400..500 })
            assertTrue(calls <= 80)
            assertTrue(steps.all { (step, total) -> step <= total })
            assertTrue(result.points.size in 2..12)
            assertTrue(result.points.all { it.excerpt } && result.points.zipWithNext().all { (a, b) -> a.start <= b.start })
        }
    }

    @Test fun titleIsOptionalAndNotCopiedFromTranscript() = runBlocking {
        val lines = listOf(line(4, "Dobbiamo rivedere il contratto di affitto."))
        assertEquals("Revisione del contratto", TranscriptNotes.suggestTitle(lines) { _, _ -> "«Revisione del contratto»" })
        assertEquals("Contratto affitto", TranscriptNotes.suggestTitle(lines) { _, _ -> "contratto_affitto<|endoftext|>You" })
        for (reply in listOf("Dobbiamo rivedere il contratto di affitto", "DECLINED", "Titolo corto\nSpiegazione")) {
            assertNull(TranscriptNotes.suggestTitle(lines) { _, _ -> reply })
        }
        assertNull(TranscriptNotes.suggestTitle(listOf(line(4, "Solo due parole"))) { _, _ -> error("No inference for three words") })
    }
}
