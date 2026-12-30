package org.amicoscript.phase0

/** Shared clock for the drawn fingers and the real control. A reduced-motion run uses just the first and last states. */
internal enum class GuideTiming(val lift: Long, val end: Long) {
    Listen(830, 2850), Full(830, 2200), Swipe(1580, 2450), Minutes(1880, 2700), Pinch(1680, 2500), Select(1500, 2350);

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
