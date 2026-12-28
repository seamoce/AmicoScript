package org.amicoscript.phase0

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first

private val settle = CubicBezierEasing(.2f, 0f, 0f, 1f)
private val travel = CubicBezierEasing(.4f, 0f, .2f, 1f)

/** Everything that moves in the introduction. Messages go 0 (to come), 1 (shown), 2 (gone). */
internal enum class Part {
    MarkUp, MarkGather, Shown, Zoom, Open, Reach, WaveY, Wave, Heard, Line, Dot, Head, Clock, Seconds, Words, Lines,
    Card, Ink, Model, Thin, Row, Ring, Press, Percent, Check, Segments, Segment, Actions, Main, Close, Gone,
    Message1, Message2, Message3, Message4, Message5, Message6, Message7;

    companion object { fun message(step: Int) = entries[Message1.ordinal + step - 1] }
}

/** Each part moves from wherever it is to its next place, so a tap halfway through never makes anything jump. */
internal class Timeline {
    private class Tween(val part: Part?, val to: Float, val start: Float, val duration: Float, val ease: Easing, val action: () -> Unit = {}) { var from = Float.NaN }

    private val values = Array(Part.entries.size) { mutableFloatStateOf(0f) }
    private var tweens = listOf<Tween>()
    private var now = 0f
    var moving by mutableStateOf(false)
        private set

    operator fun get(part: Part) = values[part.ordinal].floatValue
    operator fun set(part: Part, value: Float) { values[part.ordinal].floatValue = value }

    fun to(part: Part, value: Float, duration: Int, delay: Int = 0, ease: Easing = settle) = add(Tween(part, value, now + delay, duration.toFloat(), ease))
    fun at(delay: Int, action: () -> Unit) = add(Tween(null, 0f, now + delay, 0f, LinearEasing, action))
    private fun add(tween: Tween) { tweens = tweens + tween; moving = true }
    fun clear() { tweens = emptyList(); moving = false }
    fun clear(part: Part) { tweens = tweens.filter { it.part != part }; moving = tweens.isNotEmpty() }

    fun advance(millis: Float) {
        now += millis
        val due = tweens.filter { now >= it.start }
        for (tween in due) {
            if (tween !in tweens) continue // An earlier action started something else.
            val progress = if (tween.duration <= 0f) 1f else ((now - tween.start) / tween.duration).coerceIn(0f, 1f)
            if (progress >= 1f) tweens = tweens - tween
            val part = tween.part
            if (part == null) { tween.action(); continue }
            if (tween.from.isNaN()) tween.from = this[part]
            this[part] = if (progress >= 1f) tween.to else lerp(tween.from, tween.to, tween.ease.transform(progress))
        }
        moving = tweens.isNotEmpty()
    }
}

private class Move(val part: Part, val duration: Int, val delay: Int = 0, val ease: Easing = settle)

/** What leaves goes first, then what enters. Parts not listed take the defaults in [Introduction.go]. */
private val moves: Map<Pair<Int, Int>, List<Move>> =
    mapOf(
        (0 to 1) to listOf(Move(Part.MarkUp, 620, 0, travel), Move(Part.Message1, 480, 380), Move(Part.Main, 360, 560)),
        (1 to 2) to listOf(Move(Part.MarkGather, 520, 60, travel), Move(Part.Dot, 260, 480), Move(Part.Wave, 10, 500), Move(Part.Line, 420, 560),
            Move(Part.Clock, 360, 620), Move(Part.Message2, 480, 420), Move(Part.Segments, 300, 420), Move(Part.Segment, 420, 520)),
        (2 to 3) to listOf(Move(Part.Clock, 260), Move(Part.Dot, 220), Move(Part.Line, 200), Move(Part.Zoom, 760, 60, travel), Move(Part.Reach, 760, 60, travel),
            Move(Part.WaveY, 760, 60, travel), Move(Part.Heard, 520, 300), Move(Part.Message3, 480, 420), Move(Part.Segment, 420, 300)),
        (3 to 4) to listOf(Move(Part.Heard, 700, 60, travel), Move(Part.Head, 260, 420), Move(Part.Card, 520, 120), Move(Part.Ink, 360, 160, travel),
            Move(Part.Message4, 480, 400), Move(Part.Segment, 420, 300)),
        (4 to 5) to listOf(Move(Part.Head, 160), Move(Part.Row, 160), Move(Part.Lines, 200), Move(Part.Open, 420, 0, travel), Move(Part.WaveY, 520, 120, travel),
            Move(Part.Wave, 160, 400), Move(Part.Model, 620, 180, travel), Move(Part.Segments, 200), Move(Part.Message5, 480, 480), Move(Part.Actions, 360, 640)),
        (5 to 6) to listOf(Move(Part.Actions, 180), Move(Part.Thin, 460, 60, travel), Move(Part.WaveY, 0), Move(Part.Reach, 0), Move(Part.Heard, 0),
            Move(Part.Card, 120, 420), Move(Part.Wave, 10, 440), Move(Part.Open, 720, 440), Move(Part.Percent, 360, 760), Move(Part.Message6, 480, 700)),
        (6 to 5) to listOf(Move(Part.Percent, 180), Move(Part.Open, 360, 0, travel), Move(Part.Wave, 80, 340), Move(Part.Card, 80, 320), Move(Part.Thin, 460, 360, travel),
            Move(Part.Heard, 10, 420), Move(Part.Message5, 480, 560), Move(Part.Actions, 360, 700)),
        (6 to 7) to listOf(Move(Part.Heard, 250), Move(Part.Percent, 180), Move(Part.Check, 320, 180)),
    )

