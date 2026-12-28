package org.amicoscript.phase0

import kotlin.math.ceil

/** Previous on-device ASR processing only, not a deadline or a prediction for readers/speakers. */
internal data class TranscriptionPace(val audioSeconds: Double, val processingSeconds: Double) {
    fun estimate(remainingSeconds: Double): Double? {
        if (audioSeconds <= 0 || processingSeconds <= 0 || remainingSeconds <= 0) return null
        val estimate = remainingSeconds * (processingSeconds / audioSeconds)
        return (ceil(estimate / 5) * 5).takeIf { it.isFinite() && it > 0 }
    }
}

internal data class WindowPace(val audioSeconds: Double, val processingSeconds: Double, val hasText: Boolean)

// With the app open, the slowest measured window took 2.3 times the fastest. In the background it was about 9 times.
private const val THROTTLED = 3

/**
 * For runs saved before windows recorded whether the app was visible: leaves out the windows that Android clearly slowed down.
 * A run that was slow from start to end cannot be told apart from a slow phone.
 */
internal fun unthrottledPace(windows: List<WindowPace>): TranscriptionPace? {
    // Silent windows skip the model, so they would pass for the fastest.
    val spoken = windows.filter { it.hasText && it.audioSeconds > 0 && it.processingSeconds > 0 }
    val fastest = spoken.minOfOrNull { it.processingSeconds / it.audioSeconds } ?: return null
    val kept = spoken.filter { it.processingSeconds / it.audioSeconds <= fastest * THROTTLED }
    return TranscriptionPace(kept.sumOf { it.audioSeconds }, kept.sumOf { it.processingSeconds })
}
