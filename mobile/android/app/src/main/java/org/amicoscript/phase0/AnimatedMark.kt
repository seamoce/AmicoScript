package org.amicoscript.phase0

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.vectorResource

private const val MARK = 844f // The side of the drawing in ic_amico_mark.
private const val PEN = 58f // Wider than its strokes, so the pen uncovers them whole.
private val microphone = Offset(627f, 392f) // It grows from its foot.

/** A line the pen follows, uncovering the mark below it, and when, in milliseconds. */
private class Trace(path: String, val start: Int, val duration: Int) {
    private val line = PathMeasure().apply { setPath(PathParser().parsePathString(path).toPath(), false) }
    fun until(time: Float, into: Path) { line.getSegment(0f, line.length * FastOutSlowInEasing.transform(along(time, start, duration)), into, true) }
}

private val voiceLine =
    "M42.2 407.7C52.8 407.2 87.9 411.6 105.5 405.1C123.1 398.6 133.4 386.0 147.7 368.8C162.0 351.7 179.3 300.3 191.6 302.2" +
    "C203.8 304.0 210.7 356.7 221.1 379.8C231.5 402.9 243.5 442.0 254.0 440.6C264.6 439.2 273.3 413.8 284.4 371.4" +
    "C295.5 328.9 309.7 188.5 320.7 185.7C331.7 182.9 338.9 299.9 350.3 354.5C361.7 409.1 377.1 510.3 389.1 513.2" +
    "C401.0 516.0 410.5 414.4 422.0 371.4C433.5 328.3 447.0 260.5 458.3 254.9C469.5 249.3 478.7 314.0 489.5 337.6" +
    "C500.4 361.2 510.6 381.5 523.3 396.7C535.9 411.9 549.3 421.0 565.5 428.8C581.7 436.5 611.2 440.7 620.3 443.1"
private val stemLine =
    "M762.1 227.9C762.1 239.1 764.0 274.3 762.1 295.4C760.3 316.5 758.6 336.9 751.2 354.5C743.7 372.1 731.5 388.2 717.4 400.9" +
    "C703.3 413.6 682.9 421.3 666.8 430.4C650.6 439.6 634.4 442.4 620.3 455.8C606.3 469.1 595.7 488.1 582.4 510.6" +
    "C569.0 533.1 552.8 566.2 540.2 590.8C527.5 615.4 516.9 639.2 506.4 658.3C495.8 677.5 486.0 700.0 476.9 705.6" +
    "C467.7 711.2 454.4 699.7 451.5 692.1C448.7 684.5 450.8 668.9 460.0 660.0C469.1 651.1 484.6 644.8 506.4 638.9" +
    "C528.2 633.0 576.7 627.0 590.8 624.6"
private val legLine =
    "M595.0 628.8C603.5 612.6 631.9 553.2 645.7 531.7C659.4 510.2 671.0 499.6 677.7 499.6C684.5 499.6 684.5 515.1 686.2 531.7" +
    "C687.9 548.3 684.1 575.3 687.9 599.2C691.7 623.2 699.8 654.1 709.0 675.2C718.1 696.3 728.0 711.8 742.7 725.8" +
    "C757.5 739.9 788.4 754.0 797.6 759.6"
private val barLine =
    "M582.4 626.2C597.8 624.3 652.7 618.7 675.2 614.4C697.7 610.2 702.6 607.4 717.4 600.9C732.2 594.5 756.1 579.8 763.8 575.6"

private const val POP = 620
private const val WHOLE = 1940
internal const val MARK_DRAWN = 2040
private val pop = CubicBezierEasing(.3f, 1.6f, .5f, 1f)

internal fun along(time: Float, start: Int, duration: Int) = ((time - start) / duration).coerceIn(0f, 1f)

/**
 * The app's mark draws itself: the voice arrives as a wave, the microphone pops up, the pen writes the A.
 * It ends as exactly the still mark. It draws each time [play] grows from 0 and stays blank while [waiting].
 */
@Composable
internal fun AnimatedMark(color: Color, modifier: Modifier = Modifier, play: Int = 0, waiting: Boolean = false, drawn: () -> Unit = {}) {
    val vector = ImageVector.vectorResource(R.drawable.ic_amico_mark)
    val group = remember(vector) { vector.root.first() as VectorGroup }
    val pieces = remember(group) { group.map { (it as VectorPath).pathData.toPath() } } // The wave, three of the microphone, the A.
    val wave = remember { listOf(Trace(voiceLine, 0, 750)) }
    val pen = remember { listOf(Trace(stemLine, 850, 600), Trace(legLine, 1430, 320), Trace(barLine, 1760, 180)) }
    val time = remember { Animatable(if (waiting || play > 0) 0f else MARK_DRAWN.toFloat()) }
    LaunchedEffect(play, waiting) {
        if (play == 0 || waiting) return@LaunchedEffect
        time.snapTo(0f)
        time.animateTo(MARK_DRAWN.toFloat(), tween(MARK_DRAWN, easing = LinearEasing))
        drawn()
    }
    val uncovered = remember { Path() }
    Canvas(modifier) {
        val now = time.value
        fun DrawScope.piece(path: Path, alpha: Float = 1f) = withTransform({
            translate(group.translationX, group.translationY)
            scale(group.scaleX, group.scaleY, Offset.Zero)
        }) {
            drawPath(path, color, alpha)
            drawPath(path, color, alpha, Stroke(20f, join = StrokeJoin.Round)) // As in the drawable.
        }
        fun DrawScope.traced(path: Path, traces: List<Trace>) = drawIntoCanvas { canvas ->
            uncovered.rewind()
            traces.forEach { it.until(now, uncovered) }
            val all = Rect(0f, 0f, MARK, MARK)
            canvas.saveLayer(all, Paint())
            piece(path)
            canvas.saveLayer(all, Paint().apply { blendMode = BlendMode.DstIn })
            drawPath(uncovered, Color.Black, style = Stroke(PEN))
            canvas.restore()
            canvas.restore()
        }
        scale(size.width / MARK, size.height / MARK, Offset.Zero) {
            if (now >= MARK_DRAWN) { pieces.forEach { piece(it) }; return@scale }
            traced(pieces.first(), wave)
            val risen = along(now, POP, 420)
            if (risen > 0f) scale(.4f + .6f * pop.transform(risen), microphone) {
                pieces.subList(1, pieces.lastIndex).forEach { piece(it, (risen * 2.5f).coerceAtMost(1f)) }
            }
            traced(pieces.last(), pen)
            val whole = along(now, WHOLE, MARK_DRAWN - WHOLE)
            if (whole > 0f) piece(pieces.last(), whole) // Closes the joints where strokes cross.
        }
    }
}

private var greeted = false // Once for each time the app starts.

/** The mark of an empty library. It draws itself the first time it is really in [view]. */
@Composable
internal fun GreetingMark(color: Color, view: Boolean, modifier: Modifier = Modifier) {
    val first = remember { !greeted }
    AnimatedMark(color, modifier, play = if (first) 1 else 0, waiting = first && !view) { greeted = true }
}

/** The mark of the About page. A tap draws it again; it says nothing to TalkBack, like the still one. */
@Composable
internal fun TappableMark(color: Color, modifier: Modifier = Modifier) {
    var plays by remember { mutableIntStateOf(0) }
    AnimatedMark(color, modifier.pointerInput(Unit) { detectTapGestures { plays++ } }, plays)
}