/** The steps, in the order they are shown. */
internal object Step { const val Launch = 0; const val Welcome = 1; const val Record = 2; const val Write = 3; const val Reread = 4; const val Model = 5; const val Download = 6; const val Ready = 7; const val Leave = 8 }

/** Where every part rests in [step], before its scene or after it ([told]). */
internal fun resting(step: Int, told: Boolean): Map<Part, Float> {
    fun yes(value: Boolean) = if (value) 1f else 0f
    val between = step in Step.Record..Step.Reread
    val downloadScene = step in Step.Download..Step.Ready
    return buildMap {
        put(Part.MarkUp, yes(step > 0)); put(Part.MarkGather, yes(step > 1))
        put(Part.Shown, yes(step > 2 || step == 2 && told)); put(Part.Zoom, yes(step > 2)); put(Part.Open, yes(step != Step.Model))
        put(Part.Reach, if (step <= 2 || downloadScene) 1f else 0f)
        put(Part.WaveY, when (step) { in 0..2 -> 0f; 3, 4 -> 1f; else -> 2f })
        put(Part.Wave, yes(between || downloadScene))
        put(Part.Heard, when (step) { 3 -> yes(told); 4 -> if (told) .62f else 0f; Step.Model, Step.Download -> 0f; else -> 1f })
        put(Part.Line, yes(step == 2)); put(Part.Dot, yes(step == 2)); put(Part.Head, yes(step == 4))
        put(Part.Clock, when { step < 2 -> 0f; step == 2 -> 1f; else -> 2f }); put(Part.Seconds, if (step > 2 || step == 2 && told) 7f else 0f)
        put(Part.Words, yes(step > 3 || step == 3 && told)); put(Part.Lines, yes(step == 3 || step == 4))
        put(Part.Card, yes(step == 4 || step == Step.Model)); put(Part.Ink, yes(step > 3)); put(Part.Model, yes(step > 4)); put(Part.Thin, yes(step > 5))
        put(Part.Row, yes(step == 4 && told)); put(Part.Ring, 0f); put(Part.Press, 0f)
        put(Part.Percent, yes(step == Step.Download)); put(Part.Check, yes(step == Step.Ready))
        put(Part.Segments, yes(between)); put(Part.Segment, (step - 1f).coerceIn(0f, 3f))
        put(Part.Actions, yes(step == Step.Model)); put(Part.Main, yes(step in Step.Welcome..Step.Ready)); put(Part.Close, 0f); put(Part.Gone, 0f)
        for (i in Step.Welcome..Step.Ready) put(Part.message(i), when { i < step -> 2f; i == step -> 1f; else -> 0f })
    }
}

/** The introduction: one wave that is recorded, written down, played back and then filled by the download. Each scene plays once. */
internal class Introduction(step: Int = Step.Launch) {
    var step by mutableIntStateOf(step)
        private set
    val timeline = Timeline()
    private val told = mutableSetOf<Int>()
    /** Animations are off in Android settings: every screen appears complete. */
    var still = false

