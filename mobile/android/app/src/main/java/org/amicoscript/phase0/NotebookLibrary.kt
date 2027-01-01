package org.amicoscript.phase0

import android.content.Context
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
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
import kotlin.math.PI
import kotlin.math.sin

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
    app: PhaseApp?, all: List<Clip>, clips: List<Clip>, loaded: List<LibraryEntry>?, list: LazyListState, folderList: LazyListState, allDrafts: List<PendingDraft>, added: String?, revealed: () -> Unit, busy: Boolean, notificationControls: Boolean,
    search: Boolean, query: String, onSearch: (Boolean) -> Unit, onQuery: (String) -> Unit,
    onOpen: (Selection) -> Unit, onImport: () -> Unit, onModels: () -> Unit, onSettings: () -> Unit, onNotifications: () -> Unit,
    resumeDraft: (String) -> Unit, saveDraft: (String) -> Unit, discardDraft: (String) -> Unit,
    organization: LibraryOrganization, filter: LibraryFilter, onFilter: () -> Unit, onTag: (String) -> Unit, folders: Boolean, onFolders: (Boolean) -> Unit, onPlace: (LibraryPlace?) -> Unit, onOrganize: (Organize) -> Unit,
    picked: List<String>?, onPick: (List<String>?) -> Unit, onRename: (String) -> Unit, onDelete: (List<String>) -> Unit, inView: Boolean,
    tips: TipTargets?, update: UpdateCard?, postponeUpdate: () -> Unit, downloadUpdate: () -> Unit, restartUpdate: () -> Unit,
    allowSettingsWhileBusy: Boolean = false, status: TranscriptionStatus = TranscriptionStatus(), onQueue: () -> Unit = { },
    importing: ImportRow? = null, cancelImport: () -> Unit = { },
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val colors = MaterialTheme.colorScheme
    val entries = remember(loaded, clips) {
        val known = loaded.orEmpty().associateBy { it.clip.id }
        clips.mapNotNull { clip -> known[clip.id]?.copy(clip = clip) }
    }
    val place = filter.place
    // An open folder shows only the drafts started in it.
    val drafts = remember(allDrafts, organization, place) { allDrafts.filter { place == null || organization.folderOf[it.id] == place.folder } }
    // Tags always give a list, so only the unfiltered library can show its folders.
    val overview = folders && place == null && filter.tags.isEmpty()
    val drafted = if (overview) folderList else list
    // The list keeps its place, so bring a recording that was just added into view, once it has a row.
    val reveal = added != null && !overview && entries.any { it.clip.id == added }
    LaunchedEffect(added, reveal) { if (reveal) { list.scrollToItem(0); revealed() } }
    // A recording left in pause sits above the rows, so show it rather than keep the old place below it.
    var newestDraft by rememberSaveable { mutableStateOf<String?>(null) }
    val draft = drafts.firstOrNull()?.id
    LaunchedEffect(draft, loaded != null) {
        if (loaded == null) return@LaunchedEffect
        if (draft != null && draft != newestDraft) drafted.scrollToItem(0)
        newestDraft = draft
    }
    // An open folder shows it only if that is where it will be.
    val arrival = importing.takeIf { place == null || place.folder == null }
    var arrivalShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(arrival != null, loaded != null) {
        if (loaded == null) return@LaunchedEffect
        if (arrival != null && !arrivalShown) drafted.scrollToItem(0)
        arrivalShown = arrival != null
    }
    val selecting = picked != null
    val back = libraryBack(search, selecting, busy)
    if (back == LibraryBack.CloseSearch && app != null) {
        FullSearch(app, entries, filterName(filter, organization), query, onQuery, onBack = { onSearch(false) }, onOpen = onOpen, enabled = !busy)
        return
    }
    val swipeEnabled = !overview && !busy && !selecting
    val reveals = rememberSwipeRevealGroup(list, enabled = swipeEnabled)
    BackHandler(back == LibraryBack.ClearSelection) { onPick(null) }
    var menu by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(busy) { if (busy) menu = false } // Otherwise it would open again by itself afterwards.
    // The usual bar stays underneath while recordings are selected, so the height above the list never changes.
    val bar = animateFloatAsState(if (selecting) 1f else 0f, tween(200), label = "selection bar")
    val barShown by remember { derivedStateOf { bar.value > 0f } }
    val lastPicked = remember { arrayOf(emptyList<String>()) } // The bar keeps its count while it fades out.
    if (picked != null) lastPicked[0] = picked
    Box {
        Box(Modifier.graphicsLayer { alpha = 1 - bar.value }.focusProperties { canFocus = !selecting }
            .then(if (selecting) Modifier.clearAndSetSemantics { } else Modifier)) {
            if (place != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).padding(horizontal = 4.dp).heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically) {
                NotebookIconButton(Glyph.Back, R.string.back, !busy || allowSettingsWhileBusy) { onPlace(null) }
                Text(placeName(place, organization), Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                NotebookIconButton(Glyph.Search, R.string.search_recordings, !busy) { onSearch(true) }
                FilterButton(filter.tags.isNotEmpty(), !busy, onFilter)
            }
            else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(CircleShape)
                .background(colors.secondaryContainer).padding(horizontal = 4.dp).heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FilterButton(filter.tags.isNotEmpty(), !busy, onFilter)
                Row(Modifier.weight(1f).clickable(enabled = !busy) { onSearch(true) }.heightIn(min = 48.dp)
                    .padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.search_recordings), color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                }
                Box(Modifier.tipTarget(tips, Tip.Import, stringResource(R.string.import_audio), act = onImport)) { NotebookIconButton(Glyph.Import, R.string.import_audio, !busy && importing == null, onImport) }
                Box {
                    val arriving = if (app != null) modelArriving(app) else null
                    val queued = status.size > 0
                    val menuEnabled = !busy || allowSettingsWhileBusy || queued
                    NotebookIconButton(Glyph.More, when {
                        arriving != null && queued -> R.string.more_downloading_queue
                        arriving != null -> R.string.more_downloading
                        queued -> R.string.more_queue
                        allowSettingsWhileBusy -> R.string.more_backup
                        else -> R.string.more
                    }, menuEnabled) { if (app != null) menu = true }
                    DownloadDot(arriving != null || queued || allowSettingsWhileBusy, Modifier.align(Alignment.TopEnd))
                    NotebookMenu(expanded = menu && menuEnabled, onDismissRequest = { menu = false }) {
                        // It touches no other work, so it opens during that too.
                        if (queued) NotebookMenuItem(stringResource(R.string.queue_count, status.size)) { menu = false; onQueue() }
                        if (!busy) {
                            // The folders themselves cannot be selected.
                            if (!overview && clips.isNotEmpty()) NotebookMenuItem(stringResource(R.string.select)) { menu = false; onPick(emptyList()) }
                            NotebookMenuItem(stringResource(R.string.manage)) { menu = false; onOrganize(Organize(OrganizeKind.Manage)) }
                            NotebookMenuItem(if (arriving == null) stringResource(R.string.models) else stringResource(R.string.models_arriving, arriving)) { menu = false; onModels() }
                        }
                        if (!busy || allowSettingsWhileBusy) NotebookMenuItem(stringResource(R.string.settings)) { menu = false; onSettings() }
                        if (!busy && !notificationControls) NotebookMenuItem(stringResource(R.string.notification_controls),
                            onClick = { menu = false; onNotifications() })
                    }
                }
            }
        }
        if (selecting || barShown) Box(Modifier.matchParentSize().graphicsLayer { alpha = bar.value }.focusProperties { canFocus = selecting }
            .then(if (selecting) Modifier.pointerInput(Unit) { } else Modifier.clearAndSetSemantics { }), contentAlignment = Alignment.Center) {
            SelectionBar(lastPicked[0], clips.size, !busy, clear = { onPick(null) }, all = { onPick(clips.map(Clip::id)) },
                rename = { onRename(lastPicked[0].single()) }, organize = { onOrganize(Organize(it, ArrayList(lastPicked[0]))) }, delete = { onDelete(lastPicked[0]) },
                menuEnabled = app != null)
            if (!selecting) Box(Modifier.matchParentSize().pointerInput(Unit) { }) // No taps on a bar that is leaving.
        }
    }
    if (filter.tags.isNotEmpty()) ActiveTags(filter.tags, clips.size, all.count { organization.includes(LibraryFilter(place), it.id) }, !busy, onTag)
    val slide by animateFloatAsState(if (folders) 1f else 0f, tween(220))
    // Changing view fades in the new rows. The switch stays put, and a first view stands still.
    val shownBefore = remember { booleanArrayOf(false) }
    val appear = remember(folders) { Animatable(if (shownBefore[0]) 0f else 1f).also { shownBefore[0] = true } }
    LaunchedEffect(appear) { appear.animateTo(1f, tween(220)) }
    val fade = Modifier.graphicsLayer { alpha = appear.value }
    val switch: @Composable () -> Unit = {
        ViewSwitch(folders, { slide }, !busy && !selecting, tips) { next ->
            // The switch heads both lists, so the other one opens with it in the same spot.
            (if (next) folderList else list).requestScrollToItem(0)
            onFolders(next)
        }
    }
    val updateNotice: @Composable (Modifier) -> Unit = { modifier ->
        // It stays during selection, so the list does not move.
        LibraryUpdateCard(update, !selecting, postponeUpdate, downloadUpdate, restartUpdate, modifier)
    }
    val heading: @Composable (String, Boolean) -> Unit = { text, first ->
        // Keep the first heading's key. The card scrolls away with it on a short screen.
        if (first) updateNotice(Modifier)
        if (first && place == null && filter.tags.isEmpty()) Row(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 2.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).semantics { heading() }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
            switch()
        } else Text(text, fade.padding(start = 12.dp, top = 12.dp, bottom = 10.dp).semantics { heading() },
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
    }
    fun LazyListScope.recovery() {
        if (drafts.isNotEmpty()) item(key = "recovery") { heading(stringResource(R.string.recording_drafts), true) }
        itemsIndexed(drafts, key = { _, draft -> "draft-${draft.id}" }) { _, draft ->
            DraftCard(draft, !busy && !selecting, resume = { resumeDraft(draft.id) }, save = { saveDraft(draft.id) }, discard = { discardDraft(draft.id) })
        }
    }
    if (all.isEmpty() && drafts.isEmpty() && place == null && arrival == null) {
        EmptyLibraryFrame(updateNotice) {
            EmptyLibraryMessage(stringResource(R.string.empty_library), stringResource(R.string.empty_library_hint), stringResource(R.string.import_audio), onImport, !busy, glyph = null, inView)
        }
    } else if (overview) {
        val rows = remember(all, organization) {
            val held = all.groupBy { organization.folderOf[it.id] }
            organization.folders.map { LibraryPlace(it.id) to held[it.id].orEmpty() } +
                listOfNotNull(held[null]?.let { LibraryPlace(null) to it })
        }
        val none = organization.folders.isEmpty()
        LazyColumn(Modifier.fillMaxSize(), state = folderList, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp)) {
            recovery()
            item(key = "folders") { heading(stringResource(R.string.folders), drafts.isEmpty()) }
            val lead = if (arrival != null) 1 else 0
            if (arrival != null) item(key = "import") { LibraryCard(0, if (none) 0 else rows.size, fade) { ImportingRow(arrival, cancelImport) } }
            if (none) item(key = "no-folders") {
                Box(fade.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 72.dp)) {
                    EmptyLibraryMessage(stringResource(R.string.no_folders), stringResource(R.string.no_folders_hint), stringResource(R.string.new_folder),
                        { onOrganize(Organize(OrganizeKind.Create)) }, !busy, Glyph.NoFolder)
                }
            } else {
                itemsIndexed(rows, key = { _, row -> row.first.folder ?: "unfiled" }) { index, (place, held) ->
                    LibraryCard(index + lead, rows.lastIndex + lead, fade) {
                        FolderRow(place, placeName(place, organization), held, today, locale, !busy) { onPlace(place) }
                    }
                }
                item(key = "new-folder") {
                    Row(fade.fillMaxWidth().padding(top = 4.dp).clip(cardShape).clickable(enabled = !busy, role = Role.Button) { onOrganize(Organize(OrganizeKind.Create)) }
                        .heightIn(min = 56.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        CompositionLocalProvider(LocalContentColor provides colors.primary) {
                            NotebookIcon(Glyph.Add)
                            Text(stringResource(R.string.new_folder), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    } else if (clips.isEmpty() && drafts.isEmpty() && arrival == null) {
        EmptyLibraryFrame(updateNotice) {
            EmptyLibraryMessage(stringResource(R.string.empty_filter))
        }
    } else if (loaded != null) {
        val grouped = remember(entries, today) { entries.groupBy { groupDate(it.clip, today) } }
        // It arrives among those of today, where its recording will be.
        val groups = (if (arrival != null && today !in grouped) listOf<Pair<LocalDate?, List<LibraryEntry>>>(today to emptyList()) else emptyList()) + grouped.toList()
        LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp)) {
            recovery()
            groups.forEachIndexed { group, (date, rows) ->
                item(key = "group-$date") { heading(groupLabel(date, today, locale), group == 0 && drafts.isEmpty()) }
                val lead = if (arrival != null && date == today) 1 else 0
                if (arrival != null && lead > 0) item(key = "import") { LibraryCard(0, rows.size, fade) { ImportingRow(arrival, cancelImport) } }
                itemsIndexed(rows, key = { _, row -> row.clip.id }) { index, entry ->
                    LibraryCard(index + lead, rows.lastIndex + lead, fade) {
                        val id = entry.clip.id
                        // An open folder already names itself at the top.
                        val folder = if (place == null) organization.folder(id)?.name else null
                        // Kept out here because the row below is rebuilt when selection starts or ends.
                        val mark = animateFloatAsState(if (picked != null && id in picked) 1f else 0f, tween(200), label = "picked")
                        SwipeActionRow(reveals, colors.surfaceContainerLow,
                            start = listOf(SwipeRowAction(Glyph.Edit, R.string.rename) { onRename(id) }),
                            end = listOf(
                                SwipeRowAction(Glyph.Folder, R.string.move_to_folder, R.string.swipe_move) { onOrganize(Organize(OrganizeKind.Move, arrayListOf(id))) },
                                SwipeRowAction(Glyph.Trash, R.string.delete_recording, R.string.delete, destructive = true) { onDelete(listOf(id)) },
                            ),
                            onClick = { onOpen(Selection(id, entry.run?.id)) }, enabled = swipeEnabled,
                            modifier = if (group == 0 && index == 0) Modifier.tipTarget(tips, Tip.Select, entry.clip.displayTitle(context, locale),
                                stringResource(R.string.select)) { onPick(togglePick(picked, id)) } else Modifier,
                        ) { actions, open ->
                            LibraryRow(entry, entry.clip.displayTitle(context, locale), folder, organization.tags(id), today, locale, busy, status,
                                picked = picked?.contains(id), mark = { mark.value },
                                pick = { onPick(togglePick(picked, id)) }, open = open, modifier = actions)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryFrame(update: @Composable (Modifier) -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewport = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            update(Modifier.padding(horizontal = 16.dp))
            Box(Modifier.fillMaxWidth().heightIn(min = viewport).padding(start = 24.dp, end = 24.dp, bottom = 88.dp),
                contentAlignment = Alignment.Center) { content() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryUpdateCard(update: UpdateCard?, enabled: Boolean, later: () -> Unit, download: () -> Unit, restart: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    AnimatedContent(update, modifier = modifier, label = "app update", transitionSpec = {
        (fadeIn(tween(200)) togetherWith fadeOut(tween(200))).using(SizeTransform { _, _ -> tween(200) })
    }) { card ->
        if (card != null) {
            val current = card == update
            val title = when (card) {
                UpdateCard.Available -> R.string.update_available
                UpdateCard.Downloading -> R.string.update_downloading
                UpdateCard.Ready, UpdateCard.ReadyWhileBusy -> R.string.update_ready
                UpdateCard.Installing -> R.string.update_installing
            }
            val detail = when (card) {
                UpdateCard.Available -> R.string.update_available_detail
                UpdateCard.Downloading -> R.string.update_downloading_detail
                UpdateCard.Ready -> R.string.update_ready_detail
                UpdateCard.ReadyWhileBusy -> R.string.update_wait_detail
                UpdateCard.Installing -> null
            }
            Card(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 20.dp)
                .then(if (current) Modifier else Modifier.clearAndSetSemantics { }), shape = cardShape,
                colors = CardDefaults.cardColors(containerColor = colors.primaryContainer, contentColor = colors.onSurface)) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CompositionLocalProvider(LocalContentColor provides colors.primary) { NotebookIcon(Glyph.Import) }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                            detail?.let { Text(stringResource(it), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                    if (current && (card == UpdateCard.Available || card == UpdateCard.Ready)) FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        if (card == UpdateCard.Available) TextButton(later, Modifier.heightIn(min = 48.dp), enabled,
                            colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant)) {
                            Text(stringResource(R.string.update_later), style = MaterialTheme.typography.titleMedium)
                        }
                        TextButton(if (card == UpdateCard.Ready) restart else download, Modifier.heightIn(min = 48.dp), enabled) {
                            Text(stringResource(if (card == UpdateCard.Ready) R.string.update_restart else R.string.update_download), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    }
}

/** One row of a card that spans several list items. */
@Composable
internal fun LibraryCard(index: Int, last: Int, modifier: Modifier, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val top = if (index == 0) 16.dp else 0.dp
    val bottom = if (index == last) 16.dp else 0.dp
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surfaceContainerLow)) {
        if (index != 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
        content()
    }
}

/** How much of a model has arrived, from 0 to 100. Null when nothing is downloading. */
@Composable
private fun modelArriving(app: PhaseApp): Int? {
    val percent by remember(app) {
        app.preparation.state.map { state ->
            val working = (state as? Preparation.Working)?.takeIf { it.online && !it.canceling } ?: return@map null
            app.pack(working.key)?.let { (working.fractionOf(it) * 100).toInt() }
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(null)
    return percent
}

/** Sits on the three dots while a model downloads, there is a queue or a backup runs; the menu says more. */
@Composable
private fun DownloadDot(shown: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(200), label = "download dot")
    Spacer(modifier.padding(top = 9.dp, end = 11.dp).size(12.dp).graphicsLayer { this.alpha = alpha }.drawBehind {
        drawCircle(colors.secondaryContainer) // Keeps the dot apart from the icon.
        drawCircle(colors.primary, 4.dp.toPx())
    })
}

@Composable
private fun FilterButton(active: Boolean, enabled: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.background(if (active) colors.primaryContainer else Color.Transparent, CircleShape)) {
        CompositionLocalProvider(LocalContentColor provides if (active) colors.primary else LocalContentColor.current) {
            NotebookIconButton(Glyph.Filter, R.string.filter_tags, enabled, open)
        }
    }
}

/** One list or folders. [slide] goes from 0 to 1 and moves the light pill. */
@Composable
private fun ViewSwitch(folders: Boolean, slide: () -> Float, enabled: Boolean, tips: TipTargets?, change: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // A raised white pill would look sunken in the dark theme.
    val chosen = if (colors.surface.luminance() < .5f) colors.primaryContainer else colors.surfaceContainerLowest
    Row(Modifier.selectableGroup().drawBehind {
        // 48 dp to touch, 40 dp to see.
        val inset = 4.dp.toPx()
        val track = Size(size.width, size.height - 2 * inset)
        drawRoundRect(colors.secondaryContainer, Offset(0f, inset), track, CornerRadius(track.height / 2))
        val pill = Size(44.dp.toPx(), track.height - 2 * inset)
        val along = if (layoutDirection == LayoutDirection.Rtl) 1 - slide() else slide()
        drawRoundRect(chosen, Offset(inset + along * (size.width - 2 * inset - pill.width), 2 * inset), pill, CornerRadius(pill.height / 2))
    }) {
        for ((glyph, label, value) in listOf(Triple(Glyph.List, R.string.view_list, false), Triple(if (folders) Glyph.FolderFilled else Glyph.Folder, R.string.view_folders, true))) {
            val on = folders == value
            val name = stringResource(label)
            val target = if (value && !on) Modifier.tipTarget(tips, Tip.Folders, name) { change(true) } else Modifier
            Box(target.size(48.dp).clip(CircleShape).selectable(on, enabled = enabled, role = Role.RadioButton) { if (!on) change(value) }
                .semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
                CompositionLocalProvider(LocalContentColor provides if (on) colors.primary else colors.onSurfaceVariant) { NotebookIcon(glyph, Modifier.graphicsLayer {
                    // Follows the pill, not the tap: each view has its own switch, so the tapped one is gone by now.
                    val pop = if (on) 1 + .3f * sin(slide() * PI).toFloat() else 1f
                    scaleX = pop
                    scaleY = pop
                }.size(20.dp)) }
            }
        }
    }
}

@Composable
private fun FolderRow(place: LibraryPlace, name: String, held: List<Clip>, today: LocalDate, locale: Locale, enabled: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val latest = held.mapNotNull(::clipDay).maxOrNull()
    val detail = when {
        held.isEmpty() -> stringResource(R.string.empty_library)
        latest == null -> null
        else -> stringResource(R.string.latest_recording, when (latest) {
            today -> stringResource(R.string.today).lowercase(locale)
            today.minusDays(1) -> stringResource(R.string.yesterday).lowercase(locale)
            else -> DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, if (latest.year == today.year) "MMMMd" else "yMMMMd"), locale).format(latest)
        })
    }
    val count = pluralStringResource(R.plurals.recording_count, held.size, held.size)
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = open).heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides if (place.folder == null) colors.onSurfaceVariant else colors.primary) {
            NotebookIcon(if (place.folder == null) Glyph.NoFolder else Glyph.Folder)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
        }
        Text("${held.size}", Modifier.semantics { contentDescription = count }, fontFamily = plexMono, color = colors.onSurfaceVariant, fontSize = 15.sp)
    }
}

/** Replaces the search bar while recordings are selected. */
@Composable
private fun SelectionBar(picked: List<String>, total: Int, enabled: Boolean, clear: () -> Unit, all: () -> Unit, rename: () -> Unit,
                         organize: (OrganizeKind) -> Unit, delete: () -> Unit, menuEnabled: Boolean) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).padding(horizontal = 4.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically) {
        NotebookIconButton(Glyph.Clear, R.string.clear_selection, enabled, clear)
        Text(pluralStringResource(R.plurals.selected_count, picked.size, picked.size), Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        NotebookIconButton(Glyph.Folder, R.string.move_to_folder, enabled && picked.isNotEmpty()) { organize(OrganizeKind.Move) }
        NotebookIconButton(Glyph.Tag, R.string.tags, enabled && picked.isNotEmpty()) { organize(OrganizeKind.Tags) }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.error) {
            NotebookIconButton(Glyph.Trash, R.string.delete, enabled && picked.isNotEmpty(), delete)
        }
        if (picked.size == 1 || picked.size < total) Box {
            NotebookIconButton(Glyph.More, R.string.more, enabled && menuEnabled) { menu = true }
            NotebookMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (picked.size == 1) NotebookMenuItem(stringResource(R.string.rename)) { menu = false; rename() }
                if (picked.size < total) NotebookMenuItem(stringResource(R.string.select_all)) { menu = false; all() }
            }
        }
    }
}

/** [picked] is null outside selection, where a tap opens the recording. [mark] goes from 0 to 1 as it gets selected. */
@Composable
private fun LibraryRow(entry: LibraryEntry, title: String, folder: String?, tags: List<String>, today: LocalDate, locale: Locale, busy: Boolean, status: TranscriptionStatus,
                       picked: Boolean?, mark: () -> Float, pick: () -> Unit, open: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val run = entry.run
    val excerpt = entry.first?.text ?: when {
        run == null -> stringResource(R.string.not_transcribed)
        run.done -> stringResource(R.string.no_speech)
        else -> stringResource(R.string.saved_through, notebookTime(run.completedSeconds))
    }
    val unfinished = run != null && !run.done && entry.first == null
    // A horizontal drag must not be interpreted as a tap on a selected row.
    val ignoreSwipe = if (picked == null || busy) Modifier else Modifier.pointerInput(Unit) {
        detectHorizontalDragGestures { change, _ -> change.consume() }
    }
    Row(modifier.fillMaxWidth().drawBehind { drawRect(colors.primaryContainer, alpha = mark()) }.then(ignoreSwipe)
        .combinedClickable(enabled = !busy, onLongClickLabel = stringResource(R.string.select), onLongClick = pick, onClick = if (picked == null) open else pick)
        .then(if (picked != null) Modifier.semantics { selected = picked } else Modifier)
        .padding(horizontal = 16.dp, vertical = 13.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text(title, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.titleMedium,
                    maxLines = 3, overflow = TextOverflow.Ellipsis) // Very large text needs the third line to show the time.
                Box(Modifier.alignByBaseline()) {
                    // Always laid out, so nothing moves. Only its colour fades, because a transparent layer would hide it from TalkBack.
                    Text(notebookTime(entry.clip.duration), fontFamily = plexMono, color = colors.onSurfaceVariant.copy(alpha = 1 - mark()), fontSize = 15.sp)
                    Box(Modifier.matchParentSize().wrapContentSize(Alignment.CenterEnd, unbounded = true).graphicsLayer {
                        alpha = mark()
                        scaleX = .8f + .2f * mark()
                        scaleY = scaleX
                    }.size(24.dp).background(cobalt, CircleShape), contentAlignment = Alignment.Center) {
                        CompositionLocalProvider(LocalContentColor provides Color.White) { NotebookIcon(Glyph.Check, Modifier.size(16.dp)) }
                    }
                }
            }
            val work = status.current?.takeIf { it.clip == entry.clip.id }
            val place = status.place(entry.clip.id)
            if (work != null) return@Column WorkProgress(work) // The bar takes the last line, so the row keeps its height.
            if (place != null) Text(LocalResources.current.placeInLine(place), style = MaterialTheme.typography.bodyMedium, color = colors.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            else Text(excerpt, style = MaterialTheme.typography.bodyMedium, color = if (unfinished) colors.tertiary else colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            // An automatic title already says when it was recorded.
            val date = entryDate(entry.clip, today, locale).takeIf { entry.clip.title != null || entry.clip.fileTitle != null }
            if (date != null || folder != null || tags.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                date?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                }
                if (folder != null) Row(Modifier.weight(1f, fill = false).background(colors.secondaryContainer, chipShape).heightIn(min = 24.dp)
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
private fun EmptyLibraryMessage(title: String, hint: String? = null, action: String? = null, onAction: () -> Unit = { }, enabled: Boolean = true, glyph: Glyph? = Glyph.Audio, inView: Boolean = true) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
            // A library with nothing in it yet shows the app's own mark.
            if (glyph == null) GreetingMark(LocalContentColor.current, inView, Modifier.size(112.dp)) else NotebookIcon(glyph, Modifier.size(37.dp))
        }
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        hint?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        action?.let { TextButton(onClick = onAction, enabled = enabled) { Text(it) } }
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
