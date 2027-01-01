package org.amicoscript.phase0

/** Shared clock for the drawn fingers and the real control. A reduced-motion run uses just the first and last states. */
internal enum class GuideTiming(val lift: Long, val end: Long) {
    Listen(830, 830 + GUIDE_LISTEN_MILLIS + 250), Full(830, 2200), Swipe(1580, 2450), Minutes(1880, 2700), Pinch(1680, 2500), Select(1500, 2350);

    fun at(millis: Long): GuideStep {
        fun part(from: Long, to: Long) = ((millis - from).toFloat() / (to - from)).coerceIn(0f, 1f)
        val travel = part(720, lift)
        return GuideStep(
            alpha = part(450, 640) * (1f - part(lift, lift + 180)),
            down = millis in 640 until lift,
            travel = travel * travel * (3 - 2 * travel),
            after = part(lift, end - 250),
            released = millis >= lift,
            finished = millis >= end,
        )
    }
}

internal data class GuideStep(val alpha: Float, val down: Boolean, val travel: Float, val after: Float,
                              val released: Boolean, val finished: Boolean)

/** Longer than one line of the example, so Continue is seen reaching the next one. */
internal const val GUIDE_LISTEN_MILLIS = 2400L

internal data class GuideLineFrame(val position: Long, val playing: Boolean)

/** A silent preview follows the same line-tap request as the reader, without opening a recording. */
internal fun guideLineFrame(request: SeekRequest, elapsed: Long, wasPlaying: Boolean = false): GuideLineFrame {
    if (!request.play && !(request.keepPlayState && wasPlaying)) return GuideLineFrame(request.position, false)
    val next = request.position + elapsed
    val stop = request.end
    return if (stop != null && next >= stop) GuideLineFrame(stop, false) else GuideLineFrame(next, true)
}
