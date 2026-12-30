package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class SpeakerLabelsTest {
    private val lines = listOf(Line(0.0, 3.0, "One", id = 1), Line(3.0, 6.0, "Two", id = 2), Line(11.0, 12.0, "Gap", id = 3))
    private val turns = listOf(VoiceTurn(0.0, 4.0, "a"), VoiceTurn(2.0, 10.0, "b"))
    private fun labels() = requireNotNull(SpeakerLabels.build(turns, lines, listOf("Ada")))

    @Test fun assignsBySummedOverlapWithStableTiesAndNoInventedGapVoice() {
        val labels = labels()
        assertEquals(labels.voices[0], labels.assignments[1])
        assertEquals(labels.voices[1], labels.assignments[2])
        assertNull(labels.assignments[3])
        val tie = SpeakerLabels.build(turns, listOf(Line(2.0, 4.0, "Tie", id = 9)), null)!!
        assertEquals(tie.voices.first(), tie.assignments[9])
        assertNull(SpeakerLabels.build(turns.take(1), lines, null))
        val sample = labels.sample(labels.voices[1])!!
        assertEquals(VoiceTurn(4.0, 9.0, labels.voices[1]), sample)
    }

    @Test fun namesSwapAndMergeMovesAssignmentsAndManualOverrides() {
        val original = labels()
        val (a, b) = original.voices
        val swapped = original.name(b, "")
        assertEquals(mapOf(a to "Ada", b to ""), swapped.names)
        val result = swapped.reassign(lines[0], b).merge(b, a)
        assertEquals(listOf(a), result.voices)
        assertEquals(mapOf(1 to a, 2 to a), result.assignments)
        assertEquals(a, result.overrides.single().anchor.voice)
        assertEquals("Ada", result.names[a])
    }

    @Test fun rerunRecognizesRenumberedClustersAndCarriesManualAssignmentByTime() {
        val original = labels()
        val (a, b) = original.voices
        val previous = original.name(a, "Reporter").reassign(lines[0], b).copy(confirmed = true)
        val changed = SpeakerLabels.build(turns.map { it.copy(voice = "new-${it.voice}") },
            lines.map { it.copy(id = it.id + 100) }, null, previous)!!
        assertEquals("Reporter", changed.names[a])
        assertEquals(b, changed.assignments[101])
        assertTrue(changed.confirmed)
    }

    @Test fun linesHaveNamesOnlyWhenVoicesWereRecognised() {
        assertEquals(false, SpeakerLabels().namesLines)
        assertEquals(true, SpeakerLabels(voices = listOf("a", "b"), assignments = mapOf(0 to "a")).namesLines)
    }
}
