package org.amicoscript.phase0

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

private const val RIPPLE_SECONDS = .7f
private const val RIPPLE_SPEED = 28f // bars per second

/**
 * The download wave under a finger. Dragging raises the bars near it and lowers the others; a tap sends two crests outwards.
 * It changes heights only: the bright part keeps showing the real progress. Nothing on screen announces it.
 */
internal class WaveTouch {
    private var down by mutableStateOf(false)
    private var target = 0f
    private var finger by mutableFloatStateOf(0f)
    private var hold by mutableFloatStateOf(0f)
    private var origin = 0f
    private var ripple by mutableFloatStateOf(RIPPLE_SECONDS)

    val moving get() = down || hold > 0f || ripple < RIPPLE_SECONDS
    private val spread get() = if (ripple >= RIPPLE_SECONDS) 0f else (ripple / RIPPLE_SECONDS).let { ramp(ripple / .08f) * (1 - it * it) }
    /** How much the finger shapes the wave, from 0 to 1. */
    val grip get() = maxOf(hold, spread)

    fun press(bar: Float) {
        target = bar
        if (hold == 0f) finger = bar // From rest the bars rise where the finger is, they do not slide there.
        down = true
    }
    fun move(bar: Float) { target = bar }
    fun release() { down = false }
    fun tap(bar: Float) { origin = bar; ripple = 0f }

    fun advance(seconds: Float) {
        finger += (target - finger) * (1 - exp(-seconds * 30))
        hold += ((if (down) 1f else 0f) - hold) * (1 - exp(-seconds * if (down) 18 else 9))
        if (!down && hold < .005f) hold = 0f
        if (ripple < RIPPLE_SECONDS) ripple = (ripple + seconds).coerceAtMost(RIPPLE_SECONDS)
    }

    /** The height of [bar], where [rest] is its own height and 1 the tallest the wave can be. */
    fun height(bar: Int, rest: Float): Float {
        if (grip == 0f) return rest
        val low = rest * .55f
        val held = lerp(rest, lerp(low, .97f, bell((bar - finger) / 3.2f)), hold)
        return lerp(held, lerp(low, .92f, bell((abs(bar - origin) - ripple * RIPPLE_SPEED) / 2)), spread)
    }

    private fun bell(at: Float) = exp(-at * at)

    suspend fun run() {
        while (true) {
            snapshotFlow { moving }.first { it }
            var last = withFrameNanos { it }
            while (moving) withFrameNanos { advance(((it - last) / 1e9f).coerceAtMost(.05f)); last = it }
        }
    }
}

internal suspend fun PointerInputScope.touchWave(touch: WaveTouch, bars: Int, ticks: BarTicks) = awaitEachGesture {
    fun bar(x: Float) = (x / size.width * bars - .5f).coerceIn(0f, bars - 1f)
    val first = awaitFirstDown()
    first.consume()
    touch.press(bar(first.position.x))
    ticks.press(bar(first.position.x).roundToInt(), first.uptimeMillis)
    var tap = true
    try {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
            if ((change.position - first.position).getDistance() > viewConfiguration.touchSlop ||
                change.uptimeMillis - first.uptimeMillis > viewConfiguration.longPressTimeoutMillis) tap = false
            if (change.changedToUp()) {
                change.consume()
                if (tap) {
                    touch.tap(bar(change.position.x))
                    ticks.tap(bar(change.position.x).roundToInt())
                }
                break
            }
            if (!change.pressed) break
            change.consume()
            touch.move(bar(change.position.x))
            if (!tap) ticks.move(bar(change.position.x).roundToInt(), change.uptimeMillis)
        }
    } finally { touch.release() } // Also when the scene ends under the finger.
}
