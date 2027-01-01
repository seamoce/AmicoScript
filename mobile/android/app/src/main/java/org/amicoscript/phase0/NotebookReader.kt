package org.amicoscript.phase0

import androidx.compose.foundation.selection.selectableGroup
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil

internal data class ReaderNoteActions(val notes: ReaderNotes, val summarize: ((SummaryKind) -> Unit)?, val modelReady: Boolean,
                                      val modelUnsupported: Int?, val download: () -> Unit,
                                      /** Percent, while the model arrives. */ val downloading: Int?, val install: () -> Unit, val suggestTitle: (() -> Unit)?,
                                      val acceptTitle: (String) -> Unit, val editTitle: (String) -> Unit, val dismissTitle: () -> Unit,
                                      /** A summary, or its model, on the way. */ val work: ReaderWork? = null, val titleWork: ReaderWork? = null)

@Composable
internal fun NotebookReader(app: PhaseApp, clip: Clip, waveform: List<Float>, closing: Boolean, continued: Boolean, arrival: () -> Float, run: String?, lines: List<Line>, moments: List<Moment>, tags: List<String>, editTags: () -> Unit, /** Beside the tags, when there is more than one. */ versions: (@Composable () -> Unit)?, initialLine: Int?, enabled: Boolean, palette: ReadingPalette,
                            onBack: () -> Unit, sheet: ReaderSheet, playbackBottom: Dp, onExport: (() -> Unit)?, reportError: () -> Unit,
                            menuItems: @Composable (close: () -> Unit) -> Unit, controls: (@Composable () -> Unit)?,
                            noteActions: ReaderNoteActions?, speakerActions: ReaderSpeakerActions?, invite: ReaderInvite? = null, /** Before the text, which may be wrong. */ notice: ReaderInvite? = null, firstTab: ReaderTab = ReaderTab.Transcript, tips: TipTargets? = null,
                            /** The first pinch that leaves a part of the recording on screen. */ onZoomed: () -> Unit = {}) {
    val context = LocalContext.current
    val labels = speakerActions?.labels
    val voicesToConfirm = labels?.takeIf { it.voices.size > 1 && !it.confirmed }?.voices?.size
    var selectedTab by rememberSaveable { mutableStateOf(firstTab) }
    val tab = if (selectedTab == ReaderTab.Summary && noteActions == null) ReaderTab.Transcript else selectedTab
    var acting by rememberSaveable { mutableStateOf<Int?>(null) }
    var actingMoment by rememberSaveable { mutableStateOf<String?>(null) }
    var editingNote by remember { mutableStateOf<Moment?>(null) }
    var naming by remember { mutableStateOf<Moment?>(null) }
    var jumpTo by remember { mutableStateOf<Int?>(null) }
    val marks = remember(moments, lines) { momentsByLine(moments, lines) }
    val showTabs = run != null && lines.isNotEmpty()
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf<Int?>(null) }
    var sampleVoice by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val momentsList = rememberLazyListState()
    val summaryList = rememberLazyListState()
    val summaries = noteActions?.notes?.summaries.orEmpty()
    // The kind asked for shows as soon as it is written; until then, the one already on screen stays.
    var askedKind by rememberSaveable { mutableStateOf(SummaryKind.Brief) }
    var lastKind by rememberSaveable { mutableStateOf(SummaryKind.Brief) }
    val summaryKind = listOf(askedKind, lastKind).firstOrNull(summaries::containsKey) ?: SummaryKind.entries.firstOrNull(summaries::containsKey)
    val savedSummary = summaries[summaryKind]
    var shownSummary by rememberSaveable { mutableIntStateOf(savedSummary.hashCode()) }
    LaunchedEffect(savedSummary) {
        // Only new notes start from the top; a recreated screen keeps its place.
        if (savedSummary.hashCode() != shownSummary) { shownSummary = savedSummary.hashCode(); summaryList.requestScrollToItem(0) }
    }
    val scope = rememberCoroutineScope()
    val wide = phoneLandscape()
    val full by remember(wide, sheet) { derivedStateOf { !wide && sheet.full } }
    val floating by remember(wide, sheet) { derivedStateOf { !wide && sheet.rise > COBALT_STARTS } }
    var following by rememberSaveable { mutableStateOf(true) }
    val userScroll = remember { stopFollowing { following = false } }
    var request by remember { mutableStateOf<SeekRequest?>(null) }
    var serial by remember { mutableIntStateOf(0) }
    var singleLine by remember { mutableStateOf<Int?>(null) }
    var lineTap by remember { mutableStateOf(LineTap.read(app.preferences.getString(LINE_TAP_KEY, null))) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watcher = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) lineTap = LineTap.read(app.preferences.getString(LINE_TAP_KEY, null))
        }
        lifecycle.addObserver(watcher)
        onDispose { lifecycle.removeObserver(watcher) }
    }
    var position by rememberSaveable { mutableLongStateOf(-1L) }
    var handledSearchLine by rememberSaveable { mutableStateOf<Int?>(null) }
    val activeIndex = remember(lines, position, singleLine) { activeLine(lines, position, singleLine) }
    fun send(next: SeekRequest?, solo: Int? = null) {
        singleLine = solo
        request = next
    }
    val zoom = rememberWaveZoom(clip)
    var pinchedOnce by rememberSaveable { mutableStateOf(false) }
    val times = remember(lines) { LineTimes(lines) }
    /** The lines of the part on screen, as one stretch of [lines]. */
    val span = remember(times, zoom.part) { times.inside(zoom.part) }
    val shown = remember(lines, span) { lines.subList(span.first, span.last + 1) }
    val title = noteActions?.notes?.title
    val noticeIndex = 1 + if (voicesToConfirm != null) 1 else 0 // The tags come first.
    val suggestionIndex = noticeIndex + if (notice != null) 1 else 0
    val titleWork = noteActions?.titleWork.takeIf { title == null }
    val skip = suggestionIndex + (if (title != null || titleWork != null) 1 else 0) + (if (controls != null) 1 else 0)
    var revealSuggestion by remember { mutableStateOf(false) }
    LaunchedEffect(title) {
        // The operation slot can clear before the updated journal snapshot arrives.
        if (title != null && revealSuggestion) {
            revealSuggestion = false
            if (tab == ReaderTab.Transcript) {
                following = false
                list.requestScrollToItem(suggestionIndex)
            }
        }
    }
    var speed by rememberSaveable { mutableFloatStateOf(readPlaybackSpeed(app.preferences.all[PLAYBACK_SPEED_KEY]?.toString())) }
    var correcting by rememberSaveable { mutableStateOf<Int?>(null) }
    var finding by rememberSaveable { mutableStateOf(false) }
    var term by rememberSaveable { mutableStateOf("") }
    /** The list item of a line. The rest of the recording comes back first when the line is outside the part. */
    suspend fun itemOf(index: Int): Int {
        if (index !in times.inside(zoom.part)) {
            zoom.showAll()
            snapshotFlow { list.layoutInfo.totalItemsCount }.first { it >= skip + lines.size }
        }
        return index - times.inside(zoom.part).first + skip
    }
    fun closeFind() { finding = false; term = "" }
    fun selectTab(next: ReaderTab) {
        if (next != ReaderTab.Transcript) closeFind()
        selectedTab = next
    }
    fun playSource(at: Double, index: Int?) {
        if (index == null && zoom.part?.contains(at) == false) zoom.showAll()
        closeFind()
        selectedTab = ReaderTab.Transcript
        following = true
        jumpTo = index
        send(SeekRequest(ceil(at * 1000).toLong(), true, ++serial))
    }
    var current by rememberSaveable { mutableIntStateOf(-1) }
    val matches by produceState(emptyList<TextMatch>(), lines, term, finding) {
        if (!finding || term.isBlank()) { value = emptyList(); return@produceState }
        delay(100)
        value = withContext(Dispatchers.Default) { findText(term, lines) { ensureActive() } }
    }
    val inLine = remember(matches) { matches.groupBy(TextMatch::line) }
    // A new search starts from the part on screen, when it has a result.
    val match = remember(matches, current) { matches.getOrNull(current) ?: matches.firstOrNull { it.line in span } ?: matches.firstOrNull() }
    LaunchedEffect(match, skip, tab, finding) {
        if (tab == ReaderTab.Transcript && finding && match != null) { following = false; list.animateScrollToItem(itemOf(match.line)) }
    }
    fun returnToActive() {
        following = true
        if (activeIndex !in span) jumpTo = activeIndex
    }
    fun correct(line: Line) { send(null); following = false; correcting = line.id } // An old seek must not replay on return.
    fun preview(turn: VoiceTurn?) {
        following = false
        sampleVoice = turn?.voice
        send(if (turn == null) SeekRequest(position.coerceAtLeast(0L), false, ++serial)
        else SeekRequest((turn.start * 1000).toLong(), true, ++serial, (turn.end * 1000).toLong()))
    }
    fun review() { preview(null); reviewing = true }
    fun save(moment: Moment) {
        scope.launch { if (!app.saveMoment(moment)) app.notice(NoticeKind.Error, R.string.moments_save_failed) }
    }
    fun addBookmark(line: Line, here: List<Moment>) =
        save((here.firstOrNull(Moment::hasNote) ?: Moment(clip = clip.id, at = line.start, bookmarked = true)).copy(bookmarked = true))
    fun editNote(line: Line, here: List<Moment>) {
        editingNote = here.firstOrNull(Moment::hasNote) ?: here.firstOrNull(Moment::bookmarked) ?: Moment(clip = clip.id, at = line.start, bookmarked = false)
    }
    fun removeBookmark(moment: Moment) = save(moment.copy(bookmarked = false))
    fun speakerOf(line: Line?) = line?.let { labels?.assignments?.get(it.id) }?.let { labels?.displayName(context, it) }
    fun caption(moment: Moment): String {
        val line = momentLine(moment.at, lines)
        return listOfNotNull(notebookTime(line?.start ?: moment.at), speakerOf(line)).joinToString(" · ")
    }
    lines.firstOrNull { it.id == correcting }?.let { line ->
        if (run != null) {
            CorrectionPane(app, clip, run, line, palette, reportError) { correcting = null }
            return
        }
    }
    DisposableEffect(sheet) {
        sheet.displayed = true
        onDispose { sheet.displayed = false; sheet.endMotion() }
    }
    LaunchedEffect(wide) { if (wide) sheet.endMotion() }
    val backPosition = if (wide) null else sheet.backTarget
    val backWithinReader: () -> Unit = {
        when {
            finding -> closeFind()
            tab != ReaderTab.Transcript -> selectTab(ReaderTab.Transcript)
            zoom.part != null -> zoom.go(null)
            backPosition != null -> sheet.settle(scope, backPosition)
            else -> onBack()
        }
    }
    PredictiveBackHandler(finding || tab != ReaderTab.Transcript || zoom.part != null || backPosition != null) { gesture ->
        // Find, the other tabs and the part on screen answer first, without a preview.
        val preview = !finding && tab == ReaderTab.Transcript && zoom.part == null && backPosition != null && !motionOff()
        try {
            gesture.collect { if (preview) sheet.previewBack(it.progress) }
            backWithinReader()
        } catch (canceled: CancellationException) {
            if (preview) sheet.settle(scope, ReaderPosition.Full)
            throw canceled
        }
    }
    val momentReveals = rememberSwipeRevealGroup(momentsList, enabled = enabled && tab == ReaderTab.Moments && showTabs)
    val lineReveals = rememberSwipeRevealGroup(list, enabled = enabled && tab == ReaderTab.Transcript && showTabs)
    val shownList = when (tab) {
        ReaderTab.Transcript -> list
        ReaderTab.Moments -> momentsList
        ReaderTab.Summary -> summaryList
    }
    val timeline = rememberTranscriptTimeline(list, shown, clip.duration, skip, zoom.part).takeIf { showTabs }
    // The time handle and an open row are never on screen together.
    if (timeline != null) LaunchedEffect(timeline, lineReveals) {
        launch { snapshotFlow { lineReveals.busy }.collect { if (it) timeline.hide() } }
        snapshotFlow { timeline.held }.collect { if (it) lineReveals.dismiss() }
    }
    // Kept until the sheet changes position, so a pull that goes back leaves the button hidden.
    var scrollingDown by remember(sheet.position, tab) { mutableStateOf(false) }
    val playbackScroll = remember(sheet.position, tab) { object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput && consumed.y != 0f) scrollingDown = consumed.y < 0f
            return Offset.Zero
        }
    } }
    val playbackShown = animateFloatAsState(if (!scrollingDown || !shownList.canScrollBackward) 1f else 0f, tween(160), label = "playback")
    fun exportMoments() {
        scope.launch {
            val intent = app.shareMoments(clip.id, run)
            if (intent == null || runCatching { context.startActivity(intent) }.isFailure)
                app.notice(NoticeKind.Error, R.string.moments_share_failed)
        }
    }
    LaunchedEffect(tab, jumpTo, skip) {
        val index = jumpTo
        if (tab == ReaderTab.Transcript && index != null) {
            list.scrollToItem(itemOf(index))
            jumpTo = null
        }
    }
    val staying by rememberUpdatedState { next: TimeRange? ->
        val inside = times.inside(next)
        val visible = list.layoutInfo.visibleItemsInfo.map { it.index - skip }
        visible.isNotEmpty() && visible.all { it in shown.indices && it + span.first in inside }
    }
    val placing by rememberUpdatedState { next: TimeRange? ->
        val inside = times.inside(next)
        // The text follows the audio only while the audio is in the part.
        if (next != null && activeIndex !in inside && position / 1000.0 !in next) following = false
        val kept = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index - skip in shown.indices && it.index - skip + span.first in inside }
        when {
            kept != null -> list.requestScrollToItem(kept.index + span.first - inside.first, -kept.offset)
            next != null -> list.requestScrollToItem(skip + if (following && activeIndex in inside) activeIndex - inside.first else 0)
            shown.isEmpty() -> list.requestScrollToItem(skip + span.first) // Back from a silence: the text around it.
        }
    }
    LaunchedEffect(zoom) { zoom.updateText({ staying(it) }) { placing(it) } }
    // One rule for everything that leads out of the part, the audio too: the whole recording comes back.
    val leaving = following && !zoom.touching && activeIndex >= 0 && activeIndex !in span && zoom.part?.contains(position / 1000.0) == false
    LaunchedEffect(leaving) {
        if (leaving) { delay(250); zoom.go(null) } // A tap on a line follows at once, but its seek comes just after.
    }
    LaunchedEffect(initialLine, lines) {
        if (initialLine != null && initialLine != handledSearchLine) {
            val index = lines.indexOfFirst { it.id == initialLine }
            if (index >= 0) {
                closeFind()
                selectTab(ReaderTab.Transcript)
                jumpTo = index
                send(SeekRequest((lines[index].start * 1000).toLong(), false, ++serial))
                handledSearchLine = initialLine
            }
        }
    }
    LaunchedEffect(activeIndex, following, skip, tab, jumpTo, span, zoom.touching, tips?.lighting) {
        // Scrolling closes an open row: wait for it, then catch up.
        snapshotFlow { lineReveals.busy }.first { !it }
        if (tab == ReaderTab.Transcript && jumpTo == null && activeIndex in span && following && !zoom.touching && tips?.lighting != true &&
            list.layoutInfo.visibleItemsInfo.none { it.index == activeIndex - span.first + skip }) {
            val next = activeIndex - span.first + skip
            // Glide to a nearby line; jump when the listener skipped far away.
            if (abs(next - list.firstVisibleItemIndex) <= 12) list.animateScrollToItem(next) else list.scrollToItem(next)
        }
    }
    // Touches must not reach the library underneath.
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { }) {
        val compact = maxHeight < 430.dp && !wide
        val latestArrival by rememberUpdatedState(arrival)
        val arrived by remember { derivedStateOf { latestArrival() > .6f } }
        ReaderPlayer(app, clip, waveform, closing, continued, arrived, request, position, enabled, compact, wide, palette, speed,
            { speed = it; app.preferences.edit { putString(PLAYBACK_SPEED_KEY, it.toString()) } }, onPosition = { position = it },
            zoom = zoom, onSeek = { if (zoom.part != null) following = true; singleLine = null }, onPinched = { if (!pinchedOnce) { pinchedOnce = true; onZoomed() } },
            reportError = { sampleVoice = null; reportError() }, onSampleEnd = { sampleVoice = null }, onBack = backWithinReader, onExport = onExport,
            onControl = { singleLine = null }, menu = {
                var actions by remember { mutableStateOf(false) }
                Box {
                    NotebookIconButton(Glyph.More, R.string.more, enabled) { actions = true }
                    NotebookMenu(expanded = actions, onDismissRequest = { actions = false }) {
                        if (lines.isNotEmpty() && run != null) {
                            NotebookMenuItem(stringResource(R.string.find_in_text)) { actions = false; selectTab(ReaderTab.Transcript); finding = true }
                            NotebookMenuItem(stringResource(R.string.correct_current_line)) {
                                actions = false; correct(lines[activeIndex.coerceAtLeast(0)])
                            }
                        }
                        if (zoom.possible && zoom.part == null) NotebookMenuItem(stringResource(R.string.zoom_wave)) { actions = false; zoom.closer(position / 1000.0) }
                        if (labels?.voices?.isNotEmpty() == true) NotebookMenuItem(stringResource(R.string.speaker_who),
                            onClick = { actions = false; review() })
                        else if (speakerActions != null) NotebookMenuItem(stringResource(R.string.speaker_separate)) { actions = false; speakerActions.separate() }
                        noteActions?.suggestTitle?.let { suggest ->
                            NotebookMenuItem(stringResource(if (title == null) R.string.title_suggest else R.string.title_suggested)) {
                                actions = false
                                closeFind()
                                selectTab(ReaderTab.Transcript)
                                if (title == null) { revealSuggestion = true; following = false; list.requestScrollToItem(suggestionIndex); suggest() }
                                else { following = false; list.requestScrollToItem(suggestionIndex) }
                            }
                        }
                        if (noteActions != null) NotebookMenuItem(
                            stringResource(if (summaries.isNotEmpty()) R.string.summary_read else R.string.summary_heading),
                            onClick = { actions = false; selectTab(ReaderTab.Summary) })
                        menuItems { actions = false }
                    }
                }
            }, tips = tips, shownPart = when {
                wide -> PlayerPart.Whole
                sheet.position == ReaderPosition.Open -> PlayerPart.Large
                sheet.position == ReaderPosition.Reduced -> PlayerPart.Small
                else -> null
            }) { playback, player ->
                LaunchedEffect(playback.held) { if (playback.held) singleLine = null }
                ReaderSheetLayout(wide, sheet, palette, latestArrival, playbackBottom, playbackShown, player, play = {
                    ReaderPlayButton(playback.playing, playback.canPlay(enabled), it, sheet, playbackShown) { singleLine = null; playback.toggle() }
                }) {
                    SheetTop(wide, sheet, palette, tips) {
                        if (showTabs) TimelineTabs(timeline, palette) { ReaderTabs(tab, noteActions != null, ::selectTab) }
                    }
                    if (finding && tab == ReaderTab.Transcript) FindBar(term, { term = it; current = -1 }, if (match == null) 0 else matches.indexOf(match) + 1, matches.size, palette,
                        move = { step -> if (matches.isNotEmpty()) current = (matches.indexOf(match) + step).mod(matches.size) }, close = ::closeFind)
                    zoom.part?.let { ZoomStrip(zoom, it, waveOnly = tab != ReaderTab.Transcript || lines.isEmpty(), palette) { position / 1000.0 } }
                    Box(Modifier.weight(1f).fillMaxWidth().then(if (full) Modifier.nestedScroll(playbackScroll) else Modifier)
                        .then(if (timeline != null && tab == ReaderTab.Transcript) Modifier.timelineTouch(timeline, enabled) { following = false } else Modifier)) {
                        if (tab == ReaderTab.Moments && showTabs) {
                            LazyColumn(Modifier.fillMaxSize(), state = momentsList, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (moments.isEmpty()) item(key = "empty") { MomentsEmpty(palette) }
                                items(moments.size, key = { moments[it].id }) { i ->
                                    val moment = moments[i]
                                    val line = momentLine(moment.at, lines)
                                    SwipeActionRow(momentReveals, MaterialTheme.colorScheme.surfaceContainerLow,
                                        start = buildList {
                                            if (moment.bookmarked) add(SwipeRowAction(Glyph.Tag, R.string.bookmark_rename, R.string.rename) { naming = moment })
                                            if (moment.hasNote) add(SwipeRowAction(Glyph.Note, R.string.note_edit, R.string.swipe_edit_note) { editingNote = moment })
                                        },
                                        end = if (moment.bookmarked) listOf(
                                            SwipeRowAction(Glyph.Bookmark, R.string.bookmark_remove, R.string.swipe_remove_bookmark, destructive = true) { removeBookmark(moment) },
                                        ) else emptyList(),
                                        onClick = { playSource(line?.start ?: moment.at, line?.let(lines::indexOf)?.takeIf { it >= 0 }) },
                                        modifier = Modifier.clip(cardShape), enabled = enabled,
                                    ) { actions, open ->
                                        MomentCard(moment, line, speakerOf(line), palette, enabled, open, edit = {
                                            momentReveals.dismiss(); actingMoment = moment.id
                                        }, modifier = actions)
                                    }
                                }
                            }
                            if (moments.isNotEmpty() && !floating) MomentsExportButton(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 24.dp), enabled, ::exportMoments)
                        } else if (tab == ReaderTab.Summary && noteActions != null) {
                            ReaderSummary(noteActions, summaryKind, { kind ->
                                if (summaryKind != null) lastKind = summaryKind
                                askedKind = kind
                                if (kind !in summaries) noteActions.summarize?.invoke(kind)
                            }, summaryList, enabled) { point ->
                                val index = lines.indexOfFirst { it.id == point.line }
                                playSource(point.start, index.takeIf { it >= 0 })
                            }
                        } else {
                            val bottom = if (wide) 60.dp else maxOf(60.dp, playbackBottom + readerPlaybackSize + 8.dp)
                            LazyColumn(Modifier.fillMaxSize().graphicsLayer { alpha = zoom.veil.value }.nestedScroll(userScroll), state = list,
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom)) {
                                item(key = "tags") {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        ReaderTags(tags, palette, enabled, Modifier.weight(1f), edit = editTags)
                                        versions?.invoke()
                                    }
                                }
                                if (voicesToConfirm != null) item(key = "voices") { ReaderVoicesChip(voicesToConfirm, enabled, ::review) }
                                if (notice != null) item(key = "notice") { ReaderInviteCard(notice, enabled, Modifier.animateItem().padding(vertical = 8.dp)) }
                                if (titleWork != null) item(key = "title-work") { ReaderWorkCard(titleWork, title = null, Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) }
                                if (title != null) item(key = "suggested-title") {
                                    Box(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
                                        SuggestedTitleCard(title, enabled, { noteActions.acceptTitle(title) }, { noteActions.editTitle(title) }, noteActions.dismissTitle)
                                    }
                                }
                                if (controls != null) item(key = "controls") { Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) { controls() } }
                                if (shown.isEmpty() && lines.isNotEmpty()) item(key = "silence") { NoWordsHere(palette) }
                                itemsIndexed(shown, key = { _, line -> line.id }) { place, line ->
                                    val index = place + span.first
                                    val voice = labels?.assignments?.get(line.id)
                                    val here = marks[line.id].orEmpty()
                                    val play = {
                                        following = true
                                        if (lineTapPauses(lineTap, line.id, singleLine, playback.playing)) {
                                            singleLine = null
                                            playback.pause()
                                        } else {
                                            val next = lineSeek(line, lineTap, ++serial)
                                            send(next, solo = line.id.takeIf { next.end != null })
                                        }
                                    }
                                    TranscriptLineSwipe(lineReveals, palette.canvas, here, labels?.voices?.size ?: 0, enabled && showTabs, act = { action ->
                                        when (action) {
                                            LineAction.Note -> editNote(line, here)
                                            LineAction.Correct -> correct(line)
                                            LineAction.Voice -> choosing = line.id
                                            LineAction.Bookmark -> addBookmark(line, here)
                                        }
                                    }, onClick = play, modifier = if (place == 0) Modifier.lineTips(tips, line, play) { acting = line.id } else Modifier) { actions, open ->
                                        TranscriptRow(line, palette, index == activeIndex, inLine[index].orEmpty(), match, voices = labels?.namesLines == true,
                                            speaker = voice?.let { labels.displayName(context, it) }, me = labels?.names?.get(voice) == "",
                                            bookmark = here.firstOrNull(Moment::bookmarked), hasNote = here.any(Moment::hasNote), play = if (enabled) open else null,
                                            longPress = if (enabled && run != null) ({ if (timeline?.held != true) { lineReveals.dismiss(); acting = line.id } }) else null, modifier = actions.fadeOutside(zoom, line))
                                    }
                                }
                                if (invite != null && zoom.part == null) item(key = "invite") { ReaderInviteCard(invite, enabled, Modifier.animateItem().padding(top = 12.dp)) }
                            }
                            if (timeline != null) TimelineHandle(timeline, moments, { position }, enabled, { following = false },
                                Modifier.align(Alignment.CenterEnd).padding(top = 8.dp, bottom = bottom))
                        }
                        val returnToLine = tab == ReaderTab.Transcript && !finding && !following && activeIndex >= 0
                        if (floating) Row(Modifier.align(Alignment.BottomEnd).onSizeChanged { sheet.controlsHeight = it.height }
                            .padding(start = 16.dp, end = 16.dp, bottom = playbackBottom),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (tab == ReaderTab.Moments && moments.isNotEmpty()) MomentsExportButton(Modifier.weight(1f, fill = false), enabled, ::exportMoments)
                            if (returnToLine) BackToLine(Modifier.weight(1f, fill = false)) { returnToActive() }
                            Spacer(Modifier.size(readerPlaybackSize)) // The play button is above the sheet.
                        } else if (returnToLine) BackToLine(Modifier.align(Alignment.BottomCenter).padding(6.dp)) { returnToActive() }
                    }
                }
        }
    }
    if (reviewing && labels != null && run != null) {
        val identity = if (BuildConfig.VOICE_IDENTITY_PROTOTYPE && speakerActions.modelReady) app.voiceIdentity else null
        ReviewSpeakers(labels, speakerActions.people, lines, close = { preview(null); reviewing = false },
            playing = sampleVoice, sample = ::preview, save = { app.saveSpeakers(run, it) },
            identity = identity, clip = clip, enabled = enabled)
    }
    lines.firstOrNull { it.id == acting }?.takeIf { enabled && run != null }?.let { line ->
        val here = marks[line.id].orEmpty()
        val bookmarks = here.filter(Moment::bookmarked)
        val noted = here.firstOrNull(Moment::hasNote)
        fun done(next: () -> Unit = {}) { acting = null; next() }
        MomentActionsSheet(listOfNotNull(notebookTime(line.start), speakerOf(line)).joinToString(" · "), line.text, close = { acting = null }) {
            if (bookmarks.isEmpty()) SheetAction(Glyph.BookmarkOutline, stringResource(R.string.bookmark_add)) {
                done { addBookmark(line, here) }
            } else SheetAction(Glyph.Bookmark, stringResource(R.string.bookmark_remove)) {
                done { bookmarks.forEach { save(it.copy(bookmarked = false)) } }
            }
            SheetAction(Glyph.Note, stringResource(if (noted == null) R.string.note_write else R.string.note_edit)) {
                done { editNote(line, here) }
            }
            bookmarks.firstOrNull()?.let { bookmark ->
                SheetAction(Glyph.Tag, stringResource(R.string.bookmark_rename)) { done { naming = bookmark } }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SheetAction(Glyph.Edit, stringResource(R.string.correct_line)) { done { correct(line) } }
            if (labels?.voices?.isNotEmpty() == true) SheetAction(Glyph.Person, stringResource(R.string.speaker_choose_voice)) { done { choosing = line.id } }
        }
    }
    moments.firstOrNull { it.id == actingMoment }?.takeIf { enabled }?.let { moment ->
        fun done(next: () -> Unit = {}) { actingMoment = null; next() }
        MomentActionsSheet(caption(moment), moment.name ?: moment.note, close = { actingMoment = null }) {
            SheetAction(Glyph.Note, stringResource(if (moment.hasNote) R.string.note_edit else R.string.note_write)) { done { editingNote = moment } }
            if (moment.bookmarked) {
                SheetAction(Glyph.Tag, stringResource(R.string.bookmark_rename)) { done { naming = moment } }
                SheetAction(Glyph.Bookmark, stringResource(R.string.bookmark_remove)) { done { removeBookmark(moment) } }
            }
            if (moment.hasNote) SheetAction(Glyph.Trash, stringResource(R.string.note_delete), MaterialTheme.colorScheme.error) {
                done { save(moment.copy(note = null)) }
            }
        }
    }
    editingNote?.let { moment ->
        MomentTextSheet(stringResource(if (moment.hasNote) R.string.note_edit else R.string.note_write), caption(moment), moment.note.orEmpty(),
            stringResource(R.string.note), multiline = true, allowEmpty = false,
            delete = if (moment.hasNote) ({ editingNote = null; save(moment.copy(note = null)) }) else null,
            save = { app.saveMoment(moment.copy(note = it)) }, close = { editingNote = null })
    }
    naming?.let { moment ->
        MomentTextSheet(stringResource(R.string.bookmark_rename), caption(moment), moment.name.orEmpty(), stringResource(R.string.bookmark_name),
            multiline = false, allowEmpty = true, delete = null, save = { app.saveMoment(moment.copy(name = it)) }, close = { naming = null })
    }
    val line = lines.firstOrNull { it.id == choosing }
    if (line != null && labels != null && run != null) {
        AlertDialog(onDismissRequest = { choosing = null }, title = { Text(stringResource(R.string.speaker_choose_voice)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 300.dp).selectableGroup()) {
                    items(labels.voices.size) { i ->
                        val voice = labels.voices[i]
                        val current = voice == labels.assignments[line.id]
                        VoiceChoice(labels.displayName(context, voice), current) {
                            choosing = null
                            if (!current) scope.launch {
                                if (!app.saveSpeakers(run, labels.reassign(line, voice))) app.notice(NoticeKind.Error, R.string.speaker_save_failed)
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { choosing = null; correct(line) }) { Text(stringResource(R.string.correct_line)) } },
            dismissButton = { TextButton(onClick = { choosing = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

internal fun stopFollowing(stop: () -> Unit) = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y != 0f) stop()
        return Offset.Zero
    }
}

/** On the line that the first tips light. TalkBack cannot swipe a row, so there it opens all the actions of the line. */
internal fun Modifier.lineTips(targets: TipTargets?, line: Line, play: () -> Unit, actions: () -> Unit) =
    tipTarget(targets, Tip.Listen, line.text, act = play).tipTarget(targets, Tip.Swipe, line.text, act = actions)

/** With [voices] the name and the time share a line and the words take the whole width. Without, the time stays beside the words. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TranscriptRow(line: Line, palette: ReadingPalette, highlight: Boolean, matches: List<TextMatch>, match: TextMatch?, voices: Boolean,
                          speaker: String?, me: Boolean, bookmark: Moment?, hasNote: Boolean, play: (() -> Unit)?, longPress: (() -> Unit)?, modifier: Modifier = Modifier) {
    val time = notebookTime(line.start)
    val label = stringResource(R.string.play_from, time)
    val state = listOfNotNull(stringResource(R.string.current_line).takeIf { highlight }, bookmark?.name,
        when {
            bookmark != null && hasNote -> stringResource(R.string.line_bookmarked_note)
            bookmark != null -> stringResource(R.string.line_bookmarked)
            hasNote -> stringResource(R.string.line_has_note)
            else -> null
        }).joinToString(", ")
    val ground by animateColorAsState(if (highlight) palette.highlight else palette.highlight.copy(alpha = 0f), tween(220), label = "line")
    val lineShape = rowShape
    val surface = modifier.fillMaxWidth().background(ground, lineShape).clip(lineShape)
        .then(if (state.isNotEmpty()) Modifier.semantics { stateDescription = state } else Modifier)
        .then(if (play != null) Modifier.combinedClickable(onClickLabel = label,
            onLongClickLabel = stringResource(R.string.line_actions), onLongClick = longPress, onClick = play) else Modifier)
        .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp)
    val text = remember(line.text, matches, match) {
        buildAnnotatedString {
            append(line.text)
            matches.filter { it.range.last < line.text.length }.forEach {
                addStyle(SpanStyle(color = onSearchMatch, background = searchMatch, fontWeight = if (it == match) FontWeight.Bold else null,
                    textDecoration = if (it == match) TextDecoration.Underline else null), it.range.first, it.range.last + 1)
            }
        }
    }
    val timeText = @Composable {
        Text(time, color = if (highlight) palette.accent else palette.muted,
            fontFamily = plexMono, fontSize = 14.sp, fontWeight = if (highlight) FontWeight.Bold else FontWeight.Medium)
    }
    val bookmarkIcon = @Composable {
        if (bookmark != null) Icon(glyphPainter(Glyph.Bookmark), null, Modifier.size(14.dp), tint = palette.accent)
    }
    val bookmarkName = @Composable {
        bookmark?.name?.let { Text(it, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.accent) }
    }
    val noteIcon = @Composable {
        if (hasNote) Icon(glyphPainter(Glyph.Note), null, Modifier.size(14.dp), tint = palette.muted)
    }
    val words = @Composable { Text(text, fontSize = 18.sp, lineHeight = 27.sp, color = palette.ink) }
    if (voices) Column(surface, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // Wraps, so a long name or large text never pushes the time out.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (speaker != null) Text(speaker, style = MaterialTheme.typography.labelMedium, color = if (me && !highlight) palette.muted else palette.accent)
            timeText()
            bookmarkIcon()
            bookmarkName()
            noteIcon()
        }
        words()
    } else Row(surface, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.widthIn(min = 40.dp).padding(top = 3.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            timeText()
            bookmarkIcon()
            noteIcon()
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            bookmarkName()
            words()
        }
    }
}

/** Tap or drag to give the transcript the player's space. */
internal val fieldReach = 200.dp

/** Player above transcript, or beside it. One layout for both, so turning the phone keeps the player and its audio. */
@Composable
internal fun ReaderLayout(wide: Boolean, content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxSize()) { (player, transcript), box ->
    val width = if (wide) (box.maxWidth * .44f).toInt() else box.maxWidth
    val first = player.measure(Constraints(minWidth = width, maxWidth = width, minHeight = if (wide) box.maxHeight else 0, maxHeight = box.maxHeight))
    val x = if (wide) width else 0
    val y = if (wide) 0 else first.height
    val second = transcript.measure(Constraints.fixed(box.maxWidth - x, box.maxHeight - y))
    layout(box.maxWidth, box.maxHeight) {
        first.placeRelative(0, 0)
        second.placeRelative(x, y)
    }
}

@Composable
private fun FindBar(term: String, change: (String) -> Unit, number: Int, total: Int, palette: ReadingPalette, move: (Int) -> Unit, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val hint = stringResource(R.string.find_in_text)
            BasicTextField(term, change, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = hint }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.ink), cursorBrush = SolidColor(palette.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); move(1) }),
                decorationBox = { input -> Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(palette.surfaceAlt, CircleShape)
                    .padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) { if (term.isEmpty()) Text(hint, color = palette.muted); input() } })
            NotebookIconButton(Glyph.Clear, R.string.close_find) { keyboard?.hide(); close() }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.find_count, number, total), Modifier.weight(1f).padding(start = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = palette.muted, style = MaterialTheme.typography.bodySmall)
            NotebookIconButton(Glyph.Up, R.string.previous_result, total > 0) { move(-1) }
            NotebookIconButton(Glyph.Down, R.string.next_result, total > 0) { move(1) }
        }
    }
}

