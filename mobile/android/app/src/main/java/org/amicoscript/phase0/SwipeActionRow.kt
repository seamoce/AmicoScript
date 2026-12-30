package org.amicoscript.phase0

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal class SwipeRevealGroup {
    private var closeRow by mutableStateOf<(() -> Unit)?>(null)
    private val moved = mutableStateSetOf<Any>()
    val isOpen get() = closeRow != null
    /** A row is away from its place: dragged, open or still closing. */
    val busy get() = moved.isNotEmpty()

    fun moved(row: Any, away: Boolean) { if (away) moved.add(row) else moved.remove(row) }

    fun opened(close: () -> Unit) {
        if (closeRow === close) return
        dismiss()
        closeRow = close
    }

    fun closed(close: () -> Unit) {
        if (closeRow === close) closeRow = null
    }

    fun dismiss() {
        val close = closeRow
        closeRow = null
        close?.invoke()
    }
}

@Composable
internal fun rememberSwipeRevealGroup(list: LazyListState, enabled: Boolean): SwipeRevealGroup {
    val group = remember(list) { SwipeRevealGroup() }
    BackHandler(enabled && group.isOpen, onBack = group::dismiss)
    LaunchedEffect(group, enabled) {
        if (!enabled) group.dismiss()
        else snapshotFlow { list.isScrollInProgress }.collect { scrolling -> if (scrolling) group.dismiss() }
    }
    return group
}

internal data class SwipeRowAction(
    val glyph: Glyph,
    @param:StringRes val label: Int,
    @param:StringRes val shortLabel: Int = label,
    val destructive: Boolean = false,
    val run: () -> Unit,
)

private enum class Reveal { Closed, Start, End }

private val blockCorner = 14.dp
private val blockGap = 4.dp
private val blockInset = 2.dp

/** How much further than usual a finger goes sideways before the row follows it. A slanted scroll stays with the list. */
private const val swipeSlop = 2f
/** A flick opens or closes a row only if it is this fast, per second, and moved the row this far. */
private val flickSpeed = 400.dp
private val flickTravel = 24.dp

/** The speed a released row settles with. Zero sends it to the nearest resting place, so a small brush closes again. */
internal fun settleVelocity(velocity: Float, travel: Float, minVelocity: Float, minTravel: Float) =
    if (abs(velocity) >= minVelocity && abs(travel) >= minTravel) velocity else 0f

/** A finger that slid sideways, but too little to move the row, is not a tap. */
private fun Modifier.ignoreSlidTaps(slop: Float) = pointerInput(slop) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var slid = false
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if (abs(change.position.x - down.position.x) >= slop) slid = true
            if (!change.pressed) {
                if (slid) change.consume()
                break
            }
            // Once the row or the list follows the finger, the release belongs to them.
            awaitPointerEvent(PointerEventPass.Final)
            if (change.isConsumed) break
        }
    }
}

/**
 * A swipe only opens an action rail. Even a full swipe never runs an action.
 * With [block] the buttons are a rounded block, a little apart from a row that has a colour of its own.
 */
