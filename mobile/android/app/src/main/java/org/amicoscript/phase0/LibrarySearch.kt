package org.amicoscript.phase0

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Whether the search opened or closed by itself, from a touch on the bar or from Back. Null when [open] is already right.
 *  It counts as closed only once the bar is back in place, so the results stay until then. */
internal fun searchChange(target: SearchBarValue, now: SearchBarValue, open: Boolean): Boolean? = when {
    target == SearchBarValue.Expanded && !open -> true
    target == SearchBarValue.Collapsed && now == SearchBarValue.Collapsed && open -> false
    else -> null
}

/** Follows [open], which outlives this screen: coming back from a recording finds the search open. */
@Composable
internal fun rememberLibrarySearch(open: Boolean, change: (Boolean) -> Unit): SearchBarState {
    val first = remember { if (open) SearchBarValue.Expanded else SearchBarValue.Collapsed }
    val state = rememberContainedSearchBarState(first)
    val opened by rememberUpdatedState(open)
    val changed by rememberUpdatedState(change)
    LaunchedEffect(state) {
        // The first value only says how the bar starts.
        snapshotFlow { state.targetValue to state.currentValue }.drop(1).collect { (target, now) -> searchChange(target, now, opened)?.let(changed) }
    }
    LaunchedEffect(state, open) { if (open) state.animateToExpanded() else state.animateToCollapsed() }
    return state
}

/** While something else is at work the bar only stops answering: it looks the same. */
@Composable
private fun searchFieldColors(): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    val field = colors.secondaryContainer
    return SearchBarDefaults.inputFieldColors(focusedContainerColor = field, unfocusedContainerColor = field, disabledContainerColor = field,
        disabledTextColor = colors.onSurface, disabledPlaceholderColor = colors.onSurfaceVariant, focusedLeadingIconColor = colors.onSurface,
        unfocusedLeadingIconColor = colors.onSurfaceVariant, disabledLeadingIconColor = colors.onSurfaceVariant,
        focusedTrailingIconColor = colors.onSurface, unfocusedTrailingIconColor = colors.onSurface, disabledTrailingIconColor = colors.onSurface)
}

/** The bar at rest. [actions], at most two icon buttons, keep working while the search is off. */
@Composable
internal fun LibrarySearch(state: SearchBarState, query: TextFieldState, enabled: Boolean, modifier: Modifier, actions: @Composable () -> Unit) {
    var width by remember { mutableIntStateOf(Int.MAX_VALUE) }
    val style = MaterialTheme.typography.bodyLarge
    val hint = stringResource(R.string.search_recordings)
    val measurer = rememberTextMeasurer()
    // A second line would make the bar taller. On a narrow screen or with large text only the first word stays.
    val room = with(LocalDensity.current) { width - 160.dp.roundToPx() } // The icons, 48 dp each, and the gaps around the text.
    val fits = remember(hint, style, room, measurer) { measurer.measure(hint, style, softWrap = false).size.width <= room }
    SearchBar(state, {
        SearchBarDefaults.InputField(query, state, onSearch = { }, enabled = enabled, textStyle = MaterialTheme.typography.bodyLarge,
            placeholder = { Text(if (fits) hint else hint.substringBefore(' '), Modifier.semantics { contentDescription = hint }, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { NotebookIcon(Glyph.Search) }, trailingIcon = actions, colors = searchFieldColors())
    }, modifier.onSizeChanged { width = it.width }, colors = SearchBarDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer))
}

/** In an open folder the search is only an icon. As high as the field that grows out of it, which takes its height from here. */
@Composable
internal fun FolderSearch(state: SearchBarState, enabled: Boolean, open: () -> Unit) {
    val line = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }
    SearchBar(state, {
        Box(Modifier.size(48.dp, maxOf(56.dp, line + 32.dp)), contentAlignment = Alignment.Center) { NotebookIconButton(Glyph.Search, R.string.search_recordings, enabled, open) }
    }, colors = SearchBarDefaults.colors(containerColor = Color.Transparent))
}

/** The same bar once open. Material leaves 8 dp at its sides and the design wants 12, so the rest comes in as it opens. */
@Composable
internal fun OpenSearchField(state: SearchBarState, query: TextFieldState) {
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    SearchBarDefaults.InputField(query, state, onSearch = { keyboard?.hide() }, textStyle = MaterialTheme.typography.bodyLarge, colors = searchFieldColors(),
        modifier = Modifier.layout { measurable, constraints ->
            val side = (4.dp.toPx() * state.progress).roundToInt()
            val field = measurable.measure(constraints.offset(horizontal = -2 * side))
            layout(field.width + 2 * side, field.height) { field.place(side, 0) }
        }.focusRequester(focus),
        placeholder = { Text(stringResource(R.string.search_hint), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { NotebookIconButton(Glyph.Back, R.string.back) { keyboard?.hide(); scope.launch { state.animateToCollapsed() } } },
        trailingIcon = if (query.text.isEmpty()) null else ({
            NotebookIconButton(Glyph.Clear, R.string.clear_search) { query.clearText(); focus.requestFocus(); keyboard?.show() }
        }))
}
