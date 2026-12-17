package org.amicoscript.phase0

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TranscriptNotesTest {
    private fun line(id: Int, text: String) = Line(id.toDouble(), id + 0.5, text, id = id)

    @Test fun onlyGroundedNotesReachTheReaderAndFiguresStayVerbatim() = runBlocking {
        val lines = listOf(line(17, "Andrea ha stanziato 1.200 euro."), line(22, "We did not approve the move."))
        val notes = TranscriptNotes.summarize(lines) { prompt, _ ->
            assertTrue(prompt.contains("1: \"${lines[0].text}\""))
            "1|${lines[0].text}|Andrea ha stanziato 150 euro.\n1|${lines[1].text}|The move was not approved.\n99|${lines[1].text}|Made-up point."
        }
        assertEquals(listOf(SummaryPoint(lines[0].text, 17, 17.0, true), SummaryPoint("The move was not approved.", 22, 22.0, false)), notes.points)
        assertTrue(notes.partial)
    }

    @Test fun aFabricatedFigureOrReversedCitationIsNotAUsableSummary() = runBlocking {
        val lines = listOf(line(1, "Call the supplier."), line(2, "Ask about shipping."))
        for (reply in listOf("1|Call the supplier.|Contact 8 suppliers.", "2-1|Ask about shipping.|Ask about shipping.",
            "0|Call the supplier.|Invalid.", "1|The supplier quit.|Unsupported quote.", "NONE")) {
            val error = runCatching { TranscriptNotes.summarize(lines) { _, _ -> reply } }.exceptionOrNull()
            assertTrue(error is NoNotes && !error.declined)
        }
    }

    @Test fun unrelatedOrReversedNotesFallBackToTheActualEvidence() = runBlocking {
        val lines = listOf(line(7, "The board did not approve the expansion."), line(8, "Olivia will notify the neighbours."))
        val notes = TranscriptNotes.summarize(lines) { _, _ ->
            "1|${lines[0].text}|The board approved the expansion.\n2|${lines[1].text}|The board reviewed the library."
        }
        assertEquals(lines.map { SummaryPoint(it.text, it.id, it.start, true) }, notes.points)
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

    @Test fun longMeetingsGetBoundedCallsFromBeginningThroughEndAndSelectionDoesNotRewrite() = runBlocking {
        val lines = (1..180).map { id -> line(id, "Agenda $id. " + "<🗓>".repeat(150)) }
        val seen = mutableListOf<Int>()
        val result = TranscriptNotes.summarize(lines) { prompt, tokens ->
            val input = prompt.substringAfterLast("\nOPTIONS:\n", prompt.substringAfter("\nTRANSCRIPT:\n"))
            assertTrue(input.encodeToByteArray().size <= 2500)
            assertFalse(input.contains('<'))
            assertFalse(input.contains('\uFFFD'))
            if (tokens == 28) "1,2" else {
                Regex("Agenda (\\d+)").find(input)?.groupValues?.get(1)?.toInt()?.let(seen::add)
                val evidence = input.lineSequence().first().substringAfter(": \"").removeSuffix("\"")
                    .replace("\\u003c", "<").replace("\\u003e", ">")
                "1|$evidence|Meeting note."
            }
        }
        assertTrue(seen.first() == 1 && seen.last() >= 178)
        assertTrue(seen.any { it in 75..100 })
        assertTrue(result.partial)
        assertTrue(result.points.size <= 12)
        assertTrue(result.points.zipWithNext().all { (a, b) -> a.start <= b.start })
    }

    @Test fun titleIsOptionalAndNotCopiedFromTranscript() = runBlocking {
        val lines = listOf(line(4, "Dobbiamo rivedere il contratto di affitto."))
        assertEquals("Revisione del contratto", TranscriptNotes.suggestTitle(lines) { _, _ -> "«Revisione del contratto»" })
        for (reply in listOf("Dobbiamo rivedere il contratto di affitto", "DECLINED", "Titolo corto\nSpiegazione")) {
            assertNull(TranscriptNotes.suggestTitle(lines) { _, _ -> reply })
        }
        assertNull(TranscriptNotes.suggestTitle(listOf(line(4, "Solo due parole"))) { _, _ -> error("No inference for three words") })
    }
}
