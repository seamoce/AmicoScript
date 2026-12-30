package org.amicoscript.phase0

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/**
 * One entry of the guide on an example: the light, then what happened. It reads and changes nothing of the user's,
 * not even which tips were shown. The example takes only the gesture in the light, so nothing in it leads anywhere.
 */
@Composable
internal fun GuideDemo(app: PhaseApp, palette: ReadingPalette, models: List<Model>, tip: Tip, leave: () -> Unit) {
    var done by rememberSaveable(tip) { mutableStateOf(false) }
    var turn by rememberSaveable(tip) { mutableIntStateOf(0) }
    val targets = remember(tip, turn) { TipTargets() }
    /** The finger is moving the text, so the screen must be seen. */
    var moving by remember(tip, turn) { mutableStateOf(false) }
    val finish = { done = true }
    BackHandler(done, leave)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).clearAndSetSemantics { }) {
            // No Scaffold here to set it, and the default is black in the dark theme too.
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                key(tip, turn) { Example(app, palette, models, tip, targets, done, { moving = it }, finish) }
            }
        }
        if (done) Spacer(Modifier.fillMaxSize().pointerInput(Unit) { })
        else key(turn) { Spotlight(tip, targets, R.string.guide_show, finish, leave, dark = !moving, closeLabel = R.string.close, onLit = finish) }
        // At the top when it would cover what was in the light. Settled with its first size, before it can be seen.
        var top by remember(turn) { mutableStateOf(false) }
        val screen = LocalWindowInfo.current.containerSize.height
        AnimatedVisibility(done, Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter).onSizeChanged { size ->
            top = targets[tip]?.let { it.control.bottom > screen - size.height } == true
        }, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
            DemoResult(tip, again = { done = false; turn++ }, leave)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DemoResult(tip: Tip, again: () -> Unit, leave: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Surface(Modifier.safeDrawingPadding().padding(16.dp).widthIn(max = 480.dp).fillMaxWidth(), shape = cardShape, color = colors.inverseSurface, contentColor = colors.inverseOnSurface, shadowElevation = 6.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(tip.done ?: tip.detail), Modifier.focusRequester(focus).focusable(), style = MaterialTheme.typography.titleMedium)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(again, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = colors.inverseOnSurface)) { Text(stringResource(R.string.retry)) }
                Button(leave, Modifier.heightIn(min = 48.dp), colors = cobaltButton()) { Text(stringResource(R.string.guide_back)) }
            }
        }
    }
}

/** The screen for [tip], built from the real ones. [done] is how it looks after the gesture, also for who only watches. */
@Composable
private fun Example(app: PhaseApp, palette: ReadingPalette, models: List<Model>, tip: Tip, targets: TipTargets, done: Boolean, move: (Boolean) -> Unit, finish: () -> Unit) {
    val clips = exampleClips()
    val transcribers = remember(models) { models.filterNot(Model::speakers) }
    // Two are enough, so what comes after them is in view. The last one lets the user choose the language.
    val choices = remember(transcribers) { listOfNotNull(transcribers.firstOrNull(), transcribers.drop(1).firstOrNull { supportedSpokenLanguages(it.id).isNotEmpty() }) }
    when (tip) {
        Tip.Folders, Tip.Import, Tip.Select -> ExampleLibrary(app, clips, targets, tip, done, finish)
        Tip.Models -> Page {
            transcribers.take(4).forEachIndexed { i, model ->
                Box(if (i == 0) Modifier.tipTarget(targets, tip, model.displayName, act = finish) else Modifier) {
                    MissingModel(model, null, null, enabled = true, { }, { }, startOpen = done && i == 0) { }
                }
            }
        }
        Tip.Language -> ExampleRetranscribe(clips[1], choices, choices.lastOrNull(),
            language = if (done) "it" else null, done, Modifier.tipTarget(targets, tip, stringResource(R.string.spoken_language), act = finish))
        Tip.OtherModel -> if (done) ExampleRetranscribe(clips[1], choices, choices.firstOrNull(), null, done) else ExampleReader(app, clips[1], palette, targets, tip, false, move, finish)
        Tip.Report -> if (done) ExampleMail(null, true) else Page(padded = false) {
            NotebookAbout(models, { }, { }, { }, Modifier.tipTarget(targets, tip, stringResource(R.string.report_issue), act = finish))
        }
        Tip.ReportChoice -> ExampleMail(Modifier.tipTarget(targets, tip, stringResource(R.string.example_mail_errors), act = finish), errors = !done)
        else -> ExampleReader(app, clips[1], palette, targets, tip, done, move, finish)
    }
}

@Composable
private fun Page(padded: Boolean = true, content: @Composable ColumnScope.() -> Unit) =
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(if (padded) 16.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }

/** What the sheet to transcribe again holds, with every model ready and none that starts. */
@Composable
private fun ExampleRetranscribe(clip: Clip, models: List<Model>, model: Model?, language: String?, done: Boolean, row: Modifier = Modifier) = Page(padded = false) {
    // Off until then, so that no tap opens the menu of the languages: it is a window of its own, above everything.
    RetranscribeChoices(clip, models, model, models.mapTo(mutableSetOf(), Model::id), null, enabled = done, language, { }, { }, { }, { }, { }, { }, row)
}

