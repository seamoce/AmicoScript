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
import kotlin.math.abs
import kotlin.math.sign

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
    private class Tween(val part: Part?, val to: Float, val start: Float, val duration: Float, val ease: Easing, val frame: (Float) -> Unit = {}) { var from = Float.NaN }

    private val values = Array(Part.entries.size) { mutableFloatStateOf(0f) }
    private var tweens = listOf<Tween>()
    private var now = 0f
    var moving by mutableStateOf(false)
        private set

    operator fun get(part: Part) = values[part.ordinal].floatValue
    operator fun set(part: Part, value: Float) { values[part.ordinal].floatValue = value }

    fun to(part: Part, value: Float, duration: Int, delay: Int = 0, ease: Easing = settle) = add(Tween(part, value, now + delay, duration.toFloat(), ease))
    fun at(delay: Int, action: () -> Unit) = add(Tween(null, 0f, now + delay, 0f, LinearEasing) { action() })
    fun during(duration: Int, frame: (Float) -> Unit) = add(Tween(null, 0f, now, duration.toFloat(), LinearEasing, frame))

    /** Keep an unfinished scene at exactly the frame the finger picked up. */
    fun pause(): () -> Unit {
        val paused = tweens
        val whenPaused = now
        clear()
        return { now = whenPaused; tweens = paused; moving = paused.isNotEmpty() }
    }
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
            if (part == null) { tween.frame(progress); continue }
            if (tween.from.isNaN()) tween.from = this[part]
            this[part] = if (progress >= 1f) tween.to else lerp(tween.from, tween.to, tween.ease.transform(progress))
        }
        moving = tweens.isNotEmpty()
    }
}

private class Move(val part: Part, val duration: Int, val delay: Int = 0, val ease: Easing = settle) {
    val end get() = delay + duration
}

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

private const val EDGE = .32f