@Composable
internal fun SwipeActionRow(
    group: SwipeRevealGroup,
    foreground: Color,
    start: List<SwipeRowAction>,
    end: List<SwipeRowAction>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    block: Boolean = false,
    /** Opens the row by itself, for the example in the guide. */
    reveal: Boolean = false,
    content: @Composable (Modifier, () -> Unit) -> Unit,
) {
    if (!enabled || (start.isEmpty() && end.isEmpty())) {
        Box(modifier) { content(Modifier, onClick) }
        return
    }
    val density = LocalDensity.current
    val showLabels = density.fontScale <= 1.4f
    val buttonWidth = if (showLabels) 80.dp else 64.dp
    val widthPx = with(density) { buttonWidth.roundToPx() }
    val gapPx = if (block) with(density) { blockGap.roundToPx() } else 0
    val state = remember(widthPx, start.size, end.size) {
        AnchoredDraggableState(Reveal.Closed, DraggableAnchors {
            Reveal.Closed at 0f
            if (start.isNotEmpty()) Reveal.Start at (start.size * widthPx + gapPx).toFloat()
            if (end.isNotEmpty()) Reveal.End at -(end.size * widthPx + gapPx).toFloat()
        })
    }
    val scope = rememberCoroutineScope()
    val close = remember(state, scope) { fun() { scope.launch { state.animateTo(Reveal.Closed) } } }
    LaunchedEffect(state, group) {
        launch { snapshotFlow { state.offset != 0f }.collect { group.moved(state, it) } }
        snapshotFlow { state.settledValue }.collect { reveal ->
            if (reveal == Reveal.Closed) group.closed(close) else group.opened(close)
        }
    }
    LaunchedEffect(state, reveal) {
        if (reveal && state.settledValue == Reveal.Closed) state.animateTo(if (end.isNotEmpty()) Reveal.End else Reveal.Start)
    }
    DisposableEffect(group, close) { onDispose { group.closed(close); group.moved(state, false) } }

    val touch = LocalViewConfiguration.current
    val swipeTouch = remember(touch) {
        object : ViewConfiguration by touch { override val touchSlop get() = touch.touchSlop * swipeSlop }
    }
    val settle = AnchoredDraggableDefaults.flingBehavior(state)
    val fling = remember(state, settle, density) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                val travel = state.requireOffset() - state.anchors.positionOf(state.settledValue)
                val velocity = with(density) { settleVelocity(initialVelocity, travel, flickSpeed.toPx(), flickTravel.toPx()) }
                return with(settle) { performFling(velocity) }
            }
        }
    }

    fun run(action: SwipeRowAction) {
        group.dismiss()
        action.run()
    }
    val accessibilityActions = (start + end).map { action ->
        CustomAccessibilityAction(stringResource(action.label)) { run(action); true }
    }
    // Only the swipe is less sensitive: what is inside the row keeps the usual touch.
    CompositionLocalProvider(LocalViewConfiguration provides swipeTouch) {
        Box(modifier.fillMaxWidth().clipToBounds().ignoreSlidTaps(touch.touchSlop)
            .anchoredDraggable(state, Orientation.Horizontal, flingBehavior = fling)) { CompositionLocalProvider(LocalViewConfiguration provides touch) {
            // Relative alignment and offsets mirror together for right-to-left layouts.
            val side by remember(state) { derivedStateOf {
                when {
                    state.offset > 0f -> Reveal.Start
                    state.offset < 0f -> Reveal.End
                    else -> Reveal.Closed
                }
            } }
            if (side != Reveal.Closed) {
                val leading = side == Reveal.Start
                SwipeActionRail(if (leading) start else end, buttonWidth, showLabels, block, state.settledValue == side && !state.isAnimationRunning,
                    Modifier.matchParentSize(), if (leading) Arrangement.Start else Arrangement.End, ::run)
            }
            Box(Modifier.offset { IntOffset(state.requireOffset().roundToInt(), 0) }.fillMaxWidth().background(foreground)) {
                content(Modifier.semantics { customActions = accessibilityActions }) {
                    group.closed(close)
                    group.dismiss()
                    if (state.offset != 0f) close() else onClick()
                }
            }
        } }
    }
}

@Composable
private fun SwipeActionRail(
    actions: List<SwipeRowAction>, width: Dp, showLabels: Boolean, block: Boolean, enabled: Boolean,
    modifier: Modifier, arrangement: Arrangement.Horizontal, run: (SwipeRowAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.then(if (block) Modifier.drawBehind {
        val inset = blockInset.toPx()
        val fill = Size(actions.size * width.toPx(), size.height - inset * 2)
        val left = if ((arrangement == Arrangement.Start) == (layoutDirection == LayoutDirection.Ltr)) 0f else size.width - fill.width
        drawRoundRect(colors.primaryContainer, Offset(left, inset), fill, CornerRadius(blockCorner.toPx()))
    } else Modifier), horizontalArrangement = arrangement) {
        actions.forEach { action ->
            val touch = remember { MutableInteractionSource() }
            // The whole height answers the finger, only the block shows it.
            val look = if (block) Modifier.padding(vertical = blockInset).clip(RoundedCornerShape(blockCorner)).indication(touch, ripple()) else Modifier
            val label = stringResource(action.label)
            val surface = if (action.destructive) colors.errorContainer else colors.primaryContainer
            val ink = if (action.destructive) colors.onErrorContainer else colors.onPrimaryContainer
            val button = if (enabled) Modifier.clickable(touch, if (block) null else ripple(), role = Role.Button) { run(action) }
                .semantics(mergeDescendants = true) { contentDescription = label }
            else Modifier.clearAndSetSemantics { hideFromAccessibility() }
            Column(Modifier.width(width).fillMaxHeight().then(if (block) Modifier else Modifier.background(surface)).then(button).then(look).padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                Icon(rememberVectorPainter(action.glyph.vector), null, Modifier.size(20.dp), tint = ink)
                if (showLabels) Text(stringResource(action.shortLabel), Modifier.clearAndSetSemantics { }, color = ink,
                    style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            }
        }
    }
}
