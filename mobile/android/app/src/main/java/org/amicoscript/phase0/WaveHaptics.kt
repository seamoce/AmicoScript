package org.amicoscript.phase0

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import kotlin.math.abs
import kotlin.math.roundToInt

private const val PULSE_GAP = 12L // Every frame at 60 a second, every second one at 90 or 120. Closer pulses blur into a buzz.

/** The small pulses under a sliding finger: one for every [step] it moves, none while it rests. [pulse] gets where it was and where it is. */
internal class DragPulses(private val step: Float, private val pulse: (Float, Float) -> Unit) {
    private var from = 0f
    private var last = 0L

    fun press(at: Float, millis: Long) { from = at; last = millis - PULSE_GAP }

    fun move(to: Float, millis: Long) {
        if (abs(to - from) < step || millis - last < PULSE_GAP) return
        val left = from
        from = to
        last = millis
        pulse(left, to)
    }
}

/** The tallest bar between two places of the finger, so a fast one does not miss it. */
internal fun List<Float>.tallest(from: Float, to: Float) =
    (minOf(from, to).roundToInt()..maxOf(from, to).roundToInt()).maxOf { this[it] }

/** Milliseconds of a pulse. A motor with one strength feels stronger when it runs a little longer. */
internal fun pulseLength(level: Float) = 2L + (2 * level.coerceIn(0f, 1f)).roundToInt()

/** For motors that cannot vary their strength: the three presses Android tunes for each phone. */
internal fun presetTick(level: Float) = when {
    level < .25f -> VibrationEffect.EFFECT_TICK
    level < .5f -> VibrationEffect.EFFECT_CLICK
    else -> VibrationEffect.EFFECT_HEAVY_CLICK
}

/** A press or a pulse as strong as a bar is tall. Compose's own haptics have no strength. */
internal class WaveHaptics(private val context: Context) {
    private val vibrator = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
    private val scalable = Build.VERSION.SDK_INT >= 30 && vibrator.hasAmplitudeControl() &&
        vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
    private val fine = Build.VERSION.SDK_INT >= 30 && vibrator.hasAmplitudeControl() &&
        vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)

    fun tick(level: Float) {
        val strength = (.15f + .85f * level).coerceIn(.15f, 1f)
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && scalable ->
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength).compose()
            vibrator.hasAmplitudeControl() -> VibrationEffect.createOneShot(12, (strength * 255).roundToInt())
            else -> VibrationEffect.createPredefined(presetTick(level))
        }
        play(effect)
    }

    /** Much lighter than [tick], because many follow one another. The presets are too long for this: they blur into a buzz. */
    fun pulse(level: Float = 0f) = play(
        if (Build.VERSION.SDK_INT >= 30 && fine)
            VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, .25f + .35f * level.coerceIn(0f, 1f)).compose()
        else VibrationEffect.createOneShot(pulseLength(level), VibrationEffect.DEFAULT_AMPLITUDE))

    private fun play(effect: VibrationEffect) {
        // Touch vibrations follow the phone's own setting; before Android 13 the app has to look.
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            else @Suppress("DEPRECATION") if (Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0)
                vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
        }
    }
}