/** A signed path through both neighbours. A timed passage may be picked up at an intermediate pose. */
private class OnboardingSwipe(
    private val source: Int, val origin: Map<Part, Float>, val resume: () -> Unit,
    private val back: Int?, private val next: Int?, private val anchor: Float, private val grabbed: Map<Part, Float>,
    val buttonTarget: Int?, private val before: Map<Part, Float>?, private val after: Map<Part, Float>?,
) {
    var progress by mutableFloatStateOf(anchor)
    var distance = anchor
    val minimum = if (back == null) 0f else -1f
    val maximum = if (next == null) 0f else 1f
    private val pullLimit = EDGE / 1.55f
    private val backPlan = back?.let { planTo(it) }.orEmpty()
    private val nextPlan = next?.let { planTo(it) }.orEmpty()

    fun target(direction: Float) = when { direction > 0f -> next; direction < 0f -> back; else -> null }
    fun endpoint(direction: Float) = if (direction > 0f) after ?: origin else before ?: origin

    fun position(): Float {
        val p = distance.coerceIn(-1f, 1f)
        if (p in minimum..maximum) return p
        return p * EDGE / (.55f + abs(p))
    }

    fun clampPull(p: Float) = p.coerceIn(if (back == null) -pullLimit else minimum, if (next == null) pullLimit else maximum)
    fun distanceAt(p: Float) = if (p in minimum..maximum) p else .55f * p / (EDGE - abs(p))

    fun textSlide(p: Float): Float {
        if (buttonTarget == null) return (abs(p) * 8).coerceIn(0f, 1f)
        val edge = if (p * anchor <= 0f || abs(p) < abs(anchor)) 0f else p.sign
        val span = minOf(.125f, abs(edge - anchor)).coerceAtLeast(.001f)
        return (abs(p - anchor) / span).coerceIn(0f, 1f)
    }

    fun value(part: Part, p: Float): Float {
        if (p == anchor) return grabbed.getValue(part)
        if (p == 0f) return origin.getValue(part)
        val end = endpoint(p).getValue(part)
        val fraction = abs(p)
        if (fraction == 1f) return end
        if (p * anchor > 0f) {
            val start = grabbed.getValue(part)
            return if (fraction < abs(anchor)) blend(part, start, origin.getValue(part), 1f - p / anchor)
            else blend(part, start, end, (fraction - abs(anchor)) / (1f - abs(anchor)))
        }
        val plan = if (p < 0f) backPlan else nextPlan
        return blend(part, origin.getValue(part), end, plan[part]?.invoke(fraction) ?: fraction)
    }

    // Don't show intervening titles when picking up a Skip across several steps.
    private fun blend(part: Part, a: Float, b: Float, p: Float) =
        if (part >= Part.Message1 && abs(a - 1f) == 1f && abs(b - 1f) == 1f) a else lerp(a, b, p)

    private fun planTo(target: Int): Map<Part, (Float) -> Float> {
        val pair = minOf(source, target) to maxOf(source, target)
        // These two changes have an order: the mark gathers before the wave appears, and the lines
        // leave before the card opens. The words of the screens themselves always dissolve together.
        val parts = when (pair) {
            Step.Welcome to Step.Record -> setOf(Part.MarkGather, Part.Dot, Part.Wave, Part.Line, Part.Clock)
            Step.Reread to Step.Model -> setOf(Part.Head, Part.Row, Part.Lines, Part.Open, Part.WaveY, Part.Wave, Part.Model)
            else -> return emptyMap()
        }
        val ordered = moves.getValue(pair).filter { it.part in parts }
        val length = ordered.maxOf { it.end }
        return ordered.associate { move ->
            // Spread very short timed cues over enough distance to stay fluid under a finger.
            val span = maxOf(move.duration, length / 10)
            val start = minOf(move.delay, length - span)
            fun at(p: Float) = move.ease.transform(((p * length - start) / span).coerceIn(0f, 1f))
            val weight: (Float) -> Float = if (source < target) ::at else { p -> 1f - at(1f - p) }
            move.part to weight
        }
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

    private class ButtonPassage(val from: Int, val target: Int, val origin: Map<Part, Float>, val resume: () -> Unit) {
        var progress = 0f
    }
    private var button by mutableStateOf<ButtonPassage?>(null)
    private var swipe by mutableStateOf<OnboardingSwipe?>(null)

    init {
        if (step > Step.Welcome) told += Step.Record..minOf(step, Step.Reread)
        rest()
    }

    /** Buttons can still navigate from the timed destination; the accessible step is committed only on arrival. */
    val navigationStep get() = button?.target ?: step
    val swiping get() = swipe != null && !still
    val swipeProgress get() = swipe?.progress ?: 0f
    val edgePull get() = swipe?.let { it.progress - it.progress.coerceIn(it.minimum, it.maximum) } ?: 0f

    private fun pose() = Part.entries.associateWith { timeline[it] }
    private fun show(pose: Map<Part, Float>) = pose.forEach { (part, value) -> timeline[part] = value }
    private fun rest() { timeline.clear(); button = null; swipe = null; show(resting(step, step in told)) }

    fun go(next: Int) {
        val from = navigationStep
        if (next == from && swipe == null) return
        if (still) { step = next; told += next; rest(); return }
        val canGrab = step in Step.Welcome..Step.Model && next in Step.Welcome..Step.Model
        val interrupted = swipe
        val origin = button?.origin ?: interrupted?.origin ?: pose()
        val resume = button?.resume ?: interrupted?.resume ?: if (canGrab) timeline.pause() else ({})
        timeline.clear()
        swipe = null
        val passage = if (canGrab) ButtonPassage(from, next, origin, resume) else null
        button = passage
        if (!canGrab) step = next
        val plan = moves[from to next].orEmpty().associateBy { it.part }
        var duration = 0
        for ((part, value) in resting(next, next in told)) {
            if (timeline[part] == value) continue
            val message = part >= Part.Message1
            val move = plan[part] ?: Move(part, if (message && value != 1f) 220 else 420, if (message && value == 1f) 200 else 0)
            timeline.to(part, value, move.duration, move.delay, move.ease)
            duration = maxOf(duration, move.end)
        }
        if (passage != null) {
            if (duration == 0) { step = next; button = null }
            else timeline.during(duration) { p ->
                passage.progress = p
                if (p == 1f) { step = next; button = null }
            }
        }
        if (next !in told) scene(next, notBefore = if (canGrab) duration else 0)
    }

    fun canSwipe(last: Int) = step in Step.Welcome..last && navigationStep in Step.Welcome..last

    fun beginSwipe(last: Int): Boolean {
        if (!canSwipe(last)) return false
        swipe?.let { timeline.clear(); return true } // Regrab a settling swipe without rebuilding its path.
        val timed = button
        val visible = pose()
        val origin = timed?.origin ?: visible
        val resume = timed?.resume ?: timeline.pause()
        timeline.clear()
        button = null
        val other = timed?.let { if (it.target == step) it.from else it.target }
        val to = other?.takeIf { it > step } ?: (step + 1).takeIf { it <= last }
        val back = other?.takeIf { it < step } ?: (step - 1).takeIf { it >= Step.Welcome }
        val anchor = if (timed == null || other == null || other == step) 0f else
            (other - step).sign * (if (timed.target == step) 1f - timed.progress else timed.progress).coerceIn(.001f, .999f)
        swipe = OnboardingSwipe(step, origin, resume, back, to, anchor, visible, timed?.target,
            back?.let { resting(it, it in told) }, to?.let { resting(it, it in told) })
        return true
    }

    /** Positive goes forward. Both delta and velocity are measured in fractions of a swipe. */
    fun dragBy(delta: Float) {
        val drag = swipe ?: return
        drag.distance += delta
        if (!still) {
            drag.distance = drag.distance.coerceIn(-1f, 1f)
            render(drag, drag.position())
        }
    }

    fun releaseSwipe(velocity: Float, flick: Float, stillDistance: Float) {
        val drag = swipe ?: return
        if (still) {
            swipe = null
            if (abs(drag.distance) > stillDistance) drag.target(drag.distance.sign)?.let { go(it) }
            return
        }
        val direction = if (drag.progress == 0f) velocity.sign else drag.progress.sign
        val forward = drag.target(direction) != null && (abs(drag.progress) >= 1f / 3 || velocity * direction >= flick)
        settleSwipe(drag, if (forward) direction else 0f, velocity)
    }

    fun cancelSwipe() { swipe?.let { if (still) swipe = null else settleSwipe(it, 0f, 0f) } }

    /** Backgrounding never leaves a half-open card or commits an unseen step. */
    fun cancelPassage() {
        val origin = swipe?.origin ?: button?.origin ?: return
        val resume = swipe?.resume ?: button?.resume
        timeline.clear(); swipe = null; button = null
        show(origin)
        resume?.invoke()
    }

    private fun settleSwipe(drag: OnboardingSwipe, end: Float, velocity: Float) {
        val start = drag.progress
        val distance = end - start
        val duration = (180 + abs(distance) * 170).toInt()
        // A cubic with the finger's initial velocity and zero final velocity. Limit overshoot on fast lifts.
        val slope = (velocity * duration / 1000).coerceIn(-1.5f, 1.5f).let {
            if (it * distance > 0) it.sign * minOf(abs(it), 3 * abs(distance)) else it.coerceIn(-.22f, .22f)
        }
        timeline.clear()
        if (start == end) finishSwipe(drag, end) else timeline.during(duration) { t ->
            val left = 1 - t
            val p = drag.clampPull(start + distance * t * t * (3 - 2 * t) + slope * t * left * left)
            render(drag, p)
            drag.distance = drag.distanceAt(p)
            if (t == 1f) finishSwipe(drag, end)
        }
    }

    private fun finishSwipe(drag: OnboardingSwipe, end: Float) {
        val next = drag.target(end)
        swipe = null
        if (next == null) { show(drag.origin); drag.resume(); return }
        show(drag.endpoint(end))
        step = next
        if (next !in told) scene(next, afterSwipe = true)
    }

    private fun render(drag: OnboardingSwipe, progress: Float) {
        drag.progress = progress
        val p = progress.coerceIn(drag.minimum, drag.maximum)
        for (part in Part.entries) timeline[part] = drag.value(part, p)
    }

    fun messageShift(own: Int): Float = swipe?.let { drag ->
        val p = drag.progress.coerceIn(drag.minimum, drag.maximum)
        val direction = p.sign
        val side = when (own) { step -> -direction; drag.target(direction) -> direction; else -> 0f }
        side * abs(timeline[Part.message(own)] - 1f) * drag.textSlide(p) - edgePull
    } ?: 0f

    fun swipeVisibility(steps: IntRange): Float {
        val drag = swipe ?: return 1f
        val p = drag.progress.coerceIn(drag.minimum, drag.maximum)
        fun visible(step: Int?) = if (step != null && step in steps) 1f else 0f
        val mixed = lerp(visible(step), visible(drag.target(p)), abs(p))
        return if (drag.buttonTarget == null) mixed else lerp(visible(drag.buttonTarget), mixed, drag.textSlide(p))
    }

    fun messageVertical(own: Int): Float {
        val at = timeline[Part.message(own)]
        return (1f - at) * (1f - (swipe?.let { it.textSlide(it.progress.coerceIn(it.minimum, it.maximum)) } ?: 0f))
    }

    private fun scene(step: Int, afterSwipe: Boolean = false, notBefore: Int = 0) = timeline.run {
        val firstCue = when (step) { Step.Record -> 850; Step.Write -> 950; else -> 900 }
        val shift = if (afterSwipe) -firstCue else (notBefore - firstCue).coerceAtLeast(0)
        fun cue(delay: Int) = delay + shift
        when (step) {
            Step.Record -> { to(Part.Shown, 1f, 3600, cue(850), LinearEasing); to(Part.Seconds, 7f, 3600, cue(850), LinearEasing); at(cue(4450)) { told += step } }
            Step.Write -> { to(Part.Heard, 1f, 3400, cue(950), LinearEasing); to(Part.Words, 1f, 3400, cue(950), LinearEasing); at(cue(4350)) { told += step } }
            Step.Reread -> {
                to(Part.Ring, 1f, 240, cue(900)); to(Part.Press, 1f, 130, cue(1240)); to(Part.Press, 0f, 200, cue(1390)); to(Part.Row, 1f, 200, cue(1330))
                to(Part.Heard, .35f, 360, cue(1360), travel); to(Part.Ring, 0f, 260, cue(1700)); to(Part.Heard, .62f, 1900, cue(1850), LinearEasing)
                at(cue(3750)) { told += step }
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
        button = null; swipe = null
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
