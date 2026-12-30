package org.amicoscript.phase0

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.first

/** What a sideways swipe on a transcript line offers. The long press has these and more. */
internal enum class LineAction { Note, Correct, Voice, Bookmark }

internal class LineActions(val start: List<SwipeRowAction>, val end: List<SwipeRowAction>)

/**
 * Right changes the words, left the voice and the bookmark, as elsewhere in the app. Removing a bookmark also deletes its
 * name, so a line that has one does not offer it here: that stays in the long press.
 */
internal fun lineActions(bookmarked: Boolean, hasNote: Boolean, voices: Int, act: (LineAction) -> Unit) = LineActions(
    start = listOf(
        SwipeRowAction(Glyph.Edit, if (hasNote) R.string.note_edit else R.string.note_write, R.string.note) { act(LineAction.Note) },
        SwipeRowAction(Glyph.Text, R.string.correct_line, R.string.swipe_correct) { act(LineAction.Correct) },
    ),
    end = buildList {
        if (voices > 1) add(SwipeRowAction(Glyph.Person, R.string.speaker_choose_voice, R.string.swipe_voice) { act(LineAction.Voice) })
        if (!bookmarked) add(SwipeRowAction(Glyph.Bookmark, R.string.bookmark_add, R.string.bookmark) { act(LineAction.Bookmark) })
    },
)

/** The actions are kept between recompositions: playback refreshes the reader five times a second. */
@Composable
internal fun TranscriptLineSwipe(group: SwipeRevealGroup, ground: Color, here: List<Moment>, voices: Int, enabled: Boolean,
                                 act: (LineAction) -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier, reveal: Boolean = false, content: @Composable (Modifier, () -> Unit) -> Unit) {
    val latest by rememberUpdatedState(act)
    val bookmarked = here.any(Moment::bookmarked)
    val hasNote = here.any(Moment::hasNote)
    var actions by remember { mutableStateOf(lineActions(bookmarked, hasNote, voices) { latest(it) }) }
    var fresh by remember { mutableStateOf(true) }
    LaunchedEffect(bookmarked, hasNote, voices > 1) {
        if (fresh) { fresh = false; return@LaunchedEffect }
        // A new bookmark changes the buttons. Let the row close on the old ones, or it would snap shut.
        snapshotFlow { group.busy }.first { !it }
        actions = lineActions(bookmarked, hasNote, voices) { latest(it) }
    }
    SwipeActionRow(group, ground, actions.start, actions.end, onClick, modifier, enabled = enabled, block = true, reveal = reveal, content = content)
}
