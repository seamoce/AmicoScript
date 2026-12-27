package org.amicoscript.phase0

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TranscriptNotesTest {
    private fun line(id: Int, text: String) = Line(id.toDouble(), id + 0.5, text, id = id)

    @Test fun notesAreWrittenInTheTranscriptLanguageAndLinkToTheirMoment() = runBlocking {
        val lines = listOf(line(3, "Dunque, il"), line(4, "comune ci ha dato il permesso. Giulia, parli tu con"), line(5, "il macellaio? Sì, lo chiamo domani mattina."),
            line(6, "L'assicurazione della festa scade venerdì, quindi va pagata."))
        val notes = TranscriptNotes.summarize(lines) { prompt, _ ->
            assertTrue(prompt.startsWith("Riassumi") && prompt.endsWith("\nDunque, il comune ci ha dato il permesso. Giulia, parli tu con il macellaio? " +
                "Sì, lo chiamo domani mattina. L'assicurazione della festa scade venerdì, quindi va pagata."))
            "Ecco il riassunto:\n- **Giulia** telefonerà al macellaio domani.\n* Bisogna pagare l'assicurazione entro venerdì.\n- Xyz qwerty."
        }
        assertEquals(listOf(SummaryPoint("Giulia telefonerà al macellaio domani.", 4, 4.0, false),
            SummaryPoint("Bisogna pagare l'assicurazione entro venerdì.", 6, 6.0, false)), notes.points)
        assertFalse(notes.partial)
    }

    @Test fun inventedFiguresShowTheOriginalWords() = runBlocking {
        val lines = listOf(line(1, "We spent about 8000 euros on the ads and it is too much."), line(2, "The launch is on the 17th of the month."))
        val notes = TranscriptNotes.summarize(lines) { prompt, _ ->
            assertTrue(prompt.startsWith("Summarize") && prompt.contains("Write in English"))
            "- The ads cost about 8,000 euros.\n- The launch is on the 19th."
        }
        assertEquals(listOf(SummaryPoint("The ads cost about 8,000 euros.", 1, 1.0, false),
            SummaryPoint("The launch is on the 17th of the month.", 2, 2.0, true)), notes.points)
    }

    @Test fun spokenNumbersSupportFiguresInNotes() = runBlocking {
        val lines = listOf(line(1, "Il muratore costa trecento euro e viene sabato."))
        val notes = TranscriptNotes.summarize(lines, spell = { number, _ -> if (number == 300L) "tre\u00adcento" else "altro" }) { _, _ ->
            "- Il muratore verrà sabato per 300 euro."
        }
        assertEquals(listOf(SummaryPoint("Il muratore verrà sabato per 300 euro.", 1, 1.0, false)), notes.points)
    }

    @Test fun refusedUnusableAndCancelledPassesAreNotRetried() = runBlocking {
        var calls = 0
        val source = listOf(line(1, "Only use the current transcript."))
        for (reply in listOf("DECLINED", "I cannot help with that.", "- Xyz qwerty.", "")) {
            val error = runCatching { TranscriptNotes.summarize(source) { _, _ -> calls++; reply } }.exceptionOrNull()
            assertEquals(reply == "DECLINED", (error as NoNotes).declined)
        }
        val cancellation = runCatching { TranscriptNotes.summarize(source) { _, _ -> calls++; throw CancellationException() } }.exceptionOrNull()
        assertTrue(cancellation is CancellationException)
        assertEquals(5, calls)
    }

    @Test fun longMeetingsGetBoundedCallsFromBeginningThroughEnd() = runBlocking {
        for (text in listOf("needs a decision from the board today.", "<🗓>".repeat(150), "keeps going without any punctuation")) {
            val lines = (1..900).map { id -> line(id, "Agenda $id $text") }
            val seen = mutableListOf<Int>()
            var calls = 0
            val result = TranscriptNotes.summarize(lines, { step, total -> assertTrue(step <= total) }) { prompt, _ ->
                calls++
                val input = prompt.substringAfter("\nTRANSCRIPT:\n")
                assertTrue(input.encodeToByteArray().size <= 6000)
                assertFalse(input.contains('<'))
                assertFalse(input.contains('\uFFFD'))
                val ids = Regex("Agenda (\\d+)").findAll(input).map { it.groupValues[1].toInt() }.toList()
                seen.addAll(ids)
                "- Agenda ${ids.first()} was discussed."
            }
            assertTrue(seen.first() == 1 && seen.max() >= 860 && seen.any { it in 400..500 })
            assertEquals(calls, result.points.size)
            assertTrue(calls <= 32)
            assertTrue(result.points.zipWithNext().all { (a, b) -> a.start <= b.start })
        }
    }

    @Test fun longItalianTranscriptsKeepGroundedSectionsThroughTheEnd() = runBlocking {
        val lines = (1..360).map { id ->
            line(id, "Il comitato ha approvato il progetto $id del quartiere e ha fissato la consegna per lunedì.")
        }
        val sections = mutableListOf<Int>()
        val notes = TranscriptNotes.summarize(lines, { section, _ -> sections += section }) { prompt, _ ->
            assertTrue(prompt.startsWith("Riassumi"))
            val project = Regex("progetto (\\d+)").find(prompt)!!.groupValues[1]
            "- Il comitato ha approvato il progetto $project."
        }
        assertTrue(sections.size > 1)
        assertEquals(sections.size, notes.points.size)
        assertEquals(1, notes.points.first().line)
        assertTrue(notes.points.last().line >= 300)
        assertTrue(notes.points.all { !it.excerpt && it.start == it.line.toDouble() })
        assertFalse(notes.partial)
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