@Composable
internal fun ReaderPlayer(app: PhaseApp, clip: Clip, waveform: List<Float>, closing: Boolean, continued: Boolean, arrived: Boolean, request: SeekRequest?, initialPosition: Long, enabled: Boolean, compact: Boolean, wide: Boolean,
                         palette: ReadingPalette, speed: Float, onSpeed: (Float) -> Unit,
                         onPosition: (Long) -> Unit, zoom: WaveZoom, onSeek: () -> Unit, onPinched: () -> Unit, reportError: () -> Unit, onSampleEnd: () -> Unit, onBack: () -> Unit,
                         onExport: (() -> Unit)?, menu: @Composable () -> Unit,
                         tips: TipTargets?, /** The controls on screen, whose wave takes the pinch and the light of a tip. */ shownPart: PlayerPart?, /** Silent, for the example in the settings. */ example: ReaderPlayback? = null,
                         onControl: () -> Unit = {}, onPlay: (() -> Unit)? = null,
                         content: @Composable (ReaderPlayback, @Composable (PlayerPart) -> Unit) -> Unit) {
    val playback = example ?: rememberReaderPlayback(app, clip, initialPosition, speed, request, enabled, closing, onPosition, onSpeed, reportError, onSampleEnd)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val speedFormat = remember(locale) { java.text.NumberFormat.getNumberInstance(locale) }
    fun speedLabel(speed: Float) = speedFormat.format(speed) + "×"
    val bars by produceState(waveform, clip.id) {
        if (value.isEmpty()) value = withContext(Dispatchers.IO) { runCatching { app.clips.measureWaveform(clip) }.getOrDefault(emptyList()) }
    }
    val detail = remember(clip.id, bars, example) { if (example == null) WaveDetail(clip.pcm, clip.frames, bars) else null }
    val pinchEnded by rememberUpdatedState(onPinched)
    val seekEnded by rememberUpdatedState(onSeek)
    val place = remember { WavePlace() }
    val context = LocalContext.current
    val feel = remember(context) { WaveHaptics(context) }
    SideEffect { place.shown = shownPart }
    Box(Modifier.fillMaxSize().pinchToZoom(zoom, place) { pinchEnded() }) { content(playback) { part ->
        val canPlay = playback.canPlay(enabled)
        val duration = playback.duration
        val positionText = stringResource(R.string.playback_position, notebookTime(playback.position / 1000.0), notebookTime(clip.duration))
        val progress = (playback.position.toFloat() / duration).coerceIn(0f, 1f)
        val edge = if (compact) 2.dp else 10.dp
        Column(Modifier.fillMaxWidth()
            .then(if (part == shownPart) Modifier.tipGroup(tips, Tip.Pinch) else Modifier)
            .then(if (wide) Modifier.verticalScroll(rememberScrollState()).animateContentSize(tween(260)) else Modifier)
            .padding(start = 8.dp, end = 8.dp, top = if (part == PlayerPart.Whole || part == PlayerPart.Header) edge else 0.dp, bottom = if (part == PlayerPart.Header) 0.dp else edge)) {
            if (part == PlayerPart.Whole || part == PlayerPart.Header) Row(verticalAlignment = Alignment.CenterVertically) {
                NotebookIconButton(Glyph.Back, R.string.back, enabled, onBack)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(recordingTitle(clip), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                        maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Text(positionText, color = palette.onFieldMuted, fontFamily = plexMono, fontSize = 14.sp)
                }
                menu()
            }
            if (part == PlayerPart.Header) return@Column
            val seekLabel = stringResource(R.string.playback_seek)
            val zoomedText = zoom.part?.let { stringResource(R.string.zoom_shown, rangeLabel(it)) }
            val steps = zoomActions(zoom) { playback.position / 1000.0 }
            val waveAccessibility = Modifier.semantics {
                contentDescription = seekLabel
                stateDescription = listOfNotNull(positionText, zoomedText).joinToString(", ")
                progressBarRangeInfo = ProgressBarRangeInfo(if (zoomedText == null) progress else zoom.place(playback.position / 1000.0).coerceIn(0f, 1f), 0f..1f)
                if (canPlay) setProgress { onControl(); playback.seek((zoom.at(it) * 1000).toLong()); seekEnded(); true } else disabled()
                if (zoom.possible) customActions = steps.map { (name, act) -> CustomAccessibilityAction(name) { act(); true } }
            }
            val small = compact || part == PlayerPart.Small
            val target = if (part == shownPart) Modifier.tipTarget(tips, Tip.Pinch, seekLabel, stringResource(R.string.zoom_in)) { zoom.closer(playback.position / 1000.0) } else Modifier
            val wave: @Composable (Modifier) -> Unit = { modifier -> PlaybackWave(bars, Color.White, { playback.head.toFloat() / duration }, modifier
                .height(if (small) 48.dp else 64.dp).then(place.wave(part)).then(target).then(waveAccessibility)
                .waveSeek(zoom, playback, canPlay, feel) { seekEnded() }, voice = { playback.voice }, ready = arrived, risen = continued, held = playback.held, heldLabel = { notebookTime(playback.head / 1000.0) }, zoom = zoom, detail = detail) }
            val playButton: @Composable () -> Unit = {
                val size = if (small) 48.dp else 64.dp
                if (part == PlayerPart.Whole) PlayButton(playback.playing, canPlay, size) {
                    onControl(); if (onPlay != null) onPlay() else playback.toggle()
                } else PlayGap(size)
            }
            val exportButton: @Composable () -> Unit = {
                NotebookIconButton(Glyph.Export, R.string.export_transcript, onExport != null && enabled) { onExport?.invoke() }
            }
            if (part == PlayerPart.Small) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                exportButton()
                wave(Modifier.weight(1f))
                playButton()
            } else {
                wave(Modifier.padding(horizontal = 14.dp, vertical = if (compact) 0.dp else 10.dp).fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    var choosing by remember { mutableStateOf(false) }
                    val speed = playback.speed
                    Box {
                        PlayerTextButton(speedLabel(speed), stringResource(R.string.playback_speed, speedLabel(speed)), canPlay) { if (example == null) choosing = true }
                        NotebookMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                            playbackSpeeds.forEach { choice ->
                                NotebookMenuItem(speedLabel(choice), bold = choice == speed,
                                    onClick = { choosing = false; playback.changeSpeed(choice) },
                                    modifier = Modifier.semantics { selected = choice == speed },
                                    trailingIcon = if (choice == speed) ({ NotebookIcon(Glyph.Check) }) else null)
                            }
                        }
                    }
                    PlayerTextButton("−15", stringResource(R.string.skip_back), canPlay) { onControl(); playback.skipBy(-15_000) }
                    playButton()
                    PlayerTextButton("+15", stringResource(R.string.skip_ahead), canPlay) { onControl(); playback.skipBy(15_000) }
                    exportButton()
                }
            }
        }
    } }
}