@Composable
private fun ExampleMail(target: Modifier?, errors: Boolean) = Page {
    val colors = MaterialTheme.colorScheme
    Text(stringResource(R.string.example_mail), style = MaterialTheme.typography.headlineSmall)
    HorizontalDivider(color = colors.outlineVariant)
    Text(stringResource(R.string.example_mail_body), color = colors.onSurfaceVariant)
    Column((target ?: Modifier).fillMaxWidth().clip(cardShape).background(colors.surfaceContainerLow).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.example_mail_errors), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(if (errors) R.string.example_mail_error else R.string.example_mail_removed), color = colors.onSurfaceVariant)
    }
}

@Composable
private fun exampleClips(): List<Clip> {
    val titles = stringArrayResource(R.array.example_titles)
    val now = remember { System.currentTimeMillis() }
    return remember(titles.toList()) {
        val nowhere = File("")
        val minutes = listOf(47.2, 12.5, 84.1, 2.3)
        titles.mapIndexed { i, title ->
            Clip("example-$i", title, "", (minutes[i] * 60 * SAMPLE_RATE).toLong(), 0.0, 0, nowhere, nowhere, now - i * 9 * 86_400_000L, title)
        }
    }
}

/** The real library with invented recordings. */
@Composable
private fun ExampleLibrary(app: PhaseApp, clips: List<Clip>, targets: TipTargets, tip: Tip, done: Boolean, finish: () -> Unit) {
    val folder = Folder("example", stringResource(R.string.example_folder))
    val texts = stringArrayResource(R.array.example_texts)
    val entries = remember(clips) { clips.mapIndexed { i, clip ->
        LibraryEntry(clip, Run(clip.id, clip.id, "", "", CHECKPOINT_VERSION, clip.duration, Int.MAX_VALUE, 1, 0.0), Line(0.0, 5.0, texts[i]))
    } }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            NotebookLibrary(app, clips, clips, entries, rememberLazyListState(), rememberLazyListState(), emptyList(), null, { }, busy = false, notificationControls = true,
                search = false, query = "", onSearch = { }, onQuery = { }, onOpen = { }, onImport = { }, onModels = { }, onSettings = { }, onNotifications = { },
                resumeDraft = { }, saveDraft = { }, discardDraft = { }, organization = LibraryOrganization(listOf(folder), mapOf(clips[0].id to folder.id, clips[3].id to folder.id)), filter = LibraryFilter(), onFilter = { }, onTag = { },
                folders = done && tip == Tip.Folders, onFolders = { }, onPlace = { }, onOrganize = { }, picked = if (done && tip == Tip.Select) listOf(clips[0].id) else null, onPick = { finish() }, onRename = { }, onDelete = { }, inView = false,
                tips = targets, update = null, postponeUpdate = { }, downloadUpdate = { }, restartUpdate = { })
        }
        Box(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(16.dp), contentAlignment = Alignment.BottomEnd) {
            ExtendedFloatingActionButton({ }, shape = CircleShape, containerColor = cobalt, contentColor = Color.White) {
                NotebookIcon(Glyph.Mic)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.record))
            }
        }
    }
}

