package org.amicoscript.phase0

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** The control a tip lights, in the window. The words also stay clear of [around], the controls it belongs to. */
internal data class TipSpot(val control: Rect, val around: Rect)

/** Follows the controls that tips can light. Only a guide example also accepts a partly visible control. */
@Stable
internal class TipTargets(val allowClipped: Boolean = false) {
    private val controls = mutableStateMapOf<Tip, Rect>()
    private val groups = mutableStateMapOf<Tip, Rect>()
    private val marks = mutableMapOf<Tip, TipMark>()
    private val focus = Tip.entries.associateWith { FocusRequester() }

    /** A tip is on screen: the list must not carry its control away. */
    var lighting by mutableStateOf(false)

    operator fun get(tip: Tip): TipSpot? = controls[tip]?.let { TipSpot(it, groups[tip] ?: it) }
    fun mark(tip: Tip) = marks[tip]
    fun focus(tip: Tip) = focus.getValue(tip)

    /** Scrolls the control of [tip] into view, if it is only out of sight. */
    suspend fun bring(tip: Tip) { marks[tip]?.takeIf { it.isAttached }?.bringIntoView() }

    fun placed(mark: TipMark, bounds: Rect?) {
        val places = if (mark.group) groups else controls
        if (!mark.group) marks[mark.tip] = mark
        if (bounds == null) places.remove(mark.tip) else places[mark.tip] = bounds
    }
    fun gone(mark: TipMark) {
        if (mark.group) groups.remove(mark.tip)
        else if (marks[mark.tip] === mark) { marks.remove(mark.tip); controls.remove(mark.tip) }
    }
}

/** Sees a finger come down before anything inside does, and leaves it alone. */
internal fun Modifier.onFirstTouch(touched: () -> Unit) = pointerInput(Unit) {
    awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); touched() }
}

/** On the control that [tip] is about. TalkBack finds [label] in the light, and there [act] does what the control does. */
internal fun Modifier.tipTarget(targets: TipTargets?, tip: Tip, label: String, actLabel: String? = null, act: () -> Unit) =
    if (targets == null) this else focusRequester(targets.focus(tip)).then(TipMarkElement(targets, tip, false, label, actLabel, act))

/** On the group of controls that holds it. */
internal fun Modifier.tipGroup(targets: TipTargets?, tip: Tip) =
    if (targets == null) this else then(TipMarkElement(targets, tip, true, "", null) { })

private data class TipMarkElement(val targets: TipTargets, val tip: Tip, val group: Boolean, val label: String, val actLabel: String?,
                                  val act: () -> Unit) : ModifierNodeElement<TipMark>() {
    override fun create() = TipMark(targets, tip, group, label, actLabel, act)
    override fun update(node: TipMark) { node.label = label; node.actLabel = actLabel; node.act = act }
    override fun InspectorInfo.inspectableProperties() { name = "tipTarget" }
}

internal class TipMark(private val targets: TipTargets, val tip: Tip, val group: Boolean, var label: String, var actLabel: String?,
                       var act: () -> Unit) : Modifier.Node(), GlobalPositionAwareModifierNode {
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val seen = coordinates.boundsInRoot()
        targets.placed(this, seen.takeIf { group || visibleTipControl(it, coordinates.size, targets.allowClipped) })
    }
    override fun onDetach() = targets.gone(this)
}

internal fun visibleTipControl(seen: Rect, measured: IntSize, allowClipped: Boolean = false) =
    !seen.isEmpty && (allowClipped || seen.width > measured.width - 1f && seen.height > measured.height - 1f)

/**
 * The parts of [screen] beside [lit], in the order they are tried: under it, over it, then to its sides.
 * A side narrower than [narrow] would break the words.
 */
internal fun roomsBeside(screen: Rect, lit: Rect, gap: Float, narrow: Float) = listOf(
    Rect(screen.left, maxOf(screen.top, lit.bottom + gap), screen.right, screen.bottom),
    Rect(screen.left, screen.top, screen.right, minOf(screen.bottom, lit.top - gap)),
    Rect(maxOf(screen.left, lit.right + gap), screen.top, screen.right, screen.bottom),
    Rect(screen.left, screen.top, minOf(screen.right, lit.left - gap), screen.bottom),
).filter { it.height > 0 && it.width >= minOf(narrow, screen.width) }