@Composable
private fun BackToLine(modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.back_to_line)) }
}

/** A control that is off, on the blue field. Material's own is dark in the light theme and looks black there. */
private val offOnField = Color.White.copy(alpha = .38f)

/** The play button on the blue field. */
@Composable
internal fun whiteButton() = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = cobalt,
    disabledContainerColor = Color.White.copy(alpha = .12f), disabledContentColor = offOnField)

@Composable
internal fun PlayButton(playing: Boolean, enabled: Boolean, size: Dp, click: () -> Unit) {
    val label = stringResource(if (playing) R.string.pause else R.string.play)
    val touch = remember { MutableInteractionSource() }
    Button(onClick = click, enabled = enabled, interactionSource = touch, modifier = Modifier.size(size).semantics { contentDescription = label },
        colors = whiteButton(), contentPadding = PaddingValues(0.dp)) {
        NotebookIcon(if (playing) Glyph.Pause else Glyph.Play, Modifier.iconTouch(Glyph.Play, touch).size(28.dp))
    }
}

@Composable
private fun PlayerTextButton(text: String, description: String, enabled: Boolean, click: () -> Unit) {
    TextButton(onClick = click, enabled = enabled, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clearAndSetSemantics { contentDescription = description; role = Role.Button; if (enabled) onClick { click(); true } else disabled() },
        colors = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = offOnField), contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text(text)
    }
}
