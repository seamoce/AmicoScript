package org.amicoscript.phase0

import android.content.Context
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

@Composable
internal fun WelcomeScreen(revisit: Boolean, start: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.surface).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        val minimumHeight = maxHeight
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minimumHeight).padding(24.dp)) {
            Spacer(Modifier.height(if (minimumHeight >= 660.dp) 48.dp else 12.dp))
            Icon(painterResource(R.drawable.ic_amico_mark), contentDescription = null, Modifier.size(94.dp), tint = colors.primary)
            Spacer(Modifier.height(18.dp))
            Text(stringResource(R.string.welcome_title), Modifier.semantics { heading() }, color = colors.onSurface,
                style = MaterialTheme.typography.displayLarge, letterSpacing = (-.75).sp)
            Spacer(Modifier.height(18.dp))
            Text(stringResource(R.string.welcome_subtitle), color = colors.onSurfaceVariant, fontSize = 19.sp, lineHeight = 27.sp)
            Spacer(Modifier.weight(1f).heightIn(min = 26.dp))
            Column(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, cardShape).padding(horizontal = 16.dp)) {
                WelcomeRow(Glyph.Lock, R.string.welcome_private)
                HorizontalDivider(color = colors.outlineVariant)
                WelcomeRow(Glyph.Offline, R.string.welcome_offline)
                HorizontalDivider(color = colors.outlineVariant)
                WelcomeRow(Glyph.Check, R.string.welcome_no_account)
            }
            Spacer(Modifier.height(18.dp))
            Button(onClick = start, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = cobaltButton()) {
                Text(stringResource(if (revisit) R.string.done else R.string.start))
            }
        }
    }
}

@Composable
private fun WelcomeRow(glyph: Glyph, @StringRes label: Int) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) { NotebookIcon(glyph, Modifier.size(22.dp)) }
        Text(stringResource(label), fontWeight = FontWeight.Medium)
    }
}

internal data class LibraryEntry(val clip: Clip, val run: Run?, val first: Line?)
private data class LibraryHit(val entry: LibraryEntry, val line: Line?)
private data class SearchResult(val query: String, val hits: List<LibraryHit>?)

internal fun Clip.displayTitle(context: Context, locale: Locale): String = title ?: fileTitle ?: createdAt?.let {
    val date = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMMd")
    context.getString(R.string.audio_from_date, java.text.SimpleDateFormat(date, locale).format(Date(it)).replace(' ', '\u00A0'),
        android.text.format.DateFormat.getTimeFormat(context).format(Date(it)))
} ?: name

@Composable internal fun recordingTitle(clip: Clip): String = clip.displayTitle(LocalContext.current, LocalConfiguration.current.locales[0])

/** Rows outlive the library screen, so coming back shows them at once. Null until first read. */
@Composable
internal fun rememberLibraryEntries(app: PhaseApp, clips: List<Clip>, revision: Int, shown: Boolean): List<LibraryEntry>? {
    val entries by produceState<List<LibraryEntry>?>(null, clips, revision, shown) {
        if (!shown) return@produceState
        value = withContext(Dispatchers.IO) {
            clips.map { clip ->
                ensureActive()
                val run = runCatching { app.journal.runsFor(clip.id).firstOrNull() }.getOrNull()
                LibraryEntry(clip, run, run?.let { runCatching { app.journal.firstLine(it.id) }.getOrNull() })
            }
        }
    }
    return entries
}

