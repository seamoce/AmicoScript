package org.amicoscript.phase0

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import kotlin.math.roundToInt

private const val TICK_GAP = 40L // Closer ticks cut each other off and blur into a buzz.

/** Which bars a sliding finger is felt on: each new one, or the tallest of those it skipped. */
internal class BarTicks(private val levels: List<Float>, private val tick: (Float) -> Unit) {
    private var bar = 0
    private var last = 0L

    fun press(at: Int, millis: Long) { bar = at; last = millis - TICK_GAP }

    fun move(to: Int, millis: Long) {
        if (to == bar || millis - last < TICK_GAP) return
        val crossed = if (to > bar) bar + 1..to else to until bar
        bar = to
        last = millis
        tick(crossed.maxOf { levels[it] })
    }

    fun tap(at: Int) = tick(levels[at])
}

/** For motors that cannot vary their strength: the three presses Android tunes for each phone. */
internal fun presetTick(level: Float) = when {
    level < .25f -> VibrationEffect.EFFECT_TICK
    level < .5f -> VibrationEffect.EFFECT_CLICK
    else -> VibrationEffect.EFFECT_HEAVY_CLICK
}

/** A press as strong as a bar is tall. Compose's own haptics have no strength. */
internal class WaveHaptics(private val context: Context) {
    private val vibrator = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
    private val scalable = Build.VERSION.SDK_INT >= 30 && vibrator.hasAmplitudeControl() &&
        vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)

    fun tick(level: Float) {
        val strength = (.15f + .85f * level).coerceIn(.15f, 1f)
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && scalable ->
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength).compose()
            vibrator.hasAmplitudeControl() -> VibrationEffect.createOneShot(12, (strength * 255).roundToInt())
            else -> VibrationEffect.createPredefined(presetTick(level))
        }
        // Touch vibrations follow the phone's own setting; before Android 13 the app has to look.
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            else @Suppress("DEPRECATION") if (Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0)
                vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
        }
    }
}
