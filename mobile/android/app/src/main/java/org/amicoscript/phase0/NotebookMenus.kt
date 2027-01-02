package org.amicoscript.phase0

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** [detail] sits at the far end, such as a count. */
internal class MenuEntry(val glyph: Glyph, val label: String, val detail: String? = null, val destructive: Boolean = false, val onClick: () -> Unit)

/** The ⋮ menu of a screen: two or three [groups] of entries, each in its own block. An empty group leaves no gap.
 *  A menu too tall for the window becomes one block that scrolls, with a thin line between the groups, as Material asks. */
@Composable
internal fun NotebookGroupedMenu(expanded: Boolean, onDismissRequest: () -> Unit, groups: List<List<MenuEntry>>) {
    val shown = groups.filter { it.isNotEmpty() }
    DropdownMenuPopup(expanded = expanded && shown.isNotEmpty(), onDismissRequest = onDismissRequest) {
        var tall by remember { mutableStateOf(false) }
        GroupedMenuBlocks(shown, tall, onDismissRequest, Modifier.layout { measurable, constraints ->
            // The blocks say how high they would like to be; the window says how high they can.
            if (!tall && constraints.hasBoundedHeight && measurable.maxIntrinsicHeight(constraints.maxWidth) > constraints.maxHeight) tall = true
            val blocks = measurable.measure(constraints)
            layout(blocks.width, blocks.height) { blocks.place(0, 0) }
        })
    }
}

@Composable
internal fun GroupedMenuBlocks(groups: List<List<MenuEntry>>, scrolls: Boolean, close: () -> Unit, modifier: Modifier = Modifier) {
    val width = Modifier.widthIn(min = 240.dp).fillMaxWidth()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(MenuDefaults.GroupSpacing)) {
        if (scrolls) {
            val count = groups.sumOf { it.size }
            DropdownMenuGroup(MenuDefaults.groupShape(0, 1), width.verticalScroll(rememberScrollState())) {
                var index = 0
                groups.forEachIndexed { i, entries ->
                    if (i > 0) HorizontalDivider(Modifier.padding(MenuDefaults.HorizontalDividerPadding), color = MaterialTheme.colorScheme.outlineVariant)
                    entries.forEach { GroupedMenuItem(it, index++, count, close) }
                }
            }
        } else groups.forEachIndexed { i, entries ->
            DropdownMenuGroup(MenuDefaults.groupShape(i, groups.size), width) {
                entries.forEachIndexed { index, entry -> GroupedMenuItem(entry, index, entries.size, close) }
            }
        }
    }
}

@Composable
private fun GroupedMenuItem(entry: MenuEntry, index: Int, count: Int, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val quiet = if (entry.destructive) colors.error else colors.onSurfaceVariant
    DropdownMenuItem(
        onClick = { close(); entry.onClick() },
        text = { Text(entry.label, color = if (entry.destructive) colors.error else colors.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Normal) },
        shape = MenuDefaults.itemShape(index, count).shape,
        modifier = Modifier.heightIn(min = 48.dp), // Material stops at 44.
        leadingIcon = { CompositionLocalProvider(LocalContentColor provides quiet) { NotebookIcon(entry.glyph, Modifier.size(20.dp)) } },
        // Material centres anything narrower than 24 dp, so a single digit would not end where the others do.
        trailingContent = entry.detail?.let { { Box(Modifier.widthIn(min = 24.dp), contentAlignment = Alignment.CenterEnd) { Text(it, color = quiet, style = MaterialTheme.typography.bodyMedium) } } },
    )
}
