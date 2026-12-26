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
