package org.amicoscript.phase0

import java.util.Locale
import kotlin.math.roundToLong

internal enum class TranscriptFormat(val extension: String, val mime: String) {
    TXT("txt", "text/plain"),
    MARKDOWN("md", "text/markdown"),
    SRT("srt", "application/x-subrip");

    /** Match the portable iOS formats; never export model, trial or device metadata here. */
    fun render(lines: List<Line>, includeTimes: Boolean, title: String, speakers: Map<Int, String> = emptyMap()): String {
        fun labeled(line: Line) = speakers[line.id]?.let { "[$it] ${line.text}" } ?: line.text
        return when (this) {
            TXT -> lines.joinToString("\n") { (if (includeTimes) "[${timecode(it.start)}] " else "") + caption(labeled(it)) }
            MARKDOWN -> buildList {
                add("# ${markdownText(title)}")
                lines.forEach { line ->
                    val text = markdownText(labeled(line)).trim()
                    if (text.isNotEmpty()) add((if (includeTimes) "`${timecode(line.start).replace(',', '.')}` " else "") + text)
                }
            }.joinToString("\n\n", postfix = "\n")
            SRT -> lines.mapIndexed { i, line ->
                "${i + 1}\n${timecode(line.start)} --> ${timecode(line.end)}\n${caption(labeled(line))}\n"
            }.joinToString("\n")
        }
    }
}

/** The title as a file name that Android, desktop systems and cloud folders accept. */
internal fun exportName(title: String, done: Boolean, format: TranscriptFormat, fallback: String = "transcript", partial: String = "partial"): String {
    val safe = title.map { if (it.isISOControl() || it in "/\\:*?\"<>|") '-' else if (it.isWhitespace()) ' ' else it }.joinToString("")
        .take(80).trimEnd { it.isWhitespace() || it == '.' || it.isHighSurrogate() }.trimStart { it.isWhitespace() || it == '.' }
    return safe.ifEmpty { fallback } + (if (done) "" else "-$partial") + "." + format.extension
}

private fun caption(text: String) = text.lineSequence().filter(String::isNotEmpty).joinToString(" ")

private val markdownPunctuation = "\\`*_[]<>#|~&"
private val listMarker = Regex("^(?:[+-](?=\\s)|[0-9]{1,9}[.)](?=\\s|$)|-{3,}$)")
internal fun markdownText(text: String): String {
    val escaped = buildString { caption(text).forEach { if (it in markdownPunctuation) append('\\'); append(it) } }
    val marker = listMarker.find(escaped) ?: return escaped
    return StringBuilder(escaped).insert(marker.range.last, '\\').toString()
}

private fun timecode(seconds: Double): String {
    val ms = (seconds.coerceAtLeast(0.0) * 1000).roundToLong()
    return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
}