/** The first room where the words fit as they are. Without one, the largest, where they scroll. */
internal fun roomForWords(rooms: List<Rect>, height: (width: Float) -> Float): Rect? =
    rooms.firstOrNull { height(it.width) <= it.height } ?: rooms.maxByOrNull { it.width * it.height }

// From the widest step to the edge of the control, as in the design.
private val shades = floatArrayOf(.6f, .5f, .65f)

/** Beyond this the ends of the light would cut the words of a tall control. */
private val roundest = 32.dp

private fun DrawScope.around(control: Rect, wave: Boolean) =
    if (wave) Rect(control.left - 12.dp.toPx(), control.top, control.right + 12.dp.toPx(), control.bottom) else control.inflate(4.dp.toPx())

/**
 * Darkens the screen except the control of [tip], which stays the real one and keeps working. The words are beside it.
 * Goes at the root, right above the screen it darkens: the lit control gets its touches from there, and nothing else does.
 * Only its buttons, and Back, put the light out: a touch in the dark does nothing. In the light only the gesture of [tip]
 * gets through, and [onLit] is a tap there. [steps] says how many tips are left. [gone] follows the fade when it is no longer [shown].
 */
@Composable
internal fun Spotlight(tip: Tip, targets: TipTargets, @StringRes action: Int, onAction: () -> Unit, close: () -> Unit,
                       shown: Boolean = true, closeLabel: Int? = null, steps: String? = null, onLit: () -> Unit = close, gone: () -> Unit = {}) {
    val gesture = tip.gesture ?: TipGesture.Tap
    val wave = gesture == TipGesture.Pinch
    val measured = targets[tip]
    val last = remember(tip) { arrayOfNulls<TipSpot>(1) }
    // The control may leave with the tap that closes the tip. The light goes out where it was.
    if (shown && measured != null) last[0] = measured
    val spot = if (shown) measured else last[0]
    val leave by rememberUpdatedState(close)
    val lit by rememberUpdatedState(onLit)
    val finished by rememberUpdatedState(gone)

    DisposableEffect(targets, shown) {
        targets.lighting = shown
        onDispose { targets.lighting = false }
    }
    // Once: a screen that is built again finds the light already there.
    var entered by rememberSaveable { mutableStateOf(false) }
    val shade = remember { Animatable(if (entered) 1f else 0f) }
    val narrow = remember(tip) { Animatable(if (entered && !shown) 1f else 0f) }
    val context = LocalContext.current
    val inputMode = LocalInputModeManager.current
    LaunchedEffect(tip, shown, spot != null) {
        val still = motionOff()
        if (!shown) {
            if (still) shade.snapTo(0f) else shade.animateTo(0f, tween(160))
            // Leaving touch mode is what lets the control take the focus back, and TalkBack follows it.
            if (context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true && targets[tip] != null) {
                inputMode.requestInputMode(InputMode.Keyboard)
                runCatching { targets.focus(tip).requestFocus() }
            }
            finished()
        } else if (spot != null) {
            entered = true
            if (still) { shade.snapTo(1f); narrow.snapTo(1f) }
            else {
                launch { shade.animateTo(1f, tween(300)) }
                narrow.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
            }
        } else {
            // Turned or resized, and the control is no longer in view. A scroll may be enough to find it.
            delay(100)
            targets.bring(tip)
            delay(1400)
            leave()
        }
    }
    val apart = remember(tip) { Animatable(1f) }
    val marks = remember(tip) { Animatable(0f) }
    if (gesture != TipGesture.Tap) LaunchedEffect(tip, spot != null) {
        if (spot == null) return@LaunchedEffect
        if (motionOff()) { marks.snapTo(1f); return@LaunchedEffect }
        apart.snapTo(0f)
        delay(300)
        repeat(2) { turn ->
            if (turn > 0) { delay(250); marks.animateTo(0f, tween(150)); apart.snapTo(0f) }
            marks.animateTo(1f, tween(150))
            apart.animateTo(1f, tween(700, easing = FastOutSlowInEasing))
        }
    }

    BackHandler(shown) { leave() }
    val scrim = MaterialTheme.colorScheme.scrim
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < .5f
    val path = remember { Path() }
    Spacer(Modifier.fillMaxSize().drawBehind {
        val hole = spot?.let { around(it.control, wave) }
        if (hole == null) {
            drawRect(scrim, alpha = .93f * shade.value)
            return@drawBehind
        }
        val step = (if (wave) 6 else 8).dp.toPx()
        val wide = (1 - narrow.value) * 120.dp.toPx()
        fun ring(steps: Int) = hole.inflate(steps * step + wide).let { RoundRect(it, CornerRadius(minOf(it.width / 2, it.height / 2, roundest.toPx() + steps * step + wide))) }
        fun fill(outer: RoundRect?, inner: RoundRect, color: Color, alpha: Float) {
            path.rewind()
            path.fillType = PathFillType.EvenOdd
            if (outer == null) path.addRect(Rect(Offset.Zero, size)) else path.addRoundRect(outer)
            path.addRoundRect(inner)
            drawPath(path, color, alpha)
        }
        val edge = ring(0)
        for (steps in 2 downTo 0) fill(null, ring(steps), scrim, shades[steps] * shade.value)
        if (darkTheme) {
            // Black on a dark screen has no steps to see, so here the light itself shows.
            val glow = shade.value * narrow.value
            fill(ring(2), ring(1), Color.White, .07f * glow)
            fill(ring(1), ring(0), Color.White, .16f * glow)
            if (!wave) drawRoundRect(Color.White, hole.topLeft, hole.size, edge.topLeftCornerRadius, alpha = .1f * glow)
        }
        drawRoundRect(Color.White, Offset(edge.left, edge.top), Size(edge.width, edge.height), edge.topLeftCornerRadius, Stroke(2.dp.toPx()), alpha = shade.value * narrow.value)
        if (marks.value == 0f) return@drawBehind
        val radius = minOf(21.dp.toPx(), hole.height / 3)
        fun finger(x: Dp, y: Dp) {
            val center = hole.center + Offset(x.toPx(), y.toPx())
            drawFingerMark(center, radius, marks.value * shade.value)
        }
        when (gesture) {
            TipGesture.Tap -> Unit
            TipGesture.Hold -> finger(0.dp, 0.dp)
            TipGesture.Swipe -> finger(lerp(60.dp, (-80).dp, apart.value), 0.dp)
            TipGesture.Drag -> finger(0.dp, 90.dp * apart.value)
            // Thumb low, the other finger high: the way a hand falls on it.
            TipGesture.Pinch -> for (side in intArrayOf(-1, 1)) {
                val way = side * lerp(.4f, 1f, apart.value)
                finger(48.dp * way, (-30).dp * way)
            }
        }
    })
    if (shown) {
        if (wave && spot != null) {
            // Fingers rest at a slant: one is on the wave, the other may be anywhere, so all touches are read here.
            Spacer(Modifier.fillMaxSize().then(LitTouchElement(spot.control, gesture) { lit() }))
        } else {
            val open = spot?.control ?: Rect.Zero
            Layout({ repeat(4) { Spacer(Modifier.pointerInput(Unit) { }) } }, Modifier.fillMaxSize()) { sides, box ->
                val left = open.left.roundToInt().coerceIn(0, box.maxWidth)
                val right = open.right.roundToInt().coerceIn(left, box.maxWidth)
                val top = open.top.roundToInt().coerceIn(0, box.maxHeight)
                val bottom = open.bottom.roundToInt().coerceIn(top, box.maxHeight)
                fun side(i: Int, width: Int, height: Int) = sides[i].measure(Constraints.fixed(width, height))
                val placed = listOf(side(0, box.maxWidth, top), side(1, box.maxWidth, box.maxHeight - bottom),
                    side(2, left, bottom - top), side(3, box.maxWidth - right, bottom - top))
                layout(box.maxWidth, box.maxHeight) {
                    placed[0].place(0, 0); placed[1].place(0, bottom); placed[2].place(0, top); placed[3].place(right, top)
                }
            }
            if (spot != null) Spacer(Modifier.absoluteOffset { IntOffset(open.left.roundToInt(), open.top.roundToInt()) }
                .layoutSize(open).then(LitTouchElement(spot.control.translate(-open.topLeft), gesture) { lit() }))
        }
    }
    if (spot != null) SpotlightWords(tip, targets, spot, wave, shown, { shade.value * narrow.value }, action, onAction, closeLabel, close, steps, onLit)
}