@Composable
internal fun NotebookLibrary(
    app: PhaseApp, clips: List<Clip>, loaded: List<LibraryEntry>?, list: LazyListState, drafts: List<PendingDraft>, added: String?, revealed: () -> Unit, busy: Boolean, notificationControls: Boolean,
    search: Boolean, query: String, onSearch: (Boolean) -> Unit, onQuery: (String) -> Unit,
    onOpen: (Selection) -> Unit, onImport: () -> Unit, onModels: () -> Unit, onSettings: () -> Unit, onNotifications: () -> Unit,
    resumeDraft: (String) -> Unit, saveDraft: (String) -> Unit, discardDraft: (String) -> Unit,
    organization: LibraryOrganization, filter: LibraryFilter?, onFilter: () -> Unit, clearFilter: () -> Unit, onOrganize: (Organize) -> Unit,
    picked: List<String>, onPick: (List<String>) -> Unit, onRename: (String) -> Unit, onDelete: (List<String>) -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val colors = MaterialTheme.colorScheme
    val entries = remember(loaded, clips) {
        val known = loaded.orEmpty().associateBy { it.clip.id }
        clips.mapNotNull { clip -> known[clip.id]?.copy(clip = clip) }
    }
    // The list keeps its place, so bring a recording that was just added into view, once it has a row.
    val reveal = added != null && entries.any { it.clip.id == added }
    LaunchedEffect(added, reveal) { if (reveal) { list.scrollToItem(0); revealed() } }
    // A recording left in pause sits above the rows, so show it rather than keep the old place below it.
    var newestDraft by rememberSaveable { mutableStateOf<String?>(null) }
    val draft = drafts.firstOrNull()?.id
    LaunchedEffect(draft, loaded != null) {
        if (loaded == null) return@LaunchedEffect
        if (draft != null && draft != newestDraft) list.scrollToItem(0)
        newestDraft = draft
    }
    if (search) {
        FullSearch(app, entries, filter?.let { filterName(it, organization) }, query, onQuery, onBack = { onSearch(false) }, onOpen = onOpen, enabled = !busy)
        return
    }
    val selecting = picked.isNotEmpty()
    BackHandler(selecting && !busy) { onPick(emptyList()) }
    var menu by rememberSaveable { mutableStateOf(false) }
    if (selecting) SelectionBar(picked, clips.size, !busy, clear = { onPick(emptyList()) }, all = { onPick(clips.map(Clip::id)) },
        rename = { onRename(picked.single()) }, organize = { onOrganize(Organize(it, ArrayList(picked))) }, delete = { onDelete(picked) })
    else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(CircleShape)
        .background(colors.secondaryContainer).padding(horizontal = 4.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.background(if (filter != null) colors.primaryContainer else Color.Transparent, CircleShape)) {
            NotebookIconButton(Glyph.Filter, R.string.filter, !busy, onFilter)
        }
        if (filter != null) {
            Box(Modifier.weight(1f).padding(start = 8.dp)) { ActiveFilterChip(filter, organization, !busy, clear = clearFilter) }
            NotebookIconButton(Glyph.Search, R.string.search_recordings, !busy) { onSearch(true) }
        } else Row(Modifier.weight(1f).clickable(enabled = !busy) { onSearch(true) }.heightIn(min = 48.dp)
            .padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.search_recordings), color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        }
        NotebookIconButton(Glyph.Import, R.string.import_audio, !busy, onImport)
        Box {
            NotebookIconButton(Glyph.More, R.string.more, !busy) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.manage)) }, onClick = { menu = false; onOrganize(Organize(OrganizeKind.Manage)) })
                DropdownMenuItem(text = { Text(stringResource(R.string.models)) }, onClick = { menu = false; onModels() })
                DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, onClick = { menu = false; onSettings() })
                if (!notificationControls) DropdownMenuItem(text = { Text(stringResource(R.string.notification_controls)) },
                    onClick = { menu = false; onNotifications() })
            }
        }
    }
    if (clips.isEmpty() && drafts.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 88.dp), contentAlignment = Alignment.Center) {
            if (filter != null) EmptyLibraryMessage(stringResource(R.string.empty_filter))
            else EmptyLibraryMessage(stringResource(R.string.empty_library), stringResource(R.string.empty_library_hint), onImport, !busy)
        }
    } else if (loaded != null) {
        val grouped = remember(entries, today) { entries.groupBy { groupDate(it.clip, today) } }
        LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp)) {
            if (drafts.isNotEmpty()) item(key = "recovery") {
                Text(stringResource(R.string.recording_drafts), Modifier.padding(start = 12.dp, top = 12.dp, bottom = 10.dp).semantics { heading() },
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
            }
            itemsIndexed(drafts, key = { _, draft -> "draft-${draft.id}" }) { _, draft ->
                DraftCard(draft, !busy && !selecting, resume = { resumeDraft(draft.id) }, save = { saveDraft(draft.id) }, discard = { discardDraft(draft.id) })
            }
            grouped.forEach { (date, rows) ->
                item(key = "group-$date") {
                    Text(groupLabel(date, today, locale), Modifier.padding(start = 12.dp, top = 12.dp, bottom = 10.dp).semantics { heading() },
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
                }
                itemsIndexed(rows, key = { _, row -> row.clip.id }) { index, entry ->
                    val top = if (index == 0) 16.dp else 0.dp
                    val bottom = if (index == rows.lastIndex) 16.dp else 0.dp
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surfaceContainerLow)) {
                        if (index != 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
                        LibraryRow(entry, entry.clip.displayTitle(context, locale), organization.folder(entry.clip.id)?.name, organization.tags(entry.clip.id), today, locale, busy,
                            picked = if (selecting) entry.clip.id in picked else null,
                            pick = { onPick(if (entry.clip.id in picked) picked - entry.clip.id else picked + entry.clip.id) },
                            open = { onOpen(Selection(entry.clip.id, entry.run?.id)) })
                    }
                }
            }
        }
    }
}