    init {
        if (step > Step.Welcome) told += Step.Record..minOf(step, Step.Reread)
        rest()
    }

    private fun rest() { timeline.clear(); resting(step, step in told).forEach { (part, value) -> timeline[part] = value } }

    fun go(next: Int) {
        if (next == step) return
        val plan = moves[step to next].orEmpty().associateBy { it.part }
        step = next
        if (still) { told += next; rest(); return }
        timeline.clear()
        for ((part, value) in resting(next, next in told)) {
            if (timeline[part] == value) continue
            val message = part >= Part.Message1
            val move = plan[part]
            if (move != null) timeline.to(part, value, move.duration, move.delay, move.ease)
            else timeline.to(part, value, if (message && value != 1f) 220 else 420, if (message && value == 1f) 200 else 0)
        }
        if (next !in told) scene(next)
    }

    private fun scene(step: Int) = timeline.run {
        when (step) {
            Step.Record -> { to(Part.Shown, 1f, 3600, 850, LinearEasing); to(Part.Seconds, 7f, 3600, 850, LinearEasing); at(4450) { told += step } }
            Step.Write -> { to(Part.Heard, 1f, 3400, 950, LinearEasing); to(Part.Words, 1f, 3400, 950, LinearEasing); at(4350) { told += step } }
            Step.Reread -> {
                to(Part.Ring, 1f, 240, 900); to(Part.Press, 1f, 130, 1240); to(Part.Press, 0f, 200, 1390); to(Part.Row, 1f, 200, 1330)
                to(Part.Heard, .35f, 360, 1360, travel); to(Part.Ring, 0f, 260, 1700); to(Part.Heard, .62f, 1900, 1850, LinearEasing)
                at(3750) { told += step }
            }
        }
    }

    /** Follows the real download; the wave opens first. */
    fun downloaded(fraction: Float) {
        if (step != Step.Download) return
        if (still) { timeline[Part.Heard] = fraction; return }
        timeline.clear(Part.Heard)
        timeline.to(Part.Heard, fraction, 250, 0, LinearEasing)
    }

    fun modelReady() {
        when (step) {
            Step.Download -> go(Step.Ready)
            // Returning from the model list has no introductory scene to animate out.
            in Step.Welcome..Step.Model -> { step = Step.Ready; rest() }
        }
    }

    /** Empties the blue, then closes it onto Record like the launch screen. Without the button it only fades. */
    suspend fun leave(record: () -> Boolean) {
        step = Step.Leave
        if (still) { timeline.clear(); timeline[Part.Gone] = 1f; return }
        timeline.clear()
        for (part in Part.entries) if (part >= Part.Message1 && timeline[part] > 0f && timeline[part] < 2f) {
            timeline.to(part, if (timeline[part] < 1f) 0f else 2f, 200)
        }
        for (part in listOf(Part.Percent, Part.Check, Part.Actions, Part.Main)) timeline.to(part, 0f, 200)
        timeline.to(Part.Card, 0f, 240); timeline.to(Part.Open, 0f, 320, 0, travel); timeline.to(Part.Wave, 0f, 120, 240)
        settled()
        var frames = 0
        while (!record() && frames++ < 40) withFrameNanos { }
        if (record()) { timeline.to(Part.Close, 1f, 340, 0, travel); timeline.to(Part.Gone, 1f, 90, 340, LinearEasing) } // As in Splash.kt.
        else timeline.to(Part.Gone, 1f, 180)
        settled()
    }

    suspend fun settled() { snapshotFlow { timeline.moving }.first { !it } }

    suspend fun run() {
        val pace = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
        still = pace == 0f
        if (still) { if (step == Step.Record || step == Step.Write || step == Step.Reread) told += step; if (step < Step.Leave) rest() }
        while (true) {
            snapshotFlow { timeline.moving }.first { it }
            var last = withFrameNanos { it }
            // A slow frame must not skip ahead.
            while (timeline.moving) withFrameNanos { timeline.advance(((it - last) / 1e6f).coerceAtMost(50f) / (if (still) 1f else pace)); last = it }
        }
    }

    companion object {
        val Saver = Saver<Introduction, Int>(save = { it.step }, restore = { Introduction(if (it == Step.Leave) Step.Model else it) })
    }
}
