package org.amicoscript.phase0

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val pillPadding = 12.dp
private val tabTouchSize = 48.dp

internal data class PillTabRow(val tabs: IntRange, val weights: List<Float>)

/** Prefer even cells and whole labels; at large text, wrap without splitting words if possible. */
internal fun pillTabRows(width: Int, minimums: List<Int>, preferred: List<Int>): List<PillTabRow> {
    if (minimums.isEmpty()) return emptyList()
    val rows = if (minimums.size == 1 || minimums.sum() <= width) listOf(minimums.indices) else {
        val split = (minimums.lastIndex downTo 1).minBy {
            (maxOf(minimums.take(it).sum(), minimums.drop(it).sum()) - width).coerceAtLeast(0)
        }
        listOf(0 until split, split..minimums.lastIndex)
    }
    return rows.map { row ->
        val wholeLabels = preferred.slice(row)
        val sizes = if (wholeLabels.sum() <= width) wholeLabels else minimums.slice(row)
        val equal = width.toFloat() / row.count()
        val extra = (width - sizes.sum()).coerceAtLeast(0).toFloat() / row.count()
        PillTabRow(row, if (sizes.all { it <= equal }) List(row.count()) { 1f } else sizes.map { it + extra })
    }
}

internal class PillColors(val fill: Color, val chosen: Color, val other: Color)

@Composable
private fun pillColors() = with(MaterialTheme.colorScheme) { PillColors(primaryContainer, primary, onSurfaceVariant) }

@Composable
internal fun PillTabs(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Match the rounded pixel padding on each side, both here and in the pill.
    val padding = with(density) { 2 * pillPadding.roundToPx() }
    val minTouch = with(density) { tabTouchSize.roundToPx() }
    fun cellWidth(text: String) = maxOf(minTouch, measurer.measure(text, style, maxLines = 1).size.width + padding)
    val preferred = labels.map(::cellWidth)
    val minimums = labels.map { label -> label.split(' ').maxOf(::cellWidth) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp).selectableGroup()) {
        val rows = pillTabRows(constraints.maxWidth, minimums, preferred)
        Column {
            for ((tabs, weights) in rows) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    tabs.forEachIndexed { column, index ->
                        PillTab(labels[index], selected == index, Modifier.weight(weights[column])) { choose(index) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PillTab(label: String, selected: Boolean, modifier: Modifier, role: Role = Role.Tab, colors: PillColors = pillColors(), padding: Dp = pillPadding, choose: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    // Compose's tweens follow the system animation duration scale, including zero.
    val fill by animateColorAsState(if (selected) colors.fill else colors.fill.copy(alpha = 0f), tween(200), label = "tab fill")
    val ink by animateColorAsState(if (selected) colors.chosen else colors.other, tween(200), label = "tab label")
    // The full cell takes the tap; the centred ripple never leaves the smaller, clipped pill.
    Box(modifier.fillMaxHeight().heightIn(min = tabTouchSize)
        .selectable(selected, interactionSource = touch, indication = null, role = role, onClick = choose)
        .padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.heightIn(min = 36.dp).clip(CircleShape).background(fill).indication(touch, ripple(bounded = false)),
            contentAlignment = Alignment.Center) {
            Text(label, Modifier.padding(horizontal = padding, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = ink, textAlign = TextAlign.Center)
        }
    }
}
