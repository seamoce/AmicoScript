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

    @Test fun tasksSayWhoAndDropWhatIsDone() = runBlocking {
        val lines = listOf(line(1, "Allora, Flora consegna le chiavi al custode domani."), line(40, "Io, Bruno, porto il furgone in officina."),
            line(80, "Bisogna anche comprare la vernice."), line(120, "Il cancello è stato riparato ieri."))
        val notes = TranscriptNotes.summarize(lines, kind = SummaryKind.Tasks) { prompt, _ ->
            assertTrue("NIENTE" in prompt)
            "- Flora consegnerà le chiavi al custode domani.\n- Flora porterà il furgone in officina.\n- Comprare la vernice.\n- Hanno già riparato il cancello.\n- Chi parla dirà del cancello riparato."
        }
        // The van is Bruno's: the original words replace the wrong name.
        assertEquals(listOf(SummaryPoint("Flora consegnerà le chiavi al custode domani.", 1, 1.0, false, firm = true),
            SummaryPoint("Io, Bruno, porto il furgone in officina.", 40, 40.0, true, firm = true),
            SummaryPoint("Comprare la vernice.", 80, 80.0, false)), notes.points)
    }

    @Test fun nothingToDoIsAnAnswer() = runBlocking {
        val lines = listOf(line(1, "C'era una volta un re che viveva in un castello."))
        assertEquals(SummaryNotes(emptyList(), partial = false), TranscriptNotes.summarize(lines, kind = SummaryKind.Tasks) { _, _ -> "NIENTE." })
        assertTrue(runCatching { TranscriptNotes.summarize(lines) { _, _ -> "NIENTE" } }.exceptionOrNull() is NoNotes)
    }

    @Test fun briefIsOneTextWithoutInventedFigures() = runBlocking {
        val lines = listOf(line(1, "Il muratore viene sabato e costa 300 euro."))
        val notes = TranscriptNotes.summarize(lines, kind = SummaryKind.Brief) { _, _ -> "Il muratore viene sabato. Costa 300 euro. Torna tra 45 giorni." }
        assertEquals("Il muratore viene sabato. Costa 300 euro.", notes.points.single().text)
        assertTrue(notes.partial)
    }

    @Test fun briefReadsAtOnceOnlyWhatTheModelCanHold() = runBlocking {
        val words = "La riunione parla dei lavori al porto e delle strade chiuse."
        assertTrue(TranscriptNotes.readsAtOnce((1..350).map { line(it, words) }))
        val long = (1..900).map { line(it, words) }
        assertFalse(TranscriptNotes.readsAtOnce(long))
        // Other scripts and long numbers take more tokens for the same bytes.
        assertFalse(TranscriptNotes.readsAtOnce((1..350).map { line(it, "会議では港の工事について話した。") }.let { it + it }))
        assertFalse(TranscriptNotes.readsAtOnce((1..350).map { line(it, "3 4 9 2 8 1 7 5 6 0 3 4 9 2 8 1 7 5 6 0 1 2 3") }))
        val minutes = SummaryNotes((1..40).map { SummaryPoint("Tratto $it: si parla del porto.", it, it.toDouble(), false) }, partial = false)
        var seen = ""
        TranscriptNotes.summarize(long, kind = SummaryKind.Brief, minutes = minutes) { prompt, _ -> seen = prompt; "Si parla dei lavori al porto." }
        assertTrue("Tratto 1:" in seen && "Tratto 40:" in seen && words !in seen)
    }

    @Test fun minutesCoverTheWholeRecordingInOrder() = runBlocking {
        val lines = (0 until 720).map { Line(it * 5.0, it * 5.0 + 4.5, "Si parla del punto $it della lista.", id = it) }
        var calls = 0
        val notes = TranscriptNotes.summarize(lines, { step, total -> assertTrue(step <= total) }, kind = SummaryKind.Minutes) { prompt, _ ->
            calls++
            assertTrue(prompt.toByteArray().size < 7_000)
            "Si parla della lista. Zoltan dice il contrario che Zoltan parla."
        }
        assertEquals(calls, notes.points.size)
        assertTrue(calls in 10..32)
        assertEquals(0.0, notes.points.first().start, 0.0)
        assertEquals(lines.last().end, notes.points.last().end!!, 0.0)
        notes.points.zipWithNext { a, b -> assertEquals(a.end!!, b.start, 0.0) }
        assertTrue(notes.points.all { "Zoltan" !in it.text })
    }
}
