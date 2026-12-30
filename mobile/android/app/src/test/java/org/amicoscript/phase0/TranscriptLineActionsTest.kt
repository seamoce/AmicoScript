package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptLineActionsTest {
    private fun kinds(bookmarked: Boolean, voices: Int): Pair<List<LineAction>, List<LineAction>> {
        val done = mutableListOf<LineAction>()
        val actions = lineActions(bookmarked, hasNote = false, voices) { done += it }
        actions.start.forEach { it.run() }
        val start = done.toList()
        done.clear()
        actions.end.forEach { it.run() }
        return start to done
    }
    private val words = listOf(LineAction.Note, LineAction.Correct)

    @Test fun bookmarkIsAtTheEdgeAndVoiceBesideIt() =
        assertEquals(words to listOf(LineAction.Voice, LineAction.Bookmark), kinds(bookmarked = false, voices = 2))

    @Test fun oneVoiceHasNothingToChoose() =
        assertEquals(words to listOf(LineAction.Bookmark), kinds(bookmarked = false, voices = 1))

    @Test fun aBookmarkedLineNeverOffersToRemoveIt() {
        assertEquals(words to listOf(LineAction.Voice), kinds(bookmarked = true, voices = 2))
        assertEquals(words to emptyList<LineAction>(), kinds(bookmarked = true, voices = 0))
    }

    @Test fun anExistingNoteIsEdited() {
        assertEquals(R.string.note_edit, lineActions(false, hasNote = true, voices = 0) { }.start.first().label)
        assertEquals(R.string.note_write, lineActions(false, hasNote = false, voices = 0) { }.start.first().label)
        assertFalse(lineActions(false, true, 2) { }.run { start + end }.any { it.destructive })
    }

    @Test fun visibleLabelsAreShortButTalkBackGetsTheFullActions() {
        val actions = lineActions(false, hasNote = false, voices = 2) { }
        assertEquals(listOf(R.string.note, R.string.swipe_correct, R.string.swipe_voice, R.string.bookmark),
            (actions.start + actions.end).map { it.shortLabel })
        assertEquals(listOf(R.string.note_write, R.string.correct_line, R.string.speaker_choose_voice, R.string.bookmark_add),
            (actions.start + actions.end).map { it.label })
    }

    @Test fun aGroupIsBusyUntilEveryRowIsBack() {
        val group = SwipeRevealGroup()
        group.moved("first", true)
        group.moved("second", true)
        group.moved("first", false)
        assertTrue(group.busy)
        group.moved("second", false)
        assertFalse(group.busy)
    }
}
