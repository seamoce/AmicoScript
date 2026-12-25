package org.amicoscript.phase0

import java.util.Locale
import java.util.UUID

/**
 * A bookmark, a note, or both, on one moment of a recording. Moments belong to the clip and are stored by
 * audio time, so they survive corrections and new transcriptions.
 */
internal data class Moment(val id: String = UUID.randomUUID().toString(), val clip: String, val at: Double, val bookmarked: Boolean,
                           val name: String? = null, val note: String? = null, val created: Long = System.currentTimeMillis(),
                           val updated: Long = created) {
    val hasNote get() = note != null
    /** Nothing left to keep: no bookmark and no note. */
    val isEmpty get() = !bookmarked && note == null

    /** Blank text is no text, and only a bookmark has a name. */
    fun normalized() = copy(name = name?.trim()?.ifEmpty { null }?.takeIf { bookmarked }, note = note?.trim()?.ifEmpty { null })
}

/**
 * The line a moment belongs to: the line whose `start <= at < end`, otherwise the nearest one that starts before
 * `at`. A moment before the first line belongs to the first line.
 */
internal fun momentLine(at: Double, lines: List<Line>): Line? =
    lines.firstOrNull { it.start <= at && at < it.end }
        ?: lines.filter { it.start <= at }.maxByOrNull { it.start }
        ?: lines.minByOrNull { it.start }

internal val momentOrder = compareBy<Moment>({ it.at }, { it.created })

/** Moments by the id of the line each maps to, in time order. */
internal fun momentsByLine(moments: List<Moment>, lines: List<Line>): Map<Int, List<Moment>> =
    moments.sortedWith(momentOrder).mapNotNull { moment -> momentLine(moment.at, lines)?.let { it.id to moment } }
        .groupBy({ it.first }, { it.second })

/** One exported bookmark or note, already resolved to its line and speaker. */
internal data class MomentEntry(val at: Double, val speaker: String?, val title: String?, val quote: String?, val note: String?)

/** Markdown with the recording title, then one section per moment in time order. */
internal fun renderMoments(title: String, entries: List<MomentEntry>): String = buildList {
    add("# ${markdownText(title)}")
    entries.sortedBy { it.at }.forEach { entry ->
        val parts = listOfNotNull(entry.speaker, entry.title).map(String::trim).filter(String::isNotEmpty).map(::markdownText)
        add("## " + (listOf(clockTime(entry.at)) + parts).joinToString(" · "))
        entry.quote?.trim()?.takeIf(String::isNotEmpty)?.let { add("> " + markdownText(it)) }
        // Keep the note's own line breaks as hard breaks.
        entry.note?.trim()?.takeIf(String::isNotEmpty)?.let { note ->
            add(note.lines().filter(String::isNotBlank).joinToString("  \n") { markdownText(it) })
        }
    }
}.joinToString("\n\n", postfix = "\n")

internal fun clockTime(seconds: Double): String {
    val total = seconds.coerceAtLeast(0.0).toLong()
    return if (total >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
    else String.format(Locale.ROOT, "%d:%02d", total / 60, total % 60)
}