/** The same press in the spotlight and in the guide. On a clear screen it needs an edge on light colours too. */
internal fun DrawScope.drawFingerMark(center: Offset, radius: Float, alpha: Float, edge: Color? = null, hold: Float = 0f) {
    if (edge != null) drawCircle(edge, radius, center, alpha * .7f, Stroke(4.dp.toPx()))
    drawCircle(Color.White, radius, center, .3f * alpha)
    drawCircle(Color.White, radius, center, alpha, Stroke(2.dp.toPx()))
    if (hold > 0f) {
        val ring = radius + 5.dp.toPx()
        val top = center - Offset(ring, ring)
        val size = Size(ring * 2, ring * 2)
        if (edge != null) drawArc(edge, -90f, 360f, false, top, size, alpha * .7f, style = Stroke(4.dp.toPx()))
        drawArc(Color.White, -90f, 360f * hold, false, top, size, alpha, style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun Modifier.layoutSize(area: Rect) = with(LocalDensity.current) { size(area.width.toDp(), area.height.toDp()) }

private data class LitTouchElement(val control: Rect, val gesture: TipGesture, val lit: () -> Unit) : ModifierNodeElement<LitTouch>() {
    override fun create() = LitTouch(control, gesture, lit)
    override fun update(node: LitTouch) { node.control = control; node.gesture = gesture; node.lit = lit }
    override fun InspectorInfo.inspectableProperties() { name = "litTouch" }
}

/**
 * Lets the touches on [control] through to the real one underneath, and takes all the others before it does.
 * A drag would scroll the control away, so it goes through only if it is the [gesture]. A pinch does not ask: it reads
 * the fingers wherever they are.
 */
private class LitTouch(var control: Rect, var gesture: TipGesture, var lit: () -> Unit) :
    Modifier.Node(), PointerInputModifierNode, CompositionLocalConsumerModifierNode {
    private class Finger(val from: Offset, val inside: Boolean) { var through = inside; var moved = false }
    private val fingers = mutableMapOf<PointerId, Finger>()
    private var several = false

    private fun wanted(way: Offset) = when (gesture) {
        TipGesture.Tap, TipGesture.Hold -> false
        TipGesture.Swipe, TipGesture.Pinch -> abs(way.x) > abs(way.y)
        TipGesture.Drag -> abs(way.y) > abs(way.x)
    }

    override fun sharePointerInputWithSiblings() = true
    override fun onCancelPointerInput() { fingers.clear(); several = false }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        if (pointerEvent.type == PointerEventType.Scroll) pointerEvent.changes.forEach { it.consume() }
        for (change in pointerEvent.changes) {
            if (change.changedToDownIgnoreConsumed()) fingers[change.id] = Finger(change.position, control.contains(change.position))
            if (fingers.size > 1) several = true
            val finger = fingers[change.id] ?: continue
            val way = change.position - finger.from
            if (!finger.moved && way.getDistance() > currentValueOf(LocalViewConfiguration).touchSlop) {
                finger.moved = true
                finger.through = finger.inside && wanted(way)
            }
            if (!finger.through) change.consume()
            if (change.changedToUpIgnoreConsumed()) {
                fingers.remove(change.id)
                if (!several && finger.through) {
                    // Where something else is asked, a tap would do the wrong thing.
                    if (gesture == TipGesture.Tap) lit() else if (!finger.moved) change.consume()
                }
                if (fingers.isEmpty()) several = false
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpotlightWords(tip: Tip, targets: TipTargets, spot: TipSpot, wave: Boolean, shown: Boolean, alpha: () -> Float,
                           @StringRes action: Int, onAction: () -> Unit, @StringRes closeLabel: Int?, close: () -> Unit, steps: String?, onLit: () -> Unit) {
    val title = stringResource(tip.title)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing
    val focus = remember(tip) { FocusRequester() }
    if (shown) LaunchedEffect(tip) { runCatching { focus.requestFocus() } }
    val control = spot.control
    // Small controls near an edge have their words against the same edge.
    val toRight = !wave && control.center.x > LocalWindowInfo.current.containerSize.width / 2f
    val align = if (toRight) TextAlign.Right else TextAlign.Left
    val mark = targets.mark(tip)
    Layout({
        // Taps on the words must not reach the screen below.
        Column(Modifier.graphicsLayer { this.alpha = alpha() }.pointerInput(Unit) { }) {
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).semantics { traversalIndex = 0f },
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val heading = Modifier.focusRequester(focus).focusable().semantics { heading() }
                // Two fingers say it sooner than words. TalkBack still says the words.
                if (wave) CompositionLocalProvider(LocalContentColor provides Color.White) {
                    NotebookIcon(Glyph.Pinch, heading.semantics { contentDescription = title }.size(56.dp))
                } else Text(title, heading.fillMaxWidth(), color = Color.White, textAlign = align, style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(tip.detail), Modifier.fillMaxWidth(), color = Color.White, textAlign = align,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 27.sp))
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = 16.dp).semantics { traversalIndex = 2f },
                horizontalArrangement = Arrangement.spacedBy(8.dp, if (toRight) AbsoluteAlignment.Right else AbsoluteAlignment.Left)) {
                if (closeLabel != null) TextButton(close, Modifier.heightIn(min = 48.dp), enabled = shown, colors = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color.White)) {
                    Text(stringResource(closeLabel), style = MaterialTheme.typography.titleMedium)
                }
                Button(onAction, Modifier.heightIn(min = 48.dp), enabled = shown, shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = cobalt, disabledContainerColor = Color.White, disabledContentColor = cobalt)) {
                    Text(stringResource(action), style = MaterialTheme.typography.titleMedium)
                }
                if (steps != null) Text(steps, Modifier.align(Alignment.CenterVertically), color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
        // The screen below is hidden from TalkBack, so the lit control answers from here.
        Spacer(Modifier.semantics {
            traversalIndex = 1f
            role = Role.Button
            contentDescription = mark?.label.orEmpty()
            onClick(mark?.actLabel) { mark?.act?.invoke(); onLit(); true }
        })
    }, Modifier.fillMaxSize().then(if (shown) Modifier.semantics { isTraversalGroup = true; paneTitle = title } else Modifier.clearAndSetSemantics { })) { (words, lit), box ->
        val side = 24.dp.toPx()
        val safe = Rect(insets.getLeft(density, direction) + side, insets.getTop(density) + 16.dp.toPx(),
            box.maxWidth - insets.getRight(density, direction) - side, box.maxHeight - insets.getBottom(density) - 16.dp.toPx())
        val widest = 420.dp.toPx()
        val narrow = 200.dp.toPx()
        fun height(width: Float) = words.maxIntrinsicHeight(minOf(width, widest).toInt()).toFloat()
        // Clear of the whole group if they can be. Otherwise it is enough not to cover the light.
        val besideGroup = if (spot.around == control) emptyList() else roomsBeside(safe, spot.around, 20.dp.toPx(), narrow)
        val rooms = besideGroup.filter { height(it.width) <= it.height }.ifEmpty { roomsBeside(safe, control, 40.dp.toPx(), narrow) }
        val room = roomForWords(rooms, ::height) ?: safe
        val width = minOf(room.width, widest).toInt()
        val placed = words.measure(Constraints(minWidth = width, maxWidth = width, maxHeight = room.height.toInt().coerceAtLeast(0)))
        val target = lit.measure(Constraints.fixed(ceil(control.width).toInt(), ceil(control.height).toInt()))
        layout(box.maxWidth, box.maxHeight) {
            val x = if (toRight) minOf(room.right, maxOf(control.right, room.left + width)) - width else maxOf(room.left, minOf(control.left, room.right - width))
            val y = when {
                room.top > control.bottom -> room.top
                room.bottom < control.top -> room.bottom - placed.height
                else -> (control.center.y - placed.height / 2).coerceIn(room.top, maxOf(room.top, room.bottom - placed.height))
            }
            placed.place(x.roundToInt(), y.roundToInt())
            target.place(control.left.roundToInt(), control.top.roundToInt())
        }
    }
}