/** The real player over a recording that is not there, so it makes no sound. */
@Composable
private fun ExampleReader(app: PhaseApp, clip: Clip, palette: ReadingPalette, targets: TipTargets, tip: Tip, done: Boolean, move: (Boolean) -> Unit, finish: () -> Unit) {
    val words = stringArrayResource(R.array.example_words)
    // For these two the text covers the whole recording, with enough lines for the handle of the minutes.
    val long = tip == Tip.Minutes || tip == Tip.Pinch
    val lines = remember(words.toList(), tip) {
        val count = if (long) TIMELINE_MIN_LINES * 2 else words.size
        val each = if (long) clip.duration / count else 5.0
        List(count) { i -> Line(i * each, i * each + each * .8, words[i % words.size], id = i) }
    }
    val waveform = remember { List(256) { (.25f + .75f * abs(sin(it * .9f) * sin(it * .23f + 1))) } }
    val wide = phoneLandscape()
    val sheet = remember { ReaderSheet(mutableStateOf(ReaderPosition.Open), mutableStateOf(ReaderPosition.Open)) }
    val playback = remember { ReaderPlayback(Silence(), clip.pcm, (clip.duration * 1000).toLong(), 0, 1f, { }, { }, { }, { }) }
    val shown = remember { mutableFloatStateOf(1f) }
    val zoom = rememberWaveZoom(clip)
    val part = zoom.part
    val inPart = remember(lines, part) { LineTimes(lines).inside(part).map(lines::get) }
    val list = rememberLazyListState()
    val reveals = rememberSwipeRevealGroup(list, enabled = tip == Tip.Swipe)
    val timeline = if (tip == Tip.Minutes) rememberTranscriptTimeline(list, lines, clip.duration, 0) else null
    val over by rememberUpdatedState(finish)
    LaunchedEffect(Unit) {
        // The gestures that no button answers: here the real controls say that it was done.
        launch { snapshotFlow { reveals.isOpen }.first { it }; over() }
        launch { snapshotFlow { sheet.position }.first { it == ReaderPosition.Full }; over() }
        if (timeline != null) {
            launch { snapshotFlow { timeline.held }.collect(move) }
            launch { snapshotFlow { timeline.shown }.collect { if (!it) timeline.show() } }
            snapshotFlow { !timeline.held && timeline.heldTime > 0.0 }.first { it }
            over()
        }
    }
    LaunchedEffect(zoom) { zoom.updateText({ false }) { list.requestScrollToItem(0) } }
    val scope = rememberCoroutineScope()
    LaunchedEffect(done) {
        if (!done) return@LaunchedEffect
        when (tip) {
            Tip.Listen -> playback.seek((lines[lit].start * 1000).toLong())
            Tip.Full -> if (sheet.position != ReaderPosition.Full) sheet.settle(scope, ReaderPosition.Full)
            Tip.Pinch -> if (zoom.part == null) zoom.closer(clip.duration / 2)
            Tip.Minutes -> if (timeline != null && timeline.seconds < 60) timeline.moveTo(clip.duration / 2)
            else -> Unit
        }
    }
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.fillMaxWidth().background(palette.field).windowInsetsTopHeight(WindowInsets.statusBars))
        Box(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
            ReaderPlayer(app, clip, waveform, closing = false, continued = true, arrived = true, request = null, initialPosition = 0, enabled = true, compact = false, wide = wide,
                palette, speed = 1f, onSpeed = { }, onPosition = { }, zoom = zoom, onSeek = { }, onPinched = finish, reportError = { }, onSampleEnd = { },
                onBack = { }, onExport = { }, menu = { NotebookIconButton(Glyph.More, R.string.more) { } }, tips = targets, shownPart = if (wide) PlayerPart.Whole else PlayerPart.Large,
                example = playback) { _, player ->
                ReaderSheetLayout(wide, sheet, palette, { 1f }, 32.dp, shown, player, play = { ReaderPlayButton(false, true, it, sheet, shown) { } }) {
                    if (wide) Spacer(Modifier.height(12.dp)) else DrawerHandle(sheet, palette, targets)
                    TimelineTabs(timeline, palette) { ReaderTabs(ReaderTab.Transcript, wide, hasSummary = true) { } }
                    if (part != null) ZoomStrip(zoom, part, waveOnly = false, palette) { 0.0 }
                    Box(Modifier.weight(1f).fillMaxWidth().then(if (timeline != null) Modifier.timelineTouch(timeline, true) { } else Modifier)) {
                        LazyColumn(Modifier.fillMaxSize().graphicsLayer { alpha = zoom.veil.value }, list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
                            // For this one the end of the transcript is what counts, so it comes after two lines.
                            itemsIndexed(if (tip == Tip.OtherModel) lines.take(2) else inPart) { i, line ->
                                TranscriptLineSwipe(reveals, palette.canvas, emptyList(), voices = 2, enabled = tip == Tip.Swipe, act = { }, onClick = { },
                                    modifier = if (i == lit) Modifier.lineTips(targets, line, finish, finish) else Modifier, reveal = done && tip == Tip.Swipe && i == lit) { actions, _ ->
                                    TranscriptRow(line, palette, highlight = line.id == if (done && tip == Tip.Listen) lit else 0, emptyList(), null, speaker = null, me = false,
                                        bookmark = null, hasNote = false, play = null, longPress = null, modifier = actions)
                                }
                            }
                            if (tip == Tip.OtherModel) item {
                                ModelInviteCard(ModelInvite({ }, { }), true, Modifier.padding(top = 12.dp).tipTarget(targets, tip, stringResource(R.string.transcribe_again), act = finish))
                            }
                        }
                        if (timeline != null) {
                            TimelineHandle(timeline, emptyList(), { 0L }, true, { }, Modifier.align(Alignment.CenterEnd).padding(top = 8.dp, bottom = 16.dp))
                            // The finger goes down along here, so the words stay below.
                            Spacer(Modifier.align(Alignment.TopEnd).size(28.dp, 150.dp).tipGroup(targets, tip))
                            TimelinePillSpot(timeline, Modifier.align(Alignment.TopEnd), Modifier.tipTarget(targets, tip, stringResource(R.string.timeline_position), act = finish))
                        }
                    }
                }
            }
        }
    }
}

/** The line that the example lights. */
private const val lit = 1

private class Silence : ReaderAudio {
    override var position = 0L
        private set
    override val playWhenReady = false
    override val state = ReaderAudio.State.Ready
    override fun open(position: Long, listener: ReaderAudio.Listener) = Unit
    override fun seekTo(position: Long) { this.position = position }
    override fun play() = Unit
    override fun pause() = Unit
    override fun speed(speed: Float) = Unit
    override fun close() = Unit
}
