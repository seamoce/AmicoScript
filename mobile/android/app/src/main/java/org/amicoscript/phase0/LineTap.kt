package org.amicoscript.phase0

/** What a tap on a transcript line does. */
internal enum class LineTap {
    Continue, OnlyLine, MoveOnly;

    companion object {
        fun read(saved: String?) = entries.firstOrNull { it.name == saved } ?: Continue
    }
}

internal const val LINE_TAP_KEY = "lineTap"

/** The request of a tap on [line]. OnlyLine stops at its end; without a later end it plays on like Continue. */
internal fun lineSeek(line: Line, tap: LineTap, serial: Int): SeekRequest {
    val start = (line.start * 1000).toLong()
    val end = line.end.takeIf { it.isFinite() && it > line.start }?.let { (it * 1000).toLong() }?.takeIf { it > start }
    return when (tap) {
        LineTap.Continue -> SeekRequest(start, play = true, serial = serial)
        LineTap.OnlyLine -> if (end == null) SeekRequest(start, play = true, serial = serial)
            else SeekRequest(start, play = true, serial = serial, end = end)
        LineTap.MoveOnly -> SeekRequest(start, play = false, serial = serial, keepPlayState = true)
    }
}

/** Whether a tap on the line already playing alone pauses it. */
internal fun lineTapPauses(tap: LineTap, lineId: Int, soloLine: Int?, playing: Boolean) =
    tap == LineTap.OnlyLine && lineId == soloLine && playing

/** The line at [position], keeping the tapped [heldLine] highlighted while its single line stops at the end. */
internal fun activeLine(lines: List<Line>, position: Long, heldLine: Int? = null): Int {
    if (position < 0L) return -1
    val result = lines.binarySearch { it.start.compareTo(position / 1000.0) }
    val live = if (result >= 0) result else -result - 2
    if (heldLine == null) return live
    return lines.indexOfFirst { it.id == heldLine }.takeIf { it >= 0 } ?: live
}
