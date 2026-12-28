package org.amicoscript.phase0

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal class SwipeRevealGroup {
    private var closeRow by mutableStateOf<(() -> Unit)?>(null)
    val isOpen get() = closeRow != null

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

/** A swipe only opens an action rail. Even a full swipe never runs an action. */
@Composable
internal fun SwipeActionRow(
    group: SwipeRevealGroup,
    foreground: Color,
    start: List<SwipeRowAction>,
    end: List<SwipeRowAction>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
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
    val state = remember(widthPx, start.size, end.size) {
        AnchoredDraggableState(Reveal.Closed, DraggableAnchors {
            Reveal.Closed at 0f
            if (start.isNotEmpty()) Reveal.Start at (start.size * widthPx).toFloat()
            if (end.isNotEmpty()) Reveal.End at -(end.size * widthPx).toFloat()
        })
    }
    val scope = rememberCoroutineScope()
    val close = remember(state, scope) { fun() { scope.launch { state.animateTo(Reveal.Closed) } } }
    LaunchedEffect(state, group) {
        snapshotFlow { state.settledValue }.collect { reveal ->
            if (reveal == Reveal.Closed) group.closed(close) else group.opened(close)
        }
    }
    DisposableEffect(group, close) { onDispose { group.closed(close) } }

    fun run(action: SwipeRowAction) {
        group.dismiss()
        action.run()
    }
    val accessibilityActions = (start + end).map { action ->
        CustomAccessibilityAction(stringResource(action.label)) { run(action); true }
    }
    Box(modifier.fillMaxWidth().clipToBounds().anchoredDraggable(state, Orientation.Horizontal)) {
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
            SwipeActionRail(if (leading) start else end, buttonWidth, showLabels, state.settledValue == side && !state.isAnimationRunning,
                Modifier.matchParentSize(), if (leading) Arrangement.Start else Arrangement.End, ::run)
        }
        Box(Modifier.offset { IntOffset(state.requireOffset().roundToInt(), 0) }.fillMaxWidth().background(foreground)) {
            content(Modifier.semantics { customActions = accessibilityActions }) {
                group.closed(close)
                group.dismiss()
                if (state.offset != 0f) close() else onClick()
            }
        }
    }
}

@Composable
private fun SwipeActionRail(
    actions: List<SwipeRowAction>, width: Dp, showLabels: Boolean, enabled: Boolean,
    modifier: Modifier, arrangement: Arrangement.Horizontal, run: (SwipeRowAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier, horizontalArrangement = arrangement) {
        actions.forEach { action ->
            val label = stringResource(action.label)
            val surface = if (action.destructive) colors.errorContainer else colors.primaryContainer
            val ink = if (action.destructive) colors.onErrorContainer else colors.onPrimaryContainer
            val button = if (enabled) Modifier.clickable(role = Role.Button) { run(action) }
                .semantics(mergeDescendants = true) { contentDescription = label }
            else Modifier.clearAndSetSemantics { hideFromAccessibility() }
            Column(Modifier.width(width).fillMaxHeight().background(surface).then(button).padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                Icon(rememberVectorPainter(action.glyph.vector), null, Modifier.size(20.dp), tint = ink)
                if (showLabels) Text(stringResource(action.shortLabel), Modifier.clearAndSetSemantics { }, color = ink,
                    style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            }
        }
    }
}
