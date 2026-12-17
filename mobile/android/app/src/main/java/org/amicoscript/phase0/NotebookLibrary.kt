package org.amicoscript.phase0

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
internal fun WelcomeScreen(start: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(cobalt).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        val minimumHeight = maxHeight
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minimumHeight).padding(28.dp)) {
            Spacer(Modifier.height(if (minimumHeight >= 660.dp) 100.dp else 12.dp))
            Icon(painterResource(R.drawable.ic_amico_mark), contentDescription = null, Modifier.size(48.dp), tint = Color.White)
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.welcome_title), Modifier.semantics { heading() }, color = Color.White,
                fontFamily = literata, fontWeight = FontWeight.Medium, fontSize = 50.sp, letterSpacing = (-1).sp, lineHeight = 54.sp)
            Spacer(Modifier.height(18.dp))
            Text(stringResource(R.string.welcome_subtitle), color = Color.White, fontSize = 21.sp, lineHeight = 30.sp)
            Spacer(Modifier.weight(1f).heightIn(min = 32.dp))
            Button(onClick = start, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF1D4A9A))) {
                Text(stringResource(R.string.start), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

private data class LibraryEntry(val clip: Clip, val run: Run?, val first: Line?)
private data class LibraryHit(val entry: LibraryEntry, val line: Line?)
private data class SearchResult(val query: String, val hits: List<LibraryHit>?)

internal fun Clip.displayTitle(context: Context, locale: Locale): String = createdAt?.let {
    val date = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMMd")
    context.getString(R.string.audio_from_date, java.text.SimpleDateFormat(date, locale).format(Date(it)).replace(' ', '\u00A0'))
} ?: name

@Composable internal fun recordingTitle(clip: Clip): String = clip.displayTitle(LocalContext.current, LocalConfiguration.current.locales[0])

@Composable
internal fun NotebookLibrary(
    app: PhaseApp, clips: List<Clip>, drafts: List<PendingDraft>, revision: Int, busy: Boolean, notificationControls: Boolean,
    search: Boolean, query: String, onSearch: (Boolean) -> Unit, onQuery: (String) -> Unit,
    onOpen: (Selection) -> Unit, onImport: () -> Unit, onModels: () -> Unit, onNotifications: () -> Unit,
    resumeDraft: (String) -> Unit, saveDraft: (String) -> Unit, discardDraft: (String) -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val colors = MaterialTheme.colorScheme
    val entries by produceState(emptyList<LibraryEntry>(), clips, revision) {
        value = withContext(Dispatchers.IO) {
            clips.map { clip ->
                ensureActive()
                val run = runCatching { app.journal.runsFor(clip.id).firstOrNull() }.getOrNull()
                LibraryEntry(clip, run, run?.let { runCatching { app.journal.firstLine(it.id) }.getOrNull() })
            }
        }
    }
    if (search) {
        FullSearch(app, entries, query, onQuery, onBack = { onSearch(false) }, onOpen = onOpen, enabled = !busy)
        return
    }
    var menu by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(CircleShape)
        .background(colors.surfaceContainerHigh).padding(horizontal = 4.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(enabled = !busy) { onSearch(true) }.heightIn(min = 48.dp)
            .padding(start = 12.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) { NotebookIcon(Glyph.Search) }
            Text(stringResource(R.string.search_recordings), color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        }
        NotebookIconButton(Glyph.Import, R.string.import_audio, !busy, onImport)
        Box {
            NotebookIconButton(Glyph.More, R.string.more, !busy) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.models)) }, onClick = { menu = false; onModels() })
                if (!notificationControls) DropdownMenuItem(text = { Text(stringResource(R.string.notification_controls)) },
                    onClick = { menu = false; onNotifications() })
            }
        }
    }
    if (clips.isEmpty() && drafts.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 88.dp), contentAlignment = Alignment.Center) {
            EmptyLibraryMessage(stringResource(R.string.empty_library), stringResource(R.string.empty_library_hint), onImport, !busy)
        }
    } else {
        val grouped = remember(entries, today) { entries.groupBy { groupDate(it.clip, today) } }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp)) {
            if (drafts.isNotEmpty()) item(key = "recovery") {
                Text(stringResource(R.string.recording_drafts), Modifier.padding(start = 12.dp, top = 12.dp, bottom = 10.dp).semantics { heading() },
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
            }
            itemsIndexed(drafts, key = { _, draft -> "draft-${draft.id}" }) { _, draft ->
                DraftCard(draft, !busy, resume = { resumeDraft(draft.id) }, save = { saveDraft(draft.id) }, discard = { discardDraft(draft.id) })
            }
            grouped.forEach { (date, rows) ->
                item(key = "group-$date") {
                    Text(groupLabel(date, today, locale), Modifier.padding(start = 12.dp, top = 12.dp, bottom = 10.dp).semantics { heading() },
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
                }
                itemsIndexed(rows, key = { _, row -> row.clip.id }) { index, entry ->
                    val top = if (index == 0) 24.dp else 0.dp
                    val bottom = if (index == rows.lastIndex) 24.dp else 0.dp
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surfaceContainerLow)) {
                        if (index != 0) HorizontalDivider(Modifier.padding(start = 72.dp), color = colors.outlineVariant)
                        LibraryRow(entry, entry.clip.displayTitle(context, locale), today, locale, busy) {
                            onOpen(Selection(entry.clip.id, entry.run?.id))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryRow(entry: LibraryEntry, title: String, today: LocalDate, locale: Locale, busy: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val run = entry.run
    val excerpt = entry.first?.text ?: when {
        run == null -> stringResource(R.string.not_transcribed)
        run.done -> stringResource(R.string.no_speech)
        else -> stringResource(R.string.saved_through, notebookTime(run.completedSeconds))
    }
    Row(Modifier.fillMaxWidth().clickable(enabled = !busy, onClick = open).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(40.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides colors.onPrimaryContainer) { NotebookIcon(Glyph.Audio, Modifier.size(22.dp)) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(notebookTime(entry.clip.duration), fontFamily = robotoMono, color = colors.onSurfaceVariant, fontSize = 14.sp)
            }
            Text(excerpt, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            entryDate(entry.clip, today, locale)?.let {
                Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EmptyLibraryMessage(title: String, hint: String? = null, onImport: (() -> Unit)? = null, enabled: Boolean = true) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NotebookIcon(Glyph.Audio, Modifier.size(32.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        hint?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        onImport?.let { TextButton(onClick = it, enabled = enabled) { Text(stringResource(R.string.import_audio)) } }
    }
}

@Composable
private fun FullSearch(app: PhaseApp, entries: List<LibraryEntry>, query: String, onQuery: (String) -> Unit,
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
        .background(colors.surfaceContainerHigh).padding(horizontal = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        NotebookIconButton(Glyph.Back, R.string.back) { keyboard?.hide(); onBack() }
        val hint = stringResource(R.string.search_hint)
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
        else -> LazyColumn {
            item {
                Text(pluralStringResource(R.plurals.search_count, result.hits.size, result.hits.size),
                    Modifier.padding(16.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
            }
            itemsIndexed(result.hits, key = { _, hit -> hit.entry.clip.id }) { _, hit ->
                HorizontalDivider(color = colors.outlineVariant)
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

@Composable
private fun highlightMatch(text: String, term: String) = buildAnnotatedString {
    val colors = MaterialTheme.colorScheme
    val match = text.indexOf(term, ignoreCase = true)
    if (match < 0) append(text) else {
        append(text.substring(0, match))
        withStyle(SpanStyle(color = colors.onPrimaryContainer, background = colors.primaryContainer)) {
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