/** Replaces the search bar while recordings are selected. */
@Composable
private fun SelectionBar(picked: List<String>, total: Int, enabled: Boolean, clear: () -> Unit, all: () -> Unit, rename: () -> Unit,
                         organize: (OrganizeKind) -> Unit, delete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).padding(horizontal = 4.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically) {
        NotebookIconButton(Glyph.Clear, R.string.clear_selection, enabled, clear)
        Text(pluralStringResource(R.plurals.selected_count, picked.size, picked.size), Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        NotebookIconButton(Glyph.Folder, R.string.move_to_folder, enabled) { organize(OrganizeKind.Move) }
        NotebookIconButton(Glyph.Tag, R.string.tags, enabled) { organize(OrganizeKind.Tags) }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.error) {
            NotebookIconButton(Glyph.Trash, R.string.delete, enabled, delete)
        }
        if (picked.size == 1 || picked.size < total) Box {
            NotebookIconButton(Glyph.More, R.string.more, enabled) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (picked.size == 1) DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { menu = false; rename() })
                if (picked.size < total) DropdownMenuItem(text = { Text(stringResource(R.string.select_all)) }, onClick = { menu = false; all() })
            }
        }
    }
}

/** [picked] is null outside selection, where a tap opens the recording. */
@Composable
private fun LibraryRow(entry: LibraryEntry, title: String, folder: String?, tags: List<String>, today: LocalDate, locale: Locale, busy: Boolean,
                       picked: Boolean?, pick: () -> Unit, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val run = entry.run
    val excerpt = entry.first?.text ?: when {
        run == null -> stringResource(R.string.not_transcribed)
        run.done -> stringResource(R.string.no_speech)
        else -> stringResource(R.string.saved_through, notebookTime(run.completedSeconds))
    }
    val unfinished = run != null && !run.done && entry.first == null
    Row(Modifier.fillMaxWidth().background(if (picked == true) colors.primaryContainer else Color.Transparent)
        .combinedClickable(enabled = !busy, onLongClickLabel = stringResource(R.string.select), onLongClick = pick, onClick = if (picked == null) open else pick)
        .then(if (picked != null) Modifier.semantics { selected = picked } else Modifier)
        .padding(horizontal = 16.dp, vertical = 13.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (picked != null) Box(Modifier.size(24.dp).then(if (picked) Modifier.background(cobalt, CircleShape) else Modifier.border(2.dp, colors.outline, CircleShape)),
            contentAlignment = Alignment.Center) {
            if (picked) CompositionLocalProvider(LocalContentColor provides Color.White) { NotebookIcon(Glyph.Check, Modifier.size(16.dp)) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text(title, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.titleMedium,
                    maxLines = 3, overflow = TextOverflow.Ellipsis) // Very large text needs the third line to show the time.
                Text(notebookTime(entry.clip.duration), Modifier.alignByBaseline(), fontFamily = plexMono, color = colors.onSurfaceVariant, fontSize = 15.sp)
            }
            Text(excerpt, style = MaterialTheme.typography.bodyMedium, color = if (unfinished) colors.tertiary else colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            // An automatic title already says when it was recorded.
            val date = entryDate(entry.clip, today, locale).takeIf { entry.clip.title != null || entry.clip.fileTitle != null }
            if (date != null || folder != null || tags.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                date?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                }
                if (folder != null) Row(Modifier.weight(1f, fill = false).background(colors.secondaryContainer, RoundedCornerShape(8.dp)).heightIn(min = 24.dp)
                    .padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    NotebookIcon(Glyph.Folder, Modifier.size(14.dp))
                    Text(folder, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (tags.isNotEmpty()) Text(tags.joinToString(" ") { "#$it" }, Modifier.weight(1f, fill = false), color = colors.primary,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun EmptyLibraryMessage(title: String, hint: String? = null, onImport: (() -> Unit)? = null, enabled: Boolean = true) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) { NotebookIcon(Glyph.Audio, Modifier.size(37.dp)) }
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        hint?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        onImport?.let { TextButton(onClick = it, enabled = enabled) { Text(stringResource(R.string.import_audio)) } }
    }
}

@Composable
private fun FullSearch(app: PhaseApp, entries: List<LibraryEntry>, scope: String?, query: String, onQuery: (String) -> Unit,
                       onBack: () -> Unit, onOpen: (Selection) -> Unit, enabled: Boolean) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val term = query.trim()
    val results by produceState<SearchResult?>(null, term, entries, locale) {
        if (term.isEmpty()) { value = null; return@produceState }
        delay(150)
        value = withContext(Dispatchers.IO) {
            val hits = try {
                entries.mapNotNull { entry ->
                    ensureActive()
                    val line = entry.run?.let { run ->
                        app.journal.firstLine(run.id, { it.contains(term, ignoreCase = true) }, { ensureActive() })
                    }
                    if (line != null || entry.clip.displayTitle(context, locale).contains(term, ignoreCase = true)) LibraryHit(entry, line) else null
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) { null }
            SearchResult(term, hits)
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(CircleShape)
        .background(colors.secondaryContainer).padding(horizontal = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        NotebookIconButton(Glyph.Back, R.string.back) { keyboard?.hide(); onBack() }
        val hint = scope?.let { stringResource(R.string.search_in, it) } ?: stringResource(R.string.search_hint)
        BasicTextField(query, onQuery, Modifier.weight(1f).focusRequester(focus), singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            decorationBox = { input -> Box { if (query.isEmpty()) Text(hint, color = colors.onSurfaceVariant); input() } })
        if (query.isNotEmpty()) NotebookIconButton(Glyph.Clear, R.string.clear_search) { onQuery(""); focus.requestFocus() }
    }
    val result = results?.takeIf { it.query == term }
    if (term.isBlank()) return
    when {
        result == null -> Text(stringResource(R.string.searching), Modifier.padding(16.dp))
        result.hits == null -> Text(stringResource(R.string.search_failed), Modifier.padding(16.dp))
        result.hits.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            EmptyLibraryMessage(stringResource(R.string.empty_search))
        }
        else -> LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            item {
                Text(pluralStringResource(R.plurals.search_count, result.hits.size, result.hits.size),
                    Modifier.padding(start = 12.dp, top = 12.dp, bottom = 10.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
            }
            itemsIndexed(result.hits, key = { _, hit -> hit.entry.clip.id }) { index, hit ->
                val top = if (index == 0) 16.dp else 0.dp
                val bottom = if (index == result.hits.lastIndex) 16.dp else 0.dp
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surfaceContainerLow)) {
                if (index != 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
                Column(Modifier.fillMaxWidth().clickable(enabled = enabled) {
                    keyboard?.hide()
                    onOpen(Selection(hit.entry.clip.id, hit.entry.run?.id, line = hit.line?.id))
                }.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val title = hit.entry.clip.displayTitle(context, locale)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(highlightMatch(title, term), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        entryDate(hit.entry.clip, today, locale, short = true)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                    (hit.line ?: hit.entry.first)?.let {
                        val match = it.text.indexOf(term, ignoreCase = true)
                        val start = (match - 32).coerceAtLeast(0)
                        val excerpt = (if (start == 0) "" else "…") + it.text.substring(start)
                        Text(highlightMatch(excerpt, term), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                }
            }
        }
    }
}

private fun highlightMatch(text: String, term: String) = buildAnnotatedString {
    val match = text.indexOf(term, ignoreCase = true)
    if (match < 0) append(text) else {
        append(text.substring(0, match))
        withStyle(SpanStyle(color = onSearchMatch, background = searchMatch)) {
            append(text.substring(match, match + term.length))
        }
        append(text.substring(match + term.length))
    }
}

private fun clipDay(clip: Clip) = clip.createdAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
private fun groupDate(clip: Clip, today: LocalDate): LocalDate? = clipDay(clip)?.let {
    if (it == today || it == today.minusDays(1)) it else YearMonth.from(it).atDay(1)
}
@Composable
private fun groupLabel(date: LocalDate?, today: LocalDate, locale: Locale): String = when (date) {
    null -> stringResource(R.string.undated)
    today -> stringResource(R.string.today)
    today.minusDays(1) -> stringResource(R.string.yesterday)
    else -> DateTimeFormatter.ofPattern(if (date.year == today.year) "LLLL" else "LLLL yyyy", locale).format(date)
        .replaceFirstChar { it.titlecase(locale) }
}
@Composable
private fun entryDate(clip: Clip, today: LocalDate, locale: Locale, short: Boolean = false): String? {
    val day = clipDay(clip) ?: return null
    if (short && day == today) return stringResource(R.string.today)
    if (short && day == today.minusDays(1)) return stringResource(R.string.yesterday)
    val instant = Date(requireNotNull(clip.createdAt))
    return if (!short && (day == today || day == today.minusDays(1))) android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(instant)
    else java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMMd"), locale).format(instant)
}
